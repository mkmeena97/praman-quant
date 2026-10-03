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

/**
 * Loads every .zip or .csv bhavcopy file in a folder. Runs only when praman.import.dir is set.
 * Each file is its own transaction, so one bad file never half-loads. Failures are listed at the end
 * and make the run fail, so a gap in the history cannot go unnoticed.
 */
@Component
@Order(110) // batch jobs run in order: then import; the config guard (0) always runs before them
@ConditionalOnProperty("praman.import.dir")
class BhavcopyBulkLoad implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BhavcopyBulkLoad.class);

    private final BhavcopyImporter importer;
    private final BatchFailures batchFailures;
    private final String dir;

    BhavcopyBulkLoad(BhavcopyImporter importer, BatchFailures batchFailures,
            @Value("${praman.import.dir}") String dir) {
        this.importer = importer;
        this.batchFailures = batchFailures;
        this.dir = dir;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of(dir))) {
            files = s.filter(Files::isRegularFile).filter(BhavcopyBulkLoad::isBhavcopy).sorted().toList();
        }
        log.info("Importing {} files from {}", files.size(), dir);

        int imported = 0;
        int skipped = 0;
        int flags = 0;
        List<String> failures = new ArrayList<>();
        for (Path file : files) {
            try {
                var result = importer.importFile(file);
                if (result.status() == BhavcopyImporter.Status.IMPORTED) {
                    imported++;
                    flags += result.flags();
                } else {
                    skipped++;
                }
            } catch (RuntimeException e) {
                failures.add(file.getFileName() + ": " + e.getMessage());
                log.warn("Failed {}: {}", file.getFileName(), e.getMessage());
            }
            int done = imported + skipped + failures.size();
            if (done % 100 == 0) {
                log.info("{} of {} files processed", done, files.size());
            }
        }
        log.info("Import finished: {} loaded, {} already loaded, {} failed, {} data-quality flags",
                imported, skipped, failures.size(), flags);
        // Recorded, not thrown: later jobs in this run still go ahead, and the run ends with an error.
        batchFailures.add("price import", failures);
    }

    private static boolean isBhavcopy(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".zip") || n.endsWith(".csv");
    }
}
