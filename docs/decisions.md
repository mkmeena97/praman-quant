# Design decisions

Short records of choices that change what the system does, newest first. Each says what was decided, why,
and what would make us revisit it.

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
