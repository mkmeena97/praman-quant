package dev.pramanquant.filings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pramanquant.TestcontainersConfig;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class FilingImporterIT {

    @Autowired FilingImporter importer;
    @Autowired JdbcTemplate jdbc;
    @TempDir Path dir;

    @BeforeEach
    void clean() {
        jdbc.update("delete from filing_file");
    }

    @Test
    void anAnnouncementListIsStoredAsSentAndReadThroughTheView() throws Exception {
        Path f = write("announcements_2026-10-03_2026-10-03.json", """
                [{"symbol":"TCS","sm_name":"Tata Consultancy","desc":"Financial Result Updates",
                  "an_dt":"03-Oct-2026 19:20:50","attchmntText":"Results for Q2","attchmntFile":"https://x/y.pdf"},
                 {"symbol":"ABC","desc":"Updates","an_dt":"03-Oct-2026 10:00:00"}]""");
        assertThat(importer.importFile(f)).isEqualTo(new FilingImporter.Result(FilingImporter.Status.IMPORTED, 2));
        assertThat(importer.importFile(f).status()).isEqualTo(FilingImporter.Status.UNCHANGED);
        var row = jdbc.queryForMap("select * from filing_announcement where symbol = 'TCS'");
        assertThat(row.get("category")).isEqualTo("Financial Result Updates");
        assertThat(((java.sql.Timestamp) row.get("published_at")).toLocalDateTime())
                .isEqualTo(LocalDateTime.of(2026, 10, 3, 19, 20, 50));
    }

    @Test
    void aRefetchedFileReplacesItsRows() throws Exception {
        String name = "insider_2026-10-02_2026-10-08.json";
        Path f = write(name, "{\"data\":[{\"symbol\":\"XYZ\",\"secVal\":\"25,50,000.50\",\"tdpTransactionType\":\"Buy\"}]}");
        importer.importFile(f);
        write(name, "{\"data\":[{\"symbol\":\"XYZ\",\"secVal\":\"25,50,000.50\",\"tdpTransactionType\":\"Buy\"},"
                + "{\"symbol\":\"PQR\",\"secVal\":\"100\",\"tdpTransactionType\":\"Sell\"}]}");
        assertThat(importer.importFile(f)).isEqualTo(new FilingImporter.Result(FilingImporter.Status.REPLACED, 2));
        assertThat(jdbc.queryForObject("select count(*) from filing_raw", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select value_rs from filing_insider_trade where symbol = 'XYZ'",
                BigDecimal.class)).isEqualByComparingTo("2550000.50");
    }

    @Test
    void anAnswerWithoutAListIsRefusedNotStoredAsEmpty() throws Exception {
        Path f = write("results_2026-10-02_2026-10-08.json", "{\"error\":\"Resource not found\"}");
        assertThatThrownBy(() -> importer.importFile(f)).hasMessageContaining("no list found")
                .hasMessageContaining("error");
        assertThat(jdbc.queryForObject("select count(*) from filing_file", Integer.class)).isZero();
    }

    private Path write(String name, String content) throws Exception {
        Path p = dir.resolve(name);
        Files.writeString(p, content);
        return p;
    }
}
