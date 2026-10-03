package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pramanquant.TestcontainersConfig;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class IndexImporterIT {

    @Autowired IndexImporter importer;
    @Autowired JdbcTemplate jdbc;
    @TempDir Path dir;

    @BeforeEach
    void clean() {
        jdbc.update("delete from index_daily");
        jdbc.update("delete from index_file");
    }

    @Test
    void loadsTheRealFileOnceAndRefusesADifferentOneForTheSameDay() throws Exception {
        Path real = dir.resolve(IndexFileReaderTest.NAME);
        Files.writeString(real, IndexFileReaderTest.fixture(), StandardCharsets.UTF_8);

        assertThat(importer.importFile(real).status()).isEqualTo(IndexImporter.Status.IMPORTED);
        assertThat(importer.importFile(real).status()).isEqualTo(IndexImporter.Status.ALREADY_LOADED);
        assertThat(jdbc.queryForObject("select count(*) from index_daily", Long.class)).isEqualTo(167);
        assertThat(jdbc.queryForObject(
                "select close from index_daily where lower(index_name) = 'nifty 50'", java.math.BigDecimal.class))
                .isEqualByComparingTo("22421.95");

        Path other = dir.resolve("other");
        Files.createDirectories(other);
        Path changed = other.resolve(IndexFileReaderTest.NAME);
        Files.writeString(changed, IndexFileReaderTest.fixture().replace("22421.95", "22421.90"), StandardCharsets.UTF_8);
        assertThatThrownBy(() -> importer.importFile(changed))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already loaded from a different file");
    }
}
