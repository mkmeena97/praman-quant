-- Every backtest run is kept with everything needed to repeat it: strategy, period, capital, the version and
-- hash of each config file, a fingerprint of the input data, and a hash of the result. Running again with the
-- same inputs must give the same result hash; the job reports any difference.
create table backtest_run (
    id                   bigserial     primary key,
    started_at           timestamptz   not null default now(),
    strategy             text          not null,
    date_from            date          not null,
    date_to              date          not null,
    capital              numeric(16,2) not null,
    code_version         text          not null,  -- git commit of the code that ran, "+changes" if it had local edits
    config_versions      text          not null,  -- e.g. "costs 2, plans 1, risk 2, universe 1"
    config_hash          char(64)      not null,  -- sha256 over all config files
    data_last_day        date          not null,
    data_fingerprint     char(64)      not null,  -- sha256 over the imported files, confirmed events and universe
    result_hash          char(64)      not null,  -- sha256 over every trade and every equity point
    final_equity         numeric(16,2) not null,
    total_return_pct     numeric(10,2) not null,
    cagr_pct             numeric(10,2) not null,
    max_drawdown_pct     numeric(10,2) not null,
    benchmark_return_pct numeric(10,2),
    trades               integer       not null,
    win_rate_pct         numeric(6,2),
    profit_factor        numeric(10,2),
    before_charges       numeric(16,2) not null,
    charges              numeric(16,2) not null
);

create table backtest_trade (
    run_id        bigint        not null references backtest_run (id) on delete cascade,
    trade_no      integer       not null,
    symbol        text          not null,
    rule          text          not null,
    signal_date   date          not null,
    entry_date    date          not null,
    entry_qty     bigint        not null,
    entry_price   numeric(14,2) not null,
    buy_charges   numeric(14,2) not null,
    stop          numeric(14,2) not null,
    target        numeric(14,2) not null,
    exit_date     date          not null,
    exit_qty      bigint        not null,
    exit_price    numeric(14,2) not null,
    sell_charges  numeric(14,2) not null,
    dividends     numeric(14,2) not null,
    exit_reason   text          not null,
    days_held     integer       not null,
    net_pnl       numeric(14,2) not null,
    primary key (run_id, trade_no)
);

create table backtest_equity (
    run_id     bigint        not null references backtest_run (id) on delete cascade,
    trade_date date          not null,
    cash       numeric(16,2) not null,
    holdings   numeric(16,2) not null,
    equity     numeric(16,2) not null,
    positions  integer       not null,
    primary key (run_id, trade_date)
);
