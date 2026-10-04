-- Validation runs (look-ahead check, walk-forward, stability, Monte Carlo, promotion gate) and every strategy
-- variant ever tried. The variant log is never pruned: the number of variants tried is what the deflated Sharpe
-- ratio discounts a good result by, so forgetting attempts would flatter the survivors.
create table validation_run (
    id               bigserial   primary key,
    started_at       timestamptz not null default now(),
    family           text        not null,
    code_version     text        not null,
    config_hash      char(64)    not null,
    data_fingerprint char(64)    not null,
    verdict          text        not null,  -- PROMOTE, REJECT or REFUSED (look-ahead found)
    report           text        not null   -- the full printed report
);

create table strategy_variant (
    id            bigserial   primary key,
    logged_at     timestamptz not null default now(),
    validation_id bigint      references validation_run (id) on delete set null,
    family        text        not null,
    variant       text        not null,  -- e.g. breakout(hold=10, lookback=55, volume=1.5)
    purpose       text        not null,  -- base, grid, stability, walk-forward-train, walk-forward-test
    date_from     date        not null,
    date_to       date        not null,
    trades        integer     not null,
    total_return_pct numeric(10,2) not null,
    sharpe        numeric(10,4),          -- annualised, daily returns
    daily_sharpe  numeric(12,6),
    profit_factor numeric(10,2)
);
create index strategy_variant_family on strategy_variant (family, variant);
