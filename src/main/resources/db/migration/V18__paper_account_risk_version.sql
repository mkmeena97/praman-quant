-- Which portfolio rules a paper account was opened under. 0: the per-trade limits only (accounts opened before
-- the portfolio brakes existed, such as 'main'); otherwise the risk.yaml version whose brakes and market filters
-- it uses. An account keeps its rules, so its replay keeps matching the picks it already wrote down.
alter table paper_account add column risk_version integer not null default 0;
