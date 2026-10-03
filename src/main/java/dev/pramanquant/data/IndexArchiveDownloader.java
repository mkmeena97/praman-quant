package dev.pramanquant.data;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * NSE's daily index closing file (ind_close_all_DDMMYYYY.csv): open, high, low and close of every NSE index,
 * including Nifty 50 (our benchmark), Nifty 500, the midcap and smallcap indices, sectors and India VIX.
 * Runs only when praman.download.index-dir is set.
 */
@Component
@Order(107)
@ConditionalOnProperty("praman.download.index-dir")
class IndexArchiveDownloader extends DailyArchiveDownloader {

    private static final String BASE = "https://nsearchives.nseindia.com/content/indices/";

    IndexArchiveDownloader(
            @Value("${praman.download.index-dir}") String dir,
            @Value("${praman.download.from:2016-01-01}") LocalDate from,
            @Value("${praman.download.to:#{null}}") LocalDate to,
            @Value("${praman.download.delay-ms:1500}") long delayMs) {
        super("Index archive", dir, from, to, delayMs);
    }

    @Override
    List<ArchiveFile> candidates(LocalDate day) {
        if (!BhavcopyUrls.isWeekday(day)) {
            return List.of();
        }
        String name = fileName(day);
        return List.of(new ArchiveFile(name, URI.create(BASE + name)));
    }

    /** ind_close_all then day, month, four-digit year: 1 Oct 2026 is ind_close_all_01102026.csv. */
    static String fileName(LocalDate d) {
        return String.format("ind_close_all_%02d%02d%04d.csv", d.getDayOfMonth(), d.getMonthValue(), d.getYear());
    }

    @Override
    boolean looksValid(byte[] body) {
        String start = new String(body, 0, Math.min(body.length, 40), StandardCharsets.UTF_8).replace("\uFEFF", "");
        return body.length > 100 && start.startsWith("Index Name");
    }

    @Override
    String expectedContent() {
        return "an index CSV file";
    }
}
