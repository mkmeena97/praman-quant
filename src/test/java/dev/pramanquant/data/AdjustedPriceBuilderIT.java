package dev.pramanquant.data;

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
class AdjustedPriceBuilderIT {

    private static final LocalDate D2 = LocalDate.of(2024, 1, 2);
    private static final LocalDate D3 = LocalDate.of(2024, 1, 3);
    private static final LocalDate EX = LocalDate.of(2024, 1, 4);

    @Autowired AdjustedPriceBuilder builder;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void data() {
        for (String t : new String[] {"price_adj", "adj_event", "corp_action_part", "corp_action", "pr_file",
                "dq_flag", "price_raw", "import_file"}) {
            jdbc.update("delete from " + t);
        }
        jdbc.update("insert into pr_file (file_name, sha256, file_date, bc_rows, bc_skipped) values ('a', ?, ?, 0, 0)",
                "a".repeat(64), LocalDate.of(2024, 1, 1));
        long id = 1;
        for (LocalDate d : new LocalDate[] {D2, D3, EX}) {
            jdbc.update("insert into import_file (id, file_name, sha256, format, trade_date, row_count, flag_count)"
                    + " values (?, ?, ?, 'X', ?, 0, 0)", id, "f" + id, String.valueOf(id).repeat(64), d);
            id++;
        }
        action("SPLITCO", "FVSPLT FRM RS 10 TO RS 2", "SPLIT", "0.2");
        action("SPLITCO", "FV SPLIT RS 10 TO RS 2", "SPLIT", "0.2"); // same event, second wording
        action("NOMOVE", "FVSPLT FRM RS 10 TO RS 2", "SPLIT", "0.2");
        price(D2, "SPLITCO", "500", 1);
        price(D3, "SPLITCO", "510", 2);
        price(EX, "SPLITCO", "103", 3);  // fell by the split ratio: confirmed
        price(D3, "NOMOVE", "500", 2);
        price(EX, "NOMOVE", "505", 3);   // did not move: the record is not applied
    }

    private void action(String symbol, String purpose, String kind, String factor) {
        jdbc.update("insert into corp_action values (?, 'EQ', ?, ?, null, null, ?, ?)",
                symbol, EX, purpose, LocalDate.of(2024, 1, 1), EX);
        jdbc.update("insert into corp_action_part (symbol, series, ex_date, purpose, part_no, kind, price_factor)"
                + " values (?, 'EQ', ?, ?, 1, ?, ?)", symbol, EX, purpose, kind, new BigDecimal(factor));
    }

    private void price(LocalDate d, String symbol, String close, long fileId) {
        BigDecimal c = new BigDecimal(close);
        jdbc.update("insert into price_raw values (?, ?, 'EQ', 'I', ?, ?, ?, ?, ?, ?, 100, ?, 1, ?)",
                d, symbol, c, c, c, c, c, c, c.multiply(BigDecimal.valueOf(100)), fileId);
    }

    private BigDecimal adjClose(String symbol, LocalDate d) {
        return jdbc.queryForObject("select close from price_adj where symbol = ? and trade_date = ?",
                BigDecimal.class, symbol, d);
    }

    @Test
    void appliesConfirmedEventsBackwardsAndLeavesRawPricesAlone() {
        var result = builder.rebuild();

        assertThat(result.eventsByStatus()).containsEntry("CONFIRMED", 1L).containsEntry("NOT_CONFIRMED", 1L);
        assertThat(adjClose("SPLITCO", D2)).isEqualByComparingTo("100");   // 500 x 0.2
        assertThat(adjClose("SPLITCO", D3)).isEqualByComparingTo("102");   // 510 x 0.2
        assertThat(adjClose("SPLITCO", EX)).isEqualByComparingTo("103");   // on and after the ex-date: unchanged
        assertThat(jdbc.queryForObject("select traded_qty from price_adj where symbol = 'SPLITCO' and trade_date = ?",
                BigDecimal.class, D2)).isEqualByComparingTo("500");          // 100 shares then = 500 shares now
        assertThat(adjClose("NOMOVE", D3)).isEqualByComparingTo("500");     // unconfirmed record not applied
        assertThat(jdbc.queryForObject("select close from price_raw where symbol = 'SPLITCO' and trade_date = ?",
                BigDecimal.class, D2)).isEqualByComparingTo("500");          // raw untouched
    }

    @Test
    void rebuildingGivesTheSameResult() {
        builder.rebuild();
        builder.rebuild();
        assertThat(jdbc.queryForObject("select count(*) from price_adj", Long.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("select count(*) from adj_event", Long.class)).isEqualTo(2);
    }
}
