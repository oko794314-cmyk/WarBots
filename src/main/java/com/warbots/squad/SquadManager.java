package com.warbots.squad;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nullable;

import com.warbots.soldier.Order;
import com.warbots.soldier.Side;
import com.warbots.soldier.SoldierEntity;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Усі загони на сервері. Загони відновлюються з даних бійців після перезаходу у світ. */
public final class SquadManager {
    private static final Map<UUID, Squad> SQUADS = new LinkedHashMap<>();

    private SquadManager() {
    }

    @Nullable
    public static Squad get(@Nullable UUID id) {
        return id == null ? null : SQUADS.get(id);
    }

    public static Squad create(Side side, @Nullable UUID owner, ResourceKey<Level> dimension) {
        Squad squad = new Squad(UUID.randomUUID(), side, owner, dimension);
        SQUADS.put(squad.id, squad);
        return squad;
    }

    /** Боєць «відмічається» у своєму загоні; якщо загону ще немає (після завантаження світу) — створюємо. */
    public static Squad ensure(SoldierEntity s) {
        UUID id = s.squadId;
        if (id == null) {
            id = UUID.randomUUID();
            s.squadId = id;
        }
        Squad squad = SQUADS.get(id);
        if (squad == null) {
            squad = new Squad(id, s.getSide(), s.ownerPlayer, s.level().dimension());
            Order order = s.getSavedOrder();
            if (order == Order.MOUNT || order == Order.DISMOUNT) order = Order.HOLD;
            if ((order == Order.HOLD || order == Order.DEFEND) && s.getSavedOrderPos() == null) {
                squad.setOrder(order, s.position(), s.getSavedOrderYaw(), s.level().getGameTime());
            } else {
                squad.setOrder(order, s.getSavedOrderPos(), s.getSavedOrderYaw(), s.level().getGameTime());
            }
            SQUADS.put(id, squad);
        }
        squad.members.add(s.getUUID());
        return squad;
    }

    @Nullable
    public static Squad findPlayerSquad(UUID player) {
        for (Squad s : SQUADS.values()) {
            if (player.equals(s.ownerPlayer)) return s;
        }
        return null;
    }

    public static Collection<Squad> all() {
        return SQUADS.values();
    }

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 10 != 0) return;
        List<Squad> copy = new ArrayList<>(SQUADS.values());
        for (Squad squad : copy) {
            ServerLevel level = server.getLevel(squad.dimension);
            if (level == null) continue;
            squad.tick(level, level.getGameTime());
            if (squad.members.isEmpty()) SQUADS.remove(squad.id);
        }
    }

    public static void clear() {
        SQUADS.clear();
    }
}
