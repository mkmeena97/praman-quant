package dev.pramanquant.strategy;

import dev.pramanquant.market.History;
import dev.pramanquant.market.MarketData.ResultsEvent;
import dev.pramanquant.market.MarketView;
import dev.pramanquant.plan.Horizon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Roadmap event rule "Results surprise", in the form the event study measured: at the close of the second session
 * in which anyone could act on a company's quarterly results, compare its move since the last close before the
 * news with the average universe stock over the same days. If it beat that average by more than
 * {@code surprisePct} percent, propose buying it at the next open. Held up to {@code holdingDays} trading days.
 * The biggest surprise ranks first.
 */
public final class ResultsSurpriseStrategy implements Strategy {

    public static final String FAMILY = "results";

    private final double surprisePct;
    private final int holdingDays;

    public ResultsSurpriseStrategy(double surprisePct, int holdingDays) {
        if (surprisePct <= 0 || holdingDays < 1) {
            throw new IllegalArgumentException("bad results-surprise parameters");
        }
        this.surprisePct = surprisePct;
        this.holdingDays = holdingDays;
    }

    @Override
    public String name() {
        return FAMILY + "-surprise" + surprisePct + "-hold" + holdingDays;
    }

    @Override
    public List<Signal> signals(MarketView view) {
        // Today is the second session after the news: the first one was yesterday.
        List<ResultsEvent> events = view.resultsFirstTradedSessionsAgo(1);
        if (events.isEmpty()) {
            return List.of();
        }
        int today = view.dayIndex();
        Map<Integer, Double> averageSince = new HashMap<>();
        List<Signal> out = new ArrayList<>();
        for (ResultsEvent e : events) {
            if (!view.universe().contains(e.symbol())) {
                continue;
            }
            History h = view.history(e.symbol()).orElse(null);
            if (h == null || !h.tradedToday()) {
                continue;
            }
            double move = change(view, e.symbol(), e.lastCloseBefore(), today);
            if (Double.isNaN(move)) {
                continue;
            }
            double average = averageSince.computeIfAbsent(e.lastCloseBefore(), from -> universeAverage(view, from, today));
            double surprise = move - average;
            if (!Double.isNaN(surprise) && surprise * 100 > surprisePct) {
                out.add(new Signal(e.symbol(), Horizon.SWING, name(), holdingDays, surprise));
            }
        }
        out.sort(Comparator.comparingDouble(Signal::score).reversed().thenComparing(Signal::symbol));
        return out;
    }

    private static double change(MarketView view, String symbol, int from, int to) {
        double a = view.closeOn(symbol, from);
        double b = view.closeOn(symbol, to);
        return a > 0 && b > 0 ? b / a - 1 : Double.NaN;
    }

    /** The average move of this month's universe stocks from one close to another (those that traded on both). */
    private static double universeAverage(MarketView view, int from, int to) {
        double sum = 0;
        int n = 0;
        for (String s : view.universe()) {
            double c = change(view, s, from, to);
            if (!Double.isNaN(c)) {
                sum += c;
                n++;
            }
        }
        return n == 0 ? Double.NaN : sum / n;
    }
}
