package dev.pramanquant.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ConfigHasherTest {

    private final ConfigHasher hasher = new ConfigHasher();

    @Test
    void matchesKnownSha256() {
        // SHA-256("abc") from the FIPS 180-2 test vectors
        assertThat(hasher.sha256("hash/abc.txt"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void riskAndCostFilesHashToDifferentValues() {
        assertThat(hasher.sha256("config/risk.yaml")).isNotEqualTo(hasher.sha256("config/costs.yaml"));
    }
}
