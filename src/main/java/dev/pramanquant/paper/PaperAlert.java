package dev.pramanquant.paper;

import dev.pramanquant.backtest.BacktestResult;
import dev.pramanquant.money.Money;
import dev.pramanquant.plan.TradePlan;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The evening alert on Telegram, in the roadmap's short form: action, quantity, entry range, stop, target and
 * last holding day. Sent only when both environment variables are set (never stored in the repository):
 * PRAMAN_TELEGRAM_TOKEN (the bot's token from @BotFather) and PRAMAN_TELEGRAM_CHAT (your chat id). A failed send
 * is logged and never stops the run.
 */
final class PaperAlert {

    private static final Logger log = LoggerFactory.getLogger(PaperAlert.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);

    private PaperAlert() {}

    static String text(PaperAccount a, LocalDate lastDay, List<BacktestResult.Order> orders, boolean recorded,
            PaperReport.Check check) {
        List<String> out = new ArrayList<>();
        LocalDate next = PaperReport.addWeekdays(lastDay, 1);
        out.add("Praman Quant, paper account '" + a.name() + "' (no real money)");
        out.add("After the close of " + DAY.format(lastDay) + ", for the open of " + DAY.format(next)
                + " unless that is a holiday:");
        if (!recorded) {
            out.add("TOO LATE: this ran after that open could start, so nothing is recorded.");
        }
        if (orders.isEmpty()) {
            out.add("No picks.");
        }
        for (BacktestResult.Order o : orders) {
            TradePlan p = o.plan();
            out.add("");
            out.add("BUY " + o.quantity() + " " + p.symbol() + " at the open, only if it opens between "
                    + rs(p.entryLow()) + " and " + rs(p.entryHigh()) + ".");
            out.add("Target " + rs(p.target()) + ", stop " + rs(p.stop()) + " (about " + rs(o.lossAtStop())
                    + " lost if hit), else sell after " + p.maxHoldingDays() + " trading days (about "
                    + DAY.format(PaperReport.addWeekdays(next, p.maxHoldingDays())) + ").");
        }
        if (!check.clean()) {
            out.add("");
            out.add("WARNING: the replay differs from what was written down earlier (" + check.changed().size()
                    + " trades). Open the dashboard or the log.");
        }
        return String.join("\n", out);
    }

    /** Sends the text if Telegram is set up; returns whether it was sent. */
    static boolean send(String text) {
        String token = System.getenv("PRAMAN_TELEGRAM_TOKEN");
        String chat = System.getenv("PRAMAN_TELEGRAM_CHAT");
        if (token == null || token.isBlank() || chat == null || chat.isBlank()) {
            return false;
        }
        try {
            String body = "chat_id=" + URLEncoder.encode(chat.trim(), StandardCharsets.UTF_8) + "&text="
                    + URLEncoder.encode(text, StandardCharsets.UTF_8) + "&disable_web_page_preview=true";
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.telegram.org/bot" + token.trim()
                    + "/sendMessage")).timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> r = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                    .send(req, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 != 2) {
                // Only the status: a proxy's error page could echo the request address, which holds the token
                log.warn("Telegram alert not sent: HTTP {} (check the token and the chat id)", r.statusCode());
                return false;
            }
            log.info("Telegram alert sent.");
            return true;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Telegram alert not sent: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private static String rs(Money m) {
        return String.format(Locale.ENGLISH, "Rs %,.2f", m.amount());
    }
}
