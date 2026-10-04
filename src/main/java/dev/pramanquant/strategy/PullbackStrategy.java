package dev.pramanquant.strategy;

import dev.pramanquant.market.History;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.plan.Horizon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Roadmap baseline "Pullback in trend": the close is above its {@code sma}-day average (an uptrend), yesterday's
 * 14-day RSI was below {@code threshold} (a dip), and today's RSI is higher than yesterday's (it has turned up).
 * Held up to {@code holdingDays} trading days. The deepest dip ranks first.
 */
public final class PullbackStrategy implements Strategy {

    public static final String FAMILY = "pullback";
    private static final int RSI_DAYS = 14;

    private final int sma;
    private final double threshold;
    private final int holdingDays;

    public PullbackStrategy(int sma, double threshold, int holdingDays) {
        if (sma < 2 || threshold <= 0 || threshold >= 100 || holdingDays < 1) {
            throw new IllegalArgumentException("bad pullback parameters");
        }
        this.sma = sma;
        this.threshold = threshold;
        this.holdingDays = holdingDays;
    }

    @Override
    public String name() {
        return FAMILY + "-sma" + sma + "-rsi" + threshold + "-hold" + holdingDays;
    }

    @Override
    public List<Signal> signals(MarketView view) {
        List<Signal> out = new ArrayList<>();
        for (String symbol : view.universe()) {
            History h = view.history(symbol).orElse(null);
            if (h == null || !h.tradedToday() || h.size() < Math.max(sma, RSI_DAYS + 2)) {
                continue;
            }
            double yesterday = h.rsi(RSI_DAYS, 1);
            double today = h.rsi(RSI_DAYS, 0);
            if (h.close(h.last()) > h.sma(sma) && yesterday < threshold && today > yesterday) {
                out.add(new Signal(symbol, Horizon.SWING, name(), holdingDays, threshold - yesterday));
            }
        }
        out.sort(Comparator.comparingDouble(Signal::score).reversed().thenComparing(Signal::symbol));
        return out;
    }
}
