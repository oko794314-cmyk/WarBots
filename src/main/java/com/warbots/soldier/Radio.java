package com.warbots.soldier;

import com.warbots.WarBotsConfig;
import com.warbots.squad.Squad;
import com.warbots.squad.SquadManager;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Рація та вигуки бійців у чаті. */
public final class Radio {
    private static final String[] DIRS = {"північ", "північний схід", "схід", "південний схід", "південь", "південний захід", "захід", "північний захід"};

    private Radio() {
    }

    /** Напрямок по компасу від точки from до точки to. */
    public static String direction(Vec3 from, Vec3 to) {
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double deg = Math.toDegrees(Math.atan2(dx, -dz));
        if (deg < 0) deg += 360;
        int idx = (int) Math.floor((deg + 22.5) / 45.0) % 8;
        String d = DIRS[idx];
        return Character.toUpperCase(d.charAt(0)) + d.substring(1);
    }

    public static boolean say(SoldierEntity s, Lines line) {
        return say(s, line, null, null);
    }

    /**
     * Боєць каже репліку. Повертає false, якщо мовчить через паузу.
     * Свої чують по рації в радіусі chatterRadius, вороги лише голос поруч.
     */
    public static boolean say(SoldierEntity s, Lines line, Vec3 target, String name) {
        if (!WarBotsConfig.CHATTER.get()) return false;
        if (!(s.level() instanceof ServerLevel level)) return false;
        long now = level.getGameTime();
        if (s.voiceReadyAt > now) return false;
        Squad squad = SquadManager.get(s.squadId);
        if (squad != null && !squad.lineReady(line, now)) return false;
        s.voiceReadyAt = now + 50 + s.getRandom().nextInt(40);

        String text = line.pick(s.getRandom());
        if (target != null) {
            text = text.replace("{dir}", direction(s.position(), target))
                    .replace("{dist}", Integer.toString(Mth.floor(s.position().distanceTo(target))));
        }
        if (name != null) text = text.replace("{name}", name);
        broadcast(level, s, text);
        return true;
    }

    /** Повідомлення без пауз (відповіді на накази, доповіді). */
    public static void sayNow(SoldierEntity s, String text) {
        if (s.level() instanceof ServerLevel level) broadcast(level, s, text);
    }

    private static void broadcast(ServerLevel level, SoldierEntity s, String text) {
        double radio = WarBotsConfig.RADIO_RADIUS.get();
        double voice = WarBotsConfig.VOICE_RADIUS.get();
        for (ServerPlayer p : level.players()) {
            boolean friendly = Side.ofPlayer(p) == s.getSide();
            boolean owner = s.ownerPlayer != null && s.ownerPlayer.equals(p.getUUID());
            double d = p.distanceTo(s);
            if (owner || (friendly && d <= radio)) {
                p.sendSystemMessage(format(s, text, true));
            } else if (d <= voice) {
                p.sendSystemMessage(format(s, text, false));
            }
        }
    }

    private static Component format(SoldierEntity s, String text, boolean radio) {
        MutableComponent c = Component.literal(radio ? "[Рація] " : "[Чути] ").withStyle(ChatFormatting.DARK_GRAY);
        c.append(Component.literal(s.getCallsign()).withStyle(s.getSide().color, ChatFormatting.BOLD));
        c.append(Component.literal(" (" + s.getRole().title + "): ").withStyle(ChatFormatting.GRAY));
        c.append(Component.literal(text).withStyle(radio ? ChatFormatting.WHITE : ChatFormatting.YELLOW));
        return c;
    }

    /** Системне повідомлення гравцю від мода. */
    public static void tell(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal("[War Bots] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(text).withStyle(ChatFormatting.WHITE)));
    }
}
