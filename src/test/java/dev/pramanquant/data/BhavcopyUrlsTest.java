package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class BhavcopyUrlsTest {

    @Test
    void oldFormatNameAndUrlMatchTheRealSampleFile() {
        var c = BhavcopyUrls.oldFormat(LocalDate.of(2024, 6, 5));
        assertThat(c.fileName()).isEqualTo("cm05JUN2024bhav.csv.zip");
        assertThat(c.url().toString()).isEqualTo(
                "https://nsearchives.nseindia.com/content/historical/EQUITIES/2024/JUN/cm05JUN2024bhav.csv.zip");
        assertThat(c.format()).isEqualTo(BhavcopyFormat.OLD_CM);
    }

    @Test
    void newFormatNameMatchesTheRealSampleFile() {
        var c = BhavcopyUrls.udiff(LocalDate.of(2026, 9, 30));
        assertThat(c.fileName()).isEqualTo("BhavCopy_NSE_CM_0_0_0_20260930_F_0000.csv.zip");
        assertThat(c.url().toString()).isEqualTo(
                "https://nsearchives.nseindia.com/content/cm/BhavCopy_NSE_CM_0_0_0_20260930_F_0000.csv.zip");
    }

    @Test
    void weekendsHaveNoCandidates() {
        assertThat(BhavcopyUrls.candidates(LocalDate.of(2026, 10, 3))).isEmpty(); // Saturday
        assertThat(BhavcopyUrls.candidates(LocalDate.of(2026, 10, 4))).isEmpty(); // Sunday
        assertThat(BhavcopyUrls.candidates(LocalDate.of(2026, 10, 2))).hasSize(1); // Friday
    }

    @Test
    void layoutIsChosenByDateOutsideTheOverlap() {
        assertThat(formats(LocalDate.of(2019, 3, 15))).containsExactly(BhavcopyFormat.OLD_CM);
        assertThat(formats(LocalDate.of(2025, 3, 17))).containsExactly(BhavcopyFormat.UDIFF_CM);
    }

    @Test
    void bothLayoutsAreTriedAroundTheSwitchOverPreferredFirst() {
        assertThat(formats(LocalDate.of(2024, 7, 5)))
                .containsExactly(BhavcopyFormat.OLD_CM, BhavcopyFormat.UDIFF_CM);
        assertThat(formats(LocalDate.of(2024, 7, 9)))
                .containsExactly(BhavcopyFormat.UDIFF_CM, BhavcopyFormat.OLD_CM);
    }

    @Test
    void zipCheckRejectsHtmlErrorPages() {
        byte[] html = ("<html>" + "x".repeat(300) + "</html>").getBytes();
        byte[] zip = new byte[300];
        zip[0] = 'P';
        zip[1] = 'K';
        assertThat(BhavcopyDownloader.looksLikeZip(html)).isFalse();
        assertThat(BhavcopyDownloader.looksLikeZip(zip)).isTrue();
        assertThat(BhavcopyDownloader.looksLikeZip(new byte[] {'P', 'K'})).isFalse();
    }

    private static List<BhavcopyFormat> formats(LocalDate d) {
        return BhavcopyUrls.candidates(d).stream().map(BhavcopyUrls.Candidate::format).toList();
    }
}
