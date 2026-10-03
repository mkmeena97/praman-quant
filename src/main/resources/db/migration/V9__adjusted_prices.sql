-- Adjusted prices for EQ rows: every official split, bonus and consolidation applied backwards, so a price
-- series has no fake crash on an ex-date. Derived data, rebuilt whole from price_raw and the corporate actions;
-- raw prices are never touched. Dividends are not applied yet (price adjustment only, not total return).

-- One row per (symbol, ex-date) with the combined official factor and whether the actual prices confirm it.
-- Only CONFIRMED events are applied. An event is confirmed when the first EQ close on or after the ex-date
-- (within 30 days) divided into the last EQ close before it matches the factor within 20%. NSE's own
-- PREVCLOSE is not used, because it is sometimes already adjusted on the ex-date.
create table adj_event (
    symbol               text           not null,
    ex_date              date           not null,
    factor               numeric(20,10) not null,  -- multiply earlier prices by this
    purposes             text           not null,
    prev_date            date,
    prev_close           numeric(14,2),
    next_date            date,
    next_close           numeric(14,2),
    observed_vs_expected numeric(14,6),            -- 1.0 means the price moved exactly as the record says
    status               text           not null,  -- CONFIRMED, NOT_CONFIRMED, NO_PRICES
    primary key (symbol, ex_date)
);

create table price_adj (
    trade_date   date           not null,
    symbol       text           not null,
    factor       numeric(20,10) not null,  -- product of confirmed factors with an ex-date after this day
    open         numeric(18,6)  not null,
    high         numeric(18,6)  not null,
    low          numeric(18,6)  not null,
    close        numeric(18,6)  not null,
    traded_qty   numeric(22,4)  not null,  -- divided by the factor, so traded value is unchanged
    traded_value numeric(20,2)  not null,
    primary key (symbol, trade_date)
);
create index price_adj_date on price_adj (trade_date);
