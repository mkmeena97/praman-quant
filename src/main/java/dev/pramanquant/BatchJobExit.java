package dev.pramanquant;

import dev.pramanquant.data.BatchFailures;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Batch jobs (download, import, universe build) are one-shot command-line runs, and several can run in one go.
 * This runs after all of them and ends the process; without it the application context would stay open and
 * the run would never finish. Files that failed in any job are listed here and the run ends with exit code 1;
 * a job that cannot run at all throws, which also ends the run with an error.
 * A normal (non-batch) start sets none of these properties and is left running.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class BatchJobExit implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BatchJobExit.class);

    static final List<String> JOB_PROPERTIES =
            List.of("praman.download.dir", "praman.download.pr-dir", "praman.download.index-dir",
                    "praman.import.dir", "praman.import.pr-dir", "praman.import.index-dir",
                    "praman.adjust.build", "praman.universe.build", "praman.backtest.run",
                    "praman.validate.run", "praman.filings.download-dir", "praman.filings.import-dir",
                    "praman.paper.run");

    private final Environment env;
    private final ConfigurableApplicationContext context;
    private final BatchFailures failures;

    BatchJobExit(Environment env, ConfigurableApplicationContext context, BatchFailures failures) {
        this.env = env;
        this.context = context;
        this.failures = failures;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (JOB_PROPERTIES.stream().anyMatch(env::containsProperty)) {
            List<String> failed = failures.all();
            if (!failed.isEmpty()) {
                log.error("{} files failed:\n{}", failed.size(), String.join("\n", failed.stream().limit(40).toList()));
            }
            int code = failed.isEmpty() ? 0 : 1;
            System.exit(SpringApplication.exit(context, () -> code));
        }
    }
}
