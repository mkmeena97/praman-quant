package dev.pramanquant.data;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

/**
 * Downloads one NSE daily archive file per trading day into a folder, slowly and politely. Subclasses say
 * which file a day has; this class does the rest. It only fetches; loading into the database is separate.
 *
 * Safe to stop and restart: files are written to a .part file and moved into place only when complete,
 * existing files are skipped, and days NSE confirmed have no file (holidays) are remembered in
 * missing-days.txt so they are not asked for again.
 *
 * It fails closed. If NSE starts refusing us, or many days in a row are "not found" (the address pattern
 * has probably changed), it stops and says so instead of carrying on and writing a wrong history.
 */
abstract class DailyArchiveDownloader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DailyArchiveDownloader.class);

    /** One place a day's file might live. */
    record ArchiveFile(String fileName, URI url) {}

    static final String MISSING_FILE = "missing-days.txt";
    /** More than any real run of weekday holidays, so a longer run means the address is wrong. */
    static final int MAX_CONSECUTIVE_NOT_FOUND = 10;
    private static final int MAX_ATTEMPTS = 4;
    /** Days this recent may simply not be published yet, so "not found" is not remembered for them. */
    private static final int RECENT_DAYS = 2;

    private final String what;
    private final Path dir;
    private final LocalDate from;
    private final LocalDate to;
    private final long delayMs;

    DailyArchiveDownloader(String what, String dir, LocalDate from, LocalDate to, long delayMs) {
        this.what = what;
        this.dir = Path.of(dir);
        this.from = from;
        this.to = to != null ? to : LocalDate.now();
        this.delayMs = delayMs;
    }

    /** Where this day's file might be, best guess first. Empty for days that never have one (weekends). */
    abstract List<ArchiveFile> candidates(LocalDate day);

    /** Whether a 200 response really is the expected file (NSE can answer 200 with an HTML page). Default: a zip. */
    boolean looksValid(byte[] body) {
        return looksLikeZip(body);
    }

    /** Words for the error when looksValid fails. */
    String expectedContent() {
        return "a zip file";
    }

    private enum Outcome { SAVED, NOT_FOUND }

    @Override
    public final void run(ApplicationArguments args) throws IOException, InterruptedException {
        Files.createDirectories(dir);
        Set<LocalDate> knownMissing = readMissing();
        HttpClient http = HttpClient.newBuilder()
                .cookieHandler(new CookieManager())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();
        warmUp(http);

        int saved = 0;
        int already = 0;
        int remembered = 0;
        int notFoundRun = 0;
        List<LocalDate> pendingMissing = new ArrayList<>();
        int total = 0;

        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            List<ArchiveFile> candidates = candidates(d);
            if (candidates.isEmpty()) {
                continue; // weekend
            }
            total++;
            if (candidates.stream().anyMatch(c -> exists(c))) {
                already++;
                notFoundRun = 0;
                continue;
            }
            if (knownMissing.contains(d)) {
                remembered++;
                continue;
            }

            Outcome outcome = Outcome.NOT_FOUND;
            for (ArchiveFile c : candidates) {
                outcome = fetch(http, c);
                pause();
                if (outcome == Outcome.SAVED) {
                    break;
                }
            }

            if (outcome == Outcome.SAVED) {
                saved++;
                notFoundRun = 0;
                appendMissing(pendingMissing);
                pendingMissing.clear();
                if (saved % 25 == 0) {
                    log.info("{}: downloaded {} new files so far (at {})", what, saved, d);
                }
            } else {
                notFoundRun++;
                if (!d.isAfter(LocalDate.now().minusDays(RECENT_DAYS))) {
                    pendingMissing.add(d);
                }
                if (notFoundRun >= MAX_CONSECUTIVE_NOT_FOUND) {
                    throw new IllegalStateException(MAX_CONSECUTIVE_NOT_FOUND
                            + " weekdays in a row had no file, ending " + d
                            + ". NSE has probably changed the address. Nothing was recorded as a holiday for"
                            + " this stretch. Check one date by hand in a browser.");
                }
            }
        }
        appendMissing(pendingMissing);
        log.info("{} download finished: {} new files, {} already on disk, {} known holidays skipped,"
                        + " {} weekdays checked between {} and {}",
                what, saved, already, remembered, total, from, to);
    }

    private boolean exists(ArchiveFile c) {
        String name = c.fileName();
        if (Files.exists(dir.resolve(name))) {
            return true;
        }
        // A zip may also have been saved unzipped by hand.
        return name.endsWith(".zip") && Files.exists(dir.resolve(name.substring(0, name.length() - ".zip".length())));
    }

    /** Visits the NSE home page once so the session carries the cookies a browser would have. */
    private void warmUp(HttpClient http) throws InterruptedException {
        try {
            http.send(request(URI.create("https://www.nseindia.com/")), HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            log.warn("Warm-up visit to nseindia.com failed ({}); continuing anyway", e.getMessage());
        }
        pause();
    }

    private Outcome fetch(HttpClient http, ArchiveFile c) throws IOException, InterruptedException {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            HttpResponse<byte[]> res;
            try {
                res = http.send(request(c.url()), HttpResponse.BodyHandlers.ofByteArray());
            } catch (IOException e) {
                if (attempt == MAX_ATTEMPTS) {
                    throw new IOException("Could not reach NSE for " + c.fileName() + ": " + e.getMessage(), e);
                }
                backoff(attempt);
                continue;
            }
            int status = res.statusCode();
            if (status == 200) {
                byte[] body = res.body();
                if (!looksValid(body)) {
                    throw new IllegalStateException("NSE answered 200 for " + c.fileName()
                            + " but the content is not " + expectedContent() + " (" + body.length + " bytes). Stopping.");
                }
                save(c.fileName(), body);
                return Outcome.SAVED;
            }
            if (status == 404) {
                return Outcome.NOT_FOUND;
            }
            boolean blocked = status == 401 || status == 403 || status == 429;
            if (attempt == MAX_ATTEMPTS) {
                throw new IllegalStateException((blocked ? "NSE is refusing us" : "NSE server error")
                        + " (HTTP " + status + ") for " + c.fileName()
                        + ". Stopping. Wait a while and run again, it resumes where it left off.");
            }
            backoff(blocked ? attempt + 2 : attempt);
        }
        throw new IllegalStateException("unreachable");
    }

    static boolean looksLikeZip(byte[] b) {
        return b.length > 100 && b[0] == 'P' && b[1] == 'K';
    }

    private void save(String fileName, byte[] body) throws IOException {
        Path part = dir.resolve(fileName + ".part");
        Files.write(part, body);
        Files.move(part, dir.resolve(fileName), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static HttpRequest request(URI uri) {
        return HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                        + " (KHTML, like Gecko) Chrome/124.0 Safari/537.36")
                .header("Accept", "*/*")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Referer", "https://www.nseindia.com/all-reports")
                .GET()
                .build();
    }

    private void pause() throws InterruptedException {
        Thread.sleep(delayMs + ThreadLocalRandom.current().nextLong(0, 500));
    }

    private void backoff(int attempt) throws InterruptedException {
        long wait = 5_000L * (1L << (attempt - 1));
        log.warn("Retrying in {} seconds", wait / 1000);
        Thread.sleep(wait);
    }

    private Set<LocalDate> readMissing() throws IOException {
        Path f = dir.resolve(MISSING_FILE);
        Set<LocalDate> out = new HashSet<>();
        if (Files.exists(f)) {
            for (String line : Files.readAllLines(f)) {
                String t = line.trim();
                if (!t.isEmpty()) {
                    out.add(LocalDate.parse(t));
                }
            }
        }
        return out;
    }

    private void appendMissing(List<LocalDate> days) throws IOException {
        if (days.isEmpty()) {
            return;
        }
        List<String> lines = days.stream().map(LocalDate::toString).toList();
        Files.write(dir.resolve(MISSING_FILE), lines, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
