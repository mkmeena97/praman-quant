package dev.pramanquant.regime;

/** The market condition on a day. UNKNOWN until there is enough Nifty history. */
public enum Regime {
    /** Nifty above its 200-day average, daily swings at or below their usual level. */
    UP_CALM,
    /** Nifty above its 200-day average, daily swings above their usual level. */
    UP_VOLATILE,
    /** Nifty below its 200-day average, calm. */
    DOWN_CALM,
    /** Nifty below its 200-day average, volatile: the conditions of crashes such as March 2020. */
    DOWN_VOLATILE,
    UNKNOWN;

    public String plain() {
        return switch (this) {
            case UP_CALM -> "rising, calm";
            case UP_VOLATILE -> "rising, volatile";
            case DOWN_CALM -> "falling, calm";
            case DOWN_VOLATILE -> "falling, volatile";
            case UNKNOWN -> "unknown (not enough history)";
        };
    }
}
