-- A reading aid, not a source of truth. For every EQ day flagged BIG_MOVE it guesses the likely reason from
-- prices alone, so the flags can be sorted into "explained by a listing, split, bonus or similar" and
-- "needs a human look". Official corporate-action data later confirms or overrides these guesses. The view
-- changes no data and the raw prices stay exactly as published.
--
-- drop_ratio = previous close / close, so it is above 1 when the price fell. A 5-for-1 split gives about 5.
-- Mild falls (ratio under 1.9) are not guessed to be bonus issues, because a normal 20 to 30 percent fall
-- looks the same as a 1-for-4 or 1-for-2 bonus.
create view eq_move_class as
with moves as (
    select f.trade_date,
           f.symbol,
           p.isin,
           p.prev_close,
           p.close,
           case when p.prev_close > 0 and p.close > 0 then p.prev_close / p.close end as drop_ratio
    from dq_flag f
    join price_raw p on p.trade_date = f.trade_date and p.symbol = f.symbol and p.series = f.series
    where f.series = 'EQ' and f.check_name = 'BIG_MOVE'
),
facts as (
    select m.*,
           (select max(q.trade_date) from price_raw q
             where q.symbol = m.symbol and q.series = 'EQ' and q.trade_date < m.trade_date) as prev_eq_day,
           exists (select 1 from price_raw q
                    where q.symbol = m.symbol and q.trade_date < m.trade_date) as symbol_seen_before,
           exists (select 1 from price_raw q
                    where m.isin is not null and q.isin = m.isin and q.trade_date < m.trade_date) as isin_seen_before
    from moves m
)
select trade_date,
       symbol,
       isin,
       prev_close,
       close,
       round((close / nullif(prev_close, 0) - 1) * 100, 1) as change_pct,
       round(drop_ratio, 3) as drop_ratio,
       trade_date - prev_eq_day as days_since_prev_trade,
       case
           -- Never seen before in any series: a new listing, and the "previous close" is the issue price.
           when not symbol_seen_before and not isin_seen_before
                and trade_date > (select min(trade_date) from import_file) then 'LISTING'
           -- Seen before, but only in another series (for example moved up from BE or SM).
           when prev_eq_day is null then 'FIRST_DAY_IN_EQ'
           -- Price divided by a round number: a split or a bonus issue.
           when drop_ratio >= 1.9
                and exists (select 1 from unnest(array[2, 2.5, 3, 4, 5, 6, 10, 20, 50]) n
                             where abs(drop_ratio / n - 1) <= 0.12) then 'SPLIT_OR_BONUS_LIKELY'
           -- Price multiplied by a round number: shares consolidated (a reverse split).
           when drop_ratio > 0 and 1 / drop_ratio >= 2.9
                and exists (select 1 from unnest(array[3, 4, 5, 6, 10, 20, 50]) n
                             where abs((1 / drop_ratio) / n - 1) <= 0.12) then 'CONSOLIDATION_LIKELY'
           -- Traded again after a long break (suspension, or a very thin stock).
           when trade_date - prev_eq_day > 20 then 'AFTER_GAP'
           when close < prev_close then 'DROP_UNCLEAR'
           else 'RISE_UNCLEAR'
       end as class
from facts;
