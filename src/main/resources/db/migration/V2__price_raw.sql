-- One row per NSE daily equity file loaded. A trade date can be loaded once; a different file for
-- the same date is refused rather than silently replacing raw data.
create table import_file (
    id          bigserial   primary key,
    file_name   text        not null,
    sha256      char(64)    not null unique,
    format      text        not null,
    trade_date  date        not null unique,
    row_count   integer     not null,
    flag_count  integer     not null,
    loaded_at   timestamptz not null default now()
);

-- Raw prices exactly as published (unadjusted). The key includes series: one symbol can trade in
-- several series on one day (EQ, BL block deals, debt series).
create table price_raw (
    trade_date   date          not null,
    symbol       text          not null,
    series       text          not null,
    isin         text,
    open         numeric(14,2) not null,
    high         numeric(14,2) not null,
    low          numeric(14,2) not null,
    close        numeric(14,2) not null,
    last_price   numeric(14,2) not null,
    prev_close   numeric(14,2) not null,
    traded_qty   bigint        not null,
    traded_value numeric(20,2) not null,
    trades       integer       not null,
    file_id      bigint        not null references import_file (id),
    primary key (trade_date, symbol, series)
);
create index price_raw_isin_date on price_raw (isin, trade_date);
create index price_raw_symbol_date on price_raw (symbol, trade_date);

-- Data-quality findings. Rows stay in price_raw; later stages decide what a flag means.
create table dq_flag (
    trade_date date not null,
    symbol     text not null,
    series     text not null,
    check_name text not null,
    detail     text not null,
    primary key (trade_date, symbol, series, check_name)
);
