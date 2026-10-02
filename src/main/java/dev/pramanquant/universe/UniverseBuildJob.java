package dev.pramanquant.universe;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Command-line job: rebuild the universe. Runs after download (100) and import (110) when they share a run. */
@Component
@Order(120)
@ConditionalOnProperty(name = "praman.universe.build", havingValue = "true")
class UniverseBuildJob implements ApplicationRunner {

    private final UniverseBuilder builder;

    UniverseBuildJob(UniverseBuilder builder) {
        this.builder = builder;
    }

    @Override
    public void run(ApplicationArguments args) {
        builder.rebuildAll();
    }
}
