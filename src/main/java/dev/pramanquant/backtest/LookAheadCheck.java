package dev.pramanquant.backtest;

import dev.pramanquant.market.MarketData;
import dev.pramanquant.strategy.Signal;
import dev.pramanquant.strategy.Strategy;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * The look-ahead trap (roadmap: "Bias guards"). On sampled days the strategy is built twice, once from the full
 * data and once from a copy that ends on that day, and asked for its signals at that day's close. A strategy that
 * reads anything from the future, by whatever route, gives different signals on the two; a clean one cannot.
 * Strategies are built from the data they may use ({@code factory}), so a strategy that keeps its own reference to
 * the full data is caught too.
 */
public final class LookAheadCheck {

    /** @param differences one line per day whose signals differed */
    public record Result(int daysChecked, List<String> differences) {
        public boolean passed() {
            return differences.isEmpty();
        }
    }

    private LookAheadCheck() {}

    /** Checks {@code sampleDays} days between {@code fromDay} and the second-last day, chosen with a fixed seed. */
    public static Result run(MarketData data, Function<MarketData, Strategy> factory, int fromDay, int sampleDays,
            long seed) {
        int last = data.calendar().size() - 2;  // the last day has no "future" to leak
        TreeSet<Integer> days = new TreeSet<>();
        Random rnd = new Random(seed);
        int span = last - fromDay + 1;
        while (span > 0 && days.size() < Math.min(sampleDays, span)) {
            days.add(fromDay + rnd.nextInt(span));
        }
        Strategy onFull = factory.apply(data);
        List<String> diffs = new ArrayList<>();
        for (int t : days) {
            List<Signal> full = onFull.signals(data.viewAt(t));
            MarketData cut = data.truncatedAt(t);
            List<Signal> past = factory.apply(cut).signals(cut.viewAt(t));
            if (!full.equals(past)) {
                diffs.add(data.calendar().day(t) + ": with future data " + describe(full) + ", without it "
                        + describe(past));
            }
        }
        return new Result(days.size(), List.copyOf(diffs));
    }

    private static String describe(List<Signal> s) {
        return s.size() + " signals " + s.stream().limit(5).map(Signal::symbol).toList();
    }
}
