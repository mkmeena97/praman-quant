-- The tradable universe, rebuilt for the first trading day of each month (the "effective_from" day) from the
-- trading days strictly before it. Membership holds from effective_from until the next rebuild. Derived data:
-- it can always be rebuilt from price_raw, and a rebuild replaces it whole.
create table universe_build (
    effective_from date        primary key,
    rule_version   integer     not null,
    window_from    date        not null,
    window_to      date        not null,
    members        integer     not null,
    built_at       timestamptz not null default now()
);

create table universe_member (
    effective_from      date          not null references universe_build (effective_from),
    symbol              text          not null,
    isin                text          not null,
    rank                integer       not null,
    median_traded_value numeric(20,2) not null,
    days_traded         integer       not null,
    last_close          numeric(14,2) not null,
    primary key (effective_from, symbol)
);
create index universe_member_symbol on universe_member (symbol, effective_from);

-- For any loaded trading day, which universe applies (the latest rebuild on or before it).
create view universe_calendar as
select f.trade_date,
       (select max(b.effective_from) from universe_build b where b.effective_from <= f.trade_date) as effective_from
from import_file f;
