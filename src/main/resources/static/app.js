// Praman Quant dashboard: shows what the evening run stored. It calculates nothing about trades itself.
"use strict";

const main = document.getElementById("main");
const accountSelect = document.getElementById("account");
const state = { account: null, accounts: [] };

// ---------------------------------------------------------------- formatting
const inr = new Intl.NumberFormat("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const inr0 = new Intl.NumberFormat("en-IN", { maximumFractionDigits: 0 });
const rs = (x) => (x == null ? "–" : "₹" + inr.format(x));
const rs0 = (x) => (x == null ? "–" : "₹" + inr0.format(x));
const signed = (x) => (x == null ? "–" : (x > 0 ? "+" : x < 0 ? "−" : "") + "₹" + inr.format(Math.abs(x)));
const pct = (x, digits = 1) => (x == null ? "–" : (x > 0 ? "+" : x < 0 ? "−" : "") + Math.abs(x).toFixed(digits) + "%");
const tone = (x) => (x == null || x === 0 ? "" : x > 0 ? "gain" : "loss");
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

function day(iso, withYear = true) {
  if (!iso) return "–";
  const d = new Date(iso + "T00:00:00");
  return d.toLocaleDateString("en-IN", { weekday: "short", day: "numeric", month: "short", ...(withYear ? { year: "numeric" } : {}) });
}
function when(isoTime) {
  if (!isoTime) return "–";
  return new Date(isoTime).toLocaleString("en-IN", { timeZone: "Asia/Kolkata", day: "numeric", month: "short", hour: "numeric", minute: "2-digit" });
}

// ---------------------------------------------------------------- data
async function get(path) {
  const r = await fetch("api" + path, { headers: { Accept: "application/json" } });
  if (r.status === 404) return null;
  if (!r.ok) throw new Error(`The dashboard server answered ${r.status} for ${path}.`);
  return r.json();
}

// ---------------------------------------------------------------- pages
const pages = { today, portfolio, history, runs, research };

async function route() {
  const [, page = "today", arg] = location.hash.split("/");
  const name = pages[page] ? page : "today";
  document.querySelectorAll(".bar nav a").forEach((a) => a.toggleAttribute("aria-current", a.dataset.page === name));
  if (document.querySelector(".bar nav a[aria-current]")) document.querySelector(".bar nav a[aria-current]").setAttribute("aria-current", "page");
  try {
    await pages[name](arg);
  } catch (e) {
    main.innerHTML = `<h1>Could not load this page</h1><p class="notice">${esc(e.message)} Is <b>scripts\\pq.bat -Ui</b> still running? Start it again, then reload this page.</p>`;
  }
  main.focus({ preventScroll: true });
}

async function snapshotOrExplain() {
  if (!state.account) {
    main.innerHTML = `<h1>No paper account yet</h1>
      <div class="empty"><p>Run <b>scripts\\pq.bat -Today</b> after 7 pm on a trading day. It opens the paper account and writes down the first picks.</p></div>`;
    return null;
  }
  const s = await get("/paper/" + encodeURIComponent(state.account));
  if (!s) {
    main.innerHTML = `<h1>Nothing to show yet for '${esc(state.account)}'</h1>
      <div class="empty"><p>The dashboard reads what the evening run stores. Run <b>scripts\\pq.bat -Today</b> once with this version, then reload this page.</p></div>`;
  }
  return s;
}

// Today: the decision for the next session
async function today() {
  const s = await snapshotOrExplain();
  if (!s) return;
  const n = s.picks.length;
  const head = n === 0 ? `${day(s.nextSession, false)}: no purchase`
    : `${day(s.nextSession, false)}: buy ${n === 1 ? s.picks[0].symbol : n + " stocks"} at the open`;
  const status = s.recorded
    ? `<span class="flag ok">Written down before the open: counts as paper evidence</span>`
    : `<span class="flag bad">Too late to count: ran after 9:15 on ${day(s.nextSession, false)}</span>`;
  let body = "";
  if (!s.recorded) {
    body += `<p class="notice">This run happened after the session it is for could have opened, so its picks are shown for information only and are not recorded. Run <b>-Today</b> in the evening, after NSE publishes the day's files (usually by 7 pm).</p>`;
  }
  if (n === 0) {
    const reasons = s.turnedDown.slice(0, 4).map((r) => `<li>${esc(r.reason)}: ${r.count}</li>`).join("");
    body += `<div class="empty"><h3>Nothing qualified after the close of ${day(s.lastDay)}</h3>
      <p>The rule: ${esc(s.account.rule)}</p>
      <p class="muted">Most days have no pick. The rule only buys after a company's quarterly results surprise the market.</p>
      ${reasons ? `<p class="small muted">Candidates turned down since the account started, most common first:</p><ul class="small">${reasons}</ul>` : ""}</div>`;
  } else {
    body += s.picks.map((p) => ticket(p, s)).join("");
  }
  main.innerHTML = `<h1>${esc(head)}</h1>
    <div class="status">${status}<span class="muted">Prices up to the close of ${day(s.lastDay)} · run ${when(s.runAt)}</span></div>
    ${body}
    <h2>Account</h2>${figures(s)}`;
}

function figures(s) {
  const m = s.summary;
  return `<dl class="figures">
    <div><dt>Value now</dt><dd>${rs0(m.equity)}</dd></div>
    <div><dt>Since ${day(s.account.startDate)}</dt><dd class="${tone(m.returnPct)}">${pct(m.returnPct)}</dd></div>
    <div><dt>Nifty 50, same days</dt><dd class="${tone(m.niftyReturnPct)}">${pct(m.niftyReturnPct)}</dd></div>
    <div><dt>Cash</dt><dd>${rs0(m.cash)}</dd></div>
    <div><dt>Open positions</dt><dd>${m.openPositions}</dd></div>
    <div><dt>Closed trades won</dt><dd>${m.won} of ${m.closedTrades}</dd></div>
  </dl>
  <p class="small muted">Paper account '${esc(s.account.name)}': ${esc(s.account.variant)}, started with ${rs0(s.account.capital)}, ${esc(s.account.broker)} charges${s.account.riskRules ? "; " + esc(s.account.riskRules) : ""}.</p>`;
}

// One pick as an order ticket: the price ladder shows where the stop, the buy range and the target sit.
function ticket(p, s) {
  return `<article class="ticket" aria-label="Buy ${esc(p.symbol)}">
    <div class="ladder">${ladder(p)}</div>
    <div class="ticket-body">
      <div class="ticket-head"><span class="sym">${esc(p.symbol)}</span>
        ${p.recorded ? `<span class="flag ok">Recorded</span>` : `<span class="flag bad">Not recorded</span>`}</div>
      <p class="action">Buy <b class="num">${p.quantity}</b> shares at the open on ${day(p.buyOn, false)}, only if the opening price is between ${rs(p.entryLow)} and ${rs(p.entryHigh)}.</p>
      <dl class="facts">
        <dt>Money needed</dt><dd class="num">about ${rs0(p.invest)} <span class="muted">(${p.investPctCapital}% of the account)</span></dd>
        <dt>If it reaches the target</dt><dd class="num gain">sell at ${rs(p.target)}: about ${signed(p.profitAtTarget)} after charges (${pct(p.profitPctPosition)})</dd>
        <dt>If it falls to the stop</dt><dd class="num loss">sell at ${rs(p.stop)}: about −${rs(p.lossAtStop)} after charges (${p.lossPctCapital}% of the account)</dd>
        <dt>Otherwise</dt><dd>sell at the open after ${p.holdDays} trading days (about ${day(p.sellByAbout)})</dd>
        <dt>Skip it if</dt><dd>it opens above ${rs(p.entryHigh)} or at or below ${rs(p.stop)}. Never chase a gap.</dd>
      </dl>
      <p class="why">${esc(p.why)}</p>
      <p class="small muted">Place the stop-loss order (GTT) at the broker as soon as you buy. All rupee figures are estimates after charges and before tax; the target is a possible outcome, not a promise.</p>
    </div>
  </article>`;
}

function ladder(p) {
  // Price scale from a little below the stop to a little above the target
  const lo = p.stop, hi = p.target, pad = (hi - lo) * 0.12;
  const top = hi + pad, bot = lo - pad, H = 240, W = 190;
  const y = (v) => 14 + ((top - v) / (top - bot)) * (H - 28);
  const line = (v, label, cls, color) => `
    <line x1="58" x2="118" y1="${y(v)}" y2="${y(v)}" stroke="${color}" stroke-width="2"/>
    <text x="124" y="${y(v) + 4}" font-size="12" fill="${color}">${label}</text>
    <text x="52" y="${y(v) + 4}" font-size="12" text-anchor="end" fill="var(--ink)" class="${cls}">${inr.format(v)}</text>`;
  return `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Stop ${inr.format(p.stop)}, buy between ${inr.format(p.entryLow)} and ${inr.format(p.entryHigh)}, target ${inr.format(p.target)}">
    <line x1="88" x2="88" y1="${y(top)}" y2="${y(bot)}" stroke="var(--rule)" stroke-width="2"/>
    <rect x="70" y="${y(p.target)}" width="36" height="${y(p.entryHigh) - y(p.target)}" fill="var(--gain)" opacity=".12"/>
    <rect x="70" y="${y(p.entryLow)}" width="36" height="${y(p.stop) - y(p.entryLow)}" fill="var(--loss)" opacity=".12"/>
    <rect x="66" y="${y(p.entryHigh)}" width="44" height="${Math.max(3, y(p.entryLow) - y(p.entryHigh))}" fill="var(--range)" rx="2"/>
    ${line(p.target, "target", "", "var(--gain)")}
    <text x="124" y="${(y(p.entryHigh) + y(p.entryLow)) / 2 + 4}" font-size="12" fill="var(--range)">buy</text>
    <text x="52" y="${y(p.entryHigh) + 4}" font-size="12" text-anchor="end" fill="var(--ink)">${inr.format(p.entryHigh)}</text>
    ${line(p.stop, "stop", "", "var(--loss)")}
  </svg>`;
}

// Portfolio: open paper positions
async function portfolio() {
  const s = await snapshotOrExplain();
  if (!s) return;
  const rows = s.holdings.map((h) => {
    const place = h.lastClose == null ? null : Math.min(1, Math.max(0, (h.lastClose - h.stop) / (h.target - h.stop)));
    return `<tr><td><b>${esc(h.symbol)}</b></td><td>${day(h.entryDate, false)}</td><td class="r num">${h.quantity}</td>
      <td class="r num">${rs(h.entryPrice)}</td><td class="r num">${rs(h.lastClose)}</td>
      <td class="r num ${tone(h.changePct)}">${pct(h.changePct)}</td>
      <td class="r num loss">${rs(h.stop)}</td>
      <td>${place == null ? "" : `<div class="track" title="Where the last close sits between the stop and the target"><i style="left:calc(${(place * 100).toFixed(1)}% - 1px)"></i></div>`}</td>
      <td class="r num gain">${rs(h.target)}</td>
      <td class="r num">${h.daysHeld} of ${h.maxHoldingDays}</td>
      <td>${h.sellAtNextOpen ? `<span class="flag bad">Sell at the next open: ${esc(h.sellAtNextOpen)}</span>` : "Hold"}</td></tr>`;
  }).join("");
  main.innerHTML = `<h1>Open positions</h1>
    <div class="status"><span class="muted">After the close of ${day(s.lastDay)}</span></div>
    ${s.holdings.length === 0 ? `<div class="empty"><p>No open paper positions. Money stays in cash until the rule finds a stock.</p></div>`
      : `<div class="table-wrap"><table><thead><tr><th>Stock</th><th>Bought</th><th class="r">Shares</th><th class="r">Bought at</th><th class="r">Last close</th><th class="r">Change</th><th class="r">Stop</th><th>Stop to target</th><th class="r">Target</th><th class="r">Day</th><th>Next step</th></tr></thead><tbody>${rows}</tbody></table></div>`}
    <h2>Account</h2>${figures(s)}`;
}

// History: the account against the Nifty, closed trades and the evidence check
async function history() {
  const s = await snapshotOrExplain();
  if (!s) return;
  const t = s.closed.map((c) => `<tr><td><b>${esc(c.symbol)}</b></td><td>${day(c.entryDate)}</td><td class="r num">${c.quantity}</td>
    <td class="r num">${rs(c.entryPrice)}</td><td>${day(c.exitDate)}</td><td class="r num">${rs(c.exitPrice)}</td><td>${esc(c.exitReason)}</td>
    <td class="r num">${c.daysHeld}</td><td class="r num">${rs(c.charges)}</td><td class="r num ${tone(c.netPnl)}">${signed(c.netPnl)}</td></tr>`).join("");
  const e = s.evidence;
  const evidence = e.clean
    ? `<p><span class="flag ok">Clean</span> ${e.matching} purchases match picks written down before the open. ${e.notFilled} issued picks were not bought (the open was above the price limit or below the stop).</p>`
    : `<p class="notice"><b>The replay differs from what was written down</b>, so the data or the code has changed since. These trades are not clean evidence:<br>${e.changed.map(esc).join("<br>")}</p>`;
  main.innerHTML = `<h1>Account history</h1>
    <div class="status"><span class="muted">${esc(s.account.variant)} since ${day(s.account.startDate)}, ${rs0(s.account.capital)} at the start</span></div>
    <div class="chart"><div class="legend"><span class="acct">This account</span><span class="nifty">Nifty 50, scaled to the same start</span></div>
      ${lineChart(s.equity.map((p) => ({ d: p.date, a: p.equity, b: p.nifty })))}</div>
    <h2>Closed trades</h2>
    ${s.closed.length === 0 ? `<div class="empty"><p>No closed paper trades yet. A trade closes at its target, its stop, or after its time limit.</p></div>`
      : `<p>${s.summary.won} of ${s.summary.closedTrades} won; together <b class="num ${tone(s.summary.closedPnl)}">${signed(s.summary.closedPnl)}</b> after charges.</p>
      <div class="table-wrap"><table><thead><tr><th>Stock</th><th>Bought</th><th class="r">Shares</th><th class="r">At</th><th>Sold</th><th class="r">At</th><th>Why sold</th><th class="r">Days</th><th class="r">Charges</th><th class="r">Result</th></tr></thead><tbody>${t}</tbody></table></div>`}
    <h2>Evidence check</h2>${evidence}
    ${e.notInTime.length ? `<p class="small muted">Not evidence (decided on a day without a report in time): ${e.notInTime.map(esc).join(", ")}</p>` : ""}`;
}

// A line chart of one or two series over dates. Series b is optional (e.g. the Nifty).
function lineChart(points, opts = {}) {
  const W = opts.width || 960, H = opts.height || 260, L = 64, R = 12, T = 10, B = 26;
  if (points.length < 2) return `<p class="muted small" style="padding:8px">The chart appears after the second trading day.</p>`;
  const vals = points.flatMap((p) => [p.a, p.b]).filter((v) => v != null);
  let lo = Math.min(...vals), hi = Math.max(...vals);
  if (hi === lo) { hi += 1; lo -= 1; }
  const padv = (hi - lo) * 0.08; lo -= padv; hi += padv;
  const x = (i) => L + (i / (points.length - 1)) * (W - L - R);
  const y = (v) => T + ((hi - v) / (hi - lo)) * (H - T - B);
  const path = (key) => points.map((p, i) => (p[key] == null ? null : `${x(i).toFixed(1)},${y(p[key]).toFixed(1)}`))
    .filter(Boolean).map((xy, i) => (i ? "L" : "M") + xy).join("");
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((f) => lo + f * (hi - lo));
  const dateIdx = [...new Set([0, Math.floor((points.length - 1) / 2), points.length - 1])];
  return `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${esc(opts.label || "Account value over time")}">
    ${ticks.map((v) => `<line x1="${L}" x2="${W - R}" y1="${y(v)}" y2="${y(v)}" stroke="var(--rule)"/><text x="${L - 6}" y="${y(v) + 4}" text-anchor="end">${rs0(v)}</text>`).join("")}
    ${dateIdx.map((i) => `<text x="${x(i)}" y="${H - 6}" text-anchor="${i === 0 ? "start" : i === points.length - 1 ? "end" : "middle"}">${day(points[i].d)}</text>`).join("")}
    ${points.some((p) => p.b != null) ? `<path d="${path("b")}" fill="none" stroke="var(--slate)" stroke-width="1.5" stroke-dasharray="4 3"/>` : ""}
    <path d="${path("a")}" fill="none" stroke="var(--range)" stroke-width="2.2"/>
  </svg>`;
}

// Daily runs: every evening run and whether it counted
async function runs(id) {
  if (!state.account) return snapshotOrExplain();
  const list = await get("/paper/" + encodeURIComponent(state.account) + "/runs");
  const rows = list.map((r) => `<tr class="click${String(r.id) === id ? " sel" : ""}" tabindex="0" data-href="#/runs/${r.id}">
    <td>${day(r.lastDay, false)}</td><td>${when(r.runAt)}</td>
    <td>${!r.counted ? `<span class="muted">repeat, not counted</span>` : r.late ? `<span class="flag bad">Too late</span>` : `<span class="flag ok">On time</span>`}</td>
    <td class="r num">${r.counted && !r.late ? r.picksRecorded : "–"}</td></tr>`).join("");
  const rep = id ? await get("/runs/" + encodeURIComponent(id)) : null;
  main.innerHTML = `<h1>Daily runs</h1>
    <p class="muted">Only the first run after each close counts, and only if it ran before 9:15 the next trading morning.</p>
    <div class="split">
      <div class="table-wrap"><table><thead><tr><th>Prices up to</th><th>Ran</th><th>Counts?</th><th class="r">Picks</th></tr></thead><tbody>${rows || `<tr><td colspan="4" class="muted">No runs yet.</td></tr>`}</tbody></table></div>
      <div>${rep ? `<h3>Report for the close of ${day(rep.lastDay)}, run ${when(rep.runAt)}</h3><div class="report">${esc(rep.report)}</div>` : `<p class="muted">Choose a run to read its report.</p>`}</div>
    </div>`;
  bindRows();
}

// Research: validations and backtests
async function research(arg) {
  const [kind, id] = (arg || "").split(":");
  const [vals, bts] = await Promise.all([get("/validations"), get("/backtests")]);
  let detail = `<p class="muted">Choose a validation or a backtest to see it.</p>`;
  if (kind === "v" && id) {
    const v = await get("/validations/" + encodeURIComponent(id));
    if (v) detail = `<h3>Validation of '${esc(v.family)}', ${when(v.startedAt)}: <span class="badge ${esc(v.verdict)}">${esc(v.verdict)}</span></h3><div class="report">${esc(v.report)}</div>`;
  } else if (kind === "b" && id) {
    const b = await get("/backtests/" + encodeURIComponent(id));
    if (b) {
      const r = b.run;
      const t = b.trades.slice(-300).reverse().map((c) => `<tr><td>${esc(c.symbol)}</td><td>${day(c.entryDate)}</td><td>${day(c.exitDate)}</td><td>${esc(c.exitReason)}</td><td class="r num ${tone(c.netPnl)}">${signed(c.netPnl)}</td></tr>`).join("");
      detail = `<h3>${esc(r.strategy)}, ${day(r.from)} to ${day(r.to)}, ${rs0(r.capital)}</h3>
        <dl class="figures">
          <div><dt>Return</dt><dd class="${tone(r.totalReturnPct)}">${pct(r.totalReturnPct)}</dd></div>
          <div><dt>Nifty 50</dt><dd class="${tone(r.niftyReturnPct)}">${pct(r.niftyReturnPct)}</dd></div>
          <div><dt>Worst fall</dt><dd>${pct(r.maxDrawdownPct == null ? null : -Math.abs(r.maxDrawdownPct))}</dd></div>
          <div><dt>Trades</dt><dd>${r.trades}</dd></div>
          <div><dt>Won</dt><dd>${r.winRatePct == null ? "–" : r.winRatePct + "%"}</dd></div>
          <div><dt>Charges paid</dt><dd>${rs0(r.charges)}</dd></div>
        </dl>
        <div class="chart" style="margin-top:12px">${lineChart(b.equity.map((p) => ({ d: p.date, a: p.equity })), { width: 640, height: 240, label: "Backtest account value" })}</div>
        <h3 style="margin-top:16px">Trades, newest first${b.trades.length > 300 ? " (last 300 of " + b.trades.length + ")" : ""}</h3>
        <div class="table-wrap" style="max-height:420px"><table><thead><tr><th>Stock</th><th>Bought</th><th>Sold</th><th>Why sold</th><th class="r">Result</th></tr></thead><tbody>${t}</tbody></table></div>`;
    }
  }
  const vrows = vals.map((v) => `<tr class="click${kind === "v" && String(v.id) === id ? " sel" : ""}" tabindex="0" data-href="#/research/v:${v.id}">
    <td>${when(v.startedAt)}</td><td>${esc(v.family)}</td><td><span class="badge ${esc(v.verdict)}">${esc(v.verdict)}</span></td></tr>`).join("");
  const brows = bts.map((b) => `<tr class="click${kind === "b" && String(b.id) === id ? " sel" : ""}" tabindex="0" data-href="#/research/b:${b.id}">
    <td>${when(b.startedAt)}</td><td>${esc(b.strategy)}</td><td class="r num ${tone(b.totalReturnPct)}">${pct(b.totalReturnPct)}</td></tr>`).join("");
  main.innerHTML = `<h1>Research</h1>
    <p class="muted">Every strategy is judged on years it never saw, after charges. A rule reaches paper trading only by passing the validation gate.</p>
    <div class="split">
      <div>
        <h3>Validations</h3>
        <div class="table-wrap" style="max-height:300px"><table><thead><tr><th>When</th><th>Rule</th><th>Verdict</th></tr></thead><tbody>${vrows || `<tr><td colspan="3" class="muted">None yet.</td></tr>`}</tbody></table></div>
        <h3 style="margin-top:20px">Backtests</h3>
        <div class="table-wrap" style="max-height:300px"><table><thead><tr><th>When</th><th>Rule</th><th class="r">Return</th></tr></thead><tbody>${brows || `<tr><td colspan="3" class="muted">None yet.</td></tr>`}</tbody></table></div>
      </div>
      <div>${detail}</div>
    </div>`;
  bindRows();
}

function bindRows() {
  main.querySelectorAll("tr[data-href]").forEach((tr) => {
    const go = () => { location.hash = tr.dataset.href; };
    tr.addEventListener("click", go);
    tr.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); go(); } });
  });
}

// ---------------------------------------------------------------- start
async function start() {
  try {
    const [status, accounts] = await Promise.all([get("/status"), get("/paper")]);
    document.getElementById("freshness").textContent = status && status.lastTradingDay
      ? `Prices up to ${day(status.lastTradingDay)}` : "No prices imported yet";
    state.accounts = accounts || [];
    let saved = null;
    try { saved = localStorage.getItem("pq.account"); } catch (e) { /* storage unavailable */ }
    state.account = state.accounts.some((a) => a.name === saved) ? saved
      : state.accounts.length ? state.accounts[0].name : null;
    if (state.accounts.length > 1) {
      accountSelect.innerHTML = state.accounts.map((a) => `<option value="${esc(a.name)}">${esc(a.name)}: ${esc(a.variant)}</option>`).join("");
      accountSelect.value = state.account;
      accountSelect.closest("label").hidden = false;
      accountSelect.addEventListener("change", () => {
        state.account = accountSelect.value;
        try { localStorage.setItem("pq.account", state.account); } catch (e) { /* storage unavailable */ }
        route();
      });
    }
  } catch (e) {
    main.innerHTML = `<h1>The dashboard server is not answering</h1><p class="notice">Start it with <b>scripts\\pq.bat -Ui</b> and keep that window open, then reload this page.</p>`;
    return;
  }
  window.addEventListener("hashchange", route);
  route();
}
start();
