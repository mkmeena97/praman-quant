package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class BcFileReaderTest {

    /** The real corporate-action file from NSE's PR archive for 1 Oct 2026. */
    static String fixture() throws IOException {
        try (InputStream in = BcFileReaderTest.class.getResourceAsStream("/nse/bc01102026.csv")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static byte[] zip(String entryName, String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry("readme.txt"));
            out.write("other files live here too".getBytes(StandardCharsets.UTF_8));
            out.putNextEntry(new ZipEntry(entryName));
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    @Test
    void readsTheRealFile() throws IOException {
        var f = BcFileReader.read("PR011026.zip", zip("bc01102026.csv", fixture()));

        assertThat(f.fileDate()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(f.rows()).hasSize(130);
        assertThat(f.skipped()).isEqualTo(9); // treasury bills and state bonds have no ex-date
        assertThat(f.rows()).anySatisfy(r -> {
            assertThat(r.symbol()).isEqualTo("BUILDPRO");
            assertThat(r.series()).isEqualTo("EQ");
            assertThat(r.exDate()).isEqualTo(LocalDate.of(2026, 10, 8));
            assertThat(r.purpose()).isEqualTo("FVSPLT FRM RS 10 TO RS 2");
        });
        assertThat(f.sha256()).hasSize(64);
    }

    @Test
    void honoursQuotedCommasAndOlderDateStyle() {
        String csv = String.join(",", BcFileReader.HEADER) + "\n"
                + "EQ,ABC,\"ABC, INDIA LTD\",05-Jan-2016,,,04-JAN-2016,,,BONUS 1:1\n";
        var f = BcFileReader.parse("PR040116.zip", LocalDate.of(2016, 1, 4), csv, "x");

        assertThat(f.rows()).singleElement().satisfies(r -> {
            assertThat(r.security()).isEqualTo("ABC, INDIA LTD");
            assertThat(r.exDate()).isEqualTo(LocalDate.of(2016, 1, 4));
            assertThat(r.recordDate()).isEqualTo(LocalDate.of(2016, 1, 5));
        });
    }

    @Test
    void refusesAnUnknownHeader() {
        assertThatThrownBy(() -> BcFileReader.parse("PR011026.zip", LocalDate.of(2026, 10, 1),
                "SYMBOL,PURPOSE\nABC,BONUS 1:1\n", "x"))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("unknown corporate-action header");
    }

    @Test
    void refusesAWrongColumnCountAndAnUnreadableDate() {
        String header = String.join(",", BcFileReader.HEADER) + "\n";
        assertThatThrownBy(() -> BcFileReader.parse("PR011026.zip", LocalDate.of(2026, 10, 1),
                header + "EQ,ABC,ABC LTD,2026-10-01,,,2026-10-01,,BONUS 1:1\n", "x"))
                .hasMessageContaining("expected 10 columns");
        assertThatThrownBy(() -> BcFileReader.parse("PR011026.zip", LocalDate.of(2026, 10, 1),
                header + "EQ,ABC,ABC LTD,2026-10-01,,,1/10/2026,,,BONUS 1:1\n", "x"))
                .hasMessageContaining("unreadable date");
    }

    @Test
    void refusesAnArchiveWithoutACorporateActionFileOrForAnotherDay() throws IOException {
        assertThatThrownBy(() -> BcFileReader.read("PR011026.zip", zip("pr01102026.csv", "x")))
                .hasMessageContaining("no corporate-action file");
        assertThatThrownBy(() -> BcFileReader.read("PR021026.zip", zip("bc01102026.csv", fixture())))
                .hasMessageContaining("which is for 2026-10-01");
    }

    @Test
    void prArchiveNamesUseDayMonthAndTwoDigitYear() {
        assertThat(PrArchiveDownloader.fileName(LocalDate.of(2026, 10, 1))).isEqualTo("PR011026.zip");
        assertThat(PrArchiveDownloader.fileName(LocalDate.of(2016, 1, 4))).isEqualTo("PR040116.zip");
    }

    // ---- variants found in the 2016-2026 history

    @Test
    void readsDayFirstSlashDatesAndBlankSpaceFields() {
        String csv = String.join(",", BcFileReader.HEADER) + "\n"
                + "BE,KOTHARIPRO,Kothari Products Ltd.,06/01/2016, , ,05/01/2016, , ,BONUS 1:2\n";
        var f = BcFileReader.parse("PR010116.zip", LocalDate.of(2016, 1, 1), csv, "x");

        assertThat(f.rows()).singleElement().satisfies(r -> {
            assertThat(r.exDate()).isEqualTo(LocalDate.of(2016, 1, 5));
            assertThat(r.recordDate()).isEqualTo(LocalDate.of(2016, 1, 6));
        });
    }

    @Test
    void skipsDebtPaymentsWithoutASeriesButRefusesAnythingElse() {
        String header = String.join(",", BcFileReader.HEADER) + "\n";
        var f = BcFileReader.parse("PR051225.zip", LocalDate.of(2025, 12, 5), header
                + ",931SFIL26A,SeReNCD8.75%SrVICI&II,2025-12-10,,,2025-12-10,,,INTEREST PAYMENT\n"
                + "UA,931SFIL26A,SeReNCD8.75%SrVICI&II,2025-12-10,,,2025-12-10,,,INTEREST PAYMENT\n", "x");
        assertThat(f.rows()).hasSize(1);
        assertThat(f.skipped()).isEqualTo(1);

        assertThatThrownBy(() -> BcFileReader.parse("PR051225.zip", LocalDate.of(2025, 12, 5), header
                + ",ABC,ABC LTD,2025-12-10,,,2025-12-10,,,BONUS 1:1\n", "x"))
                .hasMessageContaining("series is empty on a row that is not a debt payment");
    }

    @Test
    void anEmptyFileMeansNoActionsThatDay() {
        assertThat(BcFileReader.parse("PR100122.zip", LocalDate.of(2022, 1, 10), "\n", "x").rows()).isEmpty();
    }

    @Test
    void theKnownBadListNamesItsFilesWithAReason() throws IOException {
        assertThat(CorpActionBulkLoad.knownBadFiles())
                .hasEntrySatisfying("PR020118.ZIP", reason -> assertThat(reason).contains("2 Jan 2019"));
    }

    @Test
    void gluesBackAPurposeThatContainsACommaAndReadsDashDates() {
        String csv = String.join(",", BcFileReader.HEADER) + "\n"
                + "BE,TCS,TATA CONSULTANCY SERV LTD,18/10/2019, , ,17/10/2019, , ,INT DIV-RS 5, SPL DIV-RS\n"
                + "BE,DISHMAN,DISHMAN PHARMA & CHEM LTD,03-05-2016, , ,02-05-2016, , ,BONUS 1:1\n";
        var f = BcFileReader.parse("PR111019.zip", LocalDate.of(2019, 10, 11), csv, "x");

        assertThat(f.rows()).extracting(BcFileReader.Row::purpose)
                .containsExactly("INT DIV-RS 5, SPL DIV-RS", "BONUS 1:1");
        assertThat(f.rows().get(1).exDate()).isEqualTo(LocalDate.of(2016, 5, 2));
    }

    @Test
    void skipsOtherSpellingsOfDebtPaymentsWithoutASeries() {
        String csv = String.join(",", BcFileReader.HEADER) + "\n"
                + ",1035UCL26,Sec Re NCD 10.35% Sr III,2025-11-12,,,2025-11-12,,,INT PYMNT/PART REDEMPTON\n";
        assertThat(BcFileReader.parse("PR111125.zip", LocalDate.of(2025, 11, 11), csv, "x").skipped()).isEqualTo(1);
    }
}
