package com.warbots.soldier;

import java.util.Locale;

import net.minecraft.ChatFormatting;
import net.minecraft.world.entity.player.Player;

/** Сторона конфлікту. Гравець за замовчуванням воює за синіх. */
public enum Side {
    BLUE("Сині", ChatFormatting.AQUA),
    RED("Червоні", ChatFormatting.RED);

    private static final String PLAYER_KEY = "warbots_side";

    public final String title;
    public final ChatFormatting color;

    Side(String title, ChatFormatting color) {
        this.title = title;
        this.color = color;
    }

    public Side opposite() {
        return this == BLUE ? RED : BLUE;
    }

    public static Side byId(int id) {
        return id == 1 ? RED : BLUE;
    }

    public static Side ofPlayer(Player player) {
        String s = player.getPersistentData().getString(PLAYER_KEY);
        return "red".equals(s) ? RED : BLUE;
    }

    public static void setForPlayer(Player player, Side side) {
        player.getPersistentData().putString(PLAYER_KEY, side.name().toLowerCase(Locale.ROOT));
    }

    public static Side parse(String s) {
        s = s.toLowerCase(Locale.ROOT);
        return (s.startsWith("r") || s.startsWith("ч") || s.equals("enemy")) ? RED : BLUE;
    }
}
