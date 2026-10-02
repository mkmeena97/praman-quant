package dev.pramanquant.universe;

import dev.pramanquant.config.UniverseProperties;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Builds the monthly universe. For the first trading day of each month it ranks EQ company shares by their
 * median daily traded value over the previous lookback-days trading days and keeps the top size. Only days
 * before the rebalance day are used. Traded value is price times quantity, so splits and bonuses do not
 * distort it.
 */
@Service
public class UniverseBuilder {

    private static final Logger log = LoggerFactory.getLogger(UniverseBuilder.class);

    /** One month's result. */
    public record Month(LocalDate effectiveFrom, LocalDate windowFrom, LocalDate windowTo, int members) {}

    private final JdbcClient jdbc;
    private final UniverseProperties rules;
    private final TransactionTemplate tx;

    UniverseBuilder(JdbcClient jdbc, UniverseProperties rules, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.rules = rules;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Rebuilds every month from scratch in one transaction: all or nothing. */
    public List<Month> rebuildAll() {
        List<Month> built = tx.execute(status -> {
            jdbc.sql("delete from universe_member").update();
            jdbc.sql("delete from universe_build").update();
            List<LocalDate> days = jdbc.sql("select trade_date from import_file order by trade_date")
                    .query(LocalDate.class).list();
            List<Month> out = new ArrayList<>();
            for (int i = rules.lookbackDays(); i < days.size(); i++) {
                LocalDate day = days.get(i);
                boolean firstOfMonth = days.get(i - 1).getMonthValue() != day.getMonthValue()
                        || days.get(i - 1).getYear() != day.getYear();
                if (firstOfMonth) {
                    out.add(buildMonth(day, days.get(i - rules.lookbackDays()), days.get(i - 1)));
                    if (out.size() % 12 == 0) {
                        log.info("Universe built for {} months (at {})", out.size(), day);
                    }
                }
            }
            return out;
        });
        int smallest = built.stream().mapToInt(Month::members).min().orElse(0);
        log.info("Universe rebuilt: {} months, rule version {}, smallest month has {} members",
                built.size(), rules.version(), smallest);
        return built;
    }

    private Month buildMonth(LocalDate effectiveFrom, LocalDate windowFrom, LocalDate windowTo) {
        jdbc.sql("""
                insert into universe_build (effective_from, rule_version, window_from, window_to, members)
                values (:eff, :version, :from, :to, 0)
                """)
                .param("eff", effectiveFrom).param("version", rules.version())
                .param("from", windowFrom).param("to", windowTo)
                .update();
        int members = jdbc.sql("""
                insert into universe_member
                    (effective_from, symbol, isin, rank, median_traded_value, days_traded, last_close)
                select :eff, symbol, isin, rank, med, cnt, last_close
                from (
                    select s.*, row_number() over (order by s.med desc, s.symbol) as rank
                    from (
                        select symbol,
                               (array_agg(isin order by trade_date desc))[1]  as isin,
                               (array_agg(close order by trade_date desc))[1] as last_close,
                               count(*)                                         as cnt,
                               round(percentile_cont(0.5) within group (order by traded_value)::numeric, 2) as med
                        from price_raw
                        where series = 'EQ' and trade_date between :from and :to
                        group by symbol
                    ) s
                    where s.cnt >= :minDays and s.isin like :prefix and s.last_close >= :minClose
                ) ranked
                where rank <= :size
                """)
                .param("eff", effectiveFrom).param("from", windowFrom).param("to", windowTo)
                .param("minDays", rules.minDaysTraded()).param("prefix", rules.isinPrefix() + "%")
                .param("minClose", rules.minLastClose()).param("size", rules.size())
                .update();
        jdbc.sql("update universe_build set members = :n where effective_from = :eff")
                .param("n", members).param("eff", effectiveFrom).update();
        return new Month(effectiveFrom, windowFrom, windowTo, members);
    }
}
