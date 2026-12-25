package com.warbots.squad;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import javax.annotation.Nullable;

import com.warbots.WarBotsConfig;
import com.warbots.soldier.Lines;
import com.warbots.soldier.Order;
import com.warbots.soldier.Radio;
import com.warbots.soldier.Role;
import com.warbots.soldier.Side;
import com.warbots.soldier.SoldierEntity;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Загін: спільний наказ, спільна інформація про ворога і «перекати» двома групами.
 * Загін гравця слухає гравця, ворожий загін веде бот-командир.
 */
public class Squad {
    public final UUID id;
    public final Side side;
    @Nullable public final UUID ownerPlayer;
    public final ResourceKey<Level> dimension;
    public final LinkedHashSet<UUID> members = new LinkedHashSet<>();

    public Order order = Order.FOLLOW;
    public Order previousOrder = Order.FOLLOW;
    @Nullable public Vec3 orderPos;
    public float orderYaw;
    public long orderTime;

    @Nullable public Vec3 perimeterCenter;
    public float perimeterYaw;

    @Nullable public Vec3 enemyPos;
    public long enemyTime = -100000L;
    private long lastContactStart = -100000L;

    /** Яка група зараз перебігає (0 або 1), -1 — рухаються всі разом. */
    public int movingTeam = -1;
    /** Росте з кожною зміною групи, щоб боєць знав, що почалась нова перебіжка. */
    public int boundCounter;
    private long nextBoundSwap;

    public boolean holdFire;
    @Nullable public Vec3 suppressPos;
    public long suppressUntil;
    @Nullable public Vec3 grenadePos;
    public long grenadeUntil;
    @Nullable public UUID grenadeThrower;

    private boolean ownerWasPassenger;
    private final EnumMap<Lines, Long> lineTimes = new EnumMap<>(Lines.class);

    public Squad(UUID id, Side side, @Nullable UUID ownerPlayer, ResourceKey<Level> dimension) {
        this.id = id;
        this.side = side;
        this.ownerPlayer = ownerPlayer;
        this.dimension = dimension;
    }

    public boolean isPlayerSquad() {
        return ownerPlayer != null;
    }

    public boolean lineReady(Lines line, long now) {
        Long t = lineTimes.get(line);
        if (t != null && now - t < line.squadCooldown) return false;
        lineTimes.put(line, now);
        return true;
    }

    public boolean inContact(long now) {
        return now - enemyTime < 200;
    }

    public void reportEnemy(Vec3 pos, long now) {
        if (now - enemyTime > 400) lastContactStart = now;
        this.enemyPos = pos;
        this.enemyTime = now;
    }

    public void setOrder(Order newOrder, @Nullable Vec3 pos, float yaw, long now) {
        if (newOrder != Order.DISMOUNT && newOrder != Order.MOUNT) previousOrder = newOrder;
        else if (order != Order.DISMOUNT && order != Order.MOUNT) previousOrder = order;
        this.order = newOrder;
        this.orderPos = pos;
        this.orderYaw = yaw;
        this.orderTime = now;
        this.movingTeam = -1;
    }

    /** Живі бійці загону, які зараз завантажені у світі. */
    public List<SoldierEntity> alive(ServerLevel level) {
        List<SoldierEntity> list = new ArrayList<>();
        Iterator<UUID> it = members.iterator();
        while (it.hasNext()) {
            UUID uuid = it.next();
            Entity e = level.getEntity(uuid);
            if (e instanceof SoldierEntity s) {
                if (s.isAlive()) list.add(s);
                else if (s.isRemoved() || s.isDeadOrDying()) it.remove();
            }
        }
        return list;
    }

    @Nullable
    public ServerPlayer owner(ServerLevel level) {
        if (ownerPlayer == null) return null;
        return level.getServer().getPlayerList().getPlayer(ownerPlayer);
    }

    /** Головний бот (командир загону ботів або перший живий). */
    @Nullable
    public SoldierEntity leaderBot(List<SoldierEntity> alive) {
        for (SoldierEntity s : alive) if (s.getRole() == Role.COMMANDER) return s;
        return alive.isEmpty() ? null : alive.get(0);
    }

    public Vec3 centroid(List<SoldierEntity> alive) {
        if (alive.isEmpty()) return orderPos != null ? orderPos : Vec3.ZERO;
        double x = 0, y = 0, z = 0;
        for (SoldierEntity s : alive) {
            x += s.getX();
            y += s.getY();
            z += s.getZ();
        }
        int n = alive.size();
        return new Vec3(x / n, y / n, z / n);
    }

    // ---- куди має стати боєць ----

    /** Точка, від якої будується стрій, і напрямок «вперед». */
    public Vec3 anchor(ServerLevel level, List<SoldierEntity> alive) {
        switch (order) {
            case FOLLOW, RETREAT, MOUNT -> {
                ServerPlayer p = owner(level);
                if (p != null) return p.position();
                SoldierEntity lead = leaderBot(alive);
                if (lead != null) return lead.position();
            }
            case DISMOUNT -> {
                if (perimeterCenter != null) return perimeterCenter;
            }
            default -> {
                if (orderPos != null) return orderPos;
            }
        }
        return orderPos != null ? orderPos : centroid(alive);
    }

    public float heading(ServerLevel level) {
        if (order == Order.FOLLOW || order == Order.RETREAT) {
            ServerPlayer p = owner(level);
            if (p != null) return p.getYRot();
        }
        if (order == Order.DISMOUNT) return perimeterYaw;
        return orderYaw;
    }

    /** Місце бійця у строю (клин за командиром, лінія в обороні, коло при висадці). */
    public Vec3 slot(ServerLevel level, SoldierEntity s, List<SoldierEntity> alive) {
        int n = Math.max(1, alive.size());
        int i = Math.max(0, alive.indexOf(s));
        Vec3 a = anchor(level, alive);
        float yaw = heading(level);
        Vec3 fwd = Vec3.directionFromRotation(0.0F, yaw);
        Vec3 right = new Vec3(-fwd.z, 0, fwd.x);
        switch (order) {
            case FOLLOW, RETREAT, MOUNT -> {
                int row = i / 2 + 1;
                int sideSign = (i % 2 == 0) ? -1 : 1;
                return a.add(fwd.scale(-2.5 * row)).add(right.scale(sideSign * 1.8 * row));
            }
            case DISMOUNT -> {
                double ang = (Math.PI * 2.0 * i) / n + Math.toRadians(yaw);
                return a.add(Math.cos(ang) * 4.5, 0, Math.sin(ang) * 4.5);
            }
            case HOLD, DEFEND -> {
                double off = (i - (n - 1) / 2.0) * 2.6;
                double depth = (i % 2 == 0) ? 0.0 : -1.5;
                return a.add(right.scale(off)).add(fwd.scale(depth));
            }
            default -> {
                double off = (i - (n - 1) / 2.0) * 3.0;
                return a.add(right.scale(off));
            }
        }
    }

    /** Куди «тиснути» групі, що перебігає. */
    @Nullable
    public Vec3 boundGoal(ServerLevel level, List<SoldierEntity> alive) {
        if (order == Order.RETREAT) {
            ServerPlayer p = owner(level);
            return p != null ? p.position() : orderPos;
        }
        if (order == Order.ASSAULT && enemyPos != null) return enemyPos;
        return orderPos != null ? orderPos : enemyPos;
    }

    // ---- події ----

    public void onMemberDied(ServerLevel level, SoldierEntity dead) {
        members.remove(dead.getUUID());
        SoldierEntity nearest = null;
        double best = 24 * 24;
        for (SoldierEntity s : alive(level)) {
            double d = s.distanceToSqr(dead);
            if (d < best) {
                best = d;
                nearest = s;
            }
        }
        if (nearest != null) Radio.say(nearest, Lines.LOST, null, dead.getCallsign());
    }

    // ---- мозок загону, раз на пів секунди ----

    public void tick(ServerLevel level, long now) {
        List<SoldierEntity> alive = alive(level);
        if (alive.isEmpty()) return;
        boolean contact = inContact(now);

        if (isPlayerSquad()) {
            tickPlayerSquad(level, alive, now);
        } else {
            tickBotSquad(level, alive, now, contact);
        }

        // Висадка: через 6 секунд кругової оборони повертаємось до попереднього наказу
        if (order == Order.DISMOUNT && now - orderTime > 120) {
            boolean anyRiding = false;
            for (SoldierEntity s : alive) anyRiding |= s.isPassenger();
            if (!anyRiding) {
                Order back = previousOrder == Order.DISMOUNT || previousOrder == Order.MOUNT ? Order.HOLD : previousOrder;
                Vec3 pos = back == Order.HOLD || back == Order.DEFEND ? perimeterCenter : orderPos;
                setOrder(back, pos, perimeterYaw, now);
            }
        }

        // Перекати: одна група біжить, друга прикриває вогнем, потім міняються
        if (order.bounds() && contact && alive.size() >= 2) {
            if (movingTeam < 0 || now >= nextBoundSwap) {
                movingTeam = movingTeam == 0 ? 1 : 0;
                boundCounter++;
                nextBoundSwap = now + 90 + level.random.nextInt(50);
                SoldierEntity caller = isPlayerSquad() ? alive.get(0) : leaderBot(alive);
                if (caller != null) Radio.say(caller, movingTeam == 0 ? Lines.BOUND_1 : Lines.BOUND_2);
            }
        } else {
            movingTeam = -1;
        }
    }

    private void tickPlayerSquad(ServerLevel level, List<SoldierEntity> alive, long now) {
        ServerPlayer p = owner(level);
        if (p == null) return;
        boolean ownerPassenger = p.isPassenger();
        if (WarBotsConfig.AUTO_DISMOUNT.get() && ownerWasPassenger && !ownerPassenger) {
            boolean anyRiding = false;
            for (SoldierEntity s : alive) anyRiding |= s.isPassenger();
            if (anyRiding) {
                perimeterCenter = p.position();
                perimeterYaw = p.getYRot();
                setOrder(Order.DISMOUNT, null, p.getYRot(), now);
                Radio.say(alive.get(0), Lines.DISMOUNT);
            }
        }
        ownerWasPassenger = ownerPassenger;
    }

    private void tickBotSquad(ServerLevel level, List<SoldierEntity> alive, long now, boolean contact) {
        SoldierEntity lead = leaderBot(alive);
        if (lead == null) return;

        // контакт під час руху на техніці: негайна висадка
        if (contact && order != Order.DISMOUNT) {
            boolean anyRiding = false;
            Entity vehicle = null;
            for (SoldierEntity s : alive) {
                if (s.isPassenger()) {
                    anyRiding = true;
                    vehicle = s.getVehicle();
                }
            }
            if (anyRiding && vehicle != null) {
                perimeterCenter = vehicle.position();
                perimeterYaw = vehicle.getYRot();
                setOrder(Order.DISMOUNT, orderPos, orderYaw, now);
                Radio.say(lead, Lines.DISMOUNT);
                return;
            }
        }

        if (order == Order.ASSAULT) {
            Vec3 c = centroid(alive);
            boolean arrived = orderPos == null || c.distanceToSqr(orderPos) < 36.0;
            if (arrived && !contact) {
                LivingEntity t = findNearestEnemy(level, c, 192.0);
                if (t != null) {
                    orderPos = t.position();
                    orderYaw = yawTo(c, orderPos);
                } else if (orderPos == null) {
                    setOrder(Order.DEFEND, c, orderYaw, now);
                }
            } else if (contact && enemyPos != null) {
                orderPos = enemyPos;
            }
        }
    }

    @Nullable
    private LivingEntity findNearestEnemy(ServerLevel level, Vec3 c, double radius) {
        AABB box = new AABB(c, c).inflate(radius, 48, radius);
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, e -> e.isAlive())) {
            boolean enemy;
            if (e instanceof SoldierEntity s) enemy = s.getSide() != side;
            else if (e instanceof Player p) enemy = !p.isCreative() && !p.isSpectator() && Side.ofPlayer(p) != side && WarBotsConfig.TARGET_PLAYERS.get();
            else enemy = false;
            if (!enemy) continue;
            double d = e.distanceToSqr(c);
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    public static float yawTo(Vec3 from, Vec3 to) {
        return (float) (Mth.atan2(to.z - from.z, to.x - from.x) * (180.0 / Math.PI)) - 90.0F;
    }
}
