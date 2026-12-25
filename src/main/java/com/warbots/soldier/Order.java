package com.warbots.soldier;

/** Накази загону. */
public enum Order {
    FOLLOW("за мною"),
    HOLD("тримати позицію"),
    MOVE("висування"),
    ASSAULT("атака"),
    DEFEND("оборона"),
    RETREAT("відхід"),
    MOUNT("посадка"),
    DISMOUNT("висадка");

    public final String title;

    Order(String title) {
        this.title = title;
    }

    public static Order byName(String s) {
        try {
            return valueOf(s);
        } catch (IllegalArgumentException e) {
            return FOLLOW;
        }
    }

    /** Чи рухається загін «перекатами» (одна група біжить, інша прикриває) при контакті. */
    public boolean bounds() {
        return this == MOVE || this == ASSAULT || this == RETREAT;
    }
}
