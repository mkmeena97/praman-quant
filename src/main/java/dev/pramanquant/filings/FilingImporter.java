package dev.pramanquant.filings;

import dev.pramanquant.filings.FilingChunks.Chunk;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads one downloaded filing file. A file seen before with the same content is skipped; a file whose content
 * changed (the last few days are fetched again and may have grown) replaces its earlier rows. PostgreSQL itself
 * parses the JSON, so the stored rows are exactly what NSE sent.
 */
@Component
class FilingImporter {

    enum Status { IMPORTED, REPLACED, UNCHANGED }

    record Result(Status status, int rows) {}

    private final JdbcTemplate jdbc;

    FilingImporter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    Result importFile(Path file) throws IOException {
        Chunk chunk = FilingChunks.parse(file.getFileName().toString());
        if (chunk == null) {
            throw new IllegalArgumentException("not a filing file name: " + file.getFileName());
        }
        byte[] bytes = Files.readAllBytes(file);
        String sha = sha256(bytes);
        String kind = chunk.kind().folder();
        String name = chunk.fileName();
        List<String> stored = jdbc.queryForList("select sha256 from filing_file where kind = ? and file_name = ?",
                String.class, kind, name);
        if (!stored.isEmpty() && stored.get(0).equals(sha)) {
            return new Result(Status.UNCHANGED, 0);
        }
        String json = new String(bytes, StandardCharsets.UTF_8);
        if (!json.isEmpty() && json.charAt(0) == '﻿') {
            json = json.substring(1);
        }
        // Refuse an answer whose list we cannot find, rather than storing it as a day without filings.
        String shape = jdbc.queryForObject("""
                select case when pq_filing_rows(cast(? as jsonb)) is not null then 'ok'
                            else 'keys: ' || coalesce((select string_agg(k, ', ') from jsonb_object_keys(cast(? as jsonb)) k),
                                                      jsonb_typeof(cast(? as jsonb))) end
                """, String.class, json, json, json);
        if (!"ok".equals(shape)) {
            throw new IllegalStateException("no list found in the answer (" + shape + ")");
        }
        jdbc.update("delete from filing_file where kind = ? and file_name = ?", kind, name);
        jdbc.update("insert into filing_file (kind, file_name, date_from, date_to, sha256, row_count)"
                + " values (?, ?, ?, ?, ?, 0)", kind, name, chunk.from(), chunk.to(), sha);
        int rows = jdbc.update("""
                insert into filing_raw (kind, file_name, ord, doc)
                select ?, ?, e.ord, e.doc
                from jsonb_array_elements(pq_filing_rows(cast(? as jsonb))) with ordinality as e(doc, ord)
                """, kind, name, json);
        jdbc.update("update filing_file set row_count = ? where kind = ? and file_name = ?", rows, kind, name);
        return new Result(stored.isEmpty() ? Status.IMPORTED : Status.REPLACED, rows);
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
