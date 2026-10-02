package dev.pramanquant.universe;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.TestcontainersConfig;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Small rules (top 2, 5-day lookback) so the point-in-time behaviour is easy to see. */
@SpringBootTest(properties = {
        "praman.universe.size=2",
        "praman.universe.lookback-days=5",
        "praman.universe.min-days-traded=4",
        "praman.universe.min-last-close=10"})
@Import(TestcontainersConfig.class)
class UniverseBuilderIT {

    private static final List<LocalDate> JANUARY = List.of(
            LocalDate.of(2024, 1, 24), LocalDate.of(2024, 1, 25), LocalDate.of(2024, 1, 26),
            LocalDate.of(2024, 1, 29), LocalDate.of(2024, 1, 30), LocalDate.of(2024, 1, 31));
    private static final LocalDate FEB_1 = LocalDate.of(2024, 2, 1);

    @Autowired JdbcTemplate jdbc;
    @Autowired UniverseBuilder builder;

    @BeforeEach
    void data() {
        jdbc.update("delete from universe_member");
        jdbc.update("delete from universe_build");
        jdbc.update("delete from dq_flag");
        jdbc.update("delete from price_raw");
        jdbc.update("delete from import_file");
        long id = 1;
        for (LocalDate d : JANUARY) {
            day(id++, d);
        }
        day(id, FEB_1);
        for (LocalDate d : JANUARY) {
            row(d, "BIG", "INE001", "100", "1000");
            row(d, "MID", "INE002", "100", "500");
            row(d, "SMALL", "INE003", "100", "100");
            row(d, "ETF", "INF004", "100", "5000");   // fund units, not company shares
            row(d, "PENNY", "INE005", "5", "3000");   // below the minimum price
        }
        for (LocalDate d : JANUARY.subList(3, 6)) {
            row(d, "SPARSE", "INE006", "100", "9000"); // traded on only 3 of the 5 window days
        }
        row(FEB_1, "SMALL", "INE003", "100", "999999"); // the rebalance day itself must not count
    }

    private void day(long id, LocalDate d) {
        jdbc.update("insert into import_file (id, file_name, sha256, format, trade_date, row_count, flag_count)"
                + " values (?, ?, ?, 'X', ?, 0, 0)", id, "f" + id, String.valueOf(id % 10).repeat(64), d);
    }

    private void row(LocalDate d, String symbol, String isin, String close, String value) {
        BigDecimal c = new BigDecimal(close);
        jdbc.update("insert into price_raw values (?, ?, 'EQ', ?, ?, ?, ?, ?, ?, ?, 1, ?, 1,"
                        + " (select id from import_file where trade_date = ?))",
                d, symbol, isin, c, c, c, c, c, c, new BigDecimal(value), d);
    }

    @Test
    void picksTheMostLiquidCompanySharesUsingOnlyEarlierDays() {
        List<UniverseBuilder.Month> months = builder.rebuildAll();

        // January has no 5 earlier days, so the first universe is for 1 February.
        assertThat(months).containsExactly(new UniverseBuilder.Month(FEB_1, JANUARY.get(1), JANUARY.get(5), 2));
        assertThat(jdbc.queryForList(
                "select symbol from universe_member where effective_from = ? order by rank", String.class, FEB_1))
                .containsExactly("BIG", "MID");
        assertThat(jdbc.queryForObject(
                "select effective_from from universe_calendar where trade_date = ?", LocalDate.class, FEB_1))
                .isEqualTo(FEB_1);
    }

    @Test
    void rebuildingGivesTheSameResult() {
        builder.rebuildAll();
        builder.rebuildAll();

        assertThat(jdbc.queryForObject("select count(*) from universe_member", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from universe_build", Long.class)).isEqualTo(1);
    }
}
