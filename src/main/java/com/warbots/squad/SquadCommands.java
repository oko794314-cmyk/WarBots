package com.warbots.squad;

import java.util.List;
import java.util.Locale;

import javax.annotation.Nullable;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.warbots.soldier.Lines;
import com.warbots.soldier.Order;
import com.warbots.soldier.Radio;
import com.warbots.soldier.Role;
import com.warbots.soldier.Side;
import com.warbots.soldier.SoldierEntity;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Накази загону: словами в чаті («за мною», «в атаку»…) або командою /bots.
 */
public final class SquadCommands {
    private static final List<String> ORDERS = List.of("follow", "hold", "move", "attack", "retreat", "mount", "dismount",
            "grenade", "suppress", "holdfire", "fire", "status");

    private SquadCommands() {
    }

    // ================= чат =================

    /** Розпізнає наказ у звичайному повідомленні. Повертає назву наказу або null. */
    @Nullable
    public static String parseChat(String raw) {
        String t = raw.toLowerCase(Locale.ROOT).replace('’', '\'').trim();
        if (has(t, "за мною", "до мене", "follow me", "following")) return "follow";
        if (has(t, "спішуємось", "спішуємося", "спішитись", "висадка", "рампа", "dismount")) return "dismount";
        if (has(t, "по машинах", "посадка", "в машину", "на борт", "mount")) return "mount";
        if (has(t, "гранату туди", "гранату!", "закинь гранату", "граната туди", "grenade")) return "grenade";
        if (has(t, "придушити", "придуши", "вогонь туди", "suppress")) return "suppress";
        if (has(t, "не стріляти", "не стріляй", "вогонь не відкривати", "hold fire")) return "holdfire";
        if (has(t, "вільний вогонь", "вогонь на ураження", "можна стріляти", "open fire")) return "fire";
        if (has(t, "в атаку", "штурм", "атакуємо", "attack")) return "attack";
        if (has(t, "відхід", "відходимо", "відступаємо", "назад!", "retreat")) return "retreat";
        if (has(t, "стій", "тримати позицію", "тримай позицію", "займай оборону", "оборона", "hold")) return "hold";
        if (has(t, "вперед", "туди", "рухаємось", "висуваємось", "move")) return "move";
        if (has(t, "статус", "доповідь", "доповісти", "status")) return "status";
        return null;
    }

    private static boolean has(String text, String... keys) {
        for (String k : keys) if (text.contains(k)) return true;
        return false;
    }

    /** Виконати наказ від гравця (з чату чи з /bots). */
    public static void execute(ServerPlayer player, String cmd) {
        ServerLevel level = player.serverLevel();
        Squad squad = SquadManager.findPlayerSquad(player.getUUID());
        if (squad == null) {
            Radio.tell(player, "У тебе ще немає загону. Візьми «Виклик загону» у вкладці War Bots творчого режиму або напиши /bots spawn friendly 5");
            return;
        }
        List<SoldierEntity> alive = squad.alive(level);
        if (alive.isEmpty()) {
            Radio.tell(player, "Ніхто з загону не відповідає (усі загинули або далеко).");
            return;
        }
        long now = level.getGameTime();
        SoldierEntity speaker = alive.get(0);
        Vec3 look = lookPoint(player);
        float yaw = player.getYRot();
        switch (cmd) {
            case "follow" -> {
                squad.setOrder(Order.FOLLOW, null, yaw, now);
                Radio.sayNow(speaker, Lines.ACK_FOLLOW.pick(level.random));
            }
            case "hold" -> {
                squad.setOrder(Order.HOLD, player.position(), yaw, now);
                clearCover(alive);
                Radio.sayNow(speaker, Lines.ACK_HOLD.pick(level.random));
            }
            case "move" -> {
                squad.setOrder(Order.MOVE, look, yaw, now);
                clearCover(alive);
                Radio.sayNow(speaker, Lines.ACK_MOVE.pick(level.random) + " " + Radio.direction(player.position(), look) + ", " + Mth.floor(player.position().distanceTo(look)) + " метрів.");
            }
            case "attack" -> {
                squad.setOrder(Order.ASSAULT, look, yaw, now);
                squad.holdFire = false;
                clearCover(alive);
                Radio.sayNow(speaker, Lines.ACK_ASSAULT.pick(level.random));
            }
            case "retreat" -> {
                squad.setOrder(Order.RETREAT, player.position(), yaw, now);
                clearCover(alive);
                Radio.sayNow(speaker, Lines.ACK_RETREAT.pick(level.random));
            }
            case "mount" -> {
                squad.setOrder(Order.MOUNT, null, yaw, now);
                Radio.sayNow(speaker, Lines.MOUNT.pick(level.random));
            }
            case "dismount" -> {
                squad.perimeterCenter = player.position();
                squad.perimeterYaw = yaw;
                squad.setOrder(Order.DISMOUNT, null, yaw, now);
                Radio.sayNow(speaker, Lines.DISMOUNT.pick(level.random));
            }
            case "grenade" -> {
                SoldierEntity thrower = pickThrower(alive, look);
                if (thrower == null) {
                    Radio.sayNow(speaker, "Гранат нема!");
                } else {
                    squad.grenadePos = look;
                    squad.grenadeUntil = now + 300;
                    squad.grenadeThrower = thrower.getUUID();
                    Radio.sayNow(thrower, Lines.ACK_GRENADE.pick(level.random));
                }
            }
            case "suppress" -> {
                squad.suppressPos = look;
                squad.suppressUntil = now + 120;
                Radio.sayNow(speaker, Lines.ACK_SUPPRESS.pick(level.random));
            }
            case "holdfire" -> {
                squad.holdFire = true;
                Radio.sayNow(speaker, Lines.ACK_HOLDFIRE.pick(level.random));
            }
            case "fire" -> {
                squad.holdFire = false;
                Radio.sayNow(speaker, Lines.ACK_FIRE.pick(level.random));
            }
            case "status" -> {
                Radio.tell(player, "Загін: " + alive.size() + " бійців, наказ: " + squad.order.title + (squad.holdFire ? ", вогонь не відкривати" : ""));
                for (SoldierEntity s : alive) Radio.sayNow(s, s.report());
            }
            default -> Radio.tell(player, "Невідомий наказ: " + cmd);
        }
    }

    private static void clearCover(List<SoldierEntity> alive) {
        for (SoldierEntity s : alive) {
            s.coverPos = null;
            s.nextCoverSearch = 0;
        }
    }

    @Nullable
    private static SoldierEntity pickThrower(List<SoldierEntity> alive, Vec3 target) {
        SoldierEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (SoldierEntity s : alive) {
            if (s.grenades <= 0 || s.isWounded()) continue;
            double score = s.distanceToSqr(target) - (s.getRole() == Role.GRENADIER ? 400 : 0);
            if (score < bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best;
    }

    /** Куди дивиться гравець (до 160 блоків). */
    public static Vec3 lookPoint(ServerPlayer player) {
        HitResult hit = player.pick(160.0, 1.0F, false);
        return hit.getLocation();
    }

    // ================= /bots =================

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("bots")
                .then(Commands.literal("help").executes(SquadCommands::help))
                .then(Commands.literal("order")
                        .then(Commands.argument("order", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ORDERS, b))
                                .executes(ctx -> {
                                    execute(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "order"));
                                    return 1;
                                })))
                .then(Commands.literal("spawn")
                        .then(Commands.literal("friendly")
                                .executes(ctx -> spawn(ctx, false, 5, Order.FOLLOW))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 12))
                                        .executes(ctx -> spawn(ctx, false, IntegerArgumentType.getInteger(ctx, "count"), Order.FOLLOW))))
                        .then(Commands.literal("enemy")
                                .executes(ctx -> spawn(ctx, true, 6, Order.ASSAULT))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 16))
                                        .executes(ctx -> spawn(ctx, true, IntegerArgumentType.getInteger(ctx, "count"), Order.ASSAULT))
                                        .then(Commands.literal("assault")
                                                .executes(ctx -> spawn(ctx, true, IntegerArgumentType.getInteger(ctx, "count"), Order.ASSAULT)))
                                        .then(Commands.literal("defend")
                                                .executes(ctx -> spawn(ctx, true, IntegerArgumentType.getInteger(ctx, "count"), Order.DEFEND))))))
                .then(Commands.literal("side")
                        .then(Commands.literal("blue").executes(ctx -> side(ctx, Side.BLUE)))
                        .then(Commands.literal("red").executes(ctx -> side(ctx, Side.RED))))
                .then(Commands.literal("dismiss").executes(SquadCommands::dismiss))
                .then(Commands.literal("clear")
                        .executes(ctx -> clear(ctx, 96))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(1, 512))
                                .executes(ctx -> clear(ctx, IntegerArgumentType.getInteger(ctx, "radius"))))));
    }

    private static int help(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        Radio.tell(p, "/bots spawn friendly [к-сть] — свій загін біля тебе");
        Radio.tell(p, "/bots spawn enemy [к-сть] [assault|defend] — ворожий загін за 35 блоків туди, куди дивишся");
        Radio.tell(p, "/bots order <follow|hold|move|attack|retreat|mount|dismount|grenade|suppress|holdfire|fire|status>");
        Radio.tell(p, "Або словами в чат: за мною, стій, вперед, в атаку, відхід, по машинах, спішуємось, гранату туди, придушити, не стріляти, вільний вогонь, статус");
        Radio.tell(p, "«вперед», «в атаку», «гранату туди» і «придушити» — туди, куди ти дивишся.");
        Radio.tell(p, "/bots side blue|red — за кого воюєш, /bots dismiss — розпустити свій загін, /bots clear [радіус] — прибрати всіх ботів");
        return 1;
    }

    private static int spawn(CommandContext<CommandSourceStack> ctx, boolean enemy, int count, Order order) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        ServerLevel level = p.serverLevel();
        if (enemy) {
            Vec3 dir = Vec3.directionFromRotation(0.0F, p.getYRot());
            Vec3 at = p.position().add(dir.scale(35.0));
            int x = Mth.floor(at.x);
            int z = Mth.floor(at.z);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            SquadSpawner.spawnEnemy(level, p, new BlockPos(x, y, z), count, order);
        } else {
            Vec3 back = Vec3.directionFromRotation(0.0F, p.getYRot()).scale(-3.0);
            BlockPos pos = BlockPos.containing(p.position().add(back));
            SquadSpawner.spawnFriendly(level, p, pos, count);
        }
        return 1;
    }

    private static int side(CommandContext<CommandSourceStack> ctx, Side side) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        if (SquadManager.findPlayerSquad(p.getUUID()) != null) {
            Radio.tell(p, "Спершу розпусти свій загін (/bots dismiss), потім міняй сторону.");
            return 0;
        }
        Side.setForPlayer(p, side);
        Radio.tell(p, "Тепер ти воюєш за: " + side.title);
        return 1;
    }

    private static int dismiss(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        Squad squad = SquadManager.findPlayerSquad(p.getUUID());
        if (squad == null) {
            Radio.tell(p, "Загону немає.");
            return 0;
        }
        int n = 0;
        for (SoldierEntity s : squad.alive(p.serverLevel())) {
            s.discard();
            n++;
        }
        squad.members.clear();
        Radio.tell(p, "Загін розпущено (" + n + ").");
        return n;
    }

    private static int clear(CommandContext<CommandSourceStack> ctx, int radius) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        AABB box = p.getBoundingBox().inflate(radius);
        int n = 0;
        for (SoldierEntity s : p.serverLevel().getEntitiesOfClass(SoldierEntity.class, box, e -> true)) {
            s.discard();
            n++;
        }
        Radio.tell(p, "Прибрано ботів: " + n);
        return n;
    }
}
