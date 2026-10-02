package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pramanquant.TestcontainersConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class CorpActionImporterIT {

    @Autowired CorpActionImporter importer;
    @Autowired CorpActionParts parts;
    @Autowired JdbcTemplate jdbc;
    @TempDir Path dir;

    @BeforeEach
    void clean() {
        jdbc.update("delete from corp_action_part");
        jdbc.update("delete from corp_action");
        jdbc.update("delete from pr_file");
    }

    private Path write(String zipName, String bcName, String csv) throws Exception {
        Path p = dir.resolve(zipName);
        Files.write(p, BcFileReaderTest.zip(bcName, csv));
        return p;
    }

    @Test
    void loadsTheRealFileAndReadsThePurposes() throws Exception {
        var r = importer.importFile(write("PR011026.zip", "bc01102026.csv", BcFileReaderTest.fixture()));
        int notUnderstood = parts.rebuild();

        assertThat(r.status()).isEqualTo(CorpActionImporter.Status.IMPORTED);
        assertThat(jdbc.queryForObject("select count(*) from corp_action", Long.class)).isEqualTo(130);
        assertThat(notUnderstood).isZero();
        assertThat(jdbc.queryForObject("""
                select price_factor from corp_action_part
                where symbol = 'BUILDPRO' and series = 'EQ' and kind = 'SPLIT'
                """, java.math.BigDecimal.class)).isEqualByComparingTo("0.2");
    }

    @Test
    void anActionListedOnSeveralDaysIsKeptOnceWithFirstAndLastSeen() throws Exception {
        String header = BcFileReaderTest.fixture().lines().findFirst().orElseThrow() + "\n";
        String row = "EQ,MOLDTKPAC,Mold-Tek Packaging Limited,2026-10-09,,,2026-10-09,,,BONUS 1:1\n";
        importer.importFile(write("PR021026.zip", "bc02102026.csv", header + row));
        importer.importFile(write("PR011026.zip", "bc01102026.csv", header + row)); // loaded out of order

        assertThat(jdbc.queryForMap("select count(*) as n, min(first_seen) as f, max(last_seen) as l from corp_action"))
                .containsEntry("n", 1L)
                .containsEntry("f", java.sql.Date.valueOf(LocalDate.of(2026, 10, 1)))
                .containsEntry("l", java.sql.Date.valueOf(LocalDate.of(2026, 10, 2)));
    }

    @Test
    void sameFileTwiceDoesNothingAndADifferentFileForTheSameDayIsRefused() throws Exception {
        Path real = write("PR011026.zip", "bc01102026.csv", BcFileReaderTest.fixture());
        importer.importFile(real);
        assertThat(importer.importFile(real).status()).isEqualTo(CorpActionImporter.Status.ALREADY_LOADED);

        String header = BcFileReaderTest.fixture().lines().findFirst().orElseThrow() + "\n";
        Path other = dir.resolve("other");
        Files.createDirectories(other);
        Path different = other.resolve("PR011026.zip");
        Files.write(different, BcFileReaderTest.zip("bc01102026.csv", header));
        assertThatThrownBy(() -> importer.importFile(different))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already loaded from a different file");
    }
}
