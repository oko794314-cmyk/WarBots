package com.warbots.soldier;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import com.warbots.entity.GrenadeEntity;
import com.warbots.registry.ModSounds;
import com.warbots.squad.Squad;
import com.warbots.squad.SquadManager;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Мозок бійця. Щотіку вирішує: що робити, куди йти, сидіти чи стояти, куди дивитись і чи стріляти.
 *
 * Пріоритети:
 * 1. Граната поруч — тікати.
 * 2. Перев'язка (сам себе або медик когось).
 * 3. Поранений — сховатися, кликати медика.
 * 4. Медик — бігти до пораненого.
 * 5. Посадка/висадка з техніки.
 * 6. Бій: перебіжки групами, укриття, «визирнув-стрельнув-сховався», гранати, придушення.
 * 7. Наказ без бою: стрій за командиром, оборона, висування, відхід.
 */
public class SoldierBrainGoal extends Goal {
    private static final String[] VEHICLE_WORDS = {"vehicle", "seat", "car", "tank", "truck", "apc", "btr", "boat", "heli", "plane", "contraption"};

    private final SoldierEntity s;

    @Nullable private Vec3 moveTarget;
    private int repathCooldown;
    private int shotCooldown;
    private int burstLeft;
    private int reloadLeft;
    private int scanCooldown;
    private int peekTicks;

    @Nullable private SoldierEntity healTarget;
    private int healLeft;
    private int selfAidLeft;

    private int boundStamp = -1;
    @Nullable private BlockPos boundTarget;

    private long nextGrenade;
    private long nextNoAmmoCall;
    private long nextResupply;
    private long nextPatientSearch;

    @Nullable private Entity vehicleTarget;
    private final Set<UUID> badVehicles = new HashSet<>();

    @Nullable private GrenadeEntity fleeingFrom;

    private List<SoldierEntity> aliveCache = List.of();
    private int aliveCacheTimer;

    public SoldierBrainGoal(SoldierEntity soldier) {
        this.s = soldier;
        this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return s.isAlive();
    }

    @Override
    public boolean canContinueToUse() {
        return s.isAlive();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    // ================================================================
    @Override
    public void tick() {
        if (!(s.level() instanceof ServerLevel level)) return;
        long now = level.getGameTime();
        Squad sq = SquadManager.get(s.squadId);
        if (--aliveCacheTimer <= 0 || aliveCache.isEmpty()) {
            aliveCacheTimer = 10;
            aliveCache = sq != null ? sq.alive(level) : List.of(s);
        }
        List<SoldierEntity> alive = aliveCache;
        Order order = sq != null ? sq.order : Order.HOLD;
        Role role = s.getRole();

        // ---- у техніці ----
        if (s.isPassenger()) {
            if (order != Order.MOUNT) {
                s.stopRiding();
            } else {
                s.setCrouching(false);
                s.status = "на борту";
                return;
            }
        }

        // ---- пошук ворогів ----
        if (--scanCooldown <= 0) {
            scanCooldown = 6 + s.getRandom().nextInt(5);
            scan(level, sq, now);
        }
        LivingEntity target = s.getTarget();
        if (target != null && (!target.isAlive() || !s.isEnemy(target))) {
            s.setTarget(null);
            target = null;
        }
        boolean seeTarget = target != null && s.getSensing().hasLineOfSight(target);
        boolean recentEnemy = s.lastEnemyPos != null && now - s.lastEnemyTime < 200;

        // ---- перезарядка ----
        if (reloadLeft > 0) {
            if (--reloadLeft == 0) finishReload();
        } else if (s.ammo <= 0) {
            startReload(level, alive, now, recentEnemy);
        }
        resupply(now, sq);

        // план на цей тік
        Vec3 want = null;
        double speed = 1.0;
        boolean crouch = false;
        Vec3 look = null;
        LivingEntity lookEntity = null;
        Vec3 fireAt = null;
        boolean suppressive = false;
        String status = "очікує";

        // ---- 1. граната поруч ----
        GrenadeEntity grenade = nearestGrenade(level, 6.5);
        if (grenade != null) {
            if (fleeingFrom != grenade) {
                fleeingFrom = grenade;
                Radio.say(s, Lines.GRENADE_WARN);
            }
            Vec3 away = s.position().subtract(grenade.position());
            away = new Vec3(away.x, 0, away.z);
            if (away.lengthSqr() < 0.01) away = new Vec3(s.getRandom().nextDouble() - 0.5, 0, s.getRandom().nextDouble() - 0.5);
            Vec3 dest = s.position().add(away.normalize().scale(8.0));
            BlockPos gp = CoverFinder.groundNear(level, Mth.floor(dest.x), s.getBlockY(), Mth.floor(dest.z), 2, 3);
            want = gp != null ? Vec3.atBottomCenterOf(gp) : dest;
            apply(want, 1.45, false, null, null, "тікає від гранати");
            cancelHeal();
            return;
        }

        // ---- 2а. сам себе перев'язує ----
        if (selfAidLeft > 0) {
            if (--selfAidLeft == 0) {
                s.heal(6.0F);
                s.bleeding = false;
                s.setWounded(false);
                s.treatedBy = null;
                s.bandages = Math.max(0, s.bandages - 1);
            }
            apply(null, 0, true, s.lastEnemyPos, null, "перев'язується");
            return;
        }

        // ---- 2б. медик перев'язує когось ----
        if (healTarget != null) {
            SoldierEntity w = healTarget;
            if (!w.isAlive() || !w.isWounded() || s.bandages <= 0 || s.isWounded()) {
                cancelHeal();
            } else {
                w.treatedBy = s.getUUID();
                double d = s.distanceToSqr(w);
                if (d > 3.2) {
                    healLeft = 60;
                    apply(w.position(), 1.3, recentEnemy && d < 36, null, w, "біжить до пораненого");
                    return;
                }
                if (healLeft == 60) Radio.say(s, Lines.HEALING);
                if (--healLeft <= 0) {
                    w.heal(10.0F);
                    w.bleeding = false;
                    w.setWounded(false);
                    w.treatedBy = null;
                    s.bandages--;
                    Radio.say(w, Lines.HEALED);
                    healTarget = null;
                } else {
                    apply(null, 0, true, null, w, "перев'язує " + w.getCallsign());
                    return;
                }
            }
        }

        // ---- 3. поранений ----
        if (s.isWounded()) {
            // медик, що біг до нас, загинув або сам поранений — знову чекаємо допомоги
            if (s.treatedBy != null && !s.treatedBy.equals(s.getUUID())) {
                Entity medic = level.getEntity(s.treatedBy);
                if (!(medic instanceof SoldierEntity m) || !m.isAlive() || m.isWounded()) s.treatedBy = null;
            }
            crouch = true;
            speed = 0.8;
            status = "поранений";
            if (s.lastEnemyPos != null && (s.coverPos == null || s.coverPos.distToCenterSqr(s.position()) > 36) && now >= s.nextCoverSearch) {
                s.nextCoverSearch = now + 60;
                BlockPos c = CoverFinder.find(s, s.lastEnemyPos, s.position(), 0.5, 5.0, null, 0);
                if (c != null) s.coverPos = c;
            }
            if (s.coverPos != null) want = Vec3.atBottomCenterOf(s.coverPos);
            if (s.treatedBy == null && now - s.woundedSince > 140 && s.bandages > 0) {
                s.treatedBy = s.getUUID();
                selfAidLeft = 80;
                Radio.say(s, Lines.SELF_AID);
            } else if (s.treatedBy == null && now - s.woundedSince > 60) {
                Radio.say(s, Lines.WOUNDED);
            }
            if (seeTarget) {
                fireAt = aimPoint(target);
                lookEntity = target;
            } else {
                look = s.lastEnemyPos;
            }
            finish(level, sq, target, want, speed, crouch, look, lookEntity, fireAt, false, status, now);
            return;
        }

        // ---- 4. медик шукає поранених ----
        if (s.bandages > 0 && now >= nextPatientSearch) {
            nextPatientSearch = now + 10;
            SoldierEntity patient = findPatient(alive);
            if (patient != null) {
                patient.treatedBy = s.getUUID();
                healTarget = patient;
                healLeft = 60;
                apply(patient.position(), 1.3, recentEnemy, null, patient, "біжить до пораненого");
                return;
            }
        }

        // ---- 5. посадка / висадка ----
        if (order == Order.MOUNT && sq != null) {
            if (mountLogic(level, sq, alive)) return;
        }

        Vec3 slot = sq != null ? ground(level, sq.slot(level, s, alive)) : s.position();
        if (s.coverPos != null && sq != null && (order == Order.FOLLOW || order == Order.HOLD || order == Order.DEFEND)
                && Vec3.atBottomCenterOf(s.coverPos).distanceToSqr(slot) > 100) {
            s.coverPos = null;
        }

        // ---- 6. бій ----
        if (target != null || recentEnemy) {
            Vec3 threat = (target != null && seeTarget) ? target.getEyePosition() : s.lastEnemyPos;
            if (threat == null && target != null) threat = target.getEyePosition();
            boolean teamMoving = sq != null && sq.movingTeam >= 0 && sq.movingTeam == s.fireteam && order.bounds();

            if (teamMoving) {
                Vec3 goal = sq.boundGoal(level, alive);
                if (boundStamp != sq.boundCounter) {
                    boundStamp = sq.boundCounter;
                    boundTarget = null;
                    if (goal != null && (s.position().distanceToSqr(goal) > 49 || order == Order.RETREAT)) {
                        Vec3 fwd = new Vec3(goal.x - s.getX(), 0, goal.z - s.getZ()).normalize();
                        boundTarget = CoverFinder.find(s, threat, s.position().add(fwd.scale(7.0)), 1.0, 5.5, fwd, 6.0);
                        if (boundTarget == null) {
                            Vec3 p = s.position().add(fwd.scale(8.0));
                            boundTarget = CoverFinder.groundNear(level, Mth.floor(p.x), s.getBlockY(), Mth.floor(p.z), 3, 4);
                        }
                        if (boundTarget != null && s.getRandom().nextInt(2) == 0) Radio.say(s, Lines.MOVING);
                    }
                }
                if (boundTarget != null) {
                    s.coverPos = boundTarget;
                    Vec3 bt = Vec3.atBottomCenterOf(boundTarget);
                    if (s.position().distanceToSqr(bt) > 1.2) {
                        want = bt;
                        speed = 1.35;
                        status = "перебіжка";
                    } else {
                        crouch = true;
                        status = "зайняв позицію";
                    }
                } else {
                    crouch = CoverFinder.isTrench(level, s.blockPosition());
                    status = "на рубежі";
                }
                if (seeTarget && s.distanceTo(target) < 14) fireAt = aimPoint(target);
            } else {
                // прикриття / утримання
                boolean anchored = sq != null && (order == Order.FOLLOW || order == Order.HOLD || order == Order.DEFEND || order == Order.DISMOUNT);
                Vec3 center = anchored ? slot : s.position();
                if ((s.coverPos == null || s.suppression > 35 || now - s.lastHurtTime < 40) && now >= s.nextCoverSearch && threat != null) {
                    s.nextCoverSearch = now + 50 + s.getRandom().nextInt(40);
                    double rMax = order == Order.FOLLOW ? 6.0 : 8.0;
                    BlockPos c = CoverFinder.find(s, threat, center, 0.5, rMax, null, 0);
                    if (c != null) s.coverPos = c;
                }
                boolean inCover = false;
                if (s.coverPos != null) {
                    Vec3 cp = Vec3.atBottomCenterOf(s.coverPos);
                    if (s.position().distanceToSqr(cp) > 1.0) {
                        want = cp;
                        speed = 1.25;
                        status = "в укриття";
                    } else {
                        inCover = true;
                    }
                } else if (anchored && s.position().distanceToSqr(center) > 9) {
                    want = center;
                }
                // ворог далеко, а ми атакуємо — підтягуємось ближче
                if (want == null && target != null && (order == Order.ASSAULT) && s.distanceTo(target) > role.range * 0.8) {
                    Vec3 dir = target.position().subtract(s.position()).normalize();
                    want = ground(level, s.position().add(dir.scale(10.0)));
                    speed = 1.2;
                }
                crouch = inCover || s.suppression > 40 || reloadLeft > 0 || CoverFinder.isTrench(level, s.blockPosition());
                if (!status.equals("в укриття")) status = seeTarget ? "веде вогонь" : "тримає сектор";

                if (seeTarget) {
                    fireAt = aimPoint(target);
                } else if (s.lastEnemyPos != null && now - s.lastEnemyTime < 140 && looseSight(s.lastEnemyPos)) {
                    boolean coverTeam = sq != null && sq.movingTeam >= 0 && sq.movingTeam != s.fireteam;
                    if (role == Role.MACHINEGUNNER || coverTeam) {
                        fireAt = s.lastEnemyPos;
                        suppressive = true;
                        status = "придушує";
                        Radio.say(s, Lines.SUPPRESS);
                    }
                }
                tryGrenade(level, alive, target, seeTarget, now);
                if (s.suppression > 75) Radio.say(s, Lines.SUPPRESSED);
            }
            if (seeTarget) lookEntity = target;
            else look = threat;
        } else {
            // ---- 7. наказ без бою ----
            boundStamp = sq != null ? sq.boundCounter : -1;
            boolean contactRecently = sq != null && now - sq.enemyTime < 600;
            Vec3 fwd = Vec3.directionFromRotation(0.0F, sq != null ? sq.heading(level) : s.getYRot());
            switch (order) {
                case FOLLOW, RETREAT -> {
                    s.coverPos = null;
                    double d = s.position().distanceToSqr(slot);
                    if (d > 6.0) {
                        want = slot;
                        speed = d > 100 ? 1.4 : 1.05;
                    }
                    ServerPlayer owner = sq != null ? sq.owner(level) : null;
                    crouch = owner != null && owner.isCrouching();
                    look = s.getEyePosition().add(fwd.scale(10.0));
                    status = order == Order.FOLLOW ? "йде за командиром" : "відходить";
                }
                case HOLD, DEFEND -> {
                    Vec3 threatDir = slot.add(fwd.scale(24.0)).add(0, 1.5, 0);
                    if (s.coverPos == null && now >= s.nextCoverSearch) {
                        s.nextCoverSearch = now + 100;
                        s.coverPos = CoverFinder.find(s, threatDir, slot, 0.0, 4.0, null, 0);
                    }
                    Vec3 dest = s.coverPos != null ? Vec3.atBottomCenterOf(s.coverPos) : slot;
                    if (s.position().distanceToSqr(dest) > 1.2) {
                        want = dest;
                        speed = 1.1;
                        status = "займає позицію";
                    } else {
                        crouch = true;
                        status = "тримає сектор";
                    }
                    look = s.getEyePosition().add(fwd.scale(10.0));
                }
                case MOVE, ASSAULT -> {
                    s.coverPos = null;
                    if (s.position().distanceToSqr(slot) > 4.0) {
                        want = slot;
                        speed = 1.15;
                        status = order == Order.ASSAULT ? "висувається на штурм" : "висувається";
                    } else {
                        crouch = true;
                        status = "на місці";
                    }
                    look = want != null ? want.add(0, 1.5, 0) : s.getEyePosition().add(fwd.scale(10.0));
                }
                case DISMOUNT -> {
                    Vec3 c = sq != null && sq.perimeterCenter != null ? sq.perimeterCenter : s.position();
                    if (s.position().distanceToSqr(slot) > 1.5) {
                        want = slot;
                        speed = 1.3;
                        status = "висадка";
                    } else {
                        crouch = true;
                        status = "кругова оборона";
                    }
                    Vec3 out = new Vec3(s.getX() - c.x, 0, s.getZ() - c.z);
                    if (out.lengthSqr() > 0.01) look = s.getEyePosition().add(out.normalize().scale(10.0));
                }
                default -> {
                    if (s.position().distanceToSqr(slot) > 4.0) want = slot;
                }
            }
            if (contactRecently && CoverFinder.isTrench(level, s.blockPosition())) crouch = true;

            // накази на вогонь від гравця
            if (sq != null && sq.suppressPos != null && sq.suppressUntil > now) {
                fireAt = sq.suppressPos;
                suppressive = true;
                look = sq.suppressPos;
                status = "придушує";
            }
            if (sq != null && sq.grenadePos != null && sq.grenadeUntil > now && s.getUUID().equals(sq.grenadeThrower)) {
                Vec3 gp = sq.grenadePos;
                double dist = Math.sqrt(s.distanceToSqr(gp));
                if (dist > 22) {
                    want = ground(level, s.position().add(gp.subtract(s.position()).normalize().scale(dist - 18)));
                    speed = 1.2;
                } else if (throwGrenade(level, gp, Lines.GRENADE_OUT)) {
                    sq.grenadePos = null;
                }
                look = gp;
            }
        }

        finish(level, sq, target, want, speed, crouch, look, lookEntity, fireAt, suppressive, status, now);
    }

    // ================================================================

    private void finish(ServerLevel level, @Nullable Squad sq, @Nullable LivingEntity target, @Nullable Vec3 want, double speed,
                        boolean crouch, @Nullable Vec3 look, @Nullable LivingEntity lookEntity, @Nullable Vec3 fireAt,
                        boolean suppressive, String status, long now) {
        // «визирнув — стрельнув — сховався»
        if (fireAt != null) {
            Vec3 eye = s.getEyePosition();
            if (!Ballistics.canSee(s, eye, fireAt)) {
                Vec3 standEye = s.position().add(0, 1.62, 0);
                if (s.isCrouching() && Ballistics.canSee(s, standEye, fireAt)) {
                    peekTicks = 25;
                } else if (!suppressive) {
                    fireAt = null;
                }
            }
        }
        if (peekTicks > 0) {
            peekTicks--;
            crouch = false;
        }
        apply(want, speed, crouch, look, lookEntity, status);
        handleFire(level, fireAt, target, suppressive, sq, now);
    }

    private void apply(@Nullable Vec3 want, double speed, boolean crouch, @Nullable Vec3 look, @Nullable LivingEntity lookEntity, String status) {
        s.setCrouching(crouch);
        double spd = speed * (crouch ? 0.6 : 1.0);
        if (s.isWounded()) spd *= 0.6;
        navigate(want, spd);
        if (lookEntity != null) {
            s.getLookControl().setLookAt(lookEntity, 40.0F, 40.0F);
        } else if (look != null) {
            s.getLookControl().setLookAt(look.x, look.y, look.z, 20.0F, 20.0F);
        }
        s.status = status;
    }

    private void navigate(@Nullable Vec3 p, double speed) {
        PathNavigation nav = s.getNavigation();
        if (repathCooldown > 0) repathCooldown--;
        if (p == null || s.position().distanceToSqr(p) < 0.8) {
            if (!nav.isDone()) nav.stop();
            moveTarget = null;
            return;
        }
        double change = moveTarget == null ? Double.MAX_VALUE : moveTarget.distanceToSqr(p);
        if (change > 16.0 || (change > 2.0 && repathCooldown <= 0) || (nav.isDone() && repathCooldown <= 0)) {
            boolean ok = nav.moveTo(p.x, p.y, p.z, speed);
            moveTarget = p;
            repathCooldown = 12;
            if (!ok && s.coverPos != null && Vec3.atBottomCenterOf(s.coverPos).distanceToSqr(p) < 1.0) {
                s.coverPos = null;
            }
        } else {
            nav.setSpeedModifier(speed);
        }
    }

    // ---- стрільба ----

    private void handleFire(ServerLevel level, @Nullable Vec3 fireAt, @Nullable LivingEntity target, boolean suppressive,
                            @Nullable Squad sq, long now) {
        if (shotCooldown > 0) shotCooldown--;
        if (fireAt == null || reloadLeft > 0 || s.ammo <= 0) return;
        boolean ordered = sq != null && sq.suppressUntil > now;
        if (sq != null && sq.holdFire && !ordered && now - s.lastHurtTime > 100) return;
        if (s.suppression > 75 && s.getRandom().nextInt(4) != 0) return;

        s.setAimingWeapon(true);
        s.aimUntil = now + 40;
        if (shotCooldown > 0) return;
        Role role = s.getRole();
        Vec3 eye = s.getEyePosition();
        if (Ballistics.friendlyInLine(s, eye, fireAt)) {
            Radio.say(s, Lines.FRIENDLY_LINE);
            shotCooldown = 10;
            return;
        }
        if (burstLeft <= 0) burstLeft = Mth.nextInt(s.getRandom(), role.burstMin, role.burstMax);
        Ballistics.Shot shot = Ballistics.fire(s, fireAt, suppressive);
        s.ammo--;
        burstLeft--;
        shotCooldown = burstLeft > 0 ? role.shotDelay : Mth.nextInt(s.getRandom(), role.pauseMin, role.pauseMax);
        if (burstLeft <= 0 && peekTicks > 8) peekTicks = 8;
        LivingEntity hit = shot.hit();
        if (hit != null && hit == target && (hit.isDeadOrDying() || !hit.isAlive())) {
            Radio.say(s, Lines.KILL);
            s.setTarget(null);
        }
    }

    private static Vec3 aimPoint(LivingEntity t) {
        return new Vec3(t.getX(), t.getY() + t.getBbHeight() * 0.7, t.getZ());
    }

    /** Чи є сенс стріляти «по квадрату»: стіна не впритул перед носом. */
    private boolean looseSight(Vec3 point) {
        Vec3 eye = s.getEyePosition();
        Vec3 standEye = s.position().add(0, 1.62, 0);
        return Ballistics.canSee(s, eye, point) || Ballistics.canSee(s, standEye, point)
                || farEnoughBlocked(standEye, point);
    }

    private boolean farEnoughBlocked(Vec3 from, Vec3 to) {
        BlockHitResult r = s.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, s));
        return r.getLocation().distanceToSqr(from) > 64.0;
    }

    // ---- перезарядка і набої ----

    private void startReload(ServerLevel level, List<SoldierEntity> alive, long now, boolean inCombat) {
        if (s.mags <= 0) {
            for (SoldierEntity m : alive) {
                if (m != s && m.mags > 2 && m.distanceToSqr(s) < 25) {
                    m.mags--;
                    s.mags++;
                    Radio.say(m, Lines.SHARE_AMMO);
                    break;
                }
            }
        }
        if (s.mags <= 0) {
            if (now >= nextNoAmmoCall) {
                nextNoAmmoCall = now + 200;
                Radio.say(s, Lines.NO_AMMO);
            }
            return;
        }
        reloadLeft = s.getRole().reloadTicks;
        s.setReloading(true);
        if (inCombat || s.getRandom().nextInt(3) == 0) Radio.say(s, Lines.RELOAD);
        level.playSound(null, s.getX(), s.getY(), s.getZ(), ModSounds.RELOAD.get(), SoundSource.HOSTILE, 1.0F, 1.0F);
    }

    private void finishReload() {
        s.mags = Math.max(0, s.mags - 1);
        s.ammo = s.getRole().magSize;
        s.setReloading(false);
    }

    /** Без бою хвилину — потроху поповнюємо магазини (умовний підвіз БК). */
    private void resupply(long now, @Nullable Squad sq) {
        if (now < nextResupply) return;
        nextResupply = now + 300;
        if (sq != null && now - sq.enemyTime < 1200) return;
        int max = s.getRole() == Role.MACHINEGUNNER ? 3 : 7;
        if (s.mags < max) s.mags++;
    }

    // ---- гранати ----

    @Nullable
    private GrenadeEntity nearestGrenade(ServerLevel level, double radius) {
        GrenadeEntity best = null;
        double bestD = radius * radius;
        for (GrenadeEntity g : level.getEntitiesOfClass(GrenadeEntity.class, s.getBoundingBox().inflate(radius), g -> g.isAlive() && g.tickCount > 8)) {
            double d = g.distanceToSqr(s);
            if (d < bestD) {
                bestD = d;
                best = g;
            }
        }
        return best;
    }

    private void tryGrenade(ServerLevel level, List<SoldierEntity> alive, @Nullable LivingEntity target, boolean seeTarget, long now) {
        if (s.grenades <= 0 || now < nextGrenade || s.isWounded() || reloadLeft > 0) return;
        if (now - s.lastEnemyTime > 200) return;
        Vec3 tpos = (target != null && seeTarget) ? target.position()
                : (s.lastEnemyPos != null ? s.lastEnemyPos.subtract(0, 1.5, 0) : null);
        if (tpos == null) return;
        double dx = tpos.x - s.getX();
        double dz = tpos.z - s.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < 7 || dist > 24 || Math.abs(tpos.y - s.getY()) > 6) return;

        BlockPos tb = BlockPos.containing(tpos);
        boolean dugout = CoverFinder.isRoofed(level, tb);
        boolean trench = CoverFinder.isTrench(level, tb);
        boolean hidden = !seeTarget && now - s.lastEnemyTime > 30;
        boolean grenadier = s.getRole() == Role.GRENADIER;
        boolean worth = dugout || hidden || (trench && s.getRandom().nextInt(3) == 0) || (grenadier && s.getRandom().nextInt(4) == 0);
        if (!worth) {
            nextGrenade = now + 40;
            return;
        }
        if (!level.getEntitiesOfClass(SoldierEntity.class, new AABB(tpos, tpos).inflate(5.5), m -> m.isAlive() && m.getSide() == s.getSide()).isEmpty()) {
            nextGrenade = now + 60;
            return;
        }
        if (throwGrenade(level, tpos, dugout || trench ? Lines.DUGOUT : Lines.GRENADE_OUT)) {
            nextGrenade = now + 200 + s.getRandom().nextInt(120);
        } else {
            nextGrenade = now + 60;
        }
    }

    private boolean throwGrenade(ServerLevel level, Vec3 tpos, Lines line) {
        if (s.grenades <= 0) return false;
        Vec3 from = s.getEyePosition();
        Vec3 v = Ballistics.solveGrenade(from, tpos, 1.4);
        if (v == null) return false;
        if (!Ballistics.canSee(s, from, from.add(v.normalize().scale(2.5)))) return false;
        GrenadeEntity g = new GrenadeEntity(level, s);
        g.shoot(v.x, v.y, v.z, (float) v.length(), 1.5F);
        level.addFreshEntity(g);
        s.grenades--;
        s.swing(InteractionHand.MAIN_HAND);
        Radio.say(s, line);
        level.playSound(null, s.getX(), s.getY(), s.getZ(), ModSounds.GRENADE_THROW.get(), SoundSource.HOSTILE, 1.0F, 0.8F);
        return true;
    }

    // ---- медицина ----

    @Nullable
    private SoldierEntity findPatient(List<SoldierEntity> alive) {
        boolean iAmMedic = s.getRole() == Role.MEDIC;
        boolean medicAvailable = false;
        if (!iAmMedic) {
            for (SoldierEntity m : alive) {
                if (m != s && m.getRole() == Role.MEDIC && !m.isWounded() && m.bandages > 0) medicAvailable = true;
            }
        }
        double radius = iAmMedic ? 32.0 : (medicAvailable ? 0.0 : 12.0);
        if (radius <= 0) return null;
        SoldierEntity best = null;
        double bestD = radius * radius;
        for (SoldierEntity m : alive) {
            if (m == s || !m.isWounded()) continue;
            if (m.treatedBy != null && !m.treatedBy.equals(s.getUUID())) continue;
            double d = m.distanceToSqr(s);
            if (d < bestD) {
                bestD = d;
                best = m;
            }
        }
        return best;
    }

    private void cancelHeal() {
        if (healTarget != null && s.getUUID().equals(healTarget.treatedBy)) healTarget.treatedBy = null;
        healTarget = null;
        healLeft = 0;
    }

    // ---- техніка ----

    /** @return true, якщо цей тік зайнятий посадкою. */
    private boolean mountLogic(ServerLevel level, Squad sq, List<SoldierEntity> alive) {
        if (vehicleTarget == null || !vehicleTarget.isAlive() || badVehicles.contains(vehicleTarget.getUUID())) {
            vehicleTarget = findVehicle(level, sq, alive);
        }
        if (vehicleTarget == null) {
            s.status = "немає місця в техніці";
            return false;
        }
        double d = s.distanceToSqr(vehicleTarget);
        if (d < 9.0) {
            if (s.startRiding(vehicleTarget)) {
                Radio.say(s, Lines.MOUNTED);
                s.status = "на борту";
            } else {
                badVehicles.add(vehicleTarget.getUUID());
                vehicleTarget = null;
            }
            return true;
        }
        apply(vehicleTarget.position(), 1.35, false, null, null, "посадка");
        return true;
    }

    @Nullable
    private Entity findVehicle(ServerLevel level, Squad sq, List<SoldierEntity> alive) {
        Vec3 center = sq.anchor(level, alive);
        ServerPlayer owner = sq.owner(level);
        if (owner != null && owner.getVehicle() != null && !badVehicles.contains(owner.getVehicle().getUUID())) {
            return owner.getVehicle();
        }
        Entity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : level.getEntities((Entity) null, new AABB(center, center).inflate(14.0, 6.0, 14.0), SoldierBrainGoal::looksLikeVehicle)) {
            if (badVehicles.contains(e.getUUID())) continue;
            double d = e.distanceToSqr(s);
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    /** Що вважаємо технікою: човни, вагонетки й модові машини (за назвою класу). */
    public static boolean looksLikeVehicle(Entity e) {
        if (e instanceof LivingEntity || e instanceof Projectile || e instanceof ItemEntity || e instanceof ExperienceOrb) return false;
        if (e instanceof Boat || e instanceof AbstractMinecart) return true;
        String name = e.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        for (String w : VEHICLE_WORDS) if (name.contains(w)) return true;
        return false;
    }

    // ---- розвідка ----

    private void scan(ServerLevel level, @Nullable Squad sq, long now) {
        LivingEntity current = s.getTarget();
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, s.getBoundingBox().inflate(80.0, 24.0, 80.0), s::isEnemy)) {
            double d = s.distanceToSqr(e);
            double maxR = e.isCrouching() ? 40.0 : 72.0;
            if (e instanceof Enemy) maxR = 32.0;
            if (d > maxR * maxR) continue;
            if (!s.getSensing().hasLineOfSight(e)) continue;
            if (e == current) d *= 0.5;
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        if (best != null) {
            boolean fresh = current == null && now - s.lastEnemyTime > 200;
            s.setTarget(best);
            s.lastEnemyPos = best.getEyePosition();
            s.lastEnemyTime = now;
            if (sq != null) {
                boolean squadFresh = !sq.inContact(now);
                sq.reportEnemy(s.lastEnemyPos, now);
                if (squadFresh || fresh) Radio.say(s, Lines.CONTACT, best.position(), null);
            }
        } else {
            if (current != null && now - s.lastEnemyTime > 200) s.setTarget(null);
            if (sq != null && sq.enemyPos != null && sq.inContact(now) && now - s.lastEnemyTime > 100) {
                s.lastEnemyPos = sq.enemyPos;
                s.lastEnemyTime = now - 100;
            }
        }
    }

    private static Vec3 ground(ServerLevel level, Vec3 p) {
        BlockPos g = CoverFinder.groundNear(level, Mth.floor(p.x), Mth.floor(p.y), Mth.floor(p.z), 3, 5);
        return g != null ? Vec3.atBottomCenterOf(g) : p;
    }
}
