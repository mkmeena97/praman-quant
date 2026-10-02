package dev.pramanquant.data;

import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Daily equity price files (bhavcopy). Runs only when praman.download.dir is set. */
@Component
@Order(100) // batch jobs run in order: downloads, then imports, then the universe; the config guard (0) first
@ConditionalOnProperty("praman.download.dir")
class BhavcopyDownloader extends DailyArchiveDownloader {

    BhavcopyDownloader(
            @Value("${praman.download.dir}") String dir,
            @Value("${praman.download.from:2016-01-01}") LocalDate from,
            @Value("${praman.download.to:#{null}}") LocalDate to,
            @Value("${praman.download.delay-ms:1500}") long delayMs) {
        super("Bhavcopy", dir, from, to, delayMs);
    }

    @Override
    List<ArchiveFile> candidates(LocalDate day) {
        return BhavcopyUrls.candidates(day).stream().map(c -> new ArchiveFile(c.fileName(), c.url())).toList();
    }
}
