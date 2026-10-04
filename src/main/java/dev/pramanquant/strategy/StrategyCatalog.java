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

    private static final Set<String> WHOLE_NUMBERS = Set.of("lookback", "hold");

    private StrategyCatalog() {}

    public static Set<String> families() {
        return Set.of(BreakoutStrategy.FAMILY);
    }

    public static Variant defaults(String family) {
        return switch (family) {
            case BreakoutStrategy.FAMILY -> new Variant(family, Map.of("lookback", 55.0, "volume", 1.5, "hold", 10.0)
                    .entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), e.getValue()), Map::putAll));
            default -> throw new IllegalArgumentException("unknown strategy family '" + family + "'; known: "
                    + families());
        };
    }

    public static Strategy create(Variant v) {
        return switch (v.family()) {
            case BreakoutStrategy.FAMILY -> new BreakoutStrategy((int) Math.round(v.params().get("lookback")),
                    v.params().get("volume"), (int) Math.round(v.params().get("hold")));
            default -> throw new IllegalArgumentException("unknown strategy family '" + v.family() + "'");
        };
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
