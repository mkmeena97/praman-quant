-- Paper trading: the daily picks are written down when they are issued and never changed afterwards. What
-- happened to them is worked out again on every run from the prices, and checked against what was issued.
create table paper_account (
    name         text        primary key,
    family       text        not null,
    variant      text        not null,          -- e.g. results(hold=60, surprise=5)
    params       text        not null,          -- the variant's parameters, name=value;...
    capital      numeric(14,2) not null,
    broker       text        not null,
    start_date   date        not null,          -- the first close at which picks were decided
    code_version text        not null,
    created_at   timestamptz not null default now()
);

create table paper_pick (
    account      text          not null references paper_account (name),
    signal_date  date          not null,        -- decided after this day's close, for the next session's open
    symbol       text          not null,
    quantity     bigint        not null,
    entry_high   numeric(14,2) not null,        -- buy at the open only if it is at most this
    stop         numeric(14,2) not null,
    target       numeric(14,2) not null,
    hold_days    integer       not null,
    rule         text          not null,
    code_version text          not null,
    issued_at    timestamptz   not null default now(),
    primary key (account, signal_date, symbol)
);

create table paper_run (
    id           bigserial   primary key,
    account      text        not null references paper_account (name),
    run_at       timestamptz not null default now(),
    last_day     date        not null,
    code_version text        not null,
    report       text        not null
);
