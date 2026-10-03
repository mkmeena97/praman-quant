package dev.pramanquant.backtest;

/** Why a position was closed. */
public enum ExitReason {
    /** The low reached the stop: sold at the stop. */
    STOP,
    /** Opened at or below the stop: sold at the open, a worse price. */
    STOP_GAP,
    /** The high reached the target: sold at the target. */
    TARGET,
    /** Opened at or above the target: sold at the open. */
    TARGET_GAP,
    /** The time limit passed: sold at the next open. */
    TIME_LIMIT,
    /** A demerger, scheme, capital reduction or delisting was announced: sold before its ex-date. */
    CORPORATE_EVENT,
    /** No trades for 20 trading days (suspended or delisted): written off at zero. */
    NO_TRADING,
    /** Still open when the backtest ended: valued at the last close, before selling charges. */
    OPEN_AT_END
}
