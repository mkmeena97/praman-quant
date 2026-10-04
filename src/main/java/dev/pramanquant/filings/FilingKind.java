package dev.pramanquant.filings;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * The three NSE filing lists we collect. Each is fetched in chunks of a few days: NSE may cap a single answer, so
 * the chunks are kept small enough that no real day or week comes near such a cap (the report checks this).
 */
enum FilingKind {

    /** Every company announcement (results, orders, board outcomes, ...), with its subject line and PDF link. */
    ANNOUNCEMENTS("announcements", "corporate-announcements?index=equities", 1,
            "corporate-filings-announcements"),
    /** Insider and promoter trades disclosed under the SEBI insider-trading rules: who, how many, at what value. */
    INSIDER("insider", "corporates-pit?index=equities", 7, "corporate-filings-insider-trading"),
    /** Quarterly results filings: which company, which quarter, when it was published, and its XBRL file. */
    RESULTS("results", "corporates-financial-results?index=equities&period=Quarterly", 7,
            "corporate-filings-financial-results");

    private static final DateTimeFormatter NSE_DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ROOT);

    private final String folder;
    private final String query;
    private final int chunkDays;
    private final String page;

    FilingKind(String folder, String query, int chunkDays, String page) {
        this.folder = folder;
        this.query = query;
        this.chunkDays = chunkDays;
        this.page = page;
    }

    /** Sub-folder and file-name prefix, also the kind stored in the database. */
    String folder() {
        return folder;
    }

    int chunkDays() {
        return chunkDays;
    }

    String url(LocalDate from, LocalDate to) {
        return "https://www.nseindia.com/api/" + query + "&from_date=" + from.format(NSE_DATE) + "&to_date="
                + to.format(NSE_DATE);
    }

    /** The page a browser would be on when it asks for this list. */
    String referer() {
        return "https://www.nseindia.com/companies-listing/" + page;
    }

    static FilingKind ofFolder(String folder) {
        for (FilingKind k : values()) {
            if (k.folder.equals(folder)) {
                return k;
            }
        }
        throw new IllegalArgumentException("unknown filing kind: " + folder);
    }
}
