package dev.pramanquant.strategy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every strategy family with its parameters: the defaults, the grid tried in walk-forward, and how a variant is
 * built. A variant is a family plus a full set of parameter values; each one tried is logged, because the number
 * of variants tried decides how much a good result must be discounted.
 */
public final class StrategyCatalog {

    /** A family and every one of its parameter values, in a fixed order. */
    public record Variant(String family, Map<String, Double> params) {

        public Variant {
            params = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(params));
        }

        /** "breakout(lookback=55, volume=1.5, hold=10)" */
        public String id() {
            StringBuilder b = new StringBuilder(family).append('(');
            params.forEach((k, v) -> b.append(b.charAt(b.length() - 1) == '(' ? "" : ", ").append(k).append('=')
                    .append(v == Math.rint(v) ? String.valueOf(v.longValue()) : String.valueOf(v)));
            return b.append(')').toString();
        }

        public Variant with(String param, double value) {
            Map<String, Double> p = new LinkedHashMap<>(params);
            p.put(param, value);
            return new Variant(family, p);
        }
    }

    private static final Set<String> WHOLE_NUMBERS = Set.of("lookback", "hold", "skip", "sma", "top");

    private StrategyCatalog() {}

    public static Set<String> families() {
        return Set.of(BreakoutStrategy.FAMILY, MomentumStrategy.FAMILY, PullbackStrategy.FAMILY,
                ResultsSurpriseStrategy.FAMILY);
    }

    public static Variant defaults(String family) {
        return switch (family) {
            case BreakoutStrategy.FAMILY -> new Variant(family, Map.of("lookback", 55.0, "volume", 1.5, "hold", 10.0)
                    .entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), e.getValue()), Map::putAll));
            case MomentumStrategy.FAMILY -> sorted(family, Map.of("lookback", 126.0, "skip", 21.0, "sma", 200.0,
                    "top", 10.0, "hold", 30.0));
            case PullbackStrategy.FAMILY -> sorted(family, Map.of("sma", 200.0, "rsi", 40.0, "hold", 10.0));
            // 5% is the event study's bucket. The hold was 30 (the roadmap's limit, fixed before any test) until
            // 5 Oct 2026, when the owner chose longer holds after validations 6 and 7; see docs/decisions.md.
            case ResultsSurpriseStrategy.FAMILY -> sorted(family, Map.of("surprise", 5.0, "hold", 60.0));
            default -> throw new IllegalArgumentException("unknown strategy family '" + family + "'; known: "
                    + families());
        };
    }

    private static Variant sorted(String family, Map<String, Double> params) {
        Map<String, Double> m = new LinkedHashMap<>();
        params.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> m.put(e.getKey(), e.getValue()));
        return new Variant(family, m);
    }

    public static Strategy create(Variant v) {
        return switch (v.family()) {
            case BreakoutStrategy.FAMILY -> new BreakoutStrategy((int) Math.round(v.params().get("lookback")),
                    v.params().get("volume"), (int) Math.round(v.params().get("hold")));
            case MomentumStrategy.FAMILY -> new MomentumStrategy(i(v, "lookback"), i(v, "skip"), i(v, "sma"), i(v, "top"),
                    i(v, "hold"));
            case PullbackStrategy.FAMILY -> new PullbackStrategy(i(v, "sma"), v.params().get("rsi"), i(v, "hold"));
            case ResultsSurpriseStrategy.FAMILY -> new ResultsSurpriseStrategy(v.params().get("surprise"), i(v, "hold"));
            default -> throw new IllegalArgumentException("unknown strategy family '" + v.family() + "'");
        };
    }

    private static int i(Variant v, String p) {
        return (int) Math.round(v.params().get(p));
    }

    /**
     * The variants walk-forward chooses from in each training window. Kept small on purpose: every one counts
     * as a trial.
     */
    public static List<Variant> grid(String family) {
        Variant d = defaults(family);
        List<Variant> out = new ArrayList<>();
        switch (family) {
            case BreakoutStrategy.FAMILY -> {
                for (double lookback : new double[] {20, 55, 100}) {
                    for (double hold : new double[] {10, 30}) {
                        out.add(d.with("lookback", lookback).with("hold", hold));
                    }
                }
            }
            case MomentumStrategy.FAMILY -> {
                for (double lookback : new double[] {126, 252}) {
                    for (double hold : new double[] {20, 30}) {
                        out.add(d.with("lookback", lookback).with("hold", hold));
                    }
                }
            }
            case PullbackStrategy.FAMILY -> {
                for (double rsi : new double[] {30, 40}) {
                    for (double hold : new double[] {5, 10}) {
                        out.add(d.with("rsi", rsi).with("hold", hold));
                    }
                }
            }
            case ResultsSurpriseStrategy.FAMILY -> {
                for (double surprise : new double[] {5, 8}) {
                    for (double hold : new double[] {30, 60}) {
                        out.add(d.with("surprise", surprise).with("hold", hold));
                    }
                }
            }
            default -> out.add(d);
        }
        return out;
    }

    /** One parameter at a time moved down and up by {@code fraction} (0.2 = 20%), whole numbers rounded. */
    public static List<Variant> perturbations(Variant base, double fraction) {
        List<Variant> out = new ArrayList<>();
        for (Map.Entry<String, Double> e : base.params().entrySet()) {
            for (double f : new double[] {1 - fraction, 1 + fraction}) {
                double v = e.getValue() * f;
                if (WHOLE_NUMBERS.contains(e.getKey())) {
                    v = Math.max(1, Math.round(v));
                } else {
                    v = Math.round(v * 1000) / 1000.0;
                }
                if (v != e.getValue()) {
                    out.add(base.with(e.getKey(), v));
                }
            }
        }
        return out;
    }
}
