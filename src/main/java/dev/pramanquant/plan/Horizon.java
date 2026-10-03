package dev.pramanquant.plan;

/** How long a trade is meant to be held. Intraday is deferred (decided 2 Oct 2026). */
public enum Horizon {
    /** Days to a few weeks; tighter, ATR-based stops. */
    SWING,
    /** Months, up to about six; wider stops. */
    LONG_TERM
}
