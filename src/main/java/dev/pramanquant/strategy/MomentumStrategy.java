package dev.pramanquant.strategy;

import dev.pramanquant.market.History;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.plan.Horizon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Roadmap baseline "Momentum": on the first trading day of each month, rank the universe by the return over the
 * last {@code lookback} trading days leaving out the most recent {@code skip} (six months skipping the last month,
 * the classic definition), keep stocks whose close is above their {@code sma}-day average, and propose the top
 * {@code top}. Held up to {@code holdingDays} trading days. Strongest momentum ranks first.
 */
public final class MomentumStrategy implements Strategy {

    public static final String FAMILY = "momentum";

    private final int lookback;
    private final int skip;
    private final int sma;
    private final int top;
    private final int holdingDays;

    public MomentumStrategy(int lookback, int skip, int sma, int top, int holdingDays) {
        if (lookback <= skip || skip < 0 || sma < 2 || top < 1 || holdingDays < 1) {
            throw new IllegalArgumentException("bad momentum parameters");
        }
        this.lookback = lookback;
        this.skip = skip;
        this.sma = sma;
        this.top = top;
        this.holdingDays = holdingDays;
    }

    @Override
    public String name() {
        return FAMILY + "-" + lookback + "-" + skip + "-sma" + sma + "-top" + top + "-hold" + holdingDays;
    }

    @Override
    public List<Signal> signals(MarketView view) {
        if (!view.firstTradingDayOfMonth()) {
            return List.of();
        }
        List<Signal> out = new ArrayList<>();
        for (String symbol : view.universe()) {
            History h = view.history(symbol).orElse(null);
            if (h == null || !h.tradedToday() || h.size() < Math.max(lookback, sma) + 1) {
                continue;
            }
            double momentum = h.returnOver(lookback, skip);
            double average = h.sma(sma);
            if (momentum > 0 && h.close(h.last()) > average) {
                out.add(new Signal(symbol, Horizon.SWING, name(), holdingDays, momentum));
            }
        }
        out.sort(Comparator.comparingDouble(Signal::score).reversed().thenComparing(Signal::symbol));
        return out.size() > top ? List.copyOf(out.subList(0, top)) : out;
    }
}
