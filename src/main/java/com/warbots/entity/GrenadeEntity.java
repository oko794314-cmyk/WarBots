package com.warbots.entity;

import com.warbots.WarBotsConfig;
import com.warbots.registry.ModEntities;
import com.warbots.registry.ModItems;

import net.minecraft.core.Direction;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ThrowableItemProjectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/** Ручна граната: відскакує від стін, лягає на землю і вибухає через ~3.5 с після кидка. */
public class GrenadeEntity extends ThrowableItemProjectile {
    private int fuse = 70;
    private boolean landed;

    public GrenadeEntity(EntityType<? extends GrenadeEntity> type, Level level) {
        super(type, level);
    }

    public GrenadeEntity(Level level, LivingEntity thrower) {
        super(ModEntities.GRENADE.get(), thrower, level);
    }

    @Override
    protected Item getDefaultItem() {
        return ModItems.GRENADE.get();
    }

    @Override
    public void tick() {
        if (landed) {
            this.setDeltaMovement(Vec3.ZERO);
            if (!this.level().isClientSide && --fuse <= 0) detonate();
            return;
        }
        super.tick();
        if (!this.level().isClientSide && --fuse <= 0) detonate();
    }

    @Override
    protected void onHitBlock(BlockHitResult result) {
        super.onHitBlock(result);
        Vec3 v = this.getDeltaMovement();
        Direction face = result.getDirection();
        if (face == Direction.UP) {
            landed = true;
            Vec3 p = result.getLocation();
            this.setPos(p.x, p.y + 0.02, p.z);
            this.setDeltaMovement(Vec3.ZERO);
            return;
        }
        // відскок від стінки або стелі
        switch (face.getAxis()) {
            case X -> this.setDeltaMovement(-v.x * 0.35, v.y * 0.5, v.z * 0.5);
            case Z -> this.setDeltaMovement(v.x * 0.5, v.y * 0.5, -v.z * 0.35);
            default -> this.setDeltaMovement(v.x * 0.5, -v.y * 0.3, v.z * 0.5);
        }
    }

    @Override
    protected void onHitEntity(EntityHitResult result) {
        Vec3 v = this.getDeltaMovement();
        this.setDeltaMovement(-v.x * 0.2, Math.min(v.y, 0.0), -v.z * 0.2);
    }

    private void detonate() {
        Level.ExplosionInteraction mode = WarBotsConfig.GRENADES_BREAK_BLOCKS.get()
                ? Level.ExplosionInteraction.TNT : Level.ExplosionInteraction.NONE;
        this.level().explode(this, this.getX(), this.getY() + 0.25, this.getZ(), 2.6F, mode);
        this.discard();
    }
}
