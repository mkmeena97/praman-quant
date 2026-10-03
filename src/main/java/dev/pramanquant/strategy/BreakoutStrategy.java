package dev.pramanquant.strategy;

import dev.pramanquant.market.History;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.plan.Horizon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Roadmap baseline "Breakout": the close is above the highest high of the previous 55 days, on volume at least
 * 1.5 times its previous 20-day average. Swing horizon, 10 trading days. Stronger volume ranks first. Used
 * here to exercise the engine; whether it has any edge is for phase 3 to test.
 */
public final class BreakoutStrategy implements Strategy {

    public static final String NAME = "breakout-55d";
    private static final int LOOKBACK = 55;
    private static final int VOLUME_DAYS = 20;
    private static final double VOLUME_MULTIPLE = 1.5;
    private static final int HOLDING_DAYS = 10;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<Signal> signals(MarketView view) {
        List<Signal> out = new ArrayList<>();
        for (String symbol : view.universe()) {
            History h = view.history(symbol).orElse(null);
            if (h == null || !h.tradedToday() || h.size() < LOOKBACK + 1) {
                continue;
            }
            double close = h.close(h.last());
            double priorHigh = h.highestHighBefore(LOOKBACK);
            double avgVolume = h.averageVolumeBefore(VOLUME_DAYS);
            double volume = h.volume(h.last());
            if (close > priorHigh && avgVolume > 0 && volume >= VOLUME_MULTIPLE * avgVolume) {
                out.add(new Signal(symbol, Horizon.SWING, NAME, HOLDING_DAYS, volume / avgVolume));
            }
        }
        out.sort(Comparator.comparingDouble(Signal::score).reversed().thenComparing(Signal::symbol));
        return out;
    }
}
