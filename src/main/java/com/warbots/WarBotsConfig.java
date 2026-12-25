package com.warbots;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Налаштування: файл config/warbots-common.toml у теці гри. */
public final class WarBotsConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue CHATTER = BUILDER
            .comment("Бійці пишуть репліки в чат (рація і вигуки)")
            .define("chatter", true);

    public static final ModConfigSpec.DoubleValue RADIO_RADIUS = BUILDER
            .comment("Радіус рації для своїх (у блоках)")
            .defineInRange("radioRadius", 160.0, 8.0, 1024.0);

    public static final ModConfigSpec.DoubleValue VOICE_RADIUS = BUILDER
            .comment("На якій відстані чути вигуки ворогів")
            .defineInRange("voiceRadius", 24.0, 0.0, 256.0);

    public static final ModConfigSpec.DoubleValue DAMAGE_MULTIPLIER = BUILDER
            .comment("Множник шкоди від куль ботів")
            .defineInRange("damageMultiplier", 1.0, 0.0, 10.0);

    public static final ModConfigSpec.BooleanValue TARGET_PLAYERS = BUILDER
            .comment("Ворожі боти стріляють у гравців іншої сторони (у виживанні)")
            .define("targetPlayers", true);

    public static final ModConfigSpec.BooleanValue FIGHT_MONSTERS = BUILDER
            .comment("Боти стріляють по зомбі, скелетах та інших монстрах")
            .define("fightMonsters", true);

    public static final ModConfigSpec.BooleanValue GRENADES_BREAK_BLOCKS = BUILDER
            .comment("Гранати руйнують блоки")
            .define("grenadesBreakBlocks", false);

    public static final ModConfigSpec.BooleanValue AUTO_DISMOUNT = BUILDER
            .comment("Твій загін сам висаджується, коли ти виходиш з машини")
            .define("autoDismount", true);

    public static final ModConfigSpec.ConfigValue<String> WEAPON_RIFLE = BUILDER
            .comment("Предмет у руках стрільців (можна вписати id зброї з Super Warfare)")
            .define("weaponItemRifle", "minecraft:crossbow");

    public static final ModConfigSpec.ConfigValue<String> WEAPON_MG = BUILDER
            .comment("Предмет у руках кулеметника")
            .define("weaponItemMachinegun", "minecraft:crossbow");

    public static final ModConfigSpec.ConfigValue<String> WEAPON_SNIPER = BUILDER
            .comment("Предмет у руках снайпера")
            .define("weaponItemSniper", "minecraft:crossbow");

    public static final ModConfigSpec SPEC = BUILDER.build();

    private WarBotsConfig() {
    }
}
