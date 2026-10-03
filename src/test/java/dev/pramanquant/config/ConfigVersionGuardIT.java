package dev.pramanquant.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pramanquant.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(TestcontainersConfig.class)
class ConfigVersionGuardIT {

    @Autowired JdbcClient jdbc;
    @Autowired ConfigHasher hasher;
    @Autowired ConfigVersionGuard guard;
    @Autowired RiskProperties risk;

    @Test
    void startupRecordsBothConfigFilesWithTheirHashes() {
        String stored = jdbc.sql("select sha256 from config_version where name = 'risk' and version = :v")
                .param("v", risk.version()).query(String.class).single();
        assertThat(stored).isEqualTo(hasher.sha256("config/risk.yaml")).hasSize(64);
        assertThat(jdbc.sql("select count(*) from config_version").query(Long.class).single())
                .isGreaterThanOrEqualTo(2);
    }

    @Test
    void sameVersionWithSameHashPasses() {
        guard.check("risk", risk.version(), hasher.sha256("config/risk.yaml"));
    }

    @Test
    void sameVersionWithChangedHashIsRefused() {
        assertThatThrownBy(() -> guard.check("risk", risk.version(), "0".repeat(64)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("version " + risk.version() + " was not bumped");
    }
}
