package dev.pramanquant.data;

import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Batch jobs (download, bulk load) are one-shot command-line runs. After a successful job the application
 * context would otherwise stay open and the process would never end, so the job closes it and exits.
 * A failed job throws instead, which already ends the process with a non-zero exit code.
 */
final class BatchExit {

    /** Order after the config guard (order 0), which must always run first. */
    static final int RUN_ORDER = 100;

    private BatchExit() {}

    static void finishSuccessfully(ConfigurableApplicationContext context) {
        System.exit(SpringApplication.exit(context, () -> 0));
    }
}
