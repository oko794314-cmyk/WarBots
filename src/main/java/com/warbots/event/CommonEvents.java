package com.warbots.event;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import com.warbots.soldier.Lines;
import com.warbots.soldier.Radio;
import com.warbots.soldier.SoldierEntity;
import com.warbots.squad.SquadCommands;
import com.warbots.squad.SquadManager;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Події гри: накази в чаті, реакція на вибухи, команди, «мозок» загонів. */
public final class CommonEvents {
    /** Накази з чату виконуємо на наступному тіку сервера, після того як повідомлення вже з'явилось у чаті. */
    private static final Queue<Runnable> PENDING = new ConcurrentLinkedQueue<>();
    private CommonEvents() {
    }

    /** Повідомлення в чаті лишається видимим (як по рації), а наказ виконується наступним тіком. */
    public static void onServerChat(ServerChatEvent event) {
        String cmd = SquadCommands.parseChat(event.getRawText());
        if (cmd == null) return;
        ServerPlayer player = event.getPlayer();
        if (SquadManager.findPlayerSquad(player.getUUID()) == null) return;
        PENDING.add(() -> SquadCommands.execute(player, cmd));
    }

    /** Будь-який вибух поруч (граната, ТНТ, снаряди з інших модів) — бійці падають і ховаються. */
    public static void onExplosion(ExplosionEvent.Detonate event) {
        Level level = event.getLevel();
        if (level.isClientSide) return;
        Vec3 c = event.getExplosion().center();
        double r = 14.0;
        for (SoldierEntity s : level.getEntitiesOfClass(SoldierEntity.class, new AABB(c, c).inflate(r), e -> e.isAlive())) {
            double d = Math.sqrt(s.distanceToSqr(c));
            if (d > r) continue;
            s.addSuppression((float) (25.0 + 60.0 * (1.0 - d / r)));
            s.nextCoverSearch = 0;
            if (d < 10.0 && s.getRandom().nextInt(3) == 0) Radio.say(s, Lines.EXPLOSION);
        }
    }

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        SquadCommands.register(event.getDispatcher());
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        Runnable r;
        while ((r = PENDING.poll()) != null) r.run();
        SquadManager.tick(event.getServer());
    }

    public static void onServerStopped(ServerStoppedEvent event) {
        PENDING.clear();
        SquadManager.clear();
    }
}
