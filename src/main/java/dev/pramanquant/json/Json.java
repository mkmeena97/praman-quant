package dev.pramanquant.json;

import dev.pramanquant.money.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Map;

/**
 * Builds JSON text. Objects keep the order their fields were added in. Accepted values: null, String, Boolean,
 * whole numbers, double (NaN and infinity become null), BigDecimal, Money (two decimals), LocalDate,
 * OffsetDateTime, Map, Collection, and nested {@link Obj} or {@link Arr}.
 */
public final class Json {

    private Json() {}

    public static Obj obj() {
        return new Obj();
    }

    public static Arr arr() {
        return new Arr();
    }

    /** A value already written as JSON text (for example a stored document), inserted unchanged. */
    public record Raw(String json) {}

    public static final class Obj {
        private final StringBuilder sb = new StringBuilder("{");
        private boolean first = true;

        public Obj put(String key, Object value) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            string(sb, key);
            sb.append(':');
            value(sb, value);
            return this;
        }

        @Override
        public String toString() {
            return sb + "}";
        }
    }

    public static final class Arr {
        private final StringBuilder sb = new StringBuilder("[");
        private boolean first = true;

        public Arr add(Object value) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            value(sb, value);
            return this;
        }

        @Override
        public String toString() {
            return sb + "]";
        }
    }

    public static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        value(sb, value);
        return sb.toString();
    }

    private static void value(StringBuilder sb, Object v) {
        switch (v) {
            case null -> sb.append("null");
            case String s -> string(sb, s);
            case Boolean b -> sb.append(b);
            case Integer i -> sb.append(i);
            case Long l -> sb.append(l);
            case Short s -> sb.append(s);
            case Double d -> sb.append(d.isNaN() || d.isInfinite() ? "null" : BigDecimal.valueOf(d).toPlainString());
            case Float f -> value(sb, f.doubleValue());
            case BigDecimal d -> sb.append(d.toPlainString());
            case Money m -> sb.append(m.amount().setScale(2, RoundingMode.HALF_UP).toPlainString());
            case LocalDate d -> string(sb, d.toString());
            case OffsetDateTime t -> string(sb, t.toString());
            case Raw r -> sb.append(r.json());
            case Obj o -> sb.append(o);
            case Arr a -> sb.append(a);
            case Map<?, ?> m -> {
                Obj o = new Obj();
                m.forEach((k, x) -> o.put(String.valueOf(k), x));
                sb.append(o);
            }
            case Collection<?> c -> {
                Arr a = new Arr();
                c.forEach(a::add);
                sb.append(a);
            }
            default -> throw new IllegalArgumentException("cannot write " + v.getClass().getName() + " as JSON");
        }
    }

    private static void string(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20 || c == '<' || c == '>' || c == '&' || c == 0x2028 || c == 0x2029) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }
}
