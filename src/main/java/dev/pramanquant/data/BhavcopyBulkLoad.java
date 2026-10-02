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
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Loads every .zip or .csv bhavcopy file in a folder. Runs only when praman.import.dir is set.
 * Each file is its own transaction, so one bad file never half-loads. Failures are listed at the end
 * and make the run fail, so a gap in the history cannot go unnoticed.
 */
@Component
@Order(BatchExit.RUN_ORDER)
@ConditionalOnProperty("praman.import.dir")
class BhavcopyBulkLoad implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BhavcopyBulkLoad.class);

    private final BhavcopyImporter importer;
    private final String dir;
    private final ConfigurableApplicationContext context;

    BhavcopyBulkLoad(BhavcopyImporter importer, @Value("${praman.import.dir}") String dir,
            ConfigurableApplicationContext context) {
        this.importer = importer;
        this.dir = dir;
        this.context = context;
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
        if (!failures.isEmpty()) {
            throw new IllegalStateException(failures.size() + " files failed:\n"
                    + String.join("\n", failures.stream().limit(25).toList()));
        }
        BatchExit.finishSuccessfully(context);
    }

    private static boolean isBhavcopy(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".zip") || n.endsWith(".csv");
    }
}
