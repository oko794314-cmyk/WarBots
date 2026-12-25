package com.warbots.soldier;

import java.util.Optional;

import javax.annotation.Nullable;

import com.warbots.WarBotsConfig;
import com.warbots.registry.ModSounds;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Постріли «миттєвою кулею», придушення і розрахунок кидка гранати. */
public final class Ballistics {
    /** Гравітація й опір повітря для гранати (як у ванільних кидальних снарядів). */
    public static final double GRENADE_GRAVITY = 0.03;
    public static final double GRENADE_DRAG = 0.99;

    private Ballistics() {
    }

    public record Shot(@Nullable LivingEntity hit, Vec3 end, boolean headshot) {
    }

    /** Чи видно точку з очей (нічого твердого на лінії). */
    public static boolean canSee(LivingEntity from, Vec3 eye, Vec3 point) {
        BlockHitResult r = from.level().clip(new ClipContext(eye, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, from));
        return r.getType() == HitResult.Type.MISS || r.getLocation().distanceToSqr(point) < 0.5;
    }

    /** Чи стоїть хтось зі своїх на лінії вогню. */
    public static boolean friendlyInLine(SoldierEntity s, Vec3 eye, Vec3 aim) {
        Vec3 dir = aim.subtract(eye);
        double len = dir.length();
        if (len < 0.01) return false;
        AABB box = new AABB(eye, aim).inflate(1.0);
        for (LivingEntity e : s.level().getEntitiesOfClass(LivingEntity.class, box, e -> e != s && e.isAlive() && s.isFriend(e))) {
            Optional<Vec3> hit = e.getBoundingBox().inflate(0.45).clip(eye, aim);
            if (hit.isPresent() && hit.get().distanceToSqr(eye) < len * len - 1.0) return true;
        }
        return false;
    }

    /** Розкид у градусах з урахуванням стану бійця. */
    public static float spread(SoldierEntity s, boolean suppressive) {
        float sp = s.getRole().spreadDeg;
        sp *= 1.0F + s.suppression / 45.0F;
        if (s.getDeltaMovement().horizontalDistanceSqr() > 0.003) sp *= 1.7F;
        if (s.isCrouching()) sp *= 0.75F;
        if (s.isWounded()) sp *= 1.6F;
        if (suppressive) sp = Math.max(sp * 2.5F, 4.0F);
        return sp;
    }

    public static Vec3 applySpread(Vec3 dir, float spreadDeg, RandomSource random) {
        Vec3 d = dir.normalize();
        float yaw = (float) (Mth.atan2(d.z, d.x) * (180.0 / Math.PI)) - 90.0F;
        float pitch = (float) -(Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * (180.0 / Math.PI));
        yaw += (float) (random.nextGaussian() * spreadDeg * 0.5);
        pitch += (float) (random.nextGaussian() * spreadDeg * 0.5);
        return Vec3.directionFromRotation(pitch, yaw);
    }

    /** Один постріл: трасер, звук, влучання, придушення тих, повз кого пролетіла куля. */
    public static Shot fire(SoldierEntity s, Vec3 aim, boolean suppressive) {
        Level level = s.level();
        Role role = s.getRole();
        Vec3 eye = s.getEyePosition();
        Vec3 dir = applySpread(aim.subtract(eye), spread(s, suppressive), s.getRandom());
        Vec3 to = eye.add(dir.scale(role.range));

        BlockHitResult bhr = level.clip(new ClipContext(eye, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, s));
        Vec3 end = bhr.getType() == HitResult.Type.MISS ? to : bhr.getLocation();

        LivingEntity hit = null;
        Vec3 hitPos = end;
        double best = Double.MAX_VALUE;
        AABB box = new AABB(eye, end).inflate(1.0);
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, e -> e != s && e.isAlive() && !e.isSpectator())) {
            Optional<Vec3> h = e.getBoundingBox().inflate(0.1).clip(eye, end);
            if (h.isPresent()) {
                double d = eye.distanceToSqr(h.get());
                if (d < best) {
                    best = d;
                    hit = e;
                    hitPos = h.get();
                }
            }
        }
        if (hit != null) end = hitPos;

        boolean headshot = false;
        if (hit != null) {
            float dmg = role.damage * WarBotsConfig.DAMAGE_MULTIPLIER.get().floatValue();
            if (hitPos.y > hit.getEyeY() - 0.25) {
                dmg *= 1.8F;
                headshot = true;
            }
            hit.invulnerableTime = 0;
            hit.hurt(s.damageSources().mobAttack(s), dmg);
        }

        // придушення: усі вороги, повз кого куля пройшла ближче ніж 2.5 блока
        AABB near = new AABB(eye, end).inflate(2.5);
        for (SoldierEntity other : level.getEntitiesOfClass(SoldierEntity.class, near, o -> o != s && o.isAlive() && o.getSide() != s.getSide())) {
            double dist = distanceToSegment(other.getEyePosition(), eye, end);
            if (dist < 2.5) {
                other.addSuppression(suppressive ? 16.0F : 11.0F);
                if (other.lastEnemyTime < level.getGameTime() - 40) {
                    other.lastEnemyPos = eye;
                    other.lastEnemyTime = level.getGameTime();
                }
            }
        }

        if (level instanceof ServerLevel sl) {
            Vec3 muzzle = eye.add(dir.scale(0.8)).add(0, -0.15, 0);
            sl.sendParticles(ParticleTypes.SMOKE, muzzle.x, muzzle.y, muzzle.z, 2, 0.02, 0.02, 0.02, 0.0);
            double len = eye.distanceTo(end);
            for (double t = 2.0; t < len; t += 2.5) {
                Vec3 p = eye.add(dir.scale(t));
                sl.sendParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 1, 0.0, 0.0, 0.0, 0.0);
            }
            if (hit != null) {
                sl.sendParticles(ParticleTypes.DAMAGE_INDICATOR, end.x, end.y, end.z, 3, 0.1, 0.1, 0.1, 0.1);
            } else {
                sl.sendParticles(ParticleTypes.SMOKE, end.x, end.y, end.z, 3, 0.05, 0.05, 0.05, 0.01);
            }
            SoundEvent sound = switch (role) {
                case MACHINEGUNNER -> ModSounds.MG_SHOT.get();
                case MARKSMAN -> ModSounds.SNIPER_SHOT.get();
                default -> ModSounds.RIFLE_SHOT.get();
            };
            level.playSound(null, s.getX(), s.getEyeY(), s.getZ(), sound, SoundSource.HOSTILE, 4.0F,
                    0.9F + s.getRandom().nextFloat() * 0.2F);
        }
        return new Shot(hit, end, headshot);
    }

    public static double distanceToSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.subtract(a);
        double l2 = ab.lengthSqr();
        if (l2 < 1.0E-6) return p.distanceTo(a);
        double t = Mth.clamp(p.subtract(a).dot(ab) / l2, 0.0, 1.0);
        return p.distanceTo(a.add(ab.scale(t)));
    }

    /**
     * Підбирає швидкість кидка гранати під кутом ~40°, щоб вона впала біля цілі.
     * Повертає вектор швидкості або null, якщо не докинути.
     */
    @Nullable
    public static Vec3 solveGrenade(Vec3 from, Vec3 target, double maxSpeed) {
        double dx = target.x - from.x;
        double dz = target.z - from.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 1.0) return null;
        double hx = dx / horiz;
        double hz = dz / horiz;
        double angle = Math.toRadians(horiz < 10 ? 50.0 : 38.0);
        double lo = 0.15;
        double hi = maxSpeed;
        Vec3 bestV = null;
        for (int iter = 0; iter < 22; iter++) {
            double v = (lo + hi) / 2.0;
            double reach = simulate(v * Math.cos(angle), v * Math.sin(angle), target.y - from.y);
            if (Double.isNaN(reach)) {
                lo = v;
                continue;
            }
            bestV = new Vec3(hx * v * Math.cos(angle), v * Math.sin(angle), hz * v * Math.cos(angle));
            if (reach < horiz) lo = v;
            else hi = v;
        }
        if (bestV == null) return null;
        double reach = simulate(Math.sqrt(bestV.x * bestV.x + bestV.z * bestV.z), bestV.y, target.y - from.y);
        if (Double.isNaN(reach) || Math.abs(reach - horiz) > 2.5) return null;
        return bestV;
    }

    /** Горизонтальна дальність, на якій граната опуститься до висоти dy (NaN, якщо не долетить). */
    private static double simulate(double vh, double vy, double dy) {
        double x = 0;
        double y = 0;
        for (int t = 0; t < 200; t++) {
            x += vh;
            y += vy;
            vh *= GRENADE_DRAG;
            vy *= GRENADE_DRAG;
            vy -= GRENADE_GRAVITY;
            if (vy < 0 && y <= dy) return x;
        }
        return Double.NaN;
    }
}
