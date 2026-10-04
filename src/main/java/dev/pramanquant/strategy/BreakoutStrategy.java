package dev.pramanquant.strategy;

import dev.pramanquant.market.History;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.plan.Horizon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Roadmap baseline "Breakout": the close is above the highest high of the previous {@code lookback} days, on
 * volume at least {@code volumeMultiple} times its previous 20-day average. Swing horizon, exit after
 * {@code holdingDays}. Stronger volume ranks first. Defaults: 55 days, 1.5 times, 10 days.
 */
public final class BreakoutStrategy implements Strategy {

    public static final String FAMILY = "breakout";
    public static final String NAME = "breakout-55d";
    private static final int VOLUME_DAYS = 20;

    private final int lookback;
    private final double volumeMultiple;
    private final int holdingDays;
    private final String name;

    public BreakoutStrategy() {
        this(55, 1.5, 10);
    }

    public BreakoutStrategy(int lookback, double volumeMultiple, int holdingDays) {
        if (lookback < 5 || volumeMultiple <= 0 || holdingDays < 1) {
            throw new IllegalArgumentException("bad breakout parameters");
        }
        this.lookback = lookback;
        this.volumeMultiple = volumeMultiple;
        this.holdingDays = holdingDays;
        this.name = lookback == 55 && volumeMultiple == 1.5 && holdingDays == 10 ? NAME
                : FAMILY + "-" + lookback + "d-vol" + volumeMultiple + "-hold" + holdingDays;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public List<Signal> signals(MarketView view) {
        List<Signal> out = new ArrayList<>();
        for (String symbol : view.universe()) {
            History h = view.history(symbol).orElse(null);
            if (h == null || !h.tradedToday() || h.size() < Math.max(lookback, VOLUME_DAYS) + 1) {
                continue;
            }
            double close = h.close(h.last());
            double priorHigh = h.highestHighBefore(lookback);
            double avgVolume = h.averageVolumeBefore(VOLUME_DAYS);
            double volume = h.volume(h.last());
            if (close > priorHigh && avgVolume > 0 && volume >= volumeMultiple * avgVolume) {
                out.add(new Signal(symbol, Horizon.SWING, name, holdingDays, volume / avgVolume));
            }
        }
        out.sort(Comparator.comparingDouble(Signal::score).reversed().thenComparing(Signal::symbol));
        return out;
    }
}
