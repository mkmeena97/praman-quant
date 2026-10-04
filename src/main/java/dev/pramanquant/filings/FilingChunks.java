package dev.pramanquant.filings;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** How a date range is split into the files we fetch, and how a file name says which chunk it holds. */
final class FilingChunks {

    /** One fetch: a kind and an inclusive date range. */
    record Chunk(FilingKind kind, LocalDate from, LocalDate to) {

        /** announcements_2024-06-03_2024-06-03.json */
        String fileName() {
            return kind.folder() + "_" + from + "_" + to + ".json";
        }

        /** A chunk this recent may still grow (late filings), so it is fetched again on every run. */
        boolean mayStillChange(LocalDate today, int recentDays) {
            return !to.isBefore(today.minusDays(recentDays));
        }
    }

    private static final Pattern NAME = Pattern.compile("([a-z]+)_(\\d{4}-\\d{2}-\\d{2})_(\\d{4}-\\d{2}-\\d{2})\\.json");

    private FilingChunks() {}

    /**
     * Fixed-length chunks aligned to {@code anchor} (2016-01-01), so the same range always gives the same file names
     * whatever range a run asks for; the chunks that overlap [from, to] are returned, the last one cut at
     * {@code today}.
     */
    static List<Chunk> chunks(FilingKind kind, LocalDate anchor, LocalDate from, LocalDate to, LocalDate today) {
        LocalDate end = to.isAfter(today) ? today : to;
        List<Chunk> out = new ArrayList<>();
        long n = kind.chunkDays();
        long first = Math.floorDiv(from.toEpochDay() - anchor.toEpochDay(), n);
        for (long i = first; ; i++) {
            LocalDate s = anchor.plusDays(i * n);
            if (s.isAfter(end)) {
                break;
            }
            LocalDate e = s.plusDays(n - 1);
            out.add(new Chunk(kind, s, e.isAfter(today) ? today : e));
        }
        return out;
    }

    /** The chunk a file name stands for, or null for a file that is not one of ours. */
    static Chunk parse(String fileName) {
        Matcher m = NAME.matcher(fileName);
        if (!m.matches()) {
            return null;
        }
        try {
            return new Chunk(FilingKind.ofFolder(m.group(1)), LocalDate.parse(m.group(2)), LocalDate.parse(m.group(3)));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Whether an answer looks like JSON rather than an HTML error or login page. NSE answers 200 with HTML when it
     * does not trust the session, so the status alone proves nothing.
     */
    static boolean looksLikeJson(byte[] body) {
        for (byte b : body) {
            if (b == ' ' || b == '\n' || b == '\r' || b == '\t' || b == (byte) 0xEF || b == (byte) 0xBB
                    || b == (byte) 0xBF) {
                continue;  // whitespace or a UTF-8 byte-order mark
            }
            return b == '[' || b == '{';
        }
        return false;
    }
}
