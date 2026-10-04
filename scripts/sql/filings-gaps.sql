-- Where NSE's filing lists thin out, and whether company announcements cover the gap.
\set QUIET on
\pset footer off
\echo
\echo '--- Insider trades per month since 2025 (the list was empty after early May 2026) ---'
select to_char(published_at, 'YYYY-MM') as month, count(*) as trades,
       sum(case when person_category in ('Promoters', 'Promoter Group') and transaction = 'Buy' then 1 else 0 end) as promoter_buys
from filing_insider_trade where published_at >= '2025-01-01' group by 1 order by 1;

\echo
\echo '--- Results filings per month since 2024 (the list thinned out in 2025) ---'
select to_char(published_at, 'YYYY-MM') as month, count(*) as filings, count(distinct symbol) as companies,
       max(period_to) as latest_quarter
from filing_result where published_at >= '2024-01-01' group by 1 order by 1;

\echo
\echo '--- Announcement categories about results, integrated filing, insider trades or takeovers, per year since 2023 ---'
select extract(year from published_at)::int as year, category, count(*) as times
from filing_announcement
where published_at >= '2023-01-01'
  and (category ilike '%result%' or category ilike '%integrated%' or category ilike '%insider%'
       or category ilike '%reg. 7%' or category ilike '%reg 7%' or category ilike '%SAST%' or category ilike '%takeover%'
       or category ilike '%board meeting%')
group by 1, 2 having count(*) >= 20 order by 2, 1;
