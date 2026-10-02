package dev.pramanquant.data;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads the corporate actions from one PR archive, all or nothing. An action already known from an earlier
 * day's file is kept once, with the earliest and latest day it was listed. Loading the same file again does
 * nothing; a different file for a date that is already loaded is refused.
 */
@Service
public class CorpActionImporter {

    public enum Status { IMPORTED, ALREADY_LOADED }

    public record ImportResult(Status status, String fileName, LocalDate fileDate, int rows, int skipped) {}

    private final JdbcTemplate jdbc;

    CorpActionImporter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public ImportResult importFile(Path zip) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(zip);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        BcFileReader.BcFile file = BcFileReader.read(zip.getFileName().toString(), bytes);

        List<String> existing = jdbc.queryForList(
                "select sha256 from pr_file where file_date = ?", String.class, file.fileDate());
        if (!existing.isEmpty()) {
            if (existing.get(0).equals(file.sha256())) {
                return new ImportResult(Status.ALREADY_LOADED, file.zipName(), file.fileDate(),
                        file.rows().size(), file.skipped());
            }
            throw new IllegalStateException(file.zipName() + ": " + file.fileDate()
                    + " is already loaded from a different file. Check which file is correct first.");
        }

        Date seen = Date.valueOf(file.fileDate());
        jdbc.batchUpdate("""
                insert into corp_action (symbol, series, ex_date, purpose, security, record_date, first_seen, last_seen)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (symbol, series, ex_date, purpose) do update set
                    first_seen  = least(corp_action.first_seen, excluded.first_seen),
                    last_seen   = greatest(corp_action.last_seen, excluded.last_seen),
                    security    = coalesce(corp_action.security, excluded.security),
                    record_date = coalesce(corp_action.record_date, excluded.record_date)
                """, file.rows(), 500, (ps, r) -> {
                    ps.setString(1, r.symbol());
                    ps.setString(2, r.series());
                    ps.setDate(3, Date.valueOf(r.exDate()));
                    ps.setString(4, r.purpose());
                    ps.setString(5, r.security());
                    ps.setDate(6, r.recordDate() == null ? null : Date.valueOf(r.recordDate()));
                    ps.setDate(7, seen);
                    ps.setDate(8, seen);
                });
        jdbc.update("insert into pr_file (file_name, sha256, file_date, bc_rows, bc_skipped) values (?, ?, ?, ?, ?)",
                file.zipName(), file.sha256(), file.fileDate(), file.rows().size(), file.skipped());
        return new ImportResult(Status.IMPORTED, file.zipName(), file.fileDate(), file.rows().size(), file.skipped());
    }
}
