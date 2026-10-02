package dev.pramanquant;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/** Fails the build if any module reaches into another module's internals. */
class ModularityTest {

    @Test
    void moduleBoundariesAreRespected() {
        ApplicationModules.of(PramanQuantApplication.class).verify();
    }
}
