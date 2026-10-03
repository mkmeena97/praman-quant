package dev.pramanquant.data;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads data/manual-corp-actions.csv into corp_action (source MANUAL), replacing what was loaded before. The file is
 * read strictly: every line must have a symbol, a real date, a purpose that the parser turns into a price factor,
 * and a source. A bad line refuses the whole file, so a typo cannot quietly drop or change an adjustment.
 */
@Service
class ManualCorpActions {

    private static final Logger log = LoggerFactory.getLogger(ManualCorpActions.class);
    static final String RESOURCE = "/data/manual-corp-actions.csv";
    static final String HEADER = "symbol,ex_date,purpose,source";

    record Entry(String symbol, LocalDate exDate, String purpose, String source) {}

    private final JdbcTemplate jdbc;

    ManualCorpActions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public int reload() {
        List<Entry> entries;
        try (InputStream in = ManualCorpActions.class.getResourceAsStream(RESOURCE)) {
            entries = in == null ? List.of() : read(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        jdbc.update("delete from corp_action where source = 'MANUAL'");
        for (Entry e : entries) {
            // first_seen = last_seen = ex-date: never counts as withdrawn, and it was not known to the market
            // any earlier than the ex-date as far as this system can prove.
            jdbc.update("""
                    insert into corp_action (symbol, series, ex_date, purpose, first_seen, last_seen, source, note)
                    values (?, 'EQ', ?, ?, ?, ?, 'MANUAL', ?)
                    """, e.symbol(), Date.valueOf(e.exDate()), e.purpose(), Date.valueOf(e.exDate()),
                    Date.valueOf(e.exDate()), e.source());
        }
        log.info("Manual corporate actions loaded: {}", entries.size());
        return entries.size();
    }

    static List<Entry> read(InputStream in) throws IOException {
        List<Entry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean headerSeen = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            int lineNo = 0;
            while ((line = r.readLine()) != null) {
                lineNo++;
                String t = line.strip();
                if (t.isEmpty() || t.startsWith("#")) {
                    continue;
                }
                if (!headerSeen) {
                    if (!t.equals(HEADER)) {
                        throw fail(lineNo, "expected the header '" + HEADER + "'");
                    }
                    headerSeen = true;
                    continue;
                }
                String[] f = t.split(",", 4);  // the source is free text and may contain commas
                if (f.length != 4) {
                    throw fail(lineNo, "expected 4 fields: " + HEADER);
                }
                String symbol = f[0].strip().toUpperCase(Locale.ROOT);
                if (!symbol.matches("[A-Z0-9&_-]+")) {
                    throw fail(lineNo, "not a symbol: '" + f[0] + "'");
                }
                LocalDate exDate;
                try {
                    exDate = LocalDate.parse(f[1].strip());
                } catch (DateTimeException e) {
                    throw fail(lineNo, "ex_date must be yyyy-mm-dd: '" + f[1] + "'");
                }
                String purpose = f[2].strip();
                if (PurposeParser.parse(purpose).stream().noneMatch(p -> p.priceFactor() != null)) {
                    throw fail(lineNo, "the purpose gives no split, bonus or consolidation factor: '" + purpose + "'");
                }
                String source = f[3].strip();
                if (source.length() < 10) {
                    throw fail(lineNo, "say where this was checked (source)");
                }
                if (!seen.add(symbol + " " + exDate + " " + purpose)) {
                    throw fail(lineNo, "duplicate entry");
                }
                out.add(new Entry(symbol, exDate, purpose, source));
            }
        }
        return out;
    }

    private static BhavcopyParseException fail(int line, String why) {
        return new BhavcopyParseException("manual-corp-actions.csv line " + line + ": " + why);
    }
}
