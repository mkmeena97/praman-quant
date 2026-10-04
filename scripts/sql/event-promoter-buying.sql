-- Event study: promoters buying their own company's shares in the open market.
-- Question: after such a purchase became public, did the stock do better than the Nifty 50, and better than the
-- other top-500 stocks over the same days? Entry is the first 9:15 open after the disclosure was published (the
-- earliest anyone could act); no rule is fitted here, nothing is tuned: this only measures.
\set QUIET on
\pset footer off
set client_min_messages = warning;

-- Trading days, numbered
create temp table td as select trade_date, row_number() over (order by trade_date)::int as n from import_file;
create unique index on td (trade_date);
create unique index on td (n);

-- Promoter and promoter-group open-market purchases
create temp table pb as
select f.symbol, f.published_at, f.quantity, f.traded_to,
       (select min(t.trade_date) from td t
        where t.trade_date >= f.published_at::date
          and (t.trade_date > f.published_at::date or f.published_at::time < time '09:15')) as d0
from filing_insider_trade f
where f.person_category in ('Promoters', 'Promoter Group') and f.transaction = 'Buy'
  and f.mode ilike 'Market Purchase%' and f.quantity > 0 and f.published_at is not null;

-- Promoter-side open-market sales, by symbol and publication day (a promoter buying while the promoter group sells
-- the same shares is a transfer inside the family, not a vote of confidence)
create temp table ps as
select symbol, published_at::date as pday, sum(quantity) as q
from filing_insider_trade
where person_category in ('Promoters', 'Promoter Group') and transaction = 'Sell' and mode ilike 'Market Sale%'
group by 1, 2;
create index on ps (symbol, pday);

-- One event per stock per entry day
create temp table ev as
select b.symbol, b.d0, sum(b.quantity) as q, min(b.published_at) as published_at, max(b.traded_to) as traded_to
from pb b where b.d0 is not null group by 1, 2;

create index on ev (symbol, d0);
alter table ev add column n0 int, add column inter_se boolean, add column value_rs numeric, add column in_universe boolean;
update ev set n0 = t.n from td t where t.trade_date = ev.d0;
update ev set inter_se = exists (select 1 from ps where ps.symbol = ev.symbol
                                  and ps.pday between ev.published_at::date - 1 and ev.published_at::date + 1
                                  and ps.q >= 0.5 * ev.q);
-- Value from our own prices (quantity x the raw close the day before entry): NSE's value field has typing errors
update ev set value_rs = ev.q * p.close
from td t, price_raw p
where t.n = ev.n0 - 1 and p.trade_date = t.trade_date and p.symbol = ev.symbol and p.series = 'EQ';
update ev set in_universe = exists (
    select 1 from universe_member m
    where m.symbol = ev.symbol
      and m.effective_from = (select max(b.effective_from) from universe_build b where b.effective_from <= ev.d0));

-- Returns from the entry-day open to the close 5, 20 and 60 trading days later (adjusted prices), and the Nifty's
create temp table hz (h int);
insert into hz values (5), (20), (60);

create temp table nifty as
select t.n, d.open, d.close from index_daily d join td t on t.trade_date = d.trade_date where d.index_name = 'Nifty 50';
create unique index on nifty (n);

create temp table ret as
select e.symbol, e.d0, e.n0, hz.h,
       x.close / o.open - 1 as stock,
       nx.close / coalesce(n0.open, nprev.close) - 1 as nifty
from ev e
cross join hz
join td t0 on t0.n = e.n0
join td tx on tx.n = e.n0 + hz.h - 1
join price_adj o on o.symbol = e.symbol and o.trade_date = t0.trade_date
join price_adj x on x.symbol = e.symbol and x.trade_date = tx.trade_date
left join nifty n0 on n0.n = e.n0
left join nifty nprev on nprev.n = e.n0 - 1
join nifty nx on nx.n = e.n0 + hz.h - 1
where e.in_universe and not e.inter_se and o.open > 0;

-- Control: every top-500 stock on the same entry days, same windows
create temp table days as select distinct d0, n0 from ret;
create temp table ctrl as
select d.d0, hz.h, avg(x.close / o.open - 1) as stock, count(*) as stocks
from days d
cross join hz
join td t0 on t0.n = d.n0
join td tx on tx.n = d.n0 + hz.h - 1
join universe_member m on m.effective_from = (select max(b.effective_from) from universe_build b where b.effective_from <= d.d0)
join price_adj o on o.symbol = m.symbol and o.trade_date = t0.trade_date
join price_adj x on x.symbol = m.symbol and x.trade_date = tx.trade_date
where o.open > 0
group by 1, 2;

create temp table res as
select r.*, r.stock - r.nifty as vs_nifty, r.stock - c.stock as vs_top500, e.value_rs,
       case when e.value_rs < 1e6 then 'a: under Rs 10 lakh'
            when e.value_rs < 1e7 then 'b: Rs 10 lakh to 1 crore'
            when e.value_rs >= 1e7 then 'c: Rs 1 crore and more' else 'd: value unknown' end as size,
       (e.published_at::date - e.traded_to) as days_late
from ret r join ctrl c on c.d0 = r.d0 and c.h = r.h join ev e on e.symbol = r.symbol and e.d0 = r.d0;

\echo
\echo '--- How many purchases, and how many are left after each filter ---'
select (select count(*) from pb) as promoter_market_purchases,
       (select count(*) from ev) as events_one_per_stock_per_day,
       (select count(*) from ev where inter_se) as transfers_inside_promoter_family,
       (select count(*) from ev where not inter_se and in_universe) as left_in_top500,
       (select count(distinct (symbol, d0)) from res) as with_prices_for_all_windows;

\echo
\echo '--- Result: average move after the purchase, in % (vs_top500 = against the average top-500 stock over the same days; round-trip costs are about 0.5% to 1%) ---'
select h as days, count(*) as events,
       round(100 * avg(stock)::numeric, 2) as stock_avg,
       round(100 * avg(vs_nifty)::numeric, 2) as vs_nifty_avg,
       round(100 * avg(vs_top500)::numeric, 2) as vs_top500_avg,
       round(100 * (percentile_cont(0.5) within group (order by vs_top500))::numeric, 2) as vs_top500_median,
       round(100.0 * avg(case when vs_top500 > 0 then 1 else 0 end), 1) as pct_beating_top500,
       round(100 * (stddev(vs_top500) / sqrt(count(*)))::numeric, 2) as std_error
from res group by h order by h;

\echo
\echo '--- By size of the purchase (20 trading days) ---'
select size, count(*) as events, round(100 * avg(vs_top500)::numeric, 2) as vs_top500_avg,
       round(100 * (percentile_cont(0.5) within group (order by vs_top500))::numeric, 2) as vs_top500_median,
       round(100.0 * avg(case when vs_top500 > 0 then 1 else 0 end), 1) as pct_beating_top500,
       round(100 * (stddev(vs_top500) / sqrt(count(*)))::numeric, 2) as std_error
from res where h = 20 group by size order by size;

\echo
\echo '--- By how late the disclosure came after the trade (20 trading days) ---'
select case when days_late <= 2 then 'a: within 2 days' when days_late <= 7 then 'b: 3 to 7 days'
            when days_late is null then 'd: unknown' else 'c: more than 7 days' end as disclosed,
       count(*) as events, round(100 * avg(vs_top500)::numeric, 2) as vs_top500_avg,
       round(100.0 * avg(case when vs_top500 > 0 then 1 else 0 end), 1) as pct_beating_top500
from res where h = 20 group by 1 order by 1;

\echo
\echo '--- By year (20 trading days): an effect worth trading shows up in most years, not just one ---'
select extract(year from d0)::int as year, count(*) as events,
       round(100 * avg(vs_top500)::numeric, 2) as vs_top500_avg,
       round(100 * (percentile_cont(0.5) within group (order by vs_top500))::numeric, 2) as vs_top500_median,
       round(100.0 * avg(case when vs_top500 > 0 then 1 else 0 end), 1) as pct_beating_top500
from res where h = 20 group by 1 order by 1;

\echo
\echo '--- Last 5 events (check them against the NSE website) ---'
select r.symbol, r.d0 as entry_day, round(e.q) as shares, round(e.value_rs / 1e5, 1) as value_lakh,
       round(100 * r.stock::numeric, 2) as stock_20d_pct, round(100 * r.vs_top500::numeric, 2) as vs_top500_20d_pct
from res r join ev e on e.symbol = r.symbol and e.d0 = r.d0 where r.h = 20 order by r.d0 desc limit 5;
