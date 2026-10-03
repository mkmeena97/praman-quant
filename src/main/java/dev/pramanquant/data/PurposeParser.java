package dev.pramanquant.data;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads NSE's corporate-action purpose text ("FVSPLT FRM RS 10 TO RS 2", "BONUS 1:1", "DIV - RS 1.50 PER SH")
 * into typed parts. It never guesses: a split or bonus whose numbers cannot be read becomes a part with no
 * numbers (and no price factor), and text it does not recognise at all gives no parts, so it shows up in the
 * report as "not understood".
 */
final class PurposeParser {

    enum Kind {
        SPLIT, CONSOLIDATION, BONUS, DIVIDEND, RIGHTS, DEMERGER,
        /** Merger, amalgamation or arrangement: the effect on the price needs the scheme's terms. */
        SCHEME,
        CAPITAL_REDUCTION,
        DELISTING,
        NO_PRICE_EFFECT
    }

    /** One meaning found in the text. Price factor: multiply prices before the ex-date by it. */
    record Part(Kind kind, String label, BigDecimal ratioNew, BigDecimal ratioOld, BigDecimal amount,
            BigDecimal fvFrom, BigDecimal fvTo, BigDecimal priceFactor) {

        static Part of(Kind kind, String label) {
            return new Part(kind, label, null, null, null, null, null, null);
        }
    }

    private static final String NUM = "(\\d+(?:\\.\\d+)?)";
    private static final String RS = "(?:RS|RE)?\\.?\\s*";
    private static final Pattern SPLIT_WORD = Pattern.compile("SPLT|SPLIT|SUB[- ]?DIV|\\bSPT");
    private static final Pattern CONSOLIDATION_WORD = Pattern.compile("CONSOLIDAT");
    private static final Pattern FACE_VALUES = Pattern.compile(
            // "FRM RS 10 TO RS 2", or the older short forms "SPLIT RS10 TO RE1" and "STK SPT10 TO1"
            "(?:FRM|FROM|SPLIT|SPLT|SPT)\\s*" + RS + NUM + "\\s*(?:/-)?\\s*(?:EACH\\s*|PER SH\\w*\\s*)?TO\\s*" + RS + NUM);
    /** "BONUS 1:1", or the older short form "BON 1:1". */
    private static final Pattern BONUS_WORD = Pattern.compile("BONUS|\\bBON\\b");
    private static final Pattern BONUS = Pattern.compile("(?:BONUS|\\bBON\\b)[^0-9]*?(\\d+)\\s*:\\s*(\\d+)");
    /** A bonus of preference shares or debentures ("BONUS NCRPS 4:1", "BONUS DEBT1:1") leaves the share count alone. */
    private static final Pattern NON_EQUITY_BONUS = Pattern.compile("(?:BONUS|\\bBON\\b)\\s*(NCRPS|CRPS|PREF\\w*|DEBT?\\w*|NCDS?)");
    private static final Pattern SCHEME_WORD = Pattern.compile(
            "SCHEME OF (ARRANGEMENT|AMALGAMATION|ACQUISITION)|\\bMERGER|AMALGAMATION");
    private static final Pattern CAPITAL_REDUCTION_WORD = Pattern.compile("CAPITAL REDUCTION|\\bCAP\\.? RED");
    private static final Pattern DELISTING_WORD = Pattern.compile("DELIST|EXIT PRICE");
    private static final Pattern DIVIDEND = Pattern.compile(
            "(SPL ?DIV\\w*|SPECIAL DIV\\w*|INT ?DIV\\w*|INTERIM DIV\\w*|FIN ?DIV\\w*|FINAL DIV\\w*|DIV\\w*)"
                    + "\\s*[-:]?\\s*(?:OF\\s*)?(?:RS|RE)\\.?\\s*" + NUM);
    private static final Pattern DIVIDEND_WORD = Pattern.compile("\\bDIV|INTDIV|FINDIV|SPLDIV");
    private static final Pattern RIGHTS_WORD = Pattern.compile("RGHTS|RIGHTS");
    private static final Pattern RATIO = Pattern.compile("(\\d+)\\s*:\\s*(\\d+)");
    private static final Pattern PREMIUM = Pattern.compile("PRM\\w*\\s*" + RS + NUM);
    private static final Pattern NO_PRICE_EFFECT = Pattern.compile(
            "INTEREST|INT\\.?\\s*PA?YM|REDEMP|REDMP|GEN\\w*\\s*MEETING|\\bAGM\\b|\\bEGM\\b|\\bEOGM\\b"
                    + "|BOOK CLOSURE|ELECTION|BOARD MEETING|POSTAL BALLOT|BUY ?BACK");

    private PurposeParser() {}

    static List<Part> parse(String purpose) {
        String s = normalise(purpose);
        List<Part> parts = new ArrayList<>();

        boolean splitWord = SPLIT_WORD.matcher(s).find();
        boolean consolidationWord = CONSOLIDATION_WORD.matcher(s).find();
        if (splitWord || consolidationWord) {
            Matcher m = FACE_VALUES.matcher(s);
            if (m.find()) {
                BigDecimal from = new BigDecimal(m.group(1));
                BigDecimal to = new BigDecimal(m.group(2));
                if (from.signum() > 0 && to.signum() > 0 && from.compareTo(to) != 0) {
                    Kind kind = to.compareTo(from) < 0 ? Kind.SPLIT : Kind.CONSOLIDATION;
                    parts.add(new Part(kind, null, null, null, null, from, to, divide(to, from)));
                } else {
                    parts.add(Part.of(splitWord ? Kind.SPLIT : Kind.CONSOLIDATION, "numbers not understood"));
                }
            } else {
                parts.add(Part.of(splitWord ? Kind.SPLIT : Kind.CONSOLIDATION, "numbers not understood"));
            }
        }

        boolean bonusWord = BONUS_WORD.matcher(s).find();
        if (bonusWord && NON_EQUITY_BONUS.matcher(s).find()) {
            parts.add(Part.of(Kind.BONUS, "preference shares or debentures, no price adjustment"));
        } else if (bonusWord) {
            Matcher m = BONUS.matcher(s);
            if (m.find()) {
                BigDecimal newShares = new BigDecimal(m.group(1));
                BigDecimal held = new BigDecimal(m.group(2));
                if (newShares.signum() > 0 && held.signum() > 0) {
                    parts.add(new Part(Kind.BONUS, null, newShares, held, null, null, null,
                            divide(held, held.add(newShares))));
                } else {
                    parts.add(Part.of(Kind.BONUS, "numbers not understood"));
                }
            } else {
                parts.add(Part.of(Kind.BONUS, "numbers not understood"));
            }
        }

        Matcher div = DIVIDEND.matcher(s);
        boolean anyDividend = false;
        while (div.find()) {
            anyDividend = true;
            parts.add(new Part(Kind.DIVIDEND, dividendLabel(div.group(1)), null, null,
                    new BigDecimal(div.group(2)), null, null, null));
        }
        if (!anyDividend && DIVIDEND_WORD.matcher(s).find()) {
            parts.add(Part.of(Kind.DIVIDEND, s.contains("%") ? "percent of face value" : "amount not understood"));
        }

        if (RIGHTS_WORD.matcher(s).find()) {
            Matcher r = RATIO.matcher(s.substring(firstIndex(RIGHTS_WORD, s)));
            Matcher p = PREMIUM.matcher(s);
            BigDecimal premium = p.find() ? new BigDecimal(p.group(1)) : null;
            if (r.find()) {
                parts.add(new Part(Kind.RIGHTS, null, new BigDecimal(r.group(1)), new BigDecimal(r.group(2)),
                        premium, null, null, null));
            } else {
                parts.add(Part.of(Kind.RIGHTS, "numbers not understood"));
            }
        }

        if (s.contains("DEMERGER")) {
            parts.add(Part.of(Kind.DEMERGER, null));
        } else if (SCHEME_WORD.matcher(s).find()) {
            parts.add(Part.of(Kind.SCHEME, null));
        }
        if (CAPITAL_REDUCTION_WORD.matcher(s).find()) {
            parts.add(Part.of(Kind.CAPITAL_REDUCTION, null));
        }
        if (DELISTING_WORD.matcher(s).find()) {
            parts.add(Part.of(Kind.DELISTING, null));
        }

        // A buyback is a tender at a fixed price to those who apply; the traded price is not adjusted.
        if (parts.isEmpty() && NO_PRICE_EFFECT.matcher(s).find()) {
            parts.add(Part.of(Kind.NO_PRICE_EFFECT, null));
        }
        return parts;
    }

    static String normalise(String purpose) {
        if (purpose == null) {
            return "";
        }
        return purpose.toUpperCase(Locale.ROOT)
                .replaceAll("(\\d),(\\d{2})(?!\\d)", "$1.$2")   // decimal comma: "RS 2,50" is 2.50
                .replaceAll("(\\d),(\\d{3})(?!\\d)", "$1$2")    // thousands: "RS 1,000" is 1000
                .replaceAll("\\s+", " ").trim();
    }

    private static String dividendLabel(String word) {
        String w = word.replace(" ", "");
        if (w.startsWith("SPL") || w.startsWith("SPECIAL")) {
            return "SPECIAL";
        }
        if (w.startsWith("INT")) {
            return "INTERIM";
        }
        if (w.startsWith("FIN")) {
            return "FINAL";
        }
        return "DIVIDEND";
    }

    private static int firstIndex(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.start() : 0;
    }

    private static BigDecimal divide(BigDecimal a, BigDecimal b) {
        return a.divide(b, MathContext.DECIMAL64).setScale(10, java.math.RoundingMode.HALF_UP);
    }
}
