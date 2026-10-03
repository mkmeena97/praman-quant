-- Correction to V7. The full history showed that in parts of 2023 NSE stopped listing an action on its
-- ex-date itself (it was listed only up to the day before), which V7 mistook for a withdrawal and which
-- hid most of that year's splits and bonuses. An action now counts as withdrawn only if a PR file dated after
-- its last listing and strictly BEFORE its ex-date no longer lists it. A rescheduled action still drops out
-- days ahead of its old ex-date, so it is still caught.
create or replace view corp_action_live as
select ca.*,
       exists (select 1 from pr_file f where f.file_date > ca.last_seen and f.file_date < ca.ex_date) as withdrawn
from corp_action ca;
