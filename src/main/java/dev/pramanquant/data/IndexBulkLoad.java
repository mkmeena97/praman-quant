package dev.pramanquant.data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Loads every index closing file in a folder. Runs only when praman.import.index-dir is set. */
@Component
@Order(112) // after the price import (110), before corporate actions (115)
@ConditionalOnProperty("praman.import.index-dir")
class IndexBulkLoad implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(IndexBulkLoad.class);

    private final IndexImporter importer;
    private final BatchFailures batchFailures;
    private final String dir;

    IndexBulkLoad(IndexImporter importer, BatchFailures batchFailures, @Value("${praman.import.index-dir}") String dir) {
        this.importer = importer;
        this.batchFailures = batchFailures;
        this.dir = dir;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of(dir))) {
            files = s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).matches("ind_close_all_\\d{8}\\.csv"))
                    .sorted().toList();
        }
        log.info("Index import: {} files in {}", files.size(), dir);
        int imported = 0;
        int skipped = 0;
        List<String> failures = new ArrayList<>();
        for (Path file : files) {
            try {
                if (importer.importFile(file).status() == IndexImporter.Status.IMPORTED) {
                    imported++;
                } else {
                    skipped++;
                }
            } catch (RuntimeException e) {
                failures.add(file.getFileName() + ": " + e.getMessage());
                log.warn("Failed {}: {}", file.getFileName(), e.getMessage());
            }
            int done = imported + skipped + failures.size();
            if (done % 500 == 0) {
                log.info("Index import: {} of {} files processed", done, files.size());
            }
        }
        log.info("Index import finished: {} loaded, {} already loaded, {} failed", imported, skipped, failures.size());
        batchFailures.add("index import", failures);
    }
}
