package dev.pramanquant.filings;

import dev.pramanquant.data.BatchFailures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Loads every downloaded filing file (one folder per kind). Runs only when praman.filings.import-dir is set. */
@Component
@Order(113)  // after the price (110) and index (112) imports
@ConditionalOnProperty("praman.filings.import-dir")
class FilingsBulkLoad implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FilingsBulkLoad.class);

    private final FilingImporter importer;
    private final BatchFailures failures;
    private final Path dir;

    FilingsBulkLoad(FilingImporter importer, BatchFailures failures, @Value("${praman.filings.import-dir}") String dir) {
        this.importer = importer;
        this.failures = failures;
        this.dir = Path.of(dir);
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        for (FilingKind kind : FilingKind.values()) {
            Path folder = dir.resolve(kind.folder());
            if (!Files.isDirectory(folder)) {
                continue;
            }
            List<Path> files;
            try (Stream<Path> s = Files.list(folder)) {
                files = s.filter(p -> FilingChunks.parse(p.getFileName().toString()) != null).sorted().toList();
            }
            int imported = 0;
            int replaced = 0;
            int unchanged = 0;
            long rows = 0;
            List<String> failed = new ArrayList<>();
            for (Path f : files) {
                try {
                    FilingImporter.Result r = importer.importFile(f);
                    switch (r.status()) {
                        case IMPORTED -> imported++;
                        case REPLACED -> replaced++;
                        case UNCHANGED -> unchanged++;
                    }
                    rows += r.rows();
                } catch (RuntimeException e) {
                    failed.add(f.getFileName() + ": " + e.getMessage());
                    log.warn("Filings import failed for {}: {}", f.getFileName(), e.getMessage());
                }
            }
            log.info("Filings import finished ({}): {} files loaded, {} replaced by a newer download, {} unchanged,"
                    + " {} failed; {} rows added", kind.folder(), imported, replaced, unchanged, failed.size(), rows);
            failures.add("filings import (" + kind.folder() + ")", failed);
        }
    }
}
