package dev.pramanquant.data;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Rebuilds adjusted EQ prices from raw prices and the official, live split / bonus / consolidation records.
 * An event is applied only when the actual prices confirm it (see V9__adjusted_prices.sql); the rest are kept
 * with their status so the report can list them. All or nothing: one transaction.
 */
@Service
public class AdjustedPriceBuilder {

    private static final Logger log = LoggerFactory.getLogger(AdjustedPriceBuilder.class);

    /** How far the observed jump may differ from the official factor and still count as confirmed. */
    static final double LOW = 0.8;
    static final double HIGH = 1.25;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    AdjustedPriceBuilder(JdbcClient jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
    }

    public record Result(Map<String, Long> eventsByStatus, long rows) {}

    public Result rebuild() {
        Result r = tx.execute(status -> {
            jdbc.sql("delete from price_adj").update();
            jdbc.sql("delete from adj_event").update();
            jdbc.sql("""
                    insert into adj_event (symbol, ex_date, factor, purposes, prev_date, prev_close,
                                           next_date, next_close, observed_vs_expected, status)
                    with parts as (
                        select distinct ca.symbol, ca.ex_date, p.kind, p.price_factor as f
                        from corp_action_live ca
                        join corp_action_part p using (symbol, series, ex_date, purpose)
                        where ca.series = 'EQ' and not ca.withdrawn
                          and p.kind in ('SPLIT', 'CONSOLIDATION', 'BONUS') and p.price_factor is not null
                    ), ev as (
                        select symbol, ex_date, exp(sum(ln(f))) as factor from parts group by 1, 2
                    ), texts as (
                        select ca.symbol, ca.ex_date, string_agg(distinct ca.purpose, ' | ') as purposes
                        from corp_action_live ca
                        join corp_action_part p using (symbol, series, ex_date, purpose)
                        where ca.series = 'EQ' and not ca.withdrawn
                          and p.kind in ('SPLIT', 'CONSOLIDATION', 'BONUS') and p.price_factor is not null
                        group by 1, 2
                    ), obs as (
                        select ev.symbol, ev.ex_date, ev.factor, t.purposes,
                               pv.trade_date as prev_date, pv.close as prev_close,
                               nx.trade_date as next_date, nx.close as next_close
                        from ev
                        join texts t using (symbol, ex_date)
                        left join lateral (
                            select q.trade_date, q.close from price_raw q
                            where q.symbol = ev.symbol and q.series = 'EQ' and q.trade_date < ev.ex_date
                            order by q.trade_date desc limit 1) pv on true
                        left join lateral (
                            select q.trade_date, q.close from price_raw q
                            where q.symbol = ev.symbol and q.series = 'EQ'
                              and q.trade_date >= ev.ex_date and q.trade_date < ev.ex_date + 30
                            order by q.trade_date limit 1) nx on true
                    )
                    select symbol, ex_date, round(factor, 10), purposes, prev_date, prev_close, next_date, next_close,
                           case when prev_close > 0 and next_close > 0
                                then round(prev_close / next_close * factor, 6) end,
                           case when prev_close is null or next_close is null or prev_close <= 0 or next_close <= 0
                                     then 'NO_PRICES'
                                when prev_close / next_close * factor between :low and :high then 'CONFIRMED'
                                else 'NOT_CONFIRMED' end
                    from obs
                    """).param("low", LOW).param("high", HIGH).update();
            long rows = jdbc.sql("""
                    insert into price_adj (trade_date, symbol, factor, open, high, low, close, traded_qty, traded_value)
                    select p.trade_date, p.symbol, c.factor,
                           round(p.open * c.factor, 6), round(p.high * c.factor, 6),
                           round(p.low * c.factor, 6), round(p.close * c.factor, 6),
                           round(p.traded_qty / c.factor, 4), p.traded_value
                    from price_raw p
                    cross join lateral (
                        select coalesce(exp(sum(ln(e.factor))), 1)::numeric(20,10) as factor
                        from adj_event e
                        where e.symbol = p.symbol and e.status = 'CONFIRMED' and e.ex_date > p.trade_date) c
                    where p.series = 'EQ'
                    """).update();
            Map<String, Long> byStatus = new java.util.TreeMap<>();
            jdbc.sql("select status, count(*) from adj_event group by status")
                    .query((rs, i) -> byStatus.put(rs.getString(1), rs.getLong(2))).list();
            return new Result(byStatus, rows);
        });
        log.info("Adjusted prices rebuilt: {} EQ rows; split/bonus events {}", r.rows(), r.eventsByStatus());
        return r;
    }
}
