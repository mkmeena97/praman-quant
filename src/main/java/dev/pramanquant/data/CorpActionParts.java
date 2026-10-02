package dev.pramanquant.data;

import java.sql.Date;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Re-reads every stored purpose with the current PurposeParser. Derived data, so it is rebuilt whole. */
@Service
public class CorpActionParts {

    private static final Logger log = LoggerFactory.getLogger(CorpActionParts.class);

    private record Key(String symbol, String series, LocalDate exDate, String purpose) {}

    private record PartRow(Key key, int partNo, PurposeParser.Part part) {}

    private final JdbcTemplate jdbc;

    CorpActionParts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return how many stored actions were not understood at all */
    @Transactional
    public int rebuild() {
        jdbc.update("delete from corp_action_part");
        List<Key> keys = jdbc.query("select symbol, series, ex_date, purpose from corp_action",
                (rs, i) -> new Key(rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getString(4)));
        List<PartRow> rows = new ArrayList<>();
        int notUnderstood = 0;
        for (Key k : keys) {
            List<PurposeParser.Part> parts = PurposeParser.parse(k.purpose());
            if (parts.isEmpty()) {
                notUnderstood++;
            }
            for (int i = 0; i < parts.size(); i++) {
                rows.add(new PartRow(k, i + 1, parts.get(i)));
            }
        }
        jdbc.batchUpdate("""
                insert into corp_action_part (symbol, series, ex_date, purpose, part_no, kind, label, ratio_new,
                    ratio_old, amount, fv_from, fv_to, price_factor)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rows, 1000, (ps, r) -> {
                    ps.setString(1, r.key().symbol());
                    ps.setString(2, r.key().series());
                    ps.setDate(3, Date.valueOf(r.key().exDate()));
                    ps.setString(4, r.key().purpose());
                    ps.setInt(5, r.partNo());
                    ps.setString(6, r.part().kind().name());
                    ps.setString(7, r.part().label());
                    ps.setObject(8, r.part().ratioNew(), Types.NUMERIC);
                    ps.setObject(9, r.part().ratioOld(), Types.NUMERIC);
                    ps.setObject(10, r.part().amount(), Types.NUMERIC);
                    ps.setObject(11, r.part().fvFrom(), Types.NUMERIC);
                    ps.setObject(12, r.part().fvTo(), Types.NUMERIC);
                    ps.setObject(13, r.part().priceFactor(), Types.NUMERIC);
                });
        log.info("Corporate-action purposes re-read: {} actions, {} parts, {} not understood",
                keys.size(), rows.size(), notUnderstood);
        return notUnderstood;
    }
}
