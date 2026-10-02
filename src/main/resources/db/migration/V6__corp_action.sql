-- Official corporate actions from NSE's daily PR archive (file bcddmmyyyy.csv). Each day's file lists the
-- actions announced so far, with ex-dates up to about a week ahead, so the same action appears on several
-- days. It is stored once; first_seen is the earliest file that listed it, which is when the market knew.
create table pr_file (
    id         bigserial   primary key,
    file_name  text        not null,
    sha256     char(64)    not null unique,
    file_date  date        not null unique,
    bc_rows    integer     not null,
    bc_skipped integer     not null,  -- rows without an ex-date (treasury bills, state bonds)
    loaded_at  timestamptz not null default now()
);

create table corp_action (
    symbol      text not null,
    series      text not null,
    ex_date     date not null,
    purpose     text not null,  -- exactly as published
    security    text,
    record_date date,
    first_seen  date not null,
    last_seen   date not null,
    primary key (symbol, series, ex_date, purpose)
);
create index corp_action_ex_date on corp_action (ex_date, symbol);

-- What the purpose text means, as read by PurposeParser. Rebuilt from corp_action whenever the parser
-- changes, so it is never edited by hand. An action with no row here was not understood.
create table corp_action_part (
    symbol       text    not null,
    series       text    not null,
    ex_date      date    not null,
    purpose      text    not null,
    part_no      integer not null,
    kind         text    not null,  -- SPLIT, CONSOLIDATION, BONUS, DIVIDEND, RIGHTS, DEMERGER, NO_PRICE_EFFECT
    label        text,
    ratio_new    numeric(14,4),     -- bonus and rights: new shares ...
    ratio_old    numeric(14,4),     -- ... for every this many held
    amount       numeric(14,4),     -- dividend per share, or rights premium
    fv_from      numeric(14,4),     -- face value before a split or consolidation
    fv_to        numeric(14,4),     -- face value after
    price_factor numeric(20,10),    -- multiply prices before the ex-date by this (splits, bonuses)
    primary key (symbol, series, ex_date, purpose, part_no),
    foreign key (symbol, series, ex_date, purpose) references corp_action on delete cascade
);
