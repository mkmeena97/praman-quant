-- The dashboard's view of each paper account after its latest run (picks as cards, positions, trades, equity,
-- evidence), stored as one JSON document so the dashboard never has to replay the account itself.
-- Replaced on every run; the picks as issued and the daily reports stay in paper_pick and paper_run.
create table paper_snapshot (
    account  text        primary key references paper_account (name),
    last_day date        not null,
    run_at   timestamptz not null default now(),
    snapshot jsonb       not null
);
