package dev.pramanquant.data;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PriceStore {

    record StoredFile(long id, String sha256, int rowCount, int flagCount) {}

    private static final int BATCH = 1000;

    private final JdbcTemplate jdbc;

    PriceStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<StoredFile> findByTradeDate(LocalDate date) {
        return jdbc.query("select id, sha256, row_count, flag_count from import_file where trade_date = ?",
                (rs, n) -> new StoredFile(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4)), date)
                .stream().findFirst();
    }

    long insertFile(ParsedFile f, int flagCount) {
        return jdbc.queryForObject("""
                insert into import_file (file_name, sha256, format, trade_date, row_count, flag_count)
                values (?, ?, ?, ?, ?, ?) returning id
                """, Long.class, f.fileName(), f.sha256(), f.format().name(), f.tradeDate(),
                f.rows().size(), flagCount);
    }

    void insertPrices(long fileId, List<DailyPrice> rows) {
        jdbc.batchUpdate("""
                insert into price_raw (trade_date, symbol, series, isin, open, high, low, close, last_price,
                                       prev_close, traded_qty, traded_value, trades, file_id)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rows, BATCH, (ps, r) -> {
            ps.setObject(1, r.tradeDate());
            ps.setString(2, r.symbol());
            ps.setString(3, r.series());
            ps.setString(4, r.isin());
            ps.setBigDecimal(5, r.open());
            ps.setBigDecimal(6, r.high());
            ps.setBigDecimal(7, r.low());
            ps.setBigDecimal(8, r.close());
            ps.setBigDecimal(9, r.last());
            ps.setBigDecimal(10, r.prevClose());
            ps.setLong(11, r.tradedQty());
            ps.setBigDecimal(12, r.tradedValue());
            ps.setInt(13, r.trades());
            ps.setLong(14, fileId);
        });
    }

    void insertFlags(List<DqFlag> flags) {
        jdbc.batchUpdate("""
                insert into dq_flag (trade_date, symbol, series, check_name, detail) values (?, ?, ?, ?, ?)
                """, flags, BATCH, (ps, f) -> {
            ps.setObject(1, f.tradeDate());
            ps.setString(2, f.symbol());
            ps.setString(3, f.series());
            ps.setString(4, f.check().name());
            ps.setString(5, f.detail());
        });
    }
}
