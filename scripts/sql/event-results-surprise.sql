-- Event study: does a stock keep drifting after a surprising quarterly result?
--
-- Fixed before looking at any result (nothing here is tuned):
--   * A results event is a company's first results publication (results filing, "Financial Result Updates",
--     "Integrated Filing- Financial", or an "Outcome of Board Meeting" whose subject mentions results), with no
--     other results publication of that company in the 45 days before it. One event per company per quarter.
--   * The surprise is measured the way the roadmap's fallback says: the stock's move from the last close before
--     the publication to the close of the second session in which anyone could act on it, minus the average
--     top-500 stock over the same days. Fixed buckets (in %), so no future data decides where a bucket starts.
--   * The drift is what we could have earned after seeing that reaction: buy at the next open (the third session),
--     hold 5, 20 or 60 trading days, compared with the average top-500 stock over the same days.
--   * Only stocks in the top-500 universe of that month. Before costs; a round trip costs about 0.5% to 1%.
--   * Buying is what we can do with delivery trades, so the rows that matter are the positive surprises.
\set QUIET on
\pset footer off
set client_min_messages = warning;

create temp table td as select trade_date, row_number() over (order by trade_date)::int as n from import_file;
create unique index on td (trade_date);
create unique index on td (n);
-- The universe in force on each trading day
create temp table tdu as
select t.n, t.trade_date, (select max(b.effective_from) from universe_build b where b.effective_from <= t.trade_date) as uf
from td t;
create unique index on tdu (n);

create temp table pubs as
select symbol, published_at from filing_announcement
where published_at is not null and symbol is not null
  and (category in ('Financial Result Updates', 'Integrated Filing- Financial')
       or (category = 'Outcome of Board Meeting' and subject ilike '%result%'))
union all
select symbol, published_at from filing_result where published_at is not null and symbol is not null;
create index on pubs (symbol, published_at);

create temp table ev as
select distinct p.symbol, p.published_at
from pubs p
where not exists (select 1 from pubs q where q.symbol = p.symbol and q.published_at < p.published_at
                    and q.published_at >= p.published_at - interval '45 days');

-- d0: the first session whose 9:15 open comes after the publication; nb: the last session that closed before it
alter table ev add column d0 date, add column nb_date date, add column n0 int, add column nb int,
    add column in_universe boolean;
update ev set
    d0 = (select min(t.trade_date) from td t where t.trade_date >= ev.published_at::date
            and (t.trade_date > ev.published_at::date or ev.published_at::time < time '09:15')),
    nb_date = (select max(t.trade_date) from td t where t.trade_date <= ev.published_at::date
            and (t.trade_date < ev.published_at::date or ev.published_at::time >= time '15:30'));
update ev set n0 = t.n from td t where t.trade_date = ev.d0;
update ev set nb = t.n from td t where t.trade_date = ev.nb_date;
update ev set in_universe = exists (select 1 from tdu u join universe_member m on m.effective_from = u.uf
                                    where u.n = ev.n0 and m.symbol = ev.symbol);
delete from ev where n0 is null or nb is null or not in_universe;
create index on ev (symbol, n0);

-- Reaction: last close before the news -> close of the second session after it
create temp table react as
select e.symbol, e.n0, e.nb, b.close as base, x.close as after
from ev e
join td tb on tb.n = e.nb
join td tx on tx.n = e.n0 + 1
join price_adj b on b.symbol = e.symbol and b.trade_date = tb.trade_date
join price_adj x on x.symbol = e.symbol and x.trade_date = tx.trade_date
where b.close > 0;

create temp table react_ctrl as
select w.nb, w.n0, avg(x.close / b.close - 1) as ret
from (select distinct nb, n0 from react) w
join tdu u on u.n = w.n0
join universe_member m on m.effective_from = u.uf
join td tb on tb.n = w.nb
join td tx on tx.n = w.n0 + 1
join price_adj b on b.symbol = m.symbol and b.trade_date = tb.trade_date
join price_adj x on x.symbol = m.symbol and x.trade_date = tx.trade_date
where b.close > 0
group by 1, 2;

create temp table surprise as
select r.symbol, r.n0, r.after / r.base - 1 - c.ret as reaction,
       case when r.after / r.base - 1 - c.ret < -0.05 then '1: fell more than 5%'
            when r.after / r.base - 1 - c.ret < -0.02 then '2: fell 2% to 5%'
            when r.after / r.base - 1 - c.ret <= 0.02 then '3: within 2%'
            when r.after / r.base - 1 - c.ret <= 0.05 then '4: rose 2% to 5%'
            else '5: rose more than 5%' end as bucket
from react r join react_ctrl c on c.nb = r.nb and c.n0 = r.n0;

-- Drift: buy at the open of the third session, hold h sessions
create temp table hz (h int);
insert into hz values (5), (20), (60);

create temp table drift as
select s.symbol, s.n0, s.bucket, s.reaction, hz.h, x.close / o.open - 1 as stock
from surprise s cross join hz
join td t0 on t0.n = s.n0 + 2
join td tx on tx.n = s.n0 + 1 + hz.h
join price_adj o on o.symbol = s.symbol and o.trade_date = t0.trade_date
join price_adj x on x.symbol = s.symbol and x.trade_date = tx.trade_date
where o.open > 0;

create temp table drift_ctrl as
select w.n0, hz.h, avg(x.close / o.open - 1) as ret
from (select distinct n0 from drift) w cross join hz
join tdu u on u.n = w.n0
join universe_member m on m.effective_from = u.uf
join td t0 on t0.n = w.n0 + 2
join td tx on tx.n = w.n0 + 1 + hz.h
join price_adj o on o.symbol = m.symbol and o.trade_date = t0.trade_date
join price_adj x on x.symbol = m.symbol and x.trade_date = tx.trade_date
where o.open > 0
group by 1, 2;

create temp table res as
select d.*, d.stock - c.ret as vs_top500, t.trade_date as entry_day
from drift d join drift_ctrl c on c.n0 = d.n0 and c.h = d.h join td t on t.n = d.n0 + 2;

\echo
\echo '--- How many results events ---'
select (select count(*) from pubs) as results_publications,
       (select count(*) from ev) as events_in_top500,
       (select count(*) from surprise) as with_a_measured_reaction,
       (select count(distinct (symbol, n0)) from res) as with_prices_after;

\echo
\echo '--- Drift after the reaction, in % against the average top-500 stock (bought at the open of the third session) ---'
select bucket, h as days, count(*) as events,
       round(100 * avg(reaction)::numeric, 1) as reaction_avg,
       round(100 * avg(vs_top500)::numeric, 2) as drift_avg,
       round(100 * (percentile_cont(0.5) within group (order by vs_top500))::numeric, 2) as drift_median,
       round(100.0 * avg(case when vs_top500 > 0 then 1 else 0 end), 1) as pct_beating_top500,
       round(100 * (stddev(vs_top500) / sqrt(count(*)))::numeric, 2) as std_error
from res group by 1, 2 order by 1, 2;

\echo
\echo '--- By year, the stocks that rose more than 5% on their results (20 and 60 trading days) ---'
select extract(year from entry_day)::int as year,
       sum(case when h = 20 then 1 else 0 end) as events,
       round(100 * avg(case when h = 20 then vs_top500 end)::numeric, 2) as drift_20d_avg,
       round(100 * (percentile_cont(0.5) within group (order by case when h = 20 then vs_top500 end))::numeric, 2) as drift_20d_median,
       round(100 * avg(case when h = 60 then vs_top500 end)::numeric, 2) as drift_60d_avg,
       round(100.0 * avg(case when h = 60 then case when vs_top500 > 0 then 1 else 0 end end), 1) as pct_beating_60d
from res where bucket = '5: rose more than 5%' group by 1 order by 1;

\echo
\echo '--- By year, the stocks that fell more than 5% on their results (20 and 60 trading days) ---'
select extract(year from entry_day)::int as year,
       sum(case when h = 20 then 1 else 0 end) as events,
       round(100 * avg(case when h = 20 then vs_top500 end)::numeric, 2) as drift_20d_avg,
       round(100 * avg(case when h = 60 then vs_top500 end)::numeric, 2) as drift_60d_avg
from res where bucket = '1: fell more than 5%' group by 1 order by 1;

\echo
\echo '--- Last 5 big positive surprises (check them against the NSE website) ---'
select r.symbol, e.published_at, r.entry_day, round(100 * r.reaction::numeric, 1) as reaction_pct,
       round(100 * r.stock::numeric, 2) as stock_20d_pct, round(100 * r.vs_top500::numeric, 2) as vs_top500_20d_pct
from res r join ev e on e.symbol = r.symbol and e.n0 = r.n0
where r.bucket = '5: rose more than 5%' and r.h = 20 order by r.entry_day desc limit 5;
