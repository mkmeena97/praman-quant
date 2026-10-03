package dev.pramanquant.data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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
 * Loads every PR archive (PRddmmyy.zip) in a folder, then re-reads all stored purposes with the current
 * parser. Runs only when praman.import.pr-dir is set. Each file is its own transaction; failures are listed
 * at the end and make the run fail (after the other jobs), so a gap cannot go unnoticed.
 */
@Component
@Order(115) // after the price import (110), before the universe build (120)
@ConditionalOnProperty("praman.import.pr-dir")
class CorpActionBulkLoad implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CorpActionBulkLoad.class);

    private final CorpActionImporter importer;
    private final CorpActionParts parts;
    private final ManualCorpActions manual;
    private final BatchFailures batchFailures;
    private final String dir;

    CorpActionBulkLoad(CorpActionImporter importer, CorpActionParts parts, ManualCorpActions manual,
            BatchFailures batchFailures,
            @Value("${praman.import.pr-dir}") String dir) {
        this.importer = importer;
        this.parts = parts;
        this.manual = manual;
        this.batchFailures = batchFailures;
        this.dir = dir;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of(dir))) {
            files = s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).matches("pr\\d{6}\\.zip"))
                    .sorted().toList();
        }
        log.info("CorpAction import: {} PR archives in {}", files.size(), dir);
        Map<String, String> knownBad = knownBadFiles();
        int knownBadSkipped = 0;
        int imported = 0;
        int skipped = 0;
        List<String> failures = new ArrayList<>();
        for (Path file : files) {
            String reason = knownBad.get(file.getFileName().toString().toUpperCase(Locale.ROOT));
            if (reason != null) {
                knownBadSkipped++;
                log.info("CorpAction import: skipping known bad file {}: {}", file.getFileName(), reason);
                continue;
            }
            try {
                if (importer.importFile(file).status() == CorpActionImporter.Status.IMPORTED) {
                    imported++;
                } else {
                    skipped++;
                }
            } catch (RuntimeException e) {
                failures.add(file.getFileName() + ": " + e.getMessage());
                log.warn("Failed {}: {}", file.getFileName(), e.getMessage());
            }
            int done = imported + skipped + failures.size();
            if (done % 250 == 0) {
                log.info("CorpAction import: {} of {} files processed", done, files.size());
            }
        }
        log.info("CorpAction import finished: {} loaded, {} already loaded, {} known bad skipped, {} failed",
                imported, skipped, knownBadSkipped, failures.size());
        try {
            manual.reload();
        } catch (RuntimeException e) {
            failures.add(e.getMessage());
            log.warn("Manual corporate actions not loaded: {}", e.getMessage());
        }
        parts.rebuild();
        // Recorded, not thrown: later jobs in this run still go ahead, and the run ends with an error.
        batchFailures.add("corporate-action import", failures);
    }

    /** File name (upper case) to reason, from data/known-bad-pr-files.txt. */
    static Map<String, String> knownBadFiles() throws IOException {
        Map<String, String> out = new TreeMap<>();
        var in = CorpActionBulkLoad.class.getResourceAsStream("/data/known-bad-pr-files.txt");
        if (in == null) {
            return out;
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String t = line.strip();
                if (t.isEmpty() || t.startsWith("#")) {
                    continue;
                }
                String[] parts = t.split("\\s+", 2);
                out.put(parts[0].toUpperCase(Locale.ROOT), parts.length > 1 ? parts[1] : "no reason given");
            }
        }
        return out;
    }
}
