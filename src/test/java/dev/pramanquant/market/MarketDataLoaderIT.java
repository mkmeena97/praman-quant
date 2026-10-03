package dev.pramanquant.market;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.TestcontainersConfig;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class MarketDataLoaderIT {

    static final LocalDate D1 = LocalDate.of(2024, 1, 1);
    static final LocalDate D2 = LocalDate.of(2024, 1, 2);
    static final LocalDate D3 = LocalDate.of(2024, 1, 3);
    static final LocalDate D4 = LocalDate.of(2024, 1, 4);

    @Autowired MarketDataLoader loader;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void data() {
        for (String t : new String[] {"universe_member", "universe_build", "price_adj", "adj_event", "corp_action_part",
                "corp_action", "pr_file", "dq_flag", "price_raw", "index_daily", "index_file", "import_file"}) {
            jdbc.update("delete from " + t);
        }
        long id = 1;
        for (LocalDate d : new LocalDate[] {D1, D2, D3, D4}) {
            jdbc.update("insert into import_file (id, file_name, sha256, format, trade_date, row_count, flag_count)"
                    + " values (?, ?, ?, 'X', ?, 0, 0)", id, "f" + id, String.valueOf(id).repeat(64), d);
            id++;
        }
        // A 1-for-5 split goes ex on D3
        price(D1, "SPLITCO", "INE001A01011", "500", "0.2", 1);
        price(D2, "SPLITCO", "INE001A01011", "510", "0.2", 2);
        price(D3, "SPLITCO", "INE001A01029", "103", "1", 3);
        price(D4, "SPLITCO", "INE001A01029", "104", "1", 4);
        jdbc.update("insert into adj_event (symbol, ex_date, factor, purposes, status) values ('SPLITCO', ?, 0.2,"
                + " 'FVSPLT FRM RS 10 TO RS 2', 'CONFIRMED')", D3);
        // OLDCO is renamed NEWCO on D3: same ISIN
        price(D1, "OLDCO", "INE002B01011", "50", "1", 1);
        price(D2, "OLDCO", "INE002B01011", "51", "1", 2);
        price(D3, "NEWCO", "INE002B01011", "52", "1", 3);
        price(D4, "NEWCO", "INE002B01011", "53", "1", 4);
        // A dividend listed under two wordings counts once; a demerger known on D2 goes ex on D4
        action("SPLITCO", D4, "INT DIV RS 5", D2, "DIVIDEND", "INTERIM", "5");
        action("SPLITCO", D4, "INTERIM DIVIDEND RS 5", D2, "DIVIDEND", "INTERIM", "5");
        action("NEWCO", D4, "DEMERGER", D2, "DEMERGER", null, null);
        jdbc.update("insert into universe_build (effective_from, rule_version, window_from, window_to, members)"
                + " values (?, 1, ?, ?, 2)", D1, D1, D1);
        jdbc.update("insert into universe_member values (?, 'SPLITCO', 'INE001A01011', 1, 1, 60, 500),"
                + " (?, 'OLDCO', 'INE002B01011', 2, 1, 60, 50)", D1, D1);
        jdbc.update("insert into index_file (id, file_name, sha256, trade_date, row_count, skipped) values (1, 'i', ?, ?, 1, 0)",
                "i".repeat(64), D1);
        jdbc.update("insert into index_daily (trade_date, index_name, close, file_id) values (?, 'Nifty 50', 21000, 1)", D1);
    }

    private void price(LocalDate d, String symbol, String isin, String close, String factor, long fileId) {
        BigDecimal c = new BigDecimal(close);
        BigDecimal f = new BigDecimal(factor);
        jdbc.update("insert into price_raw values (?, ?, 'EQ', ?, ?, ?, ?, ?, ?, ?, 100, ?, 1, ?)",
                d, symbol, isin, c, c.add(BigDecimal.ONE), c.subtract(BigDecimal.ONE), c, c, c,
                c.multiply(BigDecimal.valueOf(100)), fileId);
        jdbc.update("insert into price_adj values (?, ?, ?, ?, ?, ?, ?, ?, ?)", d, symbol, f, c.multiply(f),
                c.add(BigDecimal.ONE).multiply(f), c.subtract(BigDecimal.ONE).multiply(f), c.multiply(f),
                BigDecimal.valueOf(100).divide(f), c.multiply(BigDecimal.valueOf(100)));
    }

    private void action(String symbol, LocalDate ex, String purpose, LocalDate seen, String kind, String label,
            String amount) {
        jdbc.update("insert into corp_action (symbol, series, ex_date, purpose, first_seen, last_seen)"
                + " values (?, 'EQ', ?, ?, ?, ?)", symbol, ex, purpose, seen, ex);
        jdbc.update("insert into corp_action_part (symbol, series, ex_date, purpose, part_no, kind, label, amount)"
                + " values (?, 'EQ', ?, ?, 1, ?, ?, ?)", symbol, ex, purpose, kind, label,
                amount == null ? null : new BigDecimal(amount));
    }

    @Test
    void loadsEverythingTheEngineNeeds() {
        MarketData m = loader.load();
        assertThat(m.calendar().size()).isEqualTo(4);
        assertThat(m.universe(0)).containsExactly("OLDCO", "SPLITCO");
        // the renamed stock is loaded under its new name too, and the rename is known
        assertThat(m.series("NEWCO")).isNotNull();
        assertThat(m.renamesOn(2)).containsExactly(new MarketData.Rename("OLDCO", "NEWCO", 2));
        assertThat(m.splitsOn(2)).singleElement().satisfies(s -> {
            assertThat(s.symbol()).isEqualTo("SPLITCO");
            assertThat(s.factor()).isEqualByComparingTo("0.2");
        });
        assertThat(m.dividendsOn(3)).singleElement().satisfies(d -> assertThat(d.perShare()).isEqualByComparingTo("5"));
        assertThat(m.exitEvents("NEWCO")).containsExactly(new MarketData.ExitEvent("NEWCO", 3, 1, "DEMERGER"));
        assertThat(loader.indexCloses("NIFTY 50")).containsKey(D1);
    }

    @Test
    void pricesAreRawOnTheDayAndAdjustedOnlyAfterTheExDate() {
        MarketData m = loader.load();
        History before = m.viewAt(1).history("SPLITCO").orElseThrow();
        assertThat(before.close(0)).isEqualTo(500.0);
        History after = m.viewAt(3).history("SPLITCO").orElseThrow();
        assertThat(after.close(0)).isEqualTo(100.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(after.lastClose()).isEqualByComparingTo("104");
    }
}
