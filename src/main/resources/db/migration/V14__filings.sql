-- NSE company filings (announcements, insider trades, results filings), kept exactly as NSE served them: one row
-- per downloaded file and one jsonb row per list entry. Fields are read through the views below, so a field NSE
-- names differently than expected is fixed in a view, never by downloading again.
create table filing_file (
    kind       text        not null,          -- announcements, insider, results
    file_name  text        not null,
    date_from  date        not null,
    date_to    date        not null,
    sha256     char(64)    not null,
    row_count  integer     not null,
    loaded_at  timestamptz not null default now(),
    primary key (kind, file_name)
);

create table filing_raw (
    kind      text    not null,
    file_name text    not null,
    ord       integer not null,               -- position in the file, from 1
    doc       jsonb   not null,
    primary key (kind, file_name, ord),
    foreign key (kind, file_name) references filing_file (kind, file_name) on delete cascade
);
create index filing_raw_symbol on filing_raw (kind, (doc ->> 'symbol'));

-- The list inside an NSE answer: the answer itself if it is an array, else the first array under a known key.
create function pq_filing_rows(doc jsonb) returns jsonb language sql immutable as $$
    select case jsonb_typeof(doc)
        when 'array' then doc
        else coalesce(
            case when jsonb_typeof(doc -> 'data') = 'array' then doc -> 'data' end,
            case when jsonb_typeof(doc -> 'Data') = 'array' then doc -> 'Data' end,
            case when jsonb_typeof(doc -> 'Table') = 'array' then doc -> 'Table' end,
            case when jsonb_typeof(doc -> 'results') = 'array' then doc -> 'results' end)
    end
$$;

-- NSE writes times several ways ("03-Oct-2026 19:20:50", "2026-10-03 19:20:50", "03102026192050", "03-Oct-2026").
-- Each shape is recognised by its pattern first, so nothing is guessed; anything else gives null. Times are India
-- time, stored without a zone.
create function pq_ts(t text) returns timestamp language plpgsql immutable as $$
declare s text := btrim(t);
begin
    if s is null or s = '' or s = '-' then return null; end if;
    if s ~ '^\d{2}-[A-Za-z]{3}-\d{4} \d{2}:\d{2}:\d{2}$' then return to_timestamp(s, 'DD-Mon-YYYY HH24:MI:SS')::timestamp; end if;
    if s ~ '^\d{2}-[A-Za-z]{3}-\d{4} \d{2}:\d{2}$' then return to_timestamp(s, 'DD-Mon-YYYY HH24:MI')::timestamp; end if;
    if s ~ '^\d{2}-[A-Za-z]{3}-\d{4}$' then return to_timestamp(s, 'DD-Mon-YYYY')::timestamp; end if;
    if s ~ '^\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}:\d{2}' then return to_timestamp(left(s, 19), 'YYYY-MM-DD HH24:MI:SS')::timestamp; end if;
    if s ~ '^\d{4}-\d{2}-\d{2}$' then return s::date::timestamp; end if;
    if s ~ '^\d{14}$' then return to_timestamp(s, 'DDMMYYYYHH24MISS')::timestamp; end if;
    if s ~ '^\d{2}-\d{2}-\d{4}$' then return to_timestamp(s, 'DD-MM-YYYY')::timestamp; end if;
    return null;
exception when others then
    return null;
end
$$;

-- "1,23,456.50" -> 123456.50; anything that is not a plain number gives null.
create function pq_num(t text) returns numeric language sql immutable as $$
    select case when regexp_replace(coalesce(t, ''), '[,\s]', '', 'g') ~ '^-?\d+(\.\d+)?$'
                then regexp_replace(t, '[,\s]', '', 'g')::numeric end
$$;

-- The first trading day whose 9:15 open comes after a publication time: the first session in which anyone could
-- act on it. Null if prices for that day are not loaded yet.
create function pq_first_open_after(ts timestamp) returns date language sql stable as $$
    select min(trade_date) from import_file where trade_date + time '09:15' > ts
$$;

create view filing_announcement as
select r.file_name, r.ord,
       r.doc ->> 'symbol' as symbol,
       coalesce(r.doc ->> 'sm_name', r.doc ->> 'companyName', r.doc ->> 'company') as company,
       r.doc ->> 'sm_isin' as isin,
       r.doc ->> 'desc' as category,
       coalesce(r.doc ->> 'attchmntText', r.doc ->> 'subject') as subject,
       coalesce(pq_ts(r.doc ->> 'an_dt'), pq_ts(r.doc ->> 'sort_date'), pq_ts(r.doc ->> 'exchdisstime'),
                pq_ts(r.doc ->> 'dt')) as published_at,
       r.doc ->> 'attchmntFile' as attachment,
       r.doc ->> 'seq_id' as nse_id
from filing_raw r where r.kind = 'announcements';

create view filing_insider_trade as
select r.file_name, r.ord,
       r.doc ->> 'symbol' as symbol,
       r.doc ->> 'company' as company,
       r.doc ->> 'acqName' as person,
       r.doc ->> 'personCategory' as person_category,   -- Promoters, Promoter Group, Director, KMP, ...
       r.doc ->> 'secType' as security,
       r.doc ->> 'tdpTransactionType' as transaction,    -- Buy, Sell, Pledge, ...
       r.doc ->> 'acqMode' as mode,                      -- Market Purchase, Off Market, ESOP, ...
       pq_num(r.doc ->> 'secAcq') as quantity,
       pq_num(r.doc ->> 'secVal') as value_rs,
       pq_num(r.doc ->> 'befAcqSharesPer') as holding_before_pct,
       pq_num(r.doc ->> 'afterAcqSharesPer') as holding_after_pct,
       pq_ts(r.doc ->> 'acqfromDt')::date as traded_from,
       pq_ts(r.doc ->> 'acqtoDt')::date as traded_to,
       pq_ts(r.doc ->> 'intimDt')::date as company_told,
       coalesce(pq_ts(r.doc ->> 'date'), pq_ts(r.doc ->> 'exchdisstime')) as published_at,
       r.doc ->> 'xbrl' as xbrl
from filing_raw r where r.kind = 'insider';

create view filing_result as
select r.file_name, r.ord,
       r.doc ->> 'symbol' as symbol,
       coalesce(r.doc ->> 'companyName', r.doc ->> 'company') as company,
       pq_ts(r.doc ->> 'fromDate')::date as period_from,
       pq_ts(r.doc ->> 'toDate')::date as period_to,
       r.doc ->> 'relatingTo' as relating_to,
       r.doc ->> 'consolidated' as consolidated,
       r.doc ->> 'audited' as audited,
       coalesce(pq_ts(r.doc ->> 'broadCastDate'), pq_ts(r.doc ->> 'exchdisstime'), pq_ts(r.doc ->> 'filingDate'))
           as published_at,
       r.doc ->> 'xbrl' as xbrl
from filing_raw r where r.kind = 'results';
