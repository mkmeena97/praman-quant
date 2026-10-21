package dev.pramanquant.paper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pramanquant.TestcontainersConfig;
import dev.pramanquant.money.Money;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class PaperDashboardIT {

    static final LocalDate MON = LocalDate.of(2026, 10, 5);
    static final LocalDate TUE = MON.plusDays(1);

    @Autowired PaperBook book;
    @Autowired PaperDashboard dashboard;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("delete from paper_snapshot");
        jdbc.update("delete from paper_run");
        jdbc.update("delete from paper_pick");
        jdbc.update("delete from paper_account");
    }

    @Test
    void showsAccountsRunsPicksAndTheLatestSnapshot() {
        book.open(new PaperAccount("main", "results", "results(hold=60, surprise=5)", "hold=60.0;surprise=5.0",
                Money.of("50000"), "Zerodha", MON, "abc"));
        assertThat(dashboard.snapshot("main")).isEmpty();

        book.issue("main", MON, List.of(new IssuedPick(MON, "AAA", 10, Money.of("101.50"), Money.of("90"),
                Money.of("120"), 60)), "r", "abc");
        book.saveRun("main", MON, "abc", "report one", false);
        book.saveRun("main", MON, "abc", "report again", false);   // a second run the same day does not count
        book.issue("main", TUE, List.of(), "r", "abc");
        book.saveRun("main", TUE, "abc", "late report", true);
        book.saveSnapshot("main", MON, "{\"lastDay\":\"2026-10-05\"}");
        book.saveSnapshot("main", TUE, "{\"lastDay\": \"2026-10-06\"}");   // replaced, not added

        assertThat(dashboard.snapshot("main")).hasValueSatisfying(s -> assertThat(s).contains("2026-10-06"));
        assertThat(dashboard.accounts()).contains("\"name\":\"main\"", "\"capital\":50000.00",
                "\"startDate\":\"2026-10-05\"", "\"lastDay\":\"2026-10-06\"");

        String runs = dashboard.runs("main");
        // Newest first: the late run of Tuesday, then Monday's repeat (not counted), then Monday's first run
        assertThat(runs).matches("(?s)\\[\\{\"id\":\\d+,.*\"lastDay\":\"2026-10-06\",\"late\":true,.*\"counted\":true,"
                + "\"picksRecorded\":0\\},\\{.*\"lastDay\":\"2026-10-05\",\"late\":false,.*\"counted\":false,"
                + "\"picksRecorded\":0\\},\\{.*\"lastDay\":\"2026-10-05\",\"late\":false,.*\"counted\":true,"
                + "\"picksRecorded\":1\\}\\]");
        assertThat(dashboard.picks("main")).contains("\"symbol\":\"AAA\"", "\"entryHigh\":101.50");

        long first = jdbc.queryForObject("select min(id) from paper_run", Long.class);
        assertThat(dashboard.runReport(first)).hasValueSatisfying(s -> assertThat(s).contains("report one"));
        assertThat(dashboard.runReport(-1)).isEmpty();
    }
}
