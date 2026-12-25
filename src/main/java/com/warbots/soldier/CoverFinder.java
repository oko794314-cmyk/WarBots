package com.warbots.soldier;

import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Пошук укриття: місце, де сидячого не видно з боку ворога,
 * а стоячи можна стріляти (бруствер, стіна, край окопу).
 */
public final class CoverFinder {
    private CoverFinder() {
    }

    public static boolean solid(Level level, BlockPos pos) {
        return !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    /** Чи можна тут стояти: тверда опора, вільно на рівні ніг і голови, без води. */
    public static boolean standable(Level level, BlockPos pos) {
        BlockPos below = pos.below();
        BlockState b = level.getBlockState(below);
        if (!b.isFaceSturdy(level, below, Direction.UP)) return false;
        if (solid(level, pos) || solid(level, pos.above())) return false;
        return level.getFluidState(pos).isEmpty();
    }

    /** Найближча точка, де можна стояти, у стовпчику навколо висоти y. */
    @Nullable
    public static BlockPos groundNear(Level level, int x, int y, int z, int up, int down) {
        for (int dy = up; dy >= -down; dy--) {
            BlockPos p = new BlockPos(x, y + dy, z);
            if (standable(level, p)) return p;
        }
        return null;
    }

    /** Окоп: тверді стінки з двох протилежних боків на рівні грудей. */
    public static boolean isTrench(Level level, BlockPos pos) {
        BlockPos chest = pos.above();
        boolean ns = solid(level, chest.north()) && solid(level, chest.south());
        boolean ew = solid(level, chest.east()) && solid(level, chest.west());
        return ns || ew;
    }

    /** Бліндаж/приміщення: над головою дах. */
    public static boolean isRoofed(Level level, BlockPos pos) {
        return !level.canSeeSky(pos.above());
    }

    private static boolean blocked(Level level, Vec3 from, Vec3 to, SoldierEntity s) {
        BlockHitResult r = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, s));
        return r.getType() != HitResult.Type.MISS && r.getLocation().distanceToSqr(to) > 1.0;
    }

    /**
     * @param threat     звідки стріляють (очі ворога або остання відома позиція)
     * @param center     біля чого шукати (свої позиція або місце в строю)
     * @param forward    куди бажано просуватись (для перебіжок), може бути null
     * @param forwardBonus наскільки цінувати просування вперед
     */
    @Nullable
    public static BlockPos find(SoldierEntity s, Vec3 threat, Vec3 center, double rMin, double rMax,
                                @Nullable Vec3 forward, double forwardBonus) {
        Level level = s.level();
        RandomSource random = s.getRandom();
        List<SoldierEntity> mates = level.getEntitiesOfClass(SoldierEntity.class,
                new AABB(center, center).inflate(rMax + 4), m -> m != s && m.isAlive() && m.getSide() == s.getSide());

        BlockPos best = null;
        double bestScore = -1.0E9;
        int baseY = (int) Math.floor(center.y);
        for (int i = 0; i < 28; i++) {
            double ang = random.nextDouble() * Math.PI * 2.0;
            double r = rMin + random.nextDouble() * (rMax - rMin);
            int x = (int) Math.floor(center.x + Math.cos(ang) * r);
            int z = (int) Math.floor(center.z + Math.sin(ang) * r);
            BlockPos p = groundNear(level, x, baseY, z, 3, 4);
            if (p == null) continue;

            Vec3 feet = Vec3.atBottomCenterOf(p);
            Vec3 crouchEye = feet.add(0, 1.15, 0);
            Vec3 standEye = feet.add(0, 1.62, 0);
            boolean covered = blocked(level, crouchEye, threat, s);
            boolean canFire = !blocked(level, standEye, threat, s);

            double score = 0;
            if (covered) score += 10;
            if (covered && canFire) score += 6;
            if (isTrench(level, p)) score += 3;
            if (isRoofed(level, p)) score += 1;
            double distThreat = feet.distanceTo(threat);
            if (distThreat < 6) score -= 10;
            if (distThreat > s.getRole().range) score -= 4;
            score -= feet.distanceTo(s.position()) * 0.35;
            if (forward != null) {
                Vec3 step = feet.subtract(s.position());
                score += step.normalize().dot(forward) * forwardBonus;
            }
            for (SoldierEntity m : mates) {
                if (m.coverPos != null && m.coverPos.distSqr(p) < 4) score -= 8;
                else if (m.distanceToSqr(feet) < 2.5) score -= 4;
            }
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return bestScore > 2 ? best : null;
    }
}
