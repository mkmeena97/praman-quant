package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class IndexFileReaderTest {

    static final String NAME = "ind_close_all_01102026.csv";

    /** The real NSE index closing file for 1 Oct 2026. */
    static String fixture() throws IOException {
        try (InputStream in = IndexFileReaderTest.class.getResourceAsStream("/nse/" + NAME)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static IndexFileReader.IndexFile read(String name, String csv) {
        return IndexFileReader.read(name, csv.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readsTheRealFile() throws IOException {
        var f = read(NAME, fixture());

        assertThat(f.tradeDate()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(f.rows()).hasSize(167);
        var nifty = f.rows().stream().filter(r -> r.name().equals("Nifty 50")).findFirst().orElseThrow();
        assertThat(nifty.close()).isEqualByComparingTo("22421.95");
        assertThat(nifty.changePct()).isEqualByComparingTo("-0.88"); // published as "-.88"
        assertThat(nifty.volume()).isEqualTo(451303049L);
        var vix = f.rows().stream().filter(r -> r.name().equals("India VIX")).findFirst().orElseThrow();
        assertThat(vix.high()).isEqualByComparingTo("15.6875");
        assertThat(vix.volume()).isNull(); // "-" means not published
        var nbfc = f.rows().stream().filter(r -> r.name().equals("Nifty NBFC")).findFirst().orElseThrow();
        assertThat(nbfc.open()).isNull();
        assertThat(nbfc.close()).isEqualByComparingTo("52844.58");
    }

    @Test
    void refusesAnUnknownHeaderADateMismatchAndJunkNumbers() throws IOException {
        String good = fixture();
        assertThatThrownBy(() -> read(NAME, "Index,Close\nNifty 50,1\n"))
                .isInstanceOf(BhavcopyParseException.class).hasMessageContaining("unknown index-file header");
        assertThatThrownBy(() -> read("ind_close_all_02102026.csv", good))
                .hasMessageContaining("file name says 2026-10-02");
        assertThatThrownBy(() -> read(NAME, good.replace("22421.95", "22,421.95")))
                .hasMessageContaining("columns");
        assertThatThrownBy(() -> read(NAME, good.replace("22421.95", "n/a")))
                .hasMessageContaining("not a plain number");
    }

    @Test
    void acceptsAMonthFirstDateOnlyWhenItIsTheFileDate() throws IOException {
        // As published in ind_close_all_06042023.csv
        String april = "Index Name,Index Date,Open Index Value,High Index Value,Low Index Value,Closing Index Value,"
                + "Points Change,Change(%),Volume,Turnover (Rs. Cr.),P/E,P/B,Div Yield\n"
                + "Nifty 50,04-06-2023,17533.85,17638.7,17502.85,17599.15,42.1,0.24,242708337,23543.21,20.72,4.12,1.41\n";
        var f = read("ind_close_all_06042023.csv", april);
        assertThat(f.tradeDate()).isEqualTo(LocalDate.of(2023, 4, 6));
        assertThat(f.rows().get(0).close()).isEqualByComparingTo("17599.15");
        // Under any other name neither reading fits, so the file is refused
        assertThatThrownBy(() -> read("ind_close_all_07042023.csv", april))
                .hasMessageContaining("file name says 2023-04-07");
    }

    @Test
    void refusesADuplicateIndex() throws IOException {
        String dup = fixture() + "Nifty 50,01-10-2026,1,1,1,1,0,0,-,-,-,-,-\n";
        assertThatThrownBy(() -> read(NAME, dup)).hasMessageContaining("duplicate index Nifty 50");
    }

    @Test
    void indexFileNamesUseDayMonthAndFourDigitYear() {
        assertThat(IndexArchiveDownloader.fileName(LocalDate.of(2016, 1, 4))).isEqualTo("ind_close_all_04012016.csv");
    }
}
