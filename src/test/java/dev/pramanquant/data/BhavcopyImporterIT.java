package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pramanquant.TestcontainersConfig;
import dev.pramanquant.data.BhavcopyImporter.ImportResult;
import dev.pramanquant.data.BhavcopyImporter.Status;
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
class BhavcopyImporterIT {

    @Autowired BhavcopyImporter importer;
    @Autowired JdbcTemplate jdbc;

    private Path oldFile;
    private Path newFile;

    @BeforeEach
    void clean() throws Exception {
        jdbc.update("delete from dq_flag");
        jdbc.update("delete from price_raw");
        jdbc.update("delete from import_file");
        oldFile = Path.of(getClass().getResource("/nse/" + BhavcopyParserTest.OLD_NAME).toURI());
        newFile = Path.of(getClass().getResource("/nse/" + BhavcopyParserTest.NEW_NAME).toURI());
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }

    @Test
    void loadsBothLayoutsAndRecordsTheFlags() {
        ImportResult a = importer.importFile(oldFile);
        ImportResult b = importer.importFile(newFile);

        assertThat(a).extracting(ImportResult::status, ImportResult::rows, ImportResult::flags)
                .containsExactly(Status.IMPORTED, 8, 0);
        assertThat(b).extracting(ImportResult::status, ImportResult::rows, ImportResult::flags)
                .containsExactly(Status.IMPORTED, 7, 2);
        assertThat(count("price_raw")).isEqualTo(15);
        assertThat(count("import_file")).isEqualTo(2);
        assertThat(count("dq_flag")).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "select close from price_raw where symbol = 'PTCIL' and series = 'EQ'", java.math.BigDecimal.class))
                .isEqualByComparingTo("9871.20");
        assertThat(jdbc.queryForList("select symbol from dq_flag order by symbol", String.class))
                .containsExactly("ADROITIND", "EBGNG");
    }

    @Test
    void oneSymbolInTwoSeriesIsStoredTwice() {
        importer.importFile(newFile);
        assertThat(jdbc.queryForObject("select count(*) from price_raw where symbol = 'EBGNG'", Long.class))
                .isEqualTo(2);
    }

    @Test
    void loadingTheSameFileTwiceChangesNothing() {
        importer.importFile(oldFile);
        ImportResult again = importer.importFile(oldFile);

        assertThat(again.status()).isEqualTo(Status.ALREADY_LOADED);
        assertThat(count("price_raw")).isEqualTo(8);
        assertThat(count("import_file")).isEqualTo(1);
    }

    @Test
    void aDifferentFileForALoadedDateIsRefusedAndRawDataStaysAsItWas(@TempDir Path dir) throws Exception {
        importer.importFile(oldFile);
        Path changed = dir.resolve(BhavcopyParserTest.OLD_NAME);
        Files.writeString(changed, Files.readString(oldFile).replace(",139071,", ",139072,"), StandardCharsets.UTF_8);

        assertThatThrownBy(() -> importer.importFile(changed))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already loaded from a different file");
        assertThat(jdbc.queryForObject(
                "select traded_qty from price_raw where symbol = '20MICRONS'", Long.class)).isEqualTo(139071L);
    }

    @Test
    void aBadFileLoadsNothing(@TempDir Path dir) throws Exception {
        Path bad = dir.resolve("cm04JUN2024bhav.csv"); // name says 4 June, rows say 5 June
        Files.copy(oldFile, bad);

        assertThatThrownBy(() -> importer.importFile(bad)).isInstanceOf(BhavcopyParseException.class);
        assertThat(count("price_raw")).isZero();
        assertThat(count("import_file")).isZero();
    }
}
