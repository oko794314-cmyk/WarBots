package com.warbots.soldier;

import java.util.UUID;

import javax.annotation.Nullable;

import com.warbots.WarBotsConfig;
import com.warbots.squad.Squad;
import com.warbots.squad.SquadManager;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Боєць. Тут зберігається стан (сторона, роль, набої, поранення, придушення),
 * а вся поведінка живе в {@link SoldierBrainGoal}.
 */
public class SoldierEntity extends PathfinderMob {
    private static final EntityDataAccessor<Integer> DATA_SIDE = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_ROLE = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_SKIN = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> DATA_FLAGS = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.BYTE);

    private static final int FLAG_AIMING = 1;
    private static final int FLAG_WOUNDED = 2;
    private static final int FLAG_RELOADING = 4;

    public static final int SKINS_PER_SIDE = 6;
    private static final EntityDimensions CROUCH_DIMENSIONS = EntityDimensions.scalable(0.6F, 1.45F).withEyeHeight(1.2F);

    // ---- стан на сервері ----
    @Nullable public UUID squadId;
    @Nullable public UUID ownerPlayer;
    public int fireteam;
    private String callsign = "Боєць";
    public int ammo;
    public int mags;
    public int grenades;
    public int bandages;
    public float suppression;
    public long voiceReadyAt;
    @Nullable public Vec3 lastEnemyPos;
    public long lastEnemyTime = -100000L;
    public long lastHurtTime = -100000L;
    public boolean bleeding;
    @Nullable public UUID treatedBy;
    public long woundedSince;
    @Nullable public BlockPos coverPos;
    public long nextCoverSearch;
    public long aimUntil;
    public String status = "очікує";
    private boolean initialized;

    // збережений наказ (щоб відновити загін після перезаходу у світ)
    private Order savedOrder = Order.FOLLOW;
    @Nullable private Vec3 savedOrderPos;
    private float savedOrderYaw;

    public SoldierEntity(EntityType<? extends SoldierEntity> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
        if (this.getNavigation() instanceof GroundPathNavigation nav) {
            nav.setCanOpenDoors(true);
        }
        this.getNavigation().setCanFloat(true);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 24.0)
                .add(Attributes.MOVEMENT_SPEED, 0.27)
                .add(Attributes.FOLLOW_RANGE, 80.0)
                .add(Attributes.ARMOR, 4.0);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_SIDE, 0);
        builder.define(DATA_ROLE, Role.RIFLEMAN.ordinal());
        builder.define(DATA_SKIN, 0);
        builder.define(DATA_FLAGS, (byte) 0);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new SoldierBrainGoal(this));
    }

    // ---- налаштування бійця при появі ----

    public void setup(Side side, Role role, UUID squadId, @Nullable UUID owner, int fireteam, String callsign) {
        this.entityData.set(DATA_SIDE, side.ordinal());
        this.entityData.set(DATA_ROLE, role.ordinal());
        this.entityData.set(DATA_SKIN, this.random.nextInt(SKINS_PER_SIDE));
        this.squadId = squadId;
        this.ownerPlayer = owner;
        this.fireteam = fireteam;
        this.callsign = callsign;
        this.setCustomName(Component.literal(callsign));
        this.setCustomNameVisible(false);
        this.applyLoadout();
        this.initialized = true;
    }

    public void applyLoadout() {
        Role role = getRole();
        this.ammo = role.magSize;
        this.mags = role == Role.MACHINEGUNNER ? 3 : 7;
        this.grenades = role.grenades;
        this.bandages = role.bandages;
        this.setItemSlot(EquipmentSlot.MAINHAND, weaponFor(role));
        this.setDropChance(EquipmentSlot.MAINHAND, 0.0F);
    }

    private static ItemStack weaponFor(Role role) {
        String id = switch (role) {
            case MACHINEGUNNER -> WarBotsConfig.WEAPON_MG.get();
            case MARKSMAN -> WarBotsConfig.WEAPON_SNIPER.get();
            default -> WarBotsConfig.WEAPON_RIFLE.get();
        };
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl != null) {
            Item item = BuiltInRegistries.ITEM.getOptional(rl).orElse(Items.CROSSBOW);
            if (item != Items.AIR) return new ItemStack(item);
        }
        return new ItemStack(Items.CROSSBOW);
    }

    // ---- доступ до синхронізованих даних ----

    public Side getSide() {
        return Side.byId(this.entityData.get(DATA_SIDE));
    }

    public Role getRole() {
        return Role.byId(this.entityData.get(DATA_ROLE));
    }

    public int getSkin() {
        return this.entityData.get(DATA_SKIN);
    }

    public String getCallsign() {
        return callsign;
    }

    private boolean getFlag(int flag) {
        return (this.entityData.get(DATA_FLAGS) & flag) != 0;
    }

    private void setFlag(int flag, boolean value) {
        byte b = this.entityData.get(DATA_FLAGS);
        byte nb = (byte) (value ? (b | flag) : (b & ~flag));
        if (nb != b) this.entityData.set(DATA_FLAGS, nb);
    }

    public boolean isAimingWeapon() {
        return getFlag(FLAG_AIMING);
    }

    public void setAimingWeapon(boolean v) {
        setFlag(FLAG_AIMING, v);
    }

    public boolean isWounded() {
        return getFlag(FLAG_WOUNDED);
    }

    public void setWounded(boolean v) {
        setFlag(FLAG_WOUNDED, v);
    }

    public boolean isReloading() {
        return getFlag(FLAG_RELOADING);
    }

    public void setReloading(boolean v) {
        setFlag(FLAG_RELOADING, v);
    }

    public void addSuppression(float amount) {
        this.suppression = Math.min(100.0F, this.suppression + amount);
    }

    // ---- хто ворог ----

    public boolean isEnemy(LivingEntity e) {
        if (e == this || !e.isAlive()) return false;
        if (e instanceof SoldierEntity s) return s.getSide() != this.getSide();
        if (e instanceof Player p) {
            if (p.isCreative() || p.isSpectator()) return false;
            return WarBotsConfig.TARGET_PLAYERS.get() && Side.ofPlayer(p) != this.getSide();
        }
        return e instanceof Enemy && WarBotsConfig.FIGHT_MONSTERS.get();
    }

    public boolean isFriend(Entity e) {
        if (e == this) return false;
        if (e instanceof SoldierEntity s) return s.getSide() == this.getSide();
        if (e instanceof Player p) return Side.ofPlayer(p) == this.getSide();
        return false;
    }

    @Override
    public boolean isAlliedTo(Entity other) {
        return isFriend(other) || super.isAlliedTo(other);
    }

    // ---- життєвий цикл ----

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide) return;
        if (!initialized) {
            // Боєць з'явився не через загін (наприклад, /summon): робимо його самостійним
            Side side = Side.BLUE;
            setup(side, Role.RIFLEMAN, UUID.randomUUID(), null, 0, "Боєць");
        }
        this.suppression = Math.max(0.0F, this.suppression - 0.8F);
        long now = this.level().getGameTime();
        if (this.tickCount % 20 == 0) {
            SquadManager.ensure(this);
            if (bleeding && this.getHealth() > 2.0F) {
                // кровотеча не вбиває, але тримає бійця на межі, поки не перев'яжуть
                this.setHealth(Math.max(2.0F, this.getHealth() - 0.5F));
            }
        }
        if (now > aimUntil && isAimingWeapon()) setAimingWeapon(false);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean result = super.hurt(source, amount);
        if (result && !this.level().isClientSide && this.isAlive()) {
            long now = this.level().getGameTime();
            this.lastHurtTime = now;
            this.addSuppression(35.0F);
            Entity attacker = source.getEntity();
            if (attacker instanceof LivingEntity le && isEnemy(le)) {
                this.lastEnemyPos = le.getEyePosition();
                this.lastEnemyTime = now;
                if (this.getTarget() == null) this.setTarget(le);
                Squad squad = SquadManager.get(squadId);
                if (squad != null) squad.reportEnemy(this.lastEnemyPos, now);
            }
            if (!isWounded() && this.getHealth() < this.getMaxHealth() * 0.4F) {
                setWounded(true);
                this.bleeding = true;
                this.woundedSince = now;
                this.treatedBy = null;
                Radio.say(this, Lines.WOUNDED);
            } else if (this.random.nextInt(3) == 0) {
                Radio.say(this, Lines.HIT);
            }
        }
        return result;
    }

    @Override
    public void die(DamageSource source) {
        if (!this.level().isClientSide) {
            Squad squad = SquadManager.get(squadId);
            if (squad != null && this.level() instanceof ServerLevel sl) squad.onMemberDied(sl, this);
        }
        super.die(source);
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public EntityDimensions getDefaultDimensions(Pose pose) {
        if (pose == Pose.CROUCHING) return CROUCH_DIMENSIONS;
        return super.getDefaultDimensions(pose);
    }

    public void setCrouching(boolean crouch) {
        Pose want = crouch ? Pose.CROUCHING : Pose.STANDING;
        if (this.getPose() != want) this.setPose(want);
    }

    /** Значення для доповіді «статус». */
    public String report() {
        Role role = getRole();
        return String.format("HP %d/%d, магазин %d/%d, запасних %d, гранат %d, бинтів %d — %s",
                (int) Math.ceil(getHealth()), (int) getMaxHealth(), ammo, role.magSize, mags, grenades, bandages,
                isWounded() ? "поранений" : status);
    }

    public void rememberOrder(Order order, @Nullable Vec3 pos, float yaw) {
        this.savedOrder = order;
        this.savedOrderPos = pos;
        this.savedOrderYaw = yaw;
    }

    public Order getSavedOrder() {
        return savedOrder;
    }

    @Nullable
    public Vec3 getSavedOrderPos() {
        return savedOrderPos;
    }

    public float getSavedOrderYaw() {
        return savedOrderYaw;
    }

    // ---- збереження ----

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        CompoundTag w = new CompoundTag();
        w.putInt("Side", getSide().ordinal());
        w.putInt("Role", getRole().ordinal());
        w.putInt("Skin", getSkin());
        if (squadId != null) w.putUUID("Squad", squadId);
        if (ownerPlayer != null) w.putUUID("Owner", ownerPlayer);
        w.putInt("Fireteam", fireteam);
        w.putString("Callsign", callsign);
        w.putInt("Ammo", ammo);
        w.putInt("Mags", mags);
        w.putInt("Grenades", grenades);
        w.putInt("Bandages", bandages);
        w.putBoolean("Bleeding", bleeding);
        w.putBoolean("Wounded", isWounded());
        Squad squad = SquadManager.get(squadId);
        if (squad != null) rememberOrder(squad.order == Order.DISMOUNT || squad.order == Order.MOUNT ? squad.previousOrder : squad.order, squad.orderPos, squad.orderYaw);
        w.putString("Order", savedOrder.name());
        w.putFloat("OrderYaw", savedOrderYaw);
        if (savedOrderPos != null) {
            w.putDouble("OrderX", savedOrderPos.x);
            w.putDouble("OrderY", savedOrderPos.y);
            w.putDouble("OrderZ", savedOrderPos.z);
        }
        tag.put("WarBots", w);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (!tag.contains("WarBots")) return;
        CompoundTag w = tag.getCompound("WarBots");
        this.entityData.set(DATA_SIDE, w.getInt("Side"));
        this.entityData.set(DATA_ROLE, w.getInt("Role"));
        this.entityData.set(DATA_SKIN, w.getInt("Skin"));
        this.squadId = w.hasUUID("Squad") ? w.getUUID("Squad") : UUID.randomUUID();
        this.ownerPlayer = w.hasUUID("Owner") ? w.getUUID("Owner") : null;
        this.fireteam = w.getInt("Fireteam");
        this.callsign = w.getString("Callsign");
        this.ammo = w.getInt("Ammo");
        this.mags = w.getInt("Mags");
        this.grenades = w.getInt("Grenades");
        this.bandages = w.getInt("Bandages");
        this.bleeding = w.getBoolean("Bleeding");
        setWounded(w.getBoolean("Wounded"));
        this.savedOrder = Order.byName(w.getString("Order"));
        this.savedOrderYaw = w.getFloat("OrderYaw");
        if (w.contains("OrderX")) {
            this.savedOrderPos = new Vec3(w.getDouble("OrderX"), w.getDouble("OrderY"), w.getDouble("OrderZ"));
        }
        this.initialized = true;
    }
}
