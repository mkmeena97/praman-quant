package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class ManualCorpActionsTest {

    private static List<ManualCorpActions.Entry> read(String text) throws IOException {
        return ManualCorpActions.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static final String HEAD = "# comment\nsymbol,ex_date,purpose,source\n";

    @Test
    void theShippedFileIsValid() throws IOException {
        try (InputStream in = ManualCorpActions.class.getResourceAsStream(ManualCorpActions.RESOURCE)) {
            List<ManualCorpActions.Entry> entries = ManualCorpActions.read(in);
            assertThat(entries).extracting(ManualCorpActions.Entry::symbol).contains("SHRIRAMFIN", "CONCOR");
        }
    }

    @Test
    void readsALineWhoseSourceHasCommas() throws IOException {
        var e = read(HEAD + "shriramfin,2025-01-10,FV SPLIT FROM RS 10 TO RS 2,Company announcement, 10 Jan 2025\n");
        assertThat(e).singleElement().satisfies(x -> {
            assertThat(x.symbol()).isEqualTo("SHRIRAMFIN");
            assertThat(x.exDate()).isEqualTo(LocalDate.of(2025, 1, 10));
            assertThat(x.source()).isEqualTo("Company announcement, 10 Jan 2025");
        });
    }

    @Test
    void refusesAnythingThatCouldQuietlyChangeAnAdjustment() {
        assertThatThrownBy(() -> read("symbol,date,purpose\n")).hasMessageContaining("line 1: expected the header");
        assertThatThrownBy(() -> read(HEAD + "ABC,10-01-2025,BONUS 1:1,announcement on NSE\n"))
                .hasMessageContaining("line 3: ex_date must be yyyy-mm-dd");
        assertThatThrownBy(() -> read(HEAD + "ABC,2025-01-10,FV SPLT FRM RS 10/- TO RS,announcement on NSE\n"))
                .hasMessageContaining("gives no split, bonus or consolidation factor");
        assertThatThrownBy(() -> read(HEAD + "ABC,2025-01-10,BONUS 1:1,trust me\n"))
                .hasMessageContaining("source");
        assertThatThrownBy(() -> read(HEAD + "ABC,2025-01-10,BONUS 1:1\n")).hasMessageContaining("4 fields");
        String line = "ABC,2025-01-10,BONUS 1:1,announcement on NSE\n";
        assertThatThrownBy(() -> read(HEAD + line + line)).hasMessageContaining("line 4: duplicate entry");
    }
}
