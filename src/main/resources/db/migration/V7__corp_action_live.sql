-- NSE keeps listing an announced action in every daily PR file up to and including its ex-date (seen in the
-- real files). An action whose ex-date was moved or cancelled stops being listed early. So an action is treated
-- as withdrawn when some PR file dated after its last listing, and on or before its ex-date, no longer lists it.
-- (A rescheduled action shows up again as a separate row with its new ex-date.)
create view corp_action_live as
select ca.*,
       exists (select 1 from pr_file f where f.file_date > ca.last_seen and f.file_date <= ca.ex_date) as withdrawn
from corp_action ca;
