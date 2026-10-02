package dev.pramanquant.data;

import java.net.URI;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where NSE publishes the daily equity bhavcopy, and under what file name. Pure functions, no network,
 * so the rules can be tested. Weekends are never candidates; holidays are found by the server saying 404.
 */
final class BhavcopyUrls {

    /** One place a day's file might live. */
    record Candidate(String fileName, URI url, BhavcopyFormat format) {}

    private static final String ARCHIVE = "https://nsearchives.nseindia.com/content/";

    /** Last day the old layout is expected; the new layout starts the day after. */
    static final LocalDate OLD_LAST_DAY = LocalDate.of(2024, 7, 8);

    /** Around the switch-over we try both layouts, preferred one first, rather than trust one date. */
    private static final LocalDate OVERLAP_FROM = LocalDate.of(2024, 7, 1);
    private static final LocalDate OVERLAP_TO = LocalDate.of(2024, 7, 15);

    private BhavcopyUrls() {}

    static boolean isWeekday(LocalDate d) {
        DayOfWeek w = d.getDayOfWeek();
        return w != DayOfWeek.SATURDAY && w != DayOfWeek.SUNDAY;
    }

    /** Candidates for one day, best guess first. Empty on weekends. */
    static List<Candidate> candidates(LocalDate d) {
        List<Candidate> out = new ArrayList<>();
        if (!isWeekday(d)) {
            return out;
        }
        Candidate old = oldFormat(d);
        Candidate udiff = udiff(d);
        boolean inOverlap = !d.isBefore(OVERLAP_FROM) && !d.isAfter(OVERLAP_TO);
        if (d.isAfter(OLD_LAST_DAY)) {
            out.add(udiff);
            if (inOverlap) {
                out.add(old);
            }
        } else {
            out.add(old);
            if (inOverlap) {
                out.add(udiff);
            }
        }
        return out;
    }

    static Candidate oldFormat(LocalDate d) {
        String mon = d.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH)
                .toUpperCase(Locale.ROOT);
        String name = String.format("cm%02d%s%dbhav.csv.zip", d.getDayOfMonth(), mon, d.getYear());
        return new Candidate(name,
                URI.create(ARCHIVE + "historical/EQUITIES/" + d.getYear() + "/" + mon + "/" + name),
                BhavcopyFormat.OLD_CM);
    }

    static Candidate udiff(LocalDate d) {
        String name = String.format("BhavCopy_NSE_CM_0_0_0_%04d%02d%02d_F_0000.csv.zip",
                d.getYear(), d.getMonthValue(), d.getDayOfMonth());
        return new Candidate(name, URI.create(ARCHIVE + "cm/" + name), BhavcopyFormat.UDIFF_CM);
    }
}
