package dev.pramanquant.filings;

import dev.pramanquant.filings.FilingChunks.Chunk;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Downloads NSE's filing lists (announcements, insider trades, results filings) into one folder per kind, one JSON
 * file per chunk of days, exactly as NSE serves them. Slow and polite; safe to stop and restart (finished chunks
 * are skipped, except the last few days, which may still grow and are fetched again).
 *
 * Fails closed: if NSE keeps answering with something that is not JSON, or keeps refusing, it stops and says so,
 * rather than saving an error page as if it were a day with no filings.
 */
@Component
@Order(108)  // after the price, PR and index downloads (100-107)
@ConditionalOnProperty("praman.filings.download-dir")
class NseFilingsDownloader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(NseFilingsDownloader.class);
    static final LocalDate ANCHOR = LocalDate.of(2016, 1, 1);
    private static final int MAX_ATTEMPTS = 4;
    private static final int RECENT_DAYS = 3;
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final Path dir;
    private final LocalDate from;
    private final LocalDate to;
    private final long delayMs;
    private final List<FilingKind> kinds;
    private HttpClient http;

    NseFilingsDownloader(@Value("${praman.filings.download-dir}") String dir,
            @Value("${praman.filings.from:2016-01-01}") LocalDate from,
            @Value("${praman.filings.to:#{null}}") LocalDate to,
            @Value("${praman.filings.delay-ms:1500}") long delayMs,
            @Value("${praman.filings.kinds:insider,results,announcements}") List<String> kinds) {
        this.dir = Path.of(dir);
        this.from = from;
        this.to = to;
        this.delayMs = delayMs;
        this.kinds = kinds.stream().map(String::trim).map(FilingKind::ofFolder).toList();
    }

    @Override
    public void run(ApplicationArguments args) throws IOException, InterruptedException {
        LocalDate today = LocalDate.now(INDIA);
        LocalDate end = to == null ? today : to;
        for (FilingKind kind : kinds) {
            newSession(kind);
            Path folder = dir.resolve(kind.folder());
            Files.createDirectories(folder);
            List<Chunk> chunks = FilingChunks.chunks(kind, ANCHOR, from, end, today);
            int saved = 0;
            int already = 0;
            long bytes = 0;
            for (Chunk c : chunks) {
                Path file = folder.resolve(c.fileName());
                if (Files.exists(file) && !c.mayStillChange(today, RECENT_DAYS)) {
                    already++;
                    continue;
                }
                byte[] body = fetch(kind, URI.create(kind.url(c.from(), c.to())), c.fileName());
                Path part = folder.resolve(c.fileName() + ".part");
                Files.write(part, body);
                Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                saved++;
                bytes += body.length;
                if (saved % 100 == 0) {
                    log.info("Filings ({}): {} files downloaded so far (at {})", kind.folder(), saved, c.from());
                }
                pause();
            }
            log.info("Filings download finished ({}): {} files saved, {} already on disk, {} chunks of {} days"
                    + " between {} and {}, {} KB downloaded", kind.folder(), saved, already, chunks.size(),
                    kind.chunkDays(), from, end, bytes / 1024);
        }
    }

    /** A fresh cookie jar, then the home page and the filing page, as a browser would visit them. */
    private void newSession(FilingKind kind) throws InterruptedException {
        http = HttpClient.newBuilder()
                .cookieHandler(new CookieManager())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();
        for (String page : List.of("https://www.nseindia.com/", kind.referer())) {
            try {
                http.send(request(URI.create(page), kind, "text/html,application/xhtml+xml,*/*;q=0.8"),
                        HttpResponse.BodyHandlers.discarding());
            } catch (IOException e) {
                log.warn("Visit to {} failed ({}); continuing", page, e.getMessage());
            }
            pause();
        }
    }

    private byte[] fetch(FilingKind kind, URI url, String name) throws IOException, InterruptedException {
        String problem = "";
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                HttpResponse<byte[]> res = http.send(request(url, kind, "application/json, text/plain, */*"),
                        HttpResponse.BodyHandlers.ofByteArray());
                int status = res.statusCode();
                if (status == 200 && FilingChunks.looksLikeJson(res.body())) {
                    return res.body();
                }
                problem = status == 200
                        ? "answered 200 but not with JSON (" + res.body().length + " bytes; usually an expired session)"
                        : "HTTP " + status;
            } catch (IOException e) {
                problem = "could not connect: " + e.getMessage();
            }
            if (attempt < MAX_ATTEMPTS) {
                long wait = 5_000L * (1L << (attempt - 1));
                log.warn("Filings: NSE {} for {}; new session and retry in {} s", problem, name, wait / 1000);
                Thread.sleep(wait);
                newSession(kind);
            }
        }
        throw new IllegalStateException("NSE " + problem + " for " + name + ", " + MAX_ATTEMPTS + " times. Stopping;"
                + " nothing wrong was saved. Wait a while and run again: it resumes where it stopped. If it keeps"
                + " failing, open " + kind.referer() + " in a browser to check the page still works.");
    }

    private static HttpRequest request(URI uri, FilingKind kind, String accept) {
        return HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                        + " (KHTML, like Gecko) Chrome/124.0 Safari/537.36")
                .header("Accept", accept)
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Referer", kind.referer())
                .GET()
                .build();
    }

    private void pause() throws InterruptedException {
        Thread.sleep(delayMs + ThreadLocalRandom.current().nextLong(0, 500));
    }
}
