package dev.pramanquant.api;

import dev.pramanquant.backtest.ResearchDashboard;
import dev.pramanquant.paper.PaperDashboard;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only JSON for the dashboard. Every answer comes straight from stored results. */
@RestController
@RequestMapping("/api")
class DashboardController {

    private final PaperDashboard paper;
    private final ResearchDashboard research;

    DashboardController(PaperDashboard paper, ResearchDashboard research) {
        this.paper = paper;
        this.research = research;
    }

    @GetMapping("/status")
    ResponseEntity<String> status() {
        return json(research.dataStatus());
    }

    @GetMapping("/paper")
    ResponseEntity<String> accounts() {
        return json(paper.accounts());
    }

    @GetMapping("/paper/{account}")
    ResponseEntity<String> snapshot(@PathVariable String account) {
        return json(paper.snapshot(account));
    }

    @GetMapping("/paper/{account}/runs")
    ResponseEntity<String> runs(@PathVariable String account) {
        return json(paper.runs(account));
    }

    @GetMapping("/paper/{account}/picks")
    ResponseEntity<String> picks(@PathVariable String account) {
        return json(paper.picks(account));
    }

    @GetMapping("/runs/{id}")
    ResponseEntity<String> run(@PathVariable long id) {
        return json(paper.runReport(id));
    }

    @GetMapping("/validations")
    ResponseEntity<String> validations() {
        return json(research.validations());
    }

    @GetMapping("/validations/{id}")
    ResponseEntity<String> validation(@PathVariable long id) {
        return json(research.validation(id));
    }

    @GetMapping("/backtests")
    ResponseEntity<String> backtests() {
        return json(research.backtests());
    }

    @GetMapping("/backtests/{id}")
    ResponseEntity<String> backtest(@PathVariable long id) {
        return json(research.backtest(id));
    }

    private static ResponseEntity<String> json(String body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private static ResponseEntity<String> json(Optional<String> body) {
        return body.map(DashboardController::json).orElseGet(() -> ResponseEntity.notFound().build());
    }
}
