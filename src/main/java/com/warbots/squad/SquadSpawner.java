package com.warbots.squad;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.warbots.registry.ModEntities;
import com.warbots.soldier.CoverFinder;
import com.warbots.soldier.Lines;
import com.warbots.soldier.Order;
import com.warbots.soldier.Radio;
import com.warbots.soldier.Role;
import com.warbots.soldier.Side;
import com.warbots.soldier.SoldierEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/** Поява загонів: склад, ролі, позивні, розстановка. */
public final class SquadSpawner {
    private static final String[] CALLSIGNS = {
            "Грім", "Сокіл", "Лис", "Ясень", "Кремінь", "Шершень", "Байрак", "Мох", "Тесля", "Борсук",
            "Вітер", "Кобзар", "Чорт", "Дід", "Сивий", "Батя", "Кіт", "Граф", "Шаман", "Бульба",
            "Ведмідь", "Сорока", "Вовк", "Скіф", "Пилип", "Бджола", "Терен", "Козак", "Кедр", "Цвях",
            "Гном", "Журавель", "Карась", "Монах", "Пірат", "Сапер", "Тихоня", "Хмара", "Явір", "Зубр"
    };

    private SquadSpawner() {
    }

    /** Склад загону: кулеметник, гранатометник, медик, снайпер (якщо 6+), решта стрільці. */
    public static List<Role> composition(int count, boolean withCommander) {
        List<Role> roles = new ArrayList<>();
        if (withCommander) roles.add(Role.COMMANDER);
        Role[] core = {Role.MACHINEGUNNER, Role.GRENADIER, Role.MEDIC, Role.RIFLEMAN, Role.MARKSMAN};
        for (Role r : core) {
            if (roles.size() >= count) break;
            if (r == Role.MARKSMAN && count < 6) continue;
            roles.add(r);
        }
        while (roles.size() < count) roles.add(Role.RIFLEMAN);
        return roles;
    }

    public static Squad spawnFriendly(ServerLevel level, ServerPlayer player, BlockPos pos, int count) {
        Squad squad = SquadManager.findPlayerSquad(player.getUUID());
        if (squad == null || !squad.dimension.equals(level.dimension())) {
            squad = SquadManager.create(Side.ofPlayer(player), player.getUUID(), level.dimension());
            squad.setOrder(Order.FOLLOW, null, player.getYRot(), level.getGameTime());
        }
        int existing = squad.alive(level).size();
        int free = Math.max(0, 12 - existing);
        int n = Math.min(count, free);
        if (n <= 0) {
            Radio.tell(player, "У загоні вже 12 бійців — це максимум.");
            return squad;
        }
        List<SoldierEntity> spawned = spawnMembers(level, squad, pos, composition(n, false), player.getYRot(), existing);
        if (!spawned.isEmpty()) {
            Radio.sayNow(spawned.get(0), "Загін на зв'язку: " + (existing + spawned.size()) + " бійців. Чекаємо команд!");
            Radio.tell(player, "Команди пиши в чат: «за мною», «стій», «вперед», «в атаку», «відхід», «по машинах», «спішуємось», «гранату туди», «придушити», «статус». Або /bots help");
        }
        return squad;
    }

    public static Squad spawnEnemy(ServerLevel level, ServerPlayer player, BlockPos pos, int count, Order order) {
        Side side = Side.ofPlayer(player).opposite();
        Squad squad = SquadManager.create(side, null, level.dimension());
        Vec3 center = Vec3.atBottomCenterOf(pos);
        float yawToPlayer = Squad.yawTo(center, player.position());
        if (order == Order.ASSAULT) {
            squad.setOrder(Order.ASSAULT, player.position(), yawToPlayer, level.getGameTime());
        } else {
            squad.setOrder(Order.DEFEND, center, yawToPlayer, level.getGameTime());
        }
        List<SoldierEntity> spawned = spawnMembers(level, squad, pos, composition(count, true), yawToPlayer, 0);
        if (!spawned.isEmpty()) {
            Radio.sayNow(spawned.get(0), order == Order.DEFEND ? Lines.BRIEF_DEFEND.pick(level.random) : Lines.BRIEF_ENEMY.pick(level.random));
            Radio.tell(player, "Ворожий загін (" + spawned.size() + ") з'явився: " + (order == Order.DEFEND ? "займає оборону." : "іде в атаку."));
        }
        return squad;
    }

    private static List<SoldierEntity> spawnMembers(ServerLevel level, Squad squad, BlockPos pos, List<Role> roles, float yaw, int indexOffset) {
        RandomSource random = level.random;
        Set<String> used = new HashSet<>();
        for (SoldierEntity s : squad.alive(level)) used.add(s.getCallsign());
        List<SoldierEntity> spawned = new ArrayList<>();
        for (int i = 0; i < roles.size(); i++) {
            SoldierEntity s = ModEntities.SOLDIER.get().create(level);
            if (s == null) continue;
            BlockPos at = findSpot(level, pos, random);
            s.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, yaw, 0.0F);
            s.setYHeadRot(yaw);
            String callsign = pickCallsign(random, used);
            s.setup(squad.side, roles.get(i), squad.id, squad.ownerPlayer, (indexOffset + i) % 2, callsign);
            level.addFreshEntity(s);
            squad.members.add(s.getUUID());
            spawned.add(s);
        }
        return spawned;
    }

    private static BlockPos findSpot(ServerLevel level, BlockPos center, RandomSource random) {
        for (int tries = 0; tries < 12; tries++) {
            int x = center.getX() + random.nextInt(5) - 2;
            int z = center.getZ() + random.nextInt(5) - 2;
            BlockPos p = CoverFinder.groundNear(level, x, center.getY(), z, 3, 4);
            if (p != null) return p;
        }
        return center;
    }

    private static String pickCallsign(RandomSource random, Set<String> used) {
        for (int i = 0; i < 20; i++) {
            String c = CALLSIGNS[random.nextInt(CALLSIGNS.length)];
            if (used.add(c)) return c;
        }
        String c = CALLSIGNS[random.nextInt(CALLSIGNS.length)] + "-" + (used.size() + 1);
        used.add(c);
        return c;
    }
}
