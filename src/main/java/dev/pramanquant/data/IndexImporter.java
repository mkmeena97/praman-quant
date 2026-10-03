package dev.pramanquant.data;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Loads one index closing file, all or nothing. Same file again does nothing; a different file for a loaded date is refused. */
@Service
public class IndexImporter {

    public enum Status { IMPORTED, ALREADY_LOADED }

    public record ImportResult(Status status, String fileName, LocalDate tradeDate, int rows) {}

    private final JdbcTemplate jdbc;

    IndexImporter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public ImportResult importFile(Path path) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        IndexFileReader.IndexFile file = IndexFileReader.read(path.getFileName().toString(), bytes);
        List<String> existing = jdbc.queryForList("select sha256 from index_file where trade_date = ?", String.class,
                file.tradeDate());
        if (!existing.isEmpty()) {
            if (existing.get(0).equals(file.sha256())) {
                return new ImportResult(Status.ALREADY_LOADED, file.fileName(), file.tradeDate(), file.rows().size());
            }
            throw new IllegalStateException(file.fileName() + ": " + file.tradeDate()
                    + " is already loaded from a different file. Check which file is correct first.");
        }
        Long id = jdbc.queryForObject("""
                insert into index_file (file_name, sha256, trade_date, row_count, skipped) values (?, ?, ?, ?, ?)
                returning id
                """, Long.class, file.fileName(), file.sha256(), file.tradeDate(), file.rows().size(), file.skipped());
        Date d = Date.valueOf(file.tradeDate());
        jdbc.batchUpdate("""
                insert into index_daily (trade_date, index_name, open, high, low, close, points_change, change_pct,
                    volume, turnover_cr, pe, pb, div_yield, file_id)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, file.rows(), 500, (ps, r) -> {
                    ps.setDate(1, d);
                    ps.setString(2, r.name());
                    ps.setObject(3, r.open(), Types.NUMERIC);
                    ps.setObject(4, r.high(), Types.NUMERIC);
                    ps.setObject(5, r.low(), Types.NUMERIC);
                    ps.setBigDecimal(6, r.close());
                    ps.setObject(7, r.pointsChange(), Types.NUMERIC);
                    ps.setObject(8, r.changePct(), Types.NUMERIC);
                    ps.setObject(9, r.volume(), Types.BIGINT);
                    ps.setObject(10, r.turnoverCr(), Types.NUMERIC);
                    ps.setObject(11, r.pe(), Types.NUMERIC);
                    ps.setObject(12, r.pb(), Types.NUMERIC);
                    ps.setObject(13, r.divYield(), Types.NUMERIC);
                    ps.setLong(14, id);
                });
        return new ImportResult(Status.IMPORTED, file.fileName(), file.tradeDate(), file.rows().size());
    }
}
