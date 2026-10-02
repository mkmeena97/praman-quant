package dev.pramanquant.data;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.TestcontainersConfig;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** The eq_move_class view sorts flagged EQ moves into likely explanations. Numbers are modelled on real flags. */
@SpringBootTest
@Import(TestcontainersConfig.class)
class EqMoveClassIT {

    private static final LocalDate DAY1 = LocalDate.of(2024, 1, 1);
    private static final LocalDate DAY2 = LocalDate.of(2024, 1, 2);
    private static final LocalDate DAY3 = LocalDate.of(2024, 2, 10); // 40 days after day 1

    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("delete from dq_flag");
        jdbc.update("delete from price_raw");
        jdbc.update("delete from import_file");
        long id = 1;
        for (LocalDate d : new LocalDate[] {DAY1, DAY2, DAY3}) {
            jdbc.update("insert into import_file (id, file_name, sha256, format, trade_date, row_count, flag_count)"
                    + " values (?, ?, ?, 'X', ?, 0, 0)", id, "f" + id, String.valueOf(id).repeat(64), d);
            id++;
        }
    }

    private void row(LocalDate date, String symbol, String series, String isin, String prev, String close, long fileId) {
        jdbc.update("insert into price_raw values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, 1, 1, ?)",
                date, symbol, series, isin, new BigDecimal(close), new BigDecimal(close), new BigDecimal(close),
                new BigDecimal(close), new BigDecimal(close), new BigDecimal(prev), fileId);
    }

    private void flagged(LocalDate date, String symbol) {
        jdbc.update("insert into dq_flag values (?, ?, 'EQ', 'BIG_MOVE', 'x')", date, symbol);
    }

    @Test
    void sortsFlaggedMovesIntoLikelyExplanations() {
        // history on day 1
        row(DAY1, "SPLITCO", "EQ", "INE1", "1525.00", "1525.00", 1);
        row(DAY1, "CONSOL", "EQ", "INE2", "11.25", "11.25", 1);
        row(DAY1, "GAPCO", "EQ", "INE3", "100.00", "100.00", 1);
        row(DAY1, "CRASHCO", "EQ", "INE4", "100.00", "100.00", 1);
        row(DAY1, "RISECO", "EQ", "INE5", "100.00", "100.00", 1);
        row(DAY1, "MOVER", "BE", "INE6", "100.00", "100.00", 1);
        row(DAY1, "BONUS", "EQ", "INE7", "100.00", "100.00", 1);
        // the flagged day
        row(DAY2, "NEWCO", "EQ", "INE9", "93.00", "165.72", 2);
        row(DAY2, "SPLITCO", "EQ", "INE1", "1525.00", "305.80", 2);
        row(DAY2, "CONSOL", "EQ", "INE2", "11.25", "114.93", 2);
        row(DAY2, "CRASHCO", "EQ", "INE4", "100.00", "79.00", 2);
        row(DAY2, "RISECO", "EQ", "INE5", "100.00", "130.00", 2);
        row(DAY2, "MOVER", "EQ", "INE6", "100.00", "125.00", 2);
        row(DAY2, "BONUS", "EQ", "INE7", "100.00", "66.70", 2);
        row(DAY3, "GAPCO", "EQ", "INE3", "100.00", "70.00", 3);
        for (String s : new String[] {"NEWCO", "SPLITCO", "CONSOL", "CRASHCO", "RISECO", "MOVER", "BONUS"}) {
            flagged(DAY2, s);
        }
        flagged(DAY3, "GAPCO");

        Map<String, String> classes = jdbc.queryForList("select symbol, class from eq_move_class").stream()
                .collect(Collectors.toMap(r -> (String) r.get("symbol"), r -> (String) r.get("class")));

        assertThat(classes).containsOnly(
                Map.entry("NEWCO", "LISTING"),
                Map.entry("SPLITCO", "SPLIT_OR_BONUS_LIKELY"),
                Map.entry("CONSOL", "CONSOLIDATION_LIKELY"),
                Map.entry("GAPCO", "AFTER_GAP"),
                Map.entry("MOVER", "FIRST_DAY_IN_EQ"),
                Map.entry("CRASHCO", "DROP_UNCLEAR"),
                Map.entry("BONUS", "DROP_UNCLEAR"), // a 1:2 bonus looks like a 33% fall; not guessed
                Map.entry("RISECO", "RISE_UNCLEAR"));
    }

    @Test
    void movesOfAFewTicksAreNoiseNotSplits() {
        // 0.05 to 0.10 shows as +100%, and 0.10 to 0.05 has a ratio of exactly 2, like a 1-for-1 bonus
        row(DAY1, "PENNYUP", "EQ", "INE20", "0.05", "0.05", 1);
        row(DAY1, "PENNYDN", "EQ", "INE21", "0.10", "0.10", 1);
        row(DAY1, "CHEAP", "EQ", "INE22", "0.40", "0.40", 1);
        row(DAY2, "PENNYUP", "EQ", "INE20", "0.05", "0.10", 2);
        row(DAY2, "PENNYDN", "EQ", "INE21", "0.10", "0.05", 2);
        row(DAY2, "CHEAP", "EQ", "INE22", "0.40", "0.60", 2);
        for (String s : new String[] {"PENNYUP", "PENNYDN", "CHEAP"}) {
            flagged(DAY2, s);
        }

        assertThat(jdbc.queryForList("select distinct class from eq_move_class", String.class))
                .containsExactly("TICK_NOISE");
    }

    @Test
    void onlyEqBigMovesAreClassified() {
        row(DAY1, "THIN", "BE", "INE8", "100.00", "100.00", 1);
        row(DAY2, "THIN", "BE", "INE8", "100.00", "300.00", 2);
        jdbc.update("insert into dq_flag values (?, 'THIN', 'BE', 'BIG_MOVE', 'x')", DAY2);

        assertThat(jdbc.queryForObject("select count(*) from eq_move_class", Long.class)).isZero();
    }
}
