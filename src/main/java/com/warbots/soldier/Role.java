package com.warbots.soldier;

/**
 * Ролі в загоні й характеристики зброї.
 * Пізніше сюди можна підв'язати зброю з Super Warfare: достатньо змінити ці числа
 * або предмет у руках через конфіг (weaponItem*).
 */
public enum Role {
    //            назва             шкода магазин черга  між пострілами пауза      розкид дальн. перезар. гранати бинти
    COMMANDER    ("командир",        5.0f, 30,   2, 4,  3,            14, 28,     2.0f,  64,   50,      2,      1),
    RIFLEMAN     ("стрілець",        5.0f, 30,   2, 4,  3,            14, 28,     2.2f,  64,   50,      2,      1),
    MACHINEGUNNER("кулеметник",      4.0f, 100,  6, 12, 2,            18, 34,     3.4f,  72,   110,     1,      1),
    GRENADIER    ("гранатометник",   5.0f, 30,   2, 3,  3,            16, 30,     2.4f,  56,   50,      6,      1),
    MEDIC        ("медик",           5.0f, 30,   2, 3,  3,            16, 30,     2.6f,  56,   50,      1,      6),
    MARKSMAN     ("снайпер",         12.0f, 10,  1, 1,  0,            34, 60,     0.5f,  110,  60,      1,      1);

    public final String title;
    public final float damage;
    public final int magSize;
    public final int burstMin;
    public final int burstMax;
    public final int shotDelay;
    public final int pauseMin;
    public final int pauseMax;
    public final float spreadDeg;
    public final int range;
    public final int reloadTicks;
    public final int grenades;
    public final int bandages;

    Role(String title, float damage, int magSize, int burstMin, int burstMax, int shotDelay, int pauseMin, int pauseMax,
         float spreadDeg, int range, int reloadTicks, int grenades, int bandages) {
        this.title = title;
        this.damage = damage;
        this.magSize = magSize;
        this.burstMin = burstMin;
        this.burstMax = burstMax;
        this.shotDelay = shotDelay;
        this.pauseMin = pauseMin;
        this.pauseMax = pauseMax;
        this.spreadDeg = spreadDeg;
        this.range = range;
        this.reloadTicks = reloadTicks;
        this.grenades = grenades;
        this.bandages = bandages;
    }

    public static Role byId(int id) {
        Role[] v = values();
        return id >= 0 && id < v.length ? v[id] : RIFLEMAN;
    }
}
