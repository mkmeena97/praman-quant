package dev.pramanquant.data;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * NSE's daily "PR" archive (PRddmmyy.zip). Among other files it holds bcddmmyyyy.csv, the corporate actions
 * announced so far with their ex-dates. Runs only when praman.download.pr-dir is set.
 */
@Component
@Order(105)
@ConditionalOnProperty("praman.download.pr-dir")
class PrArchiveDownloader extends DailyArchiveDownloader {

    private static final String BASE = "https://nsearchives.nseindia.com/archives/equities/bhavcopy/pr/";

    PrArchiveDownloader(
            @Value("${praman.download.pr-dir}") String dir,
            @Value("${praman.download.from:2016-01-01}") LocalDate from,
            @Value("${praman.download.to:#{null}}") LocalDate to,
            @Value("${praman.download.delay-ms:1500}") long delayMs) {
        super("PR archive", dir, from, to, delayMs);
    }

    @Override
    List<ArchiveFile> candidates(LocalDate day) {
        if (!BhavcopyUrls.isWeekday(day)) {
            return List.of();
        }
        String name = fileName(day);
        return List.of(new ArchiveFile(name, URI.create(BASE + name)));
    }

    /** PR then day, month and two-digit year: 1 Oct 2026 is PR011026.zip. */
    static String fileName(LocalDate d) {
        return String.format("PR%02d%02d%02d.zip", d.getDayOfMonth(), d.getMonthValue(), d.getYear() % 100);
    }
}
