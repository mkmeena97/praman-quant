package dev.pramanquant;

import java.util.List;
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
 * the run would never finish. A failed job throws instead, which already ends the run with an error.
 * A normal (non-batch) start sets none of these properties and is left running.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class BatchJobExit implements ApplicationRunner {

    static final List<String> JOB_PROPERTIES =
            List.of("praman.download.dir", "praman.download.pr-dir", "praman.import.dir", "praman.import.pr-dir",
                    "praman.universe.build");

    private final Environment env;
    private final ConfigurableApplicationContext context;

    BatchJobExit(Environment env, ConfigurableApplicationContext context) {
        this.env = env;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (JOB_PROPERTIES.stream().anyMatch(env::containsProperty)) {
            System.exit(SpringApplication.exit(context, () -> 0));
        }
    }
}
