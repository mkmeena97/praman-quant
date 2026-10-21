# Design decisions

Short records of choices that change what the system does, newest first. Each says what was decided, why,
and what would make us revisit it.

## 2026-10-03 — Adjusted prices apply only confirmed corporate actions

**Decision.** `price_adj` holds EQ prices with official splits, bonuses and consolidations applied backwards.
An official event is applied only when the actual prices confirm it: the first EQ close on or after the ex-date
against the last EQ close before it must match the official factor within 20%. Unconfirmed events are kept in
`adj_event` with their status and listed in the report, never applied silently. Dividends are not applied yet,
so this is a price series, not a total-return series. Raw prices are untouched.

**Why.** A wrong factor would put a fake jump into every backtest that touches the stock. Requiring the market
to agree with the record catches wrong records, wrong parses and moved ex-dates in one rule. The report also
lists any universe stock whose adjusted series still moves more than 35% in a day, so anything left over is seen.

## 2026-10-03 — Lessons from the full corporate-action history

**NSE sometimes adjusts its own "previous close".** On some ex-dates (HAL's 2023 split, for example) the
bhavcopy PREVCLOSE is already the post-split figure. Anything that measures a jump across an ex-date, and the
adjusted-price builder, must use the previous trading day's actual close from `price_raw`, never PREVCLOSE.

**Withdrawn actions.** NSE lists an announced action in the daily PR files until its ex-date (in parts of 2023
only until the day before). An action that stops being listed on a day strictly before its ex-date was moved or
cancelled (`corp_action_live.withdrawn`, rule corrected in V8 after the first version hid most of 2023's splits);
only live actions are used.

**A run finishes all its jobs.** A failed file is recorded and the run ends with an error after every job has
run, so a corporate-action problem no longer stops the universe build.

**Not every "bonus" is a share bonus.** A bonus of preference shares or debentures (`BONUS NCRPS 4:1`,
`BONUS DEBT1:1`) has no price factor.

## 2026-10-02 — Horizons: swing and long term now, intraday later; capital split into risk buckets

**Decision.** The user chooses a horizon (swing: days to weeks; long term: months, up to 6) and a risk appetite
(conservative, moderate, aggressive). Capital is split into three buckets, measured by price risk (volatility,
worst past fall), not labels. Starting splits, core / growth / aggressive: conservative 75/20/5, moderate
60/30/10, aggressive 40/40/20. They are tested in phase 3 against a single-bucket portfolio, then versioned as
config. The recommendation card shows the portfolio's worst loss if every stop is hit and how the mix behaved
in past stress periods. Intraday is deferred until after the live pilot.

**Why.** Both horizons work on the free daily data we already hold. Intraday needs minute data, a different cost
model, and is the least forgiving of errors. Buckets make the risk mix visible; the per-trade loss limit already
gives risky stocks smaller positions. A mix gives steadier results, not higher profit: in a crash most stocks fall
together, so the card shows measured stress numbers rather than a promise.

**Revisit if** phase 3 tests show the buckets add nothing over plain risk-based sizing, or minute data becomes
available and the live pilot is done.

## 2026-10-02 — Corporate actions come from NSE's daily PR archive

**Decision.** Official corporate actions are read from `bcddmmyyyy.csv` inside NSE's daily
`PRddmmyy.zip` (archives/equities/bhavcopy/pr). Each action is stored once with the purpose text exactly as
published, plus the first and last day it was listed (first_seen is when the market knew). `PurposeParser`
turns the text into typed parts (split, consolidation, bonus, dividend, rights, demerger) with a price factor
for splits, consolidations and bonuses. Unreadable text is never guessed: it is reported as not understood.

**Why.** Price-only guesses could not name combined split plus bonus events, ETF unit splits or special
dividends. The PR archive is free, daily, point in time, and comes from the same server as the price files.

**Check built in.** The report compares every official split or bonus with the actual price jump on the
ex-date, so a wrong record (or a wrong parse) shows up instead of silently distorting a backtest.

## 2026-10-02 — Tradable universe: top 500 by liquidity, not index membership

**Decision.** On the first trading day of each month, the universe is the 500 EQ company shares (ISIN
starting `INE`) with the highest median daily traded value over the previous 60 trading days, that traded on
at least 54 of those days and last closed at Rs 10 or more. Rules: `config/universe.yaml` (versioned and
guarded). Built by `UniverseBuilder`; stored in `universe_member` / `universe_build`.

**Why.** The roadmap planned NIFTY 100 + Midcap 150 + Smallcap 250 membership as it was on each date, but a
free point-in-time membership history is not available. A liquidity rank computed from our own data is
equally free of survivorship bias (it only uses days before the rebalance), is reproducible, keeps out penny
stocks and ETFs, and matches what we can actually trade at size. Traded value is not distorted by splits or
bonuses.

**Known limits.** A symbol change (rename) restarts that stock's history, so it can drop out for up to three
months. ETFs are excluded by ISIN prefix, which also excludes any non-INE company share.

**Revisit if** a reliable point-in-time index history becomes available, or if strategies need sector
balance that a pure liquidity rank does not give.

## 2026-10-02 — Big-move flags: price-only explanations are a reading aid, not truth

**Decision.** The `eq_move_class` view guesses why an EQ stock moved more than 20% (listing, split or bonus,
consolidation, gap, penny-stock tick noise). It changes no data. Price adjustment for backtests will use
official corporate-action records, not these guesses.

**Why.** The first full-history report showed the guesses work for clean cases but cannot name combined split
plus bonus events, ETF unit splits or special dividends, and that 47% of all EQ flags were 5-paise ticks on
stocks priced at a few paise.

## Hand-checked corporate actions (3 Oct 2026)

NSE's PR archive is the source of official corporate actions, but it has gaps: the purpose text is cut at 25
characters (CONCOR's 2018 split arrived as "FV SPLT FRM RS 10/- TO RS", without the new face value), and some
actions are missing altogether (Shriram Finance's split on 10 Jan 2025). Such actions go in
`src/main/resources/data/manual-corp-actions.csv`, one line each with the source where it was checked. They are
stored with source MANUAL and treated like official records: applied only when the prices on the ex-date confirm
them. The report lists split/bonus records with unreadable numbers and split-like moves with no confirmed event,
which is the work list for this file. Prices are never used to invent an action.

Index history: NSE published no index file for Monday 20 June 2016, so Nifty 50 has no close that day. A
benchmark return across it simply spans two days; nothing else is affected.

## Cost model: Upstox delivery charges (3 Oct 2026)

The broker is Upstox. `config/costs.yaml` version 2 holds its published delivery charges (Rs 20 brokerage per
order, DP Rs 20 + GST per stock per sell day) and the statutory ones (STT 0.1% each side, NSE 0.00307%, SEBI
Rs 10/crore, stamp duty 0.015% on buys, GST 18%), plus an assumed slippage of 0.1% each side, always against us.
`CostModel` works each order out like a contract note: charges to the paisa, STT to the rupee, GST on the
rounded charges. Today's rates are applied to the whole history: the backtest answers "what would this have
earned if traded now", not what a trader paid in 2016. A flat per-order brokerage makes small positions
expensive (about 0.9% round trip on Rs 10,000, 0.5% on Rs 25,000, before slippage), so the engine must count
it and the sizing rules must respect a minimum position size. To be checked against a real Upstox contract note.

Spot check (3 Oct 2026): KEC 14 Nov 2024 matched NSE's open, high and low exactly; the close differed by Rs 2.05
because websites show the last traded price, while NSE's official close is the average of the last 30 minutes.

## Backtest engine rules (3 Oct 2026)

- **Point in time.** At each close the strategy gets a `MarketView` for that day only. `History` throws if asked
  for a bar after the view's day. Earlier prices are restated only for splits and bonuses whose ex-date has
  passed (raw x factor(d) / factor(today)), so today's price is always the real traded price.
- **Fills.** Buy at the next open if it is at or below the top of the entry range and above the stop; a gap
  above the range is never chased. Stops are checked before targets; a gap through the stop fills at the open;
  stop and target on the same day count as a loss. No fill on a day whose high equals its low (locked at a
  circuit). An entry fills at most 1% of that day's traded value. Every fill gets 0.1% slippage against us and
  the full Upstox charges; DP is charged once per stock per sell day.
- **Time limit.** The entry day is holding day 1; after the close of the last holding day the position is sold
  at the next open.
- **Corporate actions.** Confirmed splits and bonuses restate held shares (fractions lost) and the stop and
  target. Dividends with a known amount are paid to holders on the ex-date. A demerger, scheme, capital
  reduction or delisting known before its ex-date makes the engine sell before it, and blocks new entries
  whose holding period would cross it; one announced too late is taken as it comes (the loss stays).
  A symbol rename (same ISIN, new symbol within 10 days) carries the position over.
- **Write-off.** A held stock with no trade for 20 trading days is written off at zero.
- **Sizing (simple, phase 2).** The largest quantity within: loss at stop with all costs <= 0.75% of equity, gap
  loss (2 ATR through the stop) <= 1.5%, 25% of equity per stock, 1% of 20-day average traded value, free cash.
  Then max 4 positions and 3% total open risk block new trades. Drawdown brakes, sector and correlation limits,
  confidence scaling and the EV check come with the risk and strategy phases.
- **Not yet:** dividends without an amount are not paid (pessimistic); taxes are not deducted.

## First real backtest: 55-day breakout, Rs 50,000, Upstox (3 Oct 2026)

Rs 50,000 became Rs 9,507 (-81%) from April 2016, against Nifty 50 +191%. 488 trades: -Rs 4,383 before
charges (slippage included), -Rs 36,110 in charges. The engine checks out; two real causes:
1. The breakout rule with this plan has no edge before costs (18% of trades reached the target).
2. Fixed charges swamp small positions: wide breakout stops (median 7.8%) let the Rs 375 loss limit buy only
   about Rs 1,400 of stock (median), and Rs 75 of charges per round trip is 5% of that. As equity fell the
   positions shrank further; from 2022 not even one share fitted the loss limit, so trading stopped.
Consequence: the expected-value check (costs as a share of the loss at stop) and a minimum position size are
needed before any rule is judged, and small capital needs fewer, larger positions or a cheaper broker.

## Golden cases (3 Oct 2026)

`docs/golden-cases.xlsx` holds five complete small backtests on one stock (Rs 50,000, moderate profile, Upstox):
target reached, stop hit, gap through the stop, time limit, and a 1:1 bonus while holding. Every number there is a
formula: ATR, 10-day low, stop, target, entry range, the 67-share size (and why 68 breaks the Rs 375 limit), every
charge, fill and the final cash. `GoldenCasesTest` runs the same cases through the real planner, sizer, cost model
and engine with nothing stubbed, and must match to the paisa. The numbers were first worked out by a separate
reference calculation that shares no code with the engine; engine, sheet and reference agree on all five.
Case 3 shows why the gap limit exists: a gap through the stop lost Rs 409.33, more than the Rs 375 per-trade limit.
Any change to a plan, sizing, cost or fill rule that moves a number must update both the sheet and the test.

## Validation: guarding against fooling ourselves (4 Oct 2026)

`pq.bat -Validate` judges a strategy family; nothing is promoted to paper trading without it.
1. **Look-ahead trap.** On sampled days each variant is built twice, from the full data and from a copy that
   ends that day (`MarketData.truncatedAt`); the signals must be identical. A strategy built from the data it may
   use cannot keep a private route to the future. If any day differs, the run is REFUSED and no result is shown.
   `LookAheadTrapTest` proves a strategy that reads tomorrow's close is caught. (Phase 2 exit gate.)
2. **Walk-forward.** For each year from 2020: every grid variant runs on the 4 years before; the one with the
   best Sharpe is then run on that year alone, with fresh capital. Only test years count for the gate.
3. **Variant log and deflated Sharpe.** Every backtest of every variant is stored in `strategy_variant` and never
   pruned. The deflated Sharpe ratio (Bailey and Lopez de Prado) discounts the test-year Sharpe for the number
   of distinct variants ever tried and the spread of their Sharpe ratios.
4. **Stability.** Each setting moved 20% down and up, one at a time; the Sharpe may fall by at most half.
5. **Monte Carlo.** Trade order reshuffled 1,000 times (fixed seed); the 95th percentile worst fall is used.
6. **Promotion gate** (`config/promotion.yaml`, versioned): the roadmap's table. Verdict REJECT if any check
   fails, NOT YET while a check cannot be run (market regimes come in phase 3), PROMOTE only if all pass.
The gate is applied to the top-500 liquidity universe (decided 2 Oct 2026), not the roadmap's original
Midcap 150 + Smallcap 250.

## Phase 3 start: market conditions, momentum and pullback (4 Oct 2026)

- **Market condition** (`regime` module), from the Nifty 50 up to each day only: rising if the close is at or above
  its 200-day average, else falling; volatile if the standard deviation of the last 20 daily log returns is above
  its median over the previous 200 days, else calm. The median split keeps calm and volatile days about equally
  common. Each test-year trade is labelled with the condition on its signal day.
- **Gate row now checked:** after removing the trades of the most profitable condition, the rest must not lose
  money. Not checked when most trades started before 221 days of Nifty history existed.
- **Momentum** (roadmap baseline): on the first trading day of each month, the top 10 universe stocks by return
  from 126 to 21 trading days ago, above their 200-day average; held up to 30 days. Grid: lookback 126/252 x
  hold 20/30.
- **Pullback in trend**: above the 200-day average, yesterday's 14-day RSI below 40, today's higher; held up to
  10 days. RSI uses simple averages (Cutler), so it needs no long warm-up. Grid: RSI 30/40 x hold 5/10.
- **Two-step judging** at small capital: a rule is first validated at Rs 5 lakh (charges do not decide the result),
  then the survivors at Rs 50,000 (is it tradeable for us). At Rs 50,000 every rule stops trading once equity falls
  to about Rs 39,000, because the charges-to-risk rule then refuses everything; final results there measure how
  fast that floor is reached more than the rule itself.

## Reports in plain words; a second broker for comparison (4 Oct 2026)

- **Plain words** in every backtest and validation report: picks per month, most stocks held at once, the typical
  (median) pick's amount, holding days and round-trip charges plus slippage as a percentage of the amount, the
  total charges and slippage as a share of the starting money, and one real pick (the one with the median amount)
  written out as the system would give it: buy price limit, target, stop, time limit, and what happened.
  Reason: "343 trades" read as "343 stocks at once"; the report must say it is about 3 picks a month for 10 years.
- **costs.yaml version 3** adds `alternatives` with Zerodha (zero delivery brokerage, DP Rs 13 + GST; taxes and
  exchange fees are the same for every broker). `pq.bat -Broker zerodha` runs a backtest or validation with those
  rates. Upstox stays the default because it is the account in use. The broker is part of a run's inputs hash, so
  an Upstox run and a Zerodha run are never compared as "the same inputs". Running another broker is not a new
  strategy variant: it does not raise the trial count of the deflated Sharpe.

## NSE company filings collector (4 Oct 2026)

- **What:** three NSE lists, from 2016: every company announcement (subject line, category, PDF link), insider and
  promoter trades disclosed under the SEBI insider-trading rules (who, buy or sell, how, quantity, value), and
  quarterly results filings (company, quarter, publication time, XBRL file). They feed the two event rules
  (results surprise, promoter buying), the negative-news risk filter and, later, news features. Overdue: the
  roadmap asked for a daily collector from phase 1, and news history that was never collected cannot be tested.
- **Stored as sent.** Each answer is saved as a JSON file (announcements one day per file, the others one week, on
  fixed chunk boundaries from 2016-01-01) and loaded unchanged as jsonb; PostgreSQL parses it. Fields are read
  through views (`filing_announcement`, `filing_insider_trade`, `filing_result`) that try the field names NSE is
  known to use. NSE's field names are not documented, so a wrong guess is fixed in a view, never by downloading
  again. The report lists every field name NSE actually sent.
- **Times:** NSE's several date formats are each recognised by pattern; anything else is null, never guessed.
  `pq_first_open_after(t)` gives the first trading day whose 9:15 open comes after a publication: the earliest
  session anyone could act on it. Event rules must use that, not the filing date.
- **Fails closed:** an answer that is not JSON (NSE sends an HTML page when it distrusts the session) or has no
  list in it is refused, never stored as a day without filings. The last three days are fetched again on every
  run, because late filings can still appear; a changed file replaces its earlier rows.
- **Cut-off check:** the report shows the largest file per kind and how many files share that size, to catch NSE
  silently capping a list.
- **First run (2024-06-03 to 2024-07-19):** NSE answered every request; all field names the views read exist,
  and 100% of rows have a symbol and a publication time. 21,298 announcements, 2,998 insider trades and 815 results
  filings in seven weeks; the largest files (1,063 / 636 / 377 rows) are unique sizes, so no sign of a cap. The
  full download fetches insider trades and results first (the event rules need them) and announcements last
  (about 4 hours, about 1.2 GB). Open point: about a sixth of insider rows have person category "-"; to be
  understood before the promoter-buying rule relies on that column.

## Full filings history, and the first event study (4 Oct 2026)

- **Downloaded 2016-01-01 to 2026-10-04:** 1,315,665 announcements, 337,373 insider trades, 108,998 results
  filings; every row has a symbol and a publication time; no list looks capped (largest files 2,194 / 3,455 /
  1,691 rows, each size unique).
- **Two gaps.** (1) Results filings thin out from early 2025 (3,958 rows in 2025, 28 in 2026, against 14,329 in
  2024): SEBI's integrated filing (financials) replaced the separate results filing for quarters from December
  2024, and NSE lists those elsewhere. (2) Insider trades stop after 2 May 2026. Insider rows also fall from about
  58,000 a year (2018) to about 13,500 (2025), consistent with SEBI's move from company filings to system-driven
  disclosures by the depositories (physical Reg. 7(2) filings optional from April 2021). The new NSE addresses
  are to be found from the browser's network panel on the NSE pages; until then results timing can come from the
  announcements ("Financial Result Updates", "Outcome of Board Meeting"), which are complete to today.
- **Data cautions seen:** NSE's value field has typing errors (promoter sales adding up to Rs 61 lakh crore), so
  the event study values purchases from our own prices (quantity x previous close). Same-day buys by promoters
  matched by sales of the promoter group are transfers inside the family and are excluded.
- **Event study, promoter open-market purchases** (`scripts/sql/event-promoter-buying.sql`, `pq.bat -EventStudy`):
  entry at the first 9:15 open after publication; moves over 5, 20 and 60 trading days against the Nifty 50 and
  against the average top-500 stock over the same days; split by purchase size, by disclosure delay and by year.
  Only measures; any rule built on it goes through the full validation and its variant log.
- **Result (4,166 purchases in the top-500 universe, 2016 to April 2026):** after the first open following the
  disclosure, the stock beat the average top-500 stock by +0.41% (5 days), +0.83% (20) and +1.40% (60) on
  average, each about five standard errors from zero, and the 20-day average was positive in 10 of 11 years. But
  the median is about zero (+0.07% at 20 days) and only 50% of purchases beat the average stock: the average
  comes from a minority of large winners. Before costs, 0.8% in 20 days is about one round trip of costs at our
  size. Smaller purchases (under Rs 10 lakh) look better (+1.51%, median +0.96%, 368 cases), but that is one slice
  among several looked at, so it is a hypothesis, not a finding.
- **Decision:** by the roadmap's own rule (keep an event type only if its effect is consistent and beats costs),
  promoter buying is **not** a standalone strategy. It is kept as an input for the later model (phase 5), where
  it can combine with other signals. Results timing for 2025-26 comes from announcements ("Outcome of Board
  Meeting", "Financial Result Updates", "Integrated Filing- Financial"); insider trades end in April 2026 until
  NSE's new list address is found.

## Event study: drift after a results surprise (5 Oct 2026)

Design fixed before running (`scripts/sql/event-results-surprise.sql`): one event per company per quarter (the
first results publication, nothing else from that company in the 45 days before); surprise = the move from the
last close before publication to the close of the second session anyone could act in, minus the average top-500
stock; fixed buckets (below -5%, -5 to -2, -2 to +2, +2 to +5, above +5%); drift = buy at the third session's open,
hold 5, 20 or 60 sessions, against the average top-500 stock. Top-500 universe of the month only; before costs.
Only buying is possible with delivery trades, so the positive buckets are what could become a rule.
- **Result (18,541 results events in the top-500 universe, 2016 to 2026):** the drift after the reaction lines up
  with the size of the surprise in every horizon. Over 60 trading days, against the average top-500 stock:
  fell more than 5%: -2.13% (median -3.90%, 39% beat the average); fell 2-5%: -0.90%; within 2%: +0.17%; rose
  2-5%: +0.85%; rose more than 5%: +2.24% (median -0.23%, 49% beat it). Over 20 days the "rose more than 5%" group
  averaged +1.25% (about six standard errors), positive in all 11 years; the "fell more than 5%" group was
  negative in 10 of 11 years. Medians are below zero in every group because a few big winners lift the average
  stock; against the no-surprise group's median (-0.81% at 20 days), the big positive surprises are about +1.1
  points better and the big negative ones about 1.3 points worse. Results seasons cluster many events on the
  same days, so the standard errors are somewhat too small.
- **Decision:** the effect is consistent and ordered the way the theory says, and on the buy side it is about
  1.5 to 2 times one round trip of costs. It goes forward as a rule into the full validation (walk-forward, costs,
  stability, the promotion gate). The falling side cannot be traded with delivery, but "fell more than 5% on
  results" is a candidate warning for every other rule (avoid buying for the next weeks).

## Results-surprise rule (5 Oct 2026)

`ResultsSurpriseStrategy`, family `results`: at the close of the second session after a results publication,
signal stocks that beat the universe average since the last close before the news by more than `surprise`
percent; buy at the next open (the plan module sets entry range, stop and target as for every rule); held up to
`hold` trading days; biggest surprise first. Base variant fixed before any backtest: surprise 5 (the event study's
bucket), hold 30 (the roadmap's time limit for this rule). Walk-forward grid: surprise 5/8 x hold 30/60; every
variant counts as a trial. Results events enter the market data from their first tradable session only, so the
look-ahead check covers them.
- **Validation 6 (Rs 5 lakh, Upstox charges): REJECT, 8 of 11 checks passed.** Test years: price moves
  +Rs 2,08,515, slippage -Rs 16,650, charges -Rs 32,461, net +Rs 1,53,410; profit factor 1.44; 5 of 7 years
  profitable; Monte Carlo worst fall 9.2%; Sharpe 0.78 against the Nifty's 0.59. Failed: 199 test trades (200
  needed), Sharpe 0.78 (0.8 needed), deflated Sharpe 0.86 after 8 variants (0.95 needed). The first rule whose
  own price moves are positive in unseen years and survive costs. The gate is not changed after seeing this:
  it was fixed before any rule was tested, which is what makes a PROMOTE trustworthy.
- **Validation 7 (Rs 50,000, Zerodha charges): REJECT, 4 of 11 passed.** Test years: price moves +Rs 16,041,
  slippage and charges -Rs 5,980 (37% of the edge), net +Rs 9,336; Sharpe 0.55, below the Nifty's 0.59. The
  edge is still there, but at Rs 50,000 the 0.75% risk limit makes positions small (median Rs 4,180, about 2
  held at once), so most money sits idle and fixed costs take a third of the gain. At this size, an index fund
  did better.
- Both runs: every walk-forward window chose the 60-day hold, and losses concentrate in falling, volatile
  markets (the roadmap's "no new swing longs in a bearish regime" rule, written before this test, is the
  natural next variant; it will count as a trial).

## Longer holds, and paper trading (5 Oct 2026)

- **The results rule now holds up to 60 trading days** (base variant results(hold=60, surprise=5)). The owner's
  decision after validations 6 and 7, where every walk-forward window chose the 60-day hold. Recorded plainly:
  this default was set after seeing results, so it is not the pre-registered one (30), and backtests of it are
  not fresh evidence. The 60-day variant was already among the 8 variants tried, so the trial count is unchanged;
  its stability neighbours (48 and 72 days) will be new trials when it is validated again. The evidence that
  counts from here is paper trading.
- **Paper trading** (`pq.bat -Today`, package `paper`): every trading evening, after updating all data, the paper
  account is replayed from its start with the same engine, plans, sizing and costs as every backtest, and the
  engine's decisions at the last close become the picks for the next open (`BacktestEngine.run(settings, true)`;
  a test checks that these are exactly what the engine buys the next morning, and that asking for them changes
  nothing else). Picks are written down when issued and never changed: a second run on the same day keeps the
  first issue. Each run checks the replay against every pick issued before; a purchase that was never issued,
  or a different quantity, means the data or code changed (or a day was skipped) and is reported as not clean
  evidence. The account's rule variant, capital and broker are fixed when it is opened (default: results rule,
  Rs 50,000, Zerodha charges).
- **First -Today run (5 Oct, 10:50 am):** worked end to end; the last trading day in the data was Thursday 1 Oct
  (2 Oct was Gandhi Jayanti), no picks. It exposed a gap, now closed: a run made after the next session could
  have opened (9:15 on the next weekday) cannot prove its picks were written down in time. Such a run is now
  stored as late, its picks are shown "for information only" and not recorded, and purchases the replay makes on
  days without a timely report are listed as "not evidence" (not an error). Only a replay that disagrees with a
  timely record raises the warning, because that means the data or the code changed. The report no longer names
  a single next-open date: holidays are not known in advance, so it says "Mon 5 Oct unless that is a holiday".

## Dashboard (21 Oct 2026)

- **What it is:** `pq.bat -Ui` serves a read-only dashboard at http://127.0.0.1:8080 from the same Spring Boot
  app. Each paper run now also stores a snapshot of the account as one JSON document (`paper_snapshot`, V17):
  the next session's picks as recommendation cards, open positions, closed trades, daily equity with the Nifty
  rebased to the same start, the turned-down reasons and the evidence check. The dashboard reads that snapshot
  and the stored runs, validations and backtests; it never replays, recalculates or changes anything.
- **The recommendation card's numbers come from the engine and the cost model:** quantity and loss at the stop
  from the position sizer; profit at the target is worked out at the top of the buy range and at the target, with
  slippage and every charge (DP included), so it is the conservative figure. The "why" text is filled from the
  same measurement the rule used (`ResultsSurpriseStrategy.measure`, which `signals` now also uses: behaviour
  unchanged, its tests pass), never written by a model.
- **Plain HTML and JavaScript instead of React (roadmap: React + MUI).** The build workspace cannot reach the npm
  registry, so a React app could not be built or tested there, and a static page needs nothing installed on the
  owner's PC. All money is still calculated in Java; the page only formats it. Moving to React later is possible
  without changing the API.
- **Bound to 127.0.0.1** (no login), and batch runs keep `web-application-type=none`, so `-Today` works while the
  dashboard is open.

## Portfolio brakes and market filters (21 Oct 2026, risk.yaml version 3)

- **Enforced now** (`risk.RiskGuard`, checked at each close before any new trade; it can only block or halve new
  trades, never enlarge one, and never sells what is held): the kill switch (10% below the peak, or 6 losing trades
  in a row: no new trades for 60 trading days), drawdown brake 2 (8%: no new trades for 20 trading days), the daily
  brake (equity down 2% since the previous close: none that day), the market filters (no new longs while the Nifty
  is in a falling trend, i.e. below its 200-day average with the 50-day below the 200-day; none while under 40% of
  universe stocks are above their own 200-day average), drawdown brake 1 (5%: half size), and the correlated-pair
  rule (a candidate whose last 60 daily returns correlate above 0.7 with a stock held or chosen that day is bought
  at half size). Half sizes are applied inside the sizer, so the charges and open-risk checks judge the final
  quantity.
- **A pause ends by itself in a backtest**: the roadmap says "review required" / "locked until a manual review";
  a backtest cannot hold a review, so after the pause the peak is reset to the equity at that time and the losing
  streak is cleared. The pause lengths are in risk.yaml (`praman.guard`).
- **Not yet enforced:** the 40% sector cap (no sector data yet) and the India VIX half-size rule (VIX history not
  loaded yet). Both stay in the config as limits to add.
- **Look-ahead:** breadth and trend at a day use only bars up to that day; a test checks they are identical on data
  cut at that day.
- **Counting trials honestly:** the same rule under the brakes behaves differently, so validations now log each
  variant with " +brakes(risk v3)" appended; the deflated Sharpe counts those as new trials.
- **Paper accounts keep their rules:** 'main' was opened without the brakes (risk_version 0, V18) and stays that
  way, so its replay keeps matching what it wrote down. `-Today` now also runs a second account, 'brakes', opened on
  its first run with the brakes on. Running both side by side shows what the brakes change, on live data.

## Telegram alert (21 Oct 2026)

- After the first `-Today` run of an evening, each paper account sends one Telegram message in the roadmap's short
  form: action, quantity, entry range, stop, target, rupees lost at the stop and the last holding day; or "No
  picks"; plus "TOO LATE" or the evidence WARNING when they apply. Repeat runs the same evening send nothing.
- The bot token and chat id are read from the environment variables PRAMAN_TELEGRAM_TOKEN and PRAMAN_TELEGRAM_CHAT
  only; without them nothing is sent. A failed send is logged (never the token) and never stops the run.
  `pq.bat -TelegramTest` checks the setup.

## Review of the risk engine (21 Oct 2026)

An independent read of the money paths found no position sized wrongly, and these gaps, now fixed:
- The kill switch's 10% is measured from the highest equity ever; a drawdown-brake pause resets only the brake's own
  peak. Before, repeated 8% brake pauses could walk an account far below its high without tripping the kill switch.
- A drawdown brake and a correlated holding no longer compound to quarter size: the result is at most half size.
- A position already due to be sold at the next open no longer counts for the correlation check.
- `-Today` with two accounts: one account failing no longer stops the other (the run still ends with an error);
  the Telegram alert is sent right after the day's picks are recorded, and the dashboard snapshot can no longer
  stop either.
- Card percentages are of the account's value now (the base the sizer used), not of the starting capital.
- A failed Telegram send logs only the HTTP status, never a response body that could echo the token.
