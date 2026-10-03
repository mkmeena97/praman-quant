<#
.SYNOPSIS
  One-command check of the price-data pipeline: Java, database, download, import, diagnosis, report.

.EXAMPLE
  scripts\pq.bat                                   # small test range (3 Jun to 19 Jul 2024)
  scripts\pq.bat -From 2024-07-01 -To 2024-07-19   # your own range
  scripts\pq.bat -Full                             # 2016-01-01 until today (takes hours, resumable)
  scripts\pq.bat -SkipDownload                     # only import what is already in the folder
  scripts\pq.bat -ReportOnly                       # only print the database checks

  Everything printed is also saved to logs\pq-latest.txt (replaced on every run). Attach that one file.
#>
param(
    [string]$Dir = 'D:\Pramaan\bhav',
    [string]$PrDir = 'D:\Pramaan\pr',
    [string]$From = '2024-06-03',
    [string]$To = '2024-07-19',
    [switch]$Full,
    [switch]$SkipDownload,
    [switch]$ReportOnly
)

$ErrorActionPreference = 'Continue'
Set-Location (Split-Path -Parent $PSScriptRoot)
New-Item -ItemType Directory -Force -Path 'logs' | Out-Null
# Fixed names: each run replaces the previous logs, so there is only ever one set and one file to attach.
Get-ChildItem 'logs' -File -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -match '^(pq|app)-.*\.txt$' } | Remove-Item -Force -ErrorAction SilentlyContinue
$logFile = Join-Path (Get-Location) 'logs\pq-latest.txt'
Start-Transcript -Path $logFile -Force | Out-Null

if ($Full) { $From = '2016-01-01'; $To = (Get-Date -Format 'yyyy-MM-dd') }
New-Item -ItemType Directory -Force -Path $Dir | Out-Null
New-Item -ItemType Directory -Force -Path $PrDir | Out-Null
# Forward slashes survive Maven's argument handling; Java accepts them on Windows.
$dirArg = $Dir.Replace('\', '/')
$prArg = $PrDir.Replace('\', '/')

function Step($text) { Write-Host ""; Write-Host "=== $text ===" -ForegroundColor Cyan }

function Use-Java25 {
    $v = (& java -version 2>&1 | Out-String)
    if ($v -match 'version "25') { Write-Host "Java 25 already active."; return $true }
    $candidates = @()
    foreach ($root in @("$env:USERPROFILE\.jdks", "C:\Program Files\Eclipse Adoptium", "C:\Program Files\Java")) {
        if (Test-Path $root) {
            $candidates += Get-ChildItem $root -Directory | Where-Object { $_.Name -match '25' }
        }
    }
    $jdk = $candidates | Select-Object -First 1
    if (-not $jdk) {
        Write-Host "Could not find a Java 25 folder. Install Temurin 25 or set JAVA_HOME yourself." -ForegroundColor Red
        return $false
    }
    $env:JAVA_HOME = $jdk.FullName
    $env:PATH = "$($jdk.FullName)\bin;$env:PATH"
    Write-Host "Using Java from $($jdk.FullName)"
    $v = (& java -version 2>&1 | Out-String)
    return ($v -match 'version "25')
}

function Run-Sql($title, $sql) {
    Write-Host ""
    Write-Host "--- $title ---" -ForegroundColor Yellow
    # Routed through PowerShell (not straight to the console) so it is recorded in the log file too.
    $sql | docker compose exec -T postgres psql -U praman -d praman 2>&1 | ForEach-Object { "$_" } | Write-Host
}

function Run-App($name, $arguments) {
    $log = Join-Path (Get-Location) "logs\app-$name.txt"
    & mvn -B -ntp spring-boot:run "-Dspring-boot.run.arguments=$arguments --spring.main.web-application-type=none" 2>&1 |
        Tee-Object -FilePath $log |
        ForEach-Object { if ($_ -match 'Bhavcopy|Archive|CorpAction|Corporate|Universe|WARN|ERROR|BUILD|Exception') { Write-Host $_ } }
    return $log
}

# ---------------------------------------------------------------- 1. environment
Step '1. Java and database'
if (-not (Use-Java25)) { Stop-Transcript | Out-Null; exit 1 }
& mvn -v 2>&1 | Select-Object -First 3
docker compose up -d --wait 2>&1 | ForEach-Object { "$_" } | Write-Host
if ($LASTEXITCODE -ne 0) {
    Write-Host "Database did not start. Is Docker Desktop running?" -ForegroundColor Red
    Stop-Transcript | Out-Null; exit 1
}

$importLog = $null
if (-not $ReportOnly) {
    # ------------------------------------------------------------ 2. download
    if (-not $SkipDownload) {
        Step "2. Download prices into $Dir and PR archives (corporate actions) into $PrDir, $From to $To"
        $null = Run-App 'download' "--praman.download.dir=$dirArg --praman.download.pr-dir=$prArg --praman.download.from=$From --praman.download.to=$To"
    }
    Step '3. Folder contents'
    $files = Get-ChildItem $Dir -File | Where-Object { $_.Name -match '\.(zip|csv)$' }
    Write-Host "$($files.Count) data files in $Dir"
    $prFiles = Get-ChildItem $PrDir -File | Where-Object { $_.Name -match '^PR\d{6}\.zip$' }
    Write-Host "$($prFiles.Count) PR archives in $PrDir"
    if (Test-Path (Join-Path $Dir 'missing-days.txt')) {
        Write-Host "Known holidays remembered: $((Get-Content (Join-Path $Dir 'missing-days.txt')).Count)"
    }

    # ------------------------------------------------------------ 4. import
    Step '4. Import prices and corporate actions, then rebuild the monthly universe'
    $importLog = Run-App 'import' "--praman.import.dir=$dirArg --praman.import.pr-dir=$prArg --praman.universe.build=true"
}
else {
    # Database changes (Flyway migrations) are applied when the application starts, so even a report-only
    # run starts it once, against an empty folder, to bring the database up to date. Takes a few seconds.
    Step '2. Apply pending database migrations, re-read corporate actions, rebuild the universe'
    $empty = Join-Path (Get-Location) 'logs\empty'
    New-Item -ItemType Directory -Force -Path $empty | Out-Null
    $null = Run-App 'migrate' "--praman.import.dir=$($empty.Replace('\', '/')) --praman.import.pr-dir=$($empty.Replace('\', '/')) --praman.universe.build=true"
}

# ---------------------------------------------------------------- 5. explain failures
if ($importLog -and (Test-Path $importLog)) {
    $failed = Select-String -Path $importLog -Pattern 'Failed (\S+): \S+ line (\d+): (.*)$'
    if ($failed) {
        Step '5. Files the importer refused (the rows it objected to)'
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        foreach ($m in $failed) {
            $name = $m.Matches[0].Groups[1].Value
            $n = [int]$m.Matches[0].Groups[2].Value
            $reason = $m.Matches[0].Groups[3].Value
            Write-Host "$name  (line $n)  $reason" -ForegroundColor Red
            $path = Join-Path $Dir $name
            if (-not (Test-Path $path)) { $path = Join-Path $PrDir $name }
            try {
                if ($path -match '\.zip$') {
                    $zip = [IO.Compression.ZipFile]::OpenRead($path)
                    $entry = $zip.Entries | Where-Object { $_.Name -match '^bc' } | Select-Object -First 1
                    if (-not $entry) { $entry = $zip.Entries[0] }
                    $reader = New-Object IO.StreamReader($entry.Open())
                } else {
                    $reader = New-Object IO.StreamReader($path)
                }
                $i = 0
                while (($line = $reader.ReadLine()) -ne $null) {
                    $i++
                    if ($i -eq 1) { Write-Host "  header : $line" }
                    if ($i -ge ($n - 1) -and $i -le ($n + 1)) { Write-Host "  line $i : $line" }
                }
                $reader.Close()
                if ($zip) { $zip.Dispose() }
            } catch {
                Write-Host "  could not read the file: $($_.Exception.Message)"
            }
        }
    } else {
        Step '5. Refused files'
        Write-Host 'None.'
    }
}

# ---------------------------------------------------------------- 6. report
Step '6. Database report'
Run-Sql 'Imported days by layout' @'
select format, count(*) as days, min(trade_date) as first_day, max(trade_date) as last_day,
       sum(row_count) as rows, sum(flag_count) as flags
from import_file group by format order by 3;
'@

Run-Sql 'Short gaps: weekdays with no file that have data on both sides within 7 days (holidays, or gaps to investigate), per year' @'
with g as (
  select d::date as d
  from generate_series((select min(trade_date) from import_file),
                       (select max(trade_date) from import_file), interval '1 day') d
  where extract(dow from d) between 1 and 5
    and not exists (select 1 from import_file f where f.trade_date = d::date)
    and exists (select 1 from import_file f where f.trade_date between d::date - 7 and d::date - 1)
    and exists (select 1 from import_file f where f.trade_date between d::date + 1 and d::date + 7)
)
select extract(year from d)::int as year, count(*) as weekdays_without_data from g group by 1 order by 1;
'@

Run-Sql 'Runs of 3 or more missing weekdays in a row (suspicious, real holiday runs are rarely this long)' @'
with days as (
  select d::date as d, row_number() over (order by d) as n
  from generate_series((select min(trade_date) from import_file),
                       (select max(trade_date) from import_file), interval '1 day') d
  where extract(dow from d) between 1 and 5
), missing as (
  select d, n from days
  where not exists (select 1 from import_file f where f.trade_date = days.d)
    and exists (select 1 from import_file f where f.trade_date between days.d - 7 and days.d - 1)
    and exists (select 1 from import_file f where f.trade_date between days.d + 1 and days.d + 7)
)
select min(d) as from_day, max(d) as to_day, count(*) as weekdays
from (select d, n - row_number() over (order by n) as grp from missing) x
group by grp having count(*) >= 3 order by 1;
'@

Run-Sql 'Data-quality flags by series and check' @'
select series, check_name, count(*) from dq_flag group by 1,2 order by 3 desc;
'@

Run-Sql 'EQ flags per year (EQ is the only series we will trade; expect splits, bonuses and IPO listing days)' @'
select extract(year from trade_date)::int as year, count(*) as eq_flags
from dq_flag where series = 'EQ' group by 1 order by 1;
'@

Run-Sql 'EQ flags sorted by likely reason (a guess from prices alone; see V3__eq_move_class.sql)' @'
select class, count(*) as flags,
       round(100.0 * count(*) / sum(count(*)) over (), 1) as pct
from eq_move_class group by 1 order by 2 desc;
'@

Run-Sql 'Same, per year (tick_noise is penny-stock price steps; listings and splits are expected; "unclear" needs a human look)' @'
select extract(year from trade_date)::int as year,
       count(*) filter (where class = 'TICK_NOISE') as tick_noise,
       count(*) filter (where class = 'LISTING') as listing,
       count(*) filter (where class = 'SPLIT_OR_BONUS_LIKELY') as split_bonus,
       count(*) filter (where class = 'CONSOLIDATION_LIKELY') as consol,
       count(*) filter (where class in ('AFTER_GAP', 'FIRST_DAY_IN_EQ')) as gap_or_series,
       count(*) filter (where class = 'DROP_UNCLEAR') as drop_unclear,
       count(*) filter (where class = 'RISE_UNCLEAR') as rise_unclear
from eq_move_class group by 1 order by 1;
'@

Run-Sql 'The 25 largest moves nobody can explain from prices (check these first)' @'
select trade_date, symbol, prev_close, close, change_pct, days_since_prev_trade as gap_days, class
from eq_move_class where class in ('DROP_UNCLEAR', 'RISE_UNCLEAR')
order by abs(change_pct) desc limit 25;
'@

Run-Sql 'Universe: months built and members per month (rules in config/universe.yaml)' @'
select count(*) as months, min(effective_from) as first_month, max(effective_from) as last_month,
       min(members) as smallest, max(members) as largest, max(rule_version) as rule_version
from universe_build;
'@

Run-Sql 'Universe turnover: stocks entering per month, per year (lower means a steadier universe)' @'
with prev as (
  select b.effective_from,
         (select max(x.effective_from) from universe_build x where x.effective_from < b.effective_from) as prev_from
  from universe_build b
)
select extract(year from p.effective_from)::int as year,
       round(avg((select count(*) from universe_member u
                   where u.effective_from = p.effective_from
                     and not exists (select 1 from universe_member q
                                      where q.effective_from = p.prev_from and q.symbol = u.symbol))), 1)
         as avg_entering_per_month
from prev p where p.prev_from is not null
group by 1 order by 1;
'@

Run-Sql 'Latest universe: top 10 and the cut-off (rank 500)' @'
select rank, symbol, isin, median_traded_value, days_traded, last_close
from universe_member
where effective_from = (select max(effective_from) from universe_build) and (rank <= 10 or rank >= 499)
order by rank;
'@

Run-Sql 'EQ flags on universe stocks only, by likely reason (these are the ones that matter for trading)' @'
select c.class, count(*) as flags
from eq_move_class c
join universe_calendar uc on uc.trade_date = c.trade_date
join universe_member m on m.effective_from = uc.effective_from and m.symbol = c.symbol
group by 1 order by 2 desc;
'@

Run-Sql 'Largest unexplained moves on universe stocks (check these first)' @'
select c.trade_date, c.symbol, c.prev_close, c.close, c.change_pct, m.rank as universe_rank, c.class
from eq_move_class c
join universe_calendar uc on uc.trade_date = c.trade_date
join universe_member m on m.effective_from = uc.effective_from and m.symbol = c.symbol
where c.class in ('DROP_UNCLEAR', 'RISE_UNCLEAR')
order by abs(c.change_pct) desc limit 25;
'@

Run-Sql 'Corporate actions: PR archives loaded' @'
select count(*) as files, min(file_date) as first_day, max(file_date) as last_day,
       sum(bc_rows) as rows_listed, sum(bc_skipped) as rows_without_ex_date,
       (select count(*) from corp_action) as distinct_actions
from pr_file;
'@

Run-Sql 'Date sanity: days from first listing to ex-date (should mostly be 0 to 30; a date read the wrong way round shows up as months)' @'
select case when d < 0 then 'a: listed after the ex-date'
            when d <= 7 then 'b: 0 to 7 days ahead'
            when d <= 30 then 'c: 8 to 30 days ahead'
            when d <= 90 then 'd: 31 to 90 days ahead'
            else 'e: more than 90 days ahead' end as gap, count(*) as actions
from (select ex_date - first_seen as d from corp_action) x
group by 1 order by 1;
'@

Run-Sql 'Corporate actions on EQ by kind and year, withdrawn ones excluded (not_understood = text the parser could not read)' @'
with a as (
  select ca.ex_date, p.kind
  from corp_action_live ca
  left join corp_action_part p using (symbol, series, ex_date, purpose)
  where ca.series = 'EQ' and not ca.withdrawn
)
select extract(year from ex_date)::int as year,
       count(*) filter (where kind = 'SPLIT') as split,
       count(*) filter (where kind = 'BONUS') as bonus,
       count(*) filter (where kind = 'CONSOLIDATION') as consol,
       count(*) filter (where kind = 'RIGHTS') as rights,
       count(*) filter (where kind = 'DEMERGER') as demerger,
       count(*) filter (where kind = 'SCHEME') as scheme,
       count(*) filter (where kind in ('CAPITAL_REDUCTION', 'DELISTING')) as capred_delist,
       count(*) filter (where kind = 'DIVIDEND') as dividend,
       count(*) filter (where kind is null) as not_understood
from a group by 1 order by 1;
'@

Run-Sql 'Withdrawn or rescheduled EQ actions per year (stopped being listed before their ex-date)' @'
select extract(year from ex_date)::int as year,
       count(*) filter (where withdrawn) as withdrawn,
       count(*) filter (where not withdrawn) as live
from corp_action_live where series = 'EQ' group by 1 order by 1;
'@

Run-Sql 'EQ purposes not understood, or understood without their numbers (parser work list)' @'
select ca.purpose, coalesce(p.kind, '-') as kind, count(*) as times
from corp_action ca
left join corp_action_part p using (symbol, series, ex_date, purpose)
where ca.series = 'EQ' and (p.kind is null or p.label in ('numbers not understood', 'amount not understood'))
group by 1, 2 order by 3 desc limit 25;
'@

Run-Sql 'Check: did the price jump by the official split/bonus ratio? (EQ, live actions, against the previous day actual close)' @'
with ev as (
  select symbol, ex_date, exp(sum(ln(f))) as factor
  from (select distinct ca.symbol, ca.ex_date, p.kind, p.price_factor as f
        from corp_action_live ca join corp_action_part p using (symbol, series, ex_date, purpose)
        where ca.series = 'EQ' and not ca.withdrawn
          and p.kind in ('SPLIT', 'CONSOLIDATION', 'BONUS') and p.price_factor is not null) d
  group by 1, 2
), obs as (
  select ev.*, t.close,
         (select q.close from price_raw q
           where q.symbol = ev.symbol and q.series = 'EQ' and q.trade_date < ev.ex_date
           order by q.trade_date desc limit 1) as prev_actual
  from ev left join price_raw t on t.trade_date = ev.ex_date and t.symbol = ev.symbol and t.series = 'EQ'
)
select case when close is null then 'no EQ trade on the ex-date'
            when prev_actual is null then 'no earlier EQ trade'
            when prev_actual / close * factor between 0.8 and 1.25 then 'price moved as expected (within 20%)'
            else 'price did NOT move as expected' end as result,
       count(*) as events
from obs group by 1 order by 2 desc;
'@

Run-Sql 'Official split/bonus events where the price did NOT move as expected (largest gaps first)' @'
with ev as (
  select symbol, ex_date, exp(sum(ln(f))) as factor, string_agg(distinct purpose, ' | ') as purposes
  from (select distinct ca.symbol, ca.ex_date, ca.purpose, p.kind, p.price_factor as f
        from corp_action_live ca join corp_action_part p using (symbol, series, ex_date, purpose)
        where ca.series = 'EQ' and not ca.withdrawn
          and p.kind in ('SPLIT', 'CONSOLIDATION', 'BONUS') and p.price_factor is not null) d
  group by 1, 2
), obs as (
  select ev.*, t.close,
         (select q.close from price_raw q
           where q.symbol = ev.symbol and q.series = 'EQ' and q.trade_date < ev.ex_date
           order by q.trade_date desc limit 1) as prev_actual
  from ev join price_raw t on t.trade_date = ev.ex_date and t.symbol = ev.symbol and t.series = 'EQ'
)
select ex_date, symbol, purposes, round(factor, 4) as factor, prev_actual, close,
       round(prev_actual / close * factor, 3) as observed_vs_expected
from obs
where prev_actual is not null and prev_actual / close * factor not between 0.8 and 1.25
order by abs(ln(prev_actual / close * factor)) desc limit 25;
'@

Run-Sql 'Big EQ moves explained by an official corporate action on the same day (universe stocks only)' @'
select c.class, count(*) as flags,
       count(*) filter (where exists (
           select 1 from corp_action_live ca join corp_action_part p using (symbol, series, ex_date, purpose)
           where ca.symbol = c.symbol and ca.series = 'EQ' and ca.ex_date = c.trade_date and not ca.withdrawn
             and p.kind <> 'NO_PRICE_EFFECT')) as with_official_action
from eq_move_class c
join universe_calendar uc on uc.trade_date = c.trade_date
join universe_member m on m.effective_from = uc.effective_from and m.symbol = c.symbol
group by 1 order by 2 desc;
'@

Run-Sql 'T0 flags (the same-day settlement segment; thin trading, not traded by us)' @'
select count(*) as flags, min(trade_date) as first_day, max(trade_date) as last_day
from dq_flag where series = 'T0';
'@

Run-Sql 'Latest 5 imported days' @'
select trade_date, format, row_count, flag_count from import_file order by trade_date desc limit 5;
'@

Step 'Done'
Write-Host "Full output saved to: $logFile"
Stop-Transcript | Out-Null
