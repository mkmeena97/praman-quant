-- A paper run made after the next session's open could have started (9:15 on the next weekday) cannot prove
-- its picks were written down in time. Such runs are kept, but their picks are not recorded as evidence.
alter table paper_run add column late boolean not null default false;

-- Runs made before this column existed: late if they ran at or after 9:15 (India time) on the next weekday
update paper_run set late = true
where (run_at at time zone 'Asia/Kolkata')
      >= (last_day + case extract(isodow from last_day) when 5 then 3 when 6 then 2 else 1 end) + time '09:15';
