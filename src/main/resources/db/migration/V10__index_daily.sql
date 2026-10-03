-- NSE index closing values (ind_close_all_DDMMYYYY.csv), one row per index per day, exactly as published.
-- Nifty 50 is the benchmark; the other indices (Nifty 500, midcap, smallcap, sectors, India VIX) feed market
-- regime later. Index names are kept as NSE writes them; compare them case-insensitively.
create table index_file (
    id         bigserial   primary key,
    file_name  text        not null,
    sha256     char(64)    not null unique,
    trade_date date        not null unique,
    row_count  integer     not null,
    skipped    integer     not null,  -- rows without a closing value
    loaded_at  timestamptz not null default now()
);

create table index_daily (
    trade_date   date          not null,
    index_name   text          not null,
    open         numeric(18,4),           -- NSE leaves open/high/low blank for some indices
    high         numeric(18,4),
    low          numeric(18,4),
    close        numeric(18,4) not null,
    points_change numeric(18,4),
    change_pct   numeric(10,4),
    volume       bigint,
    turnover_cr  numeric(20,2),
    pe           numeric(12,4),
    pb           numeric(12,4),
    div_yield    numeric(12,4),
    file_id      bigint        not null references index_file (id),
    primary key (trade_date, index_name)
);
create index index_daily_name on index_daily (lower(index_name), trade_date);
