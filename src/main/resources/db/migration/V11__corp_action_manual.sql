-- Hand-checked corporate actions that NSE's PR archive is missing or has cut short. The archive's purpose text is
-- at most 25 characters, so "FV SPLT FRM RS 10/- TO RS 5/-" can arrive as "FV SPLT FRM RS 10/- TO RS" with the
-- new face value lost, and a few actions (Shriram Finance's split on 10 Jan 2025) are not listed at all.
-- Entries come from src/main/resources/data/manual-corp-actions.csv, each with its source, and are reloaded
-- whole on every corporate-action import. They are not trusted blindly: like every official record, a split or
-- bonus is applied to prices only if the actual prices confirm it (adj_event status CONFIRMED).
alter table corp_action add column source text not null default 'NSE';  -- NSE, or MANUAL
alter table corp_action add column note text;                           -- MANUAL: where the fact was checked

-- Same rule as V8; recreated so the view also carries the two new columns (a view keeps the columns it was made with).
drop view corp_action_live;
create view corp_action_live as
select ca.*,
       exists (select 1 from pr_file f where f.file_date > ca.last_seen and f.file_date < ca.ex_date) as withdrawn
from corp_action ca;
