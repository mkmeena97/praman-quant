<#
.SYNOPSIS
  One-command check of the price-data pipeline: Java, database, download, import, diagnosis, report.

.EXAMPLE
  scripts\pq.bat                                   # small test range (3 Jun to 19 Jul 2024)
  scripts\pq.bat -From 2024-07-01 -To 2024-07-19   # your own range
  scripts\pq.bat -Full                             # 2016-01-01 until today (takes hours, resumable)
  scripts\pq.bat -SkipDownload                     # only import what is already in the folder
  scripts\pq.bat -ReportOnly                       # only print the database checks
  scripts\pq.bat -Backtest                         # run the backtest on the data already imported
  scripts\pq.bat -Backtest -Capital 100000 -From 2020-01-01
  scripts\pq.bat -Validate                         # full validation: look-ahead, walk-forward, stability, gate
  scripts\pq.bat -Validate -Strategy momentum -Capital 500000   # rules: breakout, momentum, pullback
  scripts\pq.bat -Validate -Strategy momentum -Broker zerodha  # same, with another broker's charges (config/costs.yaml)
  scripts\pq.bat -Reports                          # print the saved reports of the last 3 validations again
  scripts\pq.bat -Filings                          # NSE filings (announcements, insider trades, results) for the test range
  scripts\pq.bat -Filings -Full                    # the same from 2016 (a few hours the first time, resumable)
  scripts\pq.bat -Today                            # daily: update all data, then today's paper picks (run after 7 pm)
                                                   # accounts 'main' (as opened, no portfolio brakes) and 'brakes' (with them)
  scripts\pq.bat -TelegramTest                     # send a test message to your phone (set up once, see README)
  scripts\pq.bat -Ui                               # dashboard in your browser (http://127.0.0.1:8080); keep the window open
  scripts\pq.bat -EventStudy                       # event studies (promoter buying, results surprise) and gaps in NSE's lists

  Everything printed is also saved to logs\pq-latest.txt (replaced on every run). Attach that one file.
#>
# CmdletBinding makes an unknown switch an error instead of being silently ignored
# (an older copy of this script would otherwise run the default import when asked for -Reports).
[CmdletBinding()]
param(
    [string]$Dir = 'D:\Pramaan\bhav',
    [string]$PrDir = 'D:\Pramaan\pr',
    [string]$IndexDir = 'D:\Pramaan\index',
    [string]$FilingsDir = 'D:\Pramaan\filings',
    [string]$From = '2024-06-03',
    [string]$To = '2024-07-19',
    [switch]$Full,
    [switch]$SkipDownload,
    [switch]$ReportOnly,
    [switch]$Backtest,
    [switch]$Validate,
    [switch]$Reports,
    [switch]$Filings,
    [switch]$EventStudy,
    [switch]$Today,
    [switch]$Ui,
    [switch]$TelegramTest,
    [string]$Account = 'main+brakes',
    [string]$Strategy = 'breakout-55d',
    [string]$Capital = '50000',
    [string]$Broker = ''
)

$ErrorActionPreference = 'Continue'
Set-Location (Split-Path -Parent $PSScriptRoot)
New-Item -ItemType Directory -Force -Path 'logs' | Out-Null
# Fixed names: each run replaces the previous logs, so there is only ever one set and one file to attach.
# The dashboard keeps its own log, so opening it never wipes the logs of the last -Today run.
if (-not $Ui) {
    Get-ChildItem 'logs' -File -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -match '^(pq|app)-.*\.txt$' } | Remove-Item -Force -ErrorAction SilentlyContinue
}
$logFile = Join-Path (Get-Location) $(if ($Ui) { 'logs\ui-latest.txt' } else { 'logs\pq-latest.txt' })
Start-Transcript -Path $logFile -Force | Out-Null

if ($Full) { $From = '2016-01-01'; $To = (Get-Date -Format 'yyyy-MM-dd') }
New-Item -ItemType Directory -Force -Path $FilingsDir | Out-Null
New-Item -ItemType Directory -Force -Path $Dir | Out-Null
New-Item -ItemType Directory -Force -Path $PrDir | Out-Null
New-Item -ItemType Directory -Force -Path $IndexDir | Out-Null
# Forward slashes survive Maven's argument handling; Java accepts them on Windows.
$dirArg = $Dir.Replace('\', '/')
$prArg = $PrDir.Replace('\', '/')
$indexArg = $IndexDir.Replace('\', '/')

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

function Run-SqlRaw($sql) {
    # Unaligned, tuples only: multi-line text prints as written
    $sql | docker compose exec -T postgres psql -U praman -d praman -At 2>&1 | ForEach-Object { "$_" } | Write-Host
}

function Run-App($name, $arguments) {
    $log = Join-Path (Get-Location) "logs\app-$name.txt"
    & mvn -B -ntp spring-boot:run "-Dspring-boot.run.arguments=$arguments --spring.main.web-application-type=none" 2>&1 |
        Tee-Object -FilePath $log |
        ForEach-Object { if ($_ -match 'Filings|Bhavcopy|Archive|CorpAction|Corporate|Index import|Adjusted|Universe|Market data|Backtest|Validation|WARN|ERROR|BUILD|Exception') { Write-Host $_ } }
    return $log
}

# ---------------------------------------------------------------- 1. environment
Step '1. Java and database'
if (-not (Use-Java25)) { Stop-Transcript | Out-Null; exit 1 }
& mvn -v 2>&1 | Select-Object -First 3
$codeLine = (& git log -1 --format='%h %cd %s' --date=short 2>$null)
Write-Host "Code version: $codeLine"
docker compose up -d --wait 2>&1 | ForEach-Object { "$_" } | Write-Host
if ($LASTEXITCODE -ne 0) {
    Write-Host "Database did not start. Is Docker Desktop running?" -ForegroundColor Red
    Stop-Transcript | Out-Null; exit 1
}

if ($TelegramTest) {
    # Needs no Java or database: checks the two environment variables and sends one message. The token is never printed.
    $token = [Environment]::GetEnvironmentVariable('PRAMAN_TELEGRAM_TOKEN', 'User')
    if (-not $token) { $token = $env:PRAMAN_TELEGRAM_TOKEN }
    $chat = [Environment]::GetEnvironmentVariable('PRAMAN_TELEGRAM_CHAT', 'User')
    if (-not $chat) { $chat = $env:PRAMAN_TELEGRAM_CHAT }
    Step '2. Telegram test'
    if (-not $token -or -not $chat) {
        Write-Host 'Telegram is not set up yet. Once:' -ForegroundColor Yellow
        Write-Host '  1. In Telegram, message @BotFather, send /newbot and follow it. It gives you a token.'
        Write-Host '  2. Send any message to your new bot, then open in a browser:'
        Write-Host '     https://api.telegram.org/bot<TOKEN>/getUpdates   and copy the number after "chat":{"id":'
        Write-Host '  3. In a Command Prompt:  setx PRAMAN_TELEGRAM_TOKEN "<TOKEN>"   and   setx PRAMAN_TELEGRAM_CHAT "<chat id>"'
        Write-Host '  4. Open a new window and run scripts\pq.bat -TelegramTest again.'
        Stop-Transcript | Out-Null
        exit 1
    }
    # Windows PowerShell 5.1 may otherwise offer only old TLS versions, which Telegram refuses
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    try {
        Invoke-RestMethod -Method Post -Uri "https://api.telegram.org/bot$token/sendMessage" -TimeoutSec 20 `
            -Body @{ chat_id = $chat; text = 'Praman Quant: test message. Evening picks will arrive here after each -Today run.' } | Out-Null
        Write-Host 'Sent. Check Telegram on your phone.' -ForegroundColor Green
    } catch {
        Write-Host "Telegram refused the message: $($_.Exception.Message). Check the token and the chat id." -ForegroundColor Red
    }
    Stop-Transcript | Out-Null
    exit 0
}

if ($Ui) {
    # The dashboard only reads what the jobs stored; it answers only on this computer (127.0.0.1).
    $url = 'http://127.0.0.1:8080'
    $already = $false
    try { Invoke-WebRequest -UseBasicParsing "$url/api/status" -TimeoutSec 3 | Out-Null; $already = $true } catch {}
    if ($already) {
        Write-Host "The dashboard is already running; opening $url"
        Start-Process $url
        Stop-Transcript | Out-Null
        exit 0
    }
    Step "2. Dashboard at $url"
    Write-Host 'Starting (about 20 seconds). Your browser opens by itself when it is ready.'
    Write-Host 'Keep this window open while you use the dashboard; close it, or press Ctrl+C, to stop it.'
    Write-Host 'Run -Today in another window as usual; reload the page afterwards to see the new picks.'
    Start-Job -ArgumentList $url {
        param($u)
        for ($i = 0; $i -lt 120; $i++) {
            try { Invoke-WebRequest -UseBasicParsing "$u/api/status" -TimeoutSec 2 | Out-Null; Start-Process $u; break }
            catch { Start-Sleep -Seconds 2 }
        }
    } | Out-Null
    & mvn -B -ntp spring-boot:run 2>&1 | ForEach-Object { if ($_ -match 'Started|Tomcat|WARN|ERROR|Exception|BUILD|Port') { Write-Host $_ } }
    Stop-Transcript | Out-Null
    exit 0
}

if ($Reports) {
    # Every validation report is stored in the database, so nothing is lost when a later run replaces the log.
    Step '2. Saved validation reports (newest last)'
    Run-SqlRaw @'
select '======== Validation ' || id || ' (' || family || ', ' || started_at::timestamp(0) || ', code ' || code_version
       || '): ' || verdict || E'\n' || report
from (select * from validation_run order by id desc limit 3) r order by id;
'@
    Step 'Done'
    Write-Host "Full output saved to: $logFile"
    Stop-Transcript | Out-Null
    exit 0
}

if ($Validate) {
    $vFrom = if ($PSBoundParameters.ContainsKey('From')) { $From } else { '2016-04-01' }
    $vTo = if ($PSBoundParameters.ContainsKey('To')) { $To } else { '9999-12-31' }
    $family = ($Strategy -split '-')[0]
    Step "2. Validation of '$family', $vFrom to $vTo, capital Rs $Capital (several minutes)"
    $commit = (& git rev-parse --short HEAD 2>$null)
    if (-not $commit) { $commit = 'unknown' }
    elseif (& git status --porcelain --untracked-files=no 2>$null) { $commit = "$commit+changes" }
    $null = Run-App 'validate' "--praman.validate.run=$family --praman.validate.from=$vFrom --praman.validate.to=$vTo --praman.validate.capital=$Capital --praman.backtest.code-version=$commit --praman.broker=$Broker"
    Run-Sql 'Validations so far (newest first)' @'
select id, started_at::timestamp(0) as started, family, code_version, verdict,
       (select count(*) from strategy_variant v where v.validation_id = r.id) as backtests,
       (select count(distinct variant) from strategy_variant v where v.family = r.family) as variants_tried_ever
from validation_run r order by id desc limit 10;
'@
    Step 'Done'
    Write-Host "Full output saved to: $logFile"
    Stop-Transcript | Out-Null
    exit 0
}

if ($Backtest) {
    # Uses only what is already in the database; run the normal pipeline first to bring the data up to date.
    $btFrom = if ($PSBoundParameters.ContainsKey('From')) { $From } else { '2016-04-01' }
    $btTo = if ($PSBoundParameters.ContainsKey('To')) { $To } else { '9999-12-31' }
    Step "2. Backtest: $Strategy, $btFrom to $btTo, capital Rs $Capital"
    $outDir = (Join-Path (Get-Location) 'logs').Replace('\', '/')
    Get-ChildItem 'logs' -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '^backtest-.*\.csv$' } |
        Remove-Item -Force -ErrorAction SilentlyContinue
    # The exact code that ran: the git commit, marked "+changes" if files were edited locally.
    $commit = (& git rev-parse --short HEAD 2>$null)
    if (-not $commit) { $commit = 'unknown' }
    elseif (& git status --porcelain --untracked-files=no 2>$null) { $commit = "$commit+changes" }
    $null = Run-App 'backtest' "--praman.backtest.run=$Strategy --praman.backtest.from=$btFrom --praman.backtest.to=$btTo --praman.backtest.capital=$Capital --praman.backtest.out-dir=$outDir --praman.backtest.code-version=$commit --praman.broker=$Broker"
    Run-Sql 'Backtest runs so far (newest first): same inputs must give the same result hash' @'
select id, started_at::timestamp(0) as started, strategy, date_from, date_to, capital, code_version, config_versions,
       left(data_fingerprint, 8) as data, left(result_hash, 8) as result, final_equity, total_return_pct as return_pct,
       max_drawdown_pct as max_dd_pct, trades, profit_factor as pf
from backtest_run order by id desc limit 10;
'@
    Write-Host ""
    Write-Host "Trades: logs\backtest-trades.csv   Daily equity: logs\backtest-equity.csv (open them in Excel)"
    Step 'Done'
    Write-Host "Full output saved to: $logFile"
    Stop-Transcript | Out-Null
    exit 0
}

if ($Today) {
    # Every trading evening, after NSE has published the day's files (usually by 7 pm). Brings prices, corporate
    # actions, index closes and filings up to date, rebuilds adjusted prices and the universe, then runs the paper
    # account: replays it, writes down tomorrow's picks (the first run of a day stands) and checks the replay
    # against every pick issued before. No real money.
    $dFrom = (Get-Date).AddDays(-15).ToString('yyyy-MM-dd')
    $dTo = Get-Date -Format 'yyyy-MM-dd'
    $fArg = $FilingsDir.Replace('\', '/')
    $commit = (& git rev-parse --short HEAD 2>$null)
    if (-not $commit) { $commit = 'unknown' }
    elseif (& git status --porcelain --untracked-files=no 2>$null) { $commit = "$commit+changes" }
    $cap = if ($PSBoundParameters.ContainsKey('Capital')) { $Capital } else { '50000' }
    $fam = if ($PSBoundParameters.ContainsKey('Strategy')) { $Strategy } else { 'results' }
    Step "2. Update data ($dFrom to $dTo) and run paper account '$Account' (a few minutes)"
    $todayLog = Run-App 'today' "--praman.download.dir=$dirArg --praman.download.pr-dir=$prArg --praman.download.index-dir=$indexArg --praman.download.from=$dFrom --praman.download.to=$dTo --praman.import.dir=$dirArg --praman.import.pr-dir=$prArg --praman.import.index-dir=$indexArg --praman.adjust.build=true --praman.universe.build=true --praman.filings.download-dir=$fArg --praman.filings.import-dir=$fArg --praman.filings.from=$dFrom --praman.filings.to=$dTo --praman.paper.run=$Account --praman.paper.strategy=$fam --praman.paper.capital=$cap --praman.broker=$Broker --praman.backtest.code-version=$commit"
    Step "3. Today's paper report"
    Select-String -Path $todayLog -Pattern 'Paper: (.*)$' | ForEach-Object { $_.Matches[0].Groups[1].Value } | Write-Host
    Step 'Done'
    Write-Host "Full output saved to: $logFile"
    Stop-Transcript | Out-Null
    exit 0
}

if ($EventStudy) {
    # Pure measurement on what is already in the database: nothing is fitted or tuned.
    Step '2. Gaps in the NSE filing lists'
    Get-Content -Raw 'scripts\sql\filings-gaps.sql' | docker compose exec -T postgres psql -U praman -d praman 2>&1 | ForEach-Object { "$_" } | Write-Host
    Step '3. Event study: promoters buying shares in the open market (takes a few minutes)'
    Get-Content -Raw 'scripts\sql\event-promoter-buying.sql' | docker compose exec -T postgres psql -U praman -d praman 2>&1 | ForEach-Object { "$_" } | Write-Host
    Step '4. Event study: drift after a surprising quarterly result (takes a few minutes)'
    Get-Content -Raw 'scripts\sql\event-results-surprise.sql' | docker compose exec -T postgres psql -U praman -d praman 2>&1 | ForEach-Object { "$_" } | Write-Host
    Step 'Done'
    Write-Host "Full output saved to: $logFile"
    Stop-Transcript | Out-Null
    exit 0
}

if ($Filings) {
    $fArg = $FilingsDir.Replace('\', '/')
    Step "2. NSE filings (announcements, insider trades, results filings), $From to $To"
    Write-Host "Saved in $FilingsDir, one folder per kind. Announcements are fetched one day at a time, the others a week at a time."
    $null = Run-App 'filings' "--praman.filings.download-dir=$fArg --praman.filings.import-dir=$fArg --praman.filings.from=$From --praman.filings.to=$To"

    Step '3. Filings report'
    Run-Sql 'Files and rows per kind and year' @'
select kind, extract(year from date_from)::int as year, count(*) as files, sum(row_count) as rows,
       sum(case when row_count = 0 then 1 else 0 end) as empty_files
from filing_file group by 1, 2 order by 1, 2;
'@
    Run-Sql 'Largest files per kind (if many files have exactly the same, round number of rows, NSE is cutting the list off)' @'
select kind, max(row_count) as most_rows_in_one_file,
       (select count(*) from filing_file f2 where f2.kind = f.kind
          and f2.row_count = (select max(row_count) from filing_file f3 where f3.kind = f.kind)) as files_with_that_many
from filing_file f group by kind order by kind;
'@
    Run-Sql 'Field names NSE sends, and in how many rows (the views read the names marked in the code)' @'
select r.kind, k as field, count(*) as rows_having_it
from filing_raw r, jsonb_object_keys(r.doc) k
group by 1, 2 order by 1, 3 desc, 2;
'@
    Run-Sql 'Did the views read the fields? (share of rows with a symbol and a publication time; both should be near 100%)' @'
select 'announcements' as kind, count(*) as rows, round(100.0 * count(symbol) / greatest(count(*), 1), 1) as pct_symbol,
       round(100.0 * count(published_at) / greatest(count(*), 1), 1) as pct_time, min(published_at) as first, max(published_at) as last
from filing_announcement
union all
select 'insider', count(*), round(100.0 * count(symbol) / greatest(count(*), 1), 1),
       round(100.0 * count(published_at) / greatest(count(*), 1), 1), min(published_at), max(published_at)
from filing_insider_trade
union all
select 'results', count(*), round(100.0 * count(symbol) / greatest(count(*), 1), 1),
       round(100.0 * count(published_at) / greatest(count(*), 1), 1), min(published_at), max(published_at)
from filing_result;
'@
    Run-Sql 'Announcement categories (top 25)' @'
select category, count(*) as times from filing_announcement group by 1 order by 2 desc limit 25;
'@
    Run-Sql 'Latest 5 announcements' @'
select published_at, symbol, category, left(subject, 90) as subject from filing_announcement
order by published_at desc nulls last limit 5;
'@
    Run-Sql 'Insider trades by who and how (top 15)' @'
select person_category, transaction, mode, count(*) as trades, round(sum(value_rs) / 1e7, 1) as value_crore
from filing_insider_trade group by 1, 2, 3 order by 4 desc limit 15;
'@
    Run-Sql 'Latest 5 insider trades' @'
select published_at, symbol, person_category, transaction, mode, quantity, value_rs, traded_to,
       pq_first_open_after(published_at) as first_open_after
from filing_insider_trade order by published_at desc nulls last limit 5;
'@
    Run-Sql 'Results filings: by quarter, and how many came out after the market closed' @'
select period_to as quarter_end, count(*) as filings, count(distinct symbol) as companies,
       sum(case when published_at::time >= time '15:30' or published_at::time < time '09:15' then 1 else 0 end) as outside_market_hours
from filing_result group by 1 order by 1 desc limit 12;
'@
    Run-Sql 'Latest 5 results filings' @'
select published_at, symbol, period_from, period_to, consolidated, audited, left(xbrl, 70) as xbrl
from filing_result order by published_at desc nulls last limit 5;
'@
    Step 'Done'
    Write-Host "Full output saved to: $logFile"
    Stop-Transcript | Out-Null
    exit 0
}

$importLog = $null
if (-not $ReportOnly) {
    # ------------------------------------------------------------ 2. download
    if (-not $SkipDownload) {
        Step "2. Download prices, PR archives (corporate actions) and index closes, $From to $To"
        $null = Run-App 'download' "--praman.download.dir=$dirArg --praman.download.pr-dir=$prArg --praman.download.index-dir=$indexArg --praman.download.from=$From --praman.download.to=$To"
    }
    Step '3. Folder contents'
    $files = Get-ChildItem $Dir -File | Where-Object { $_.Name -match '\.(zip|csv)$' }
    Write-Host "$($files.Count) data files in $Dir"
    $prFiles = Get-ChildItem $PrDir -File | Where-Object { $_.Name -match '^PR\d{6}\.zip$' }
    Write-Host "$($prFiles.Count) PR archives in $PrDir"
    $indexFiles = Get-ChildItem $IndexDir -File | Where-Object { $_.Name -match '^ind_close_all_\d{8}\.csv$' }
    Write-Host "$($indexFiles.Count) index files in $IndexDir"
    if (Test-Path (Join-Path $Dir 'missing-days.txt')) {
        Write-Host "Known holidays remembered: $((Get-Content (Join-Path $Dir 'missing-days.txt')).Count)"
    }

    # ------------------------------------------------------------ 4. import
    Step '4. Import prices and corporate actions, then rebuild adjusted prices and the monthly universe'
    $importLog = Run-App 'import' "--praman.import.dir=$dirArg --praman.import.pr-dir=$prArg --praman.import.index-dir=$indexArg --praman.adjust.build=true --praman.universe.build=true"
}
else {
    # Database changes (Flyway migrations) are applied when the application starts, so even a report-only
    # run starts it once, against an empty folder, to bring the database up to date. Takes a few seconds.
    Step '2. Apply pending database migrations, re-read corporate actions, rebuild adjusted prices and the universe'
    $empty = Join-Path (Get-Location) 'logs\empty'
    New-Item -ItemType Directory -Force -Path $empty | Out-Null
    $null = Run-App 'migrate' "--praman.import.dir=$($empty.Replace('\', '/')) --praman.import.pr-dir=$($empty.Replace('\', '/')) --praman.import.index-dir=$($empty.Replace('\', '/')) --praman.adjust.build=true --praman.universe.build=true"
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
            if (-not (Test-Path $path)) { $path = Join-Path $IndexDir $name }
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

Run-Sql 'Adjusted prices: official split/bonus events and whether the actual prices confirm them (only CONFIRMED are applied)' @'
select status, count(*) as events,
       count(*) filter (where symbol in (select symbol from universe_member)) as on_universe_stocks
from adj_event group by 1 order by 2 desc;
'@

Run-Sql 'Events NOT applied because the prices do not confirm them (largest gaps first)' @'
select ex_date, symbol, purposes, round(factor, 4) as factor, prev_date, prev_close, next_date, next_close,
       observed_vs_expected
from adj_event where status = 'NOT_CONFIRMED'
order by abs(ln(observed_vs_expected)) desc limit 25;
'@

Run-Sql 'Hand-added corporate actions (config: data/manual-corp-actions.csv) and whether the prices confirm them' @'
select ca.symbol, ca.ex_date, ca.purpose, coalesce(e.status, 'NO EVENT') as status, e.observed_vs_expected
from corp_action ca
left join adj_event e on e.symbol = ca.symbol and e.ex_date = ca.ex_date
where ca.source = 'MANUAL'
order by ca.ex_date;
'@

Run-Sql 'Split and bonus records whose numbers could not be read (NSE cuts the text at 25 characters). Universe stocks need a hand-added entry' @'
select ca.ex_date, ca.symbol, ca.purpose,
       ca.symbol in (select symbol from universe_member) as ever_in_universe,
       round((select q.close from price_raw q where q.symbol = ca.symbol and q.series = 'EQ' and q.trade_date >= ca.ex_date
               order by q.trade_date limit 1)
           / nullif((select q.close from price_raw q where q.symbol = ca.symbol and q.series = 'EQ' and q.trade_date < ca.ex_date
               order by q.trade_date desc limit 1), 0), 4) as price_ratio_on_ex_date,
       exists (select 1 from adj_event e where e.symbol = ca.symbol and e.ex_date = ca.ex_date and e.status = 'CONFIRMED')
           as covered_by_a_confirmed_event
from corp_action_live ca
join corp_action_part p using (symbol, series, ex_date, purpose)
where ca.series = 'EQ' and not ca.withdrawn and ca.source = 'NSE'
  and p.kind in ('SPLIT', 'CONSOLIDATION', 'BONUS') and p.label = 'numbers not understood'
order by 4 desc, 6, 1;
'@

Run-Sql 'Split-like moves on universe stocks with no confirmed event (each needs a hand-added entry or a reason)' @'
select c.trade_date, c.symbol, c.prev_close, c.close, round(c.close / nullif(c.prev_close, 0), 4) as ratio
from eq_move_class c
join universe_calendar uc on uc.trade_date = c.trade_date
join universe_member m on m.effective_from = uc.effective_from and m.symbol = c.symbol
where c.class in ('SPLIT_OR_BONUS_LIKELY', 'CONSOLIDATION_LIKELY')
  and not exists (select 1 from adj_event e where e.symbol = c.symbol and e.ex_date = c.trade_date and e.status = 'CONFIRMED')
order by c.trade_date;
'@

Run-Sql 'Adjusted series check: universe stocks with a one-day move over 35% after adjustment, per year (real crashes, demergers, special dividends remain)' @'
with r as (
  select a.symbol, a.trade_date, a.close,
         lag(a.close) over (partition by a.symbol order by a.trade_date) as prev
  from price_adj a
), big as (
  select r.* from r
  join universe_calendar uc on uc.trade_date = r.trade_date
  join universe_member m on m.effective_from = uc.effective_from and m.symbol = r.symbol
  where r.prev > 0 and abs(r.close / r.prev - 1) > 0.35
)
select extract(year from trade_date)::int as year, count(*) as big_moves from big group by 1 order by 1;
'@

Run-Sql 'The 25 largest one-day moves left in adjusted universe prices (each should have a real-world reason)' @'
with r as (
  select a.symbol, a.trade_date, a.close,
         lag(a.close) over (partition by a.symbol order by a.trade_date) as prev
  from price_adj a
)
select r.trade_date, r.symbol, round(r.prev, 2) as prev_adj_close, round(r.close, 2) as adj_close,
       round((r.close / r.prev - 1) * 100, 1) as change_pct,
       (select string_agg(distinct ca.purpose, ' | ') from corp_action_live ca
         where ca.symbol = r.symbol and ca.series = 'EQ' and ca.ex_date = r.trade_date and not ca.withdrawn) as official_action_that_day,
       (select string_agg(ca.purpose || ' ex ' || ca.ex_date || case when ca.withdrawn then ' (withdrawn)' else '' end, ' | ' order by ca.ex_date)
          from corp_action_live ca
         where ca.symbol = r.symbol and ca.ex_date <> r.trade_date and ca.ex_date between r.trade_date - 20 and r.trade_date + 5
           and ca.purpose !~* '^(AGM|ANNUAL GENERAL|EGM)$') as other_records_nearby
from r
join universe_calendar uc on uc.trade_date = r.trade_date
join universe_member m on m.effective_from = uc.effective_from and m.symbol = r.symbol
where r.prev > 0 and abs(r.close / r.prev - 1) > 0.35
order by abs(r.close / r.prev - 1) desc limit 25;
'@

Run-Sql 'Index closes loaded (NSE ind_close_all files)' @'
select count(*) as files, min(trade_date) as first_day, max(trade_date) as last_day,
       round(avg(row_count)) as indices_per_day, sum(skipped) as rows_without_close
from index_file;
'@

Run-Sql 'Nifty 50 coverage: equity trading days with no Nifty 50 close, and the reverse (both should be 0)' @'
select (select count(*) from import_file f
         where not exists (select 1 from index_daily i where i.trade_date = f.trade_date and lower(i.index_name) = 'nifty 50'))
         as equity_days_without_nifty,
       (select count(*) from index_daily i
         where lower(i.index_name) = 'nifty 50' and not exists (select 1 from import_file f where f.trade_date = i.trade_date))
         as nifty_days_without_equity;
'@

Run-Sql 'Equity trading days with no Nifty 50 close (each needs a reason: NSE published no index file, or the file was refused)' @'
select f.trade_date, to_char(f.trade_date, 'Dy') as weekday,
       exists (select 1 from index_file x where x.trade_date = f.trade_date) as index_file_loaded
from import_file f
where not exists (select 1 from index_daily i where i.trade_date = f.trade_date and lower(i.index_name) = 'nifty 50')
order by f.trade_date;
'@

Run-Sql 'Nifty 50 by calendar year (sanity check against what you know: 2020 Covid crash, etc.)' @'
with n as (
  select trade_date, close, extract(year from trade_date)::int as y
  from index_daily where lower(index_name) = 'nifty 50'
), y as (
  select y, (array_agg(close order by trade_date desc))[1] as last_close, min(close) as low, max(close) as high
  from n group by y
)
select y as year, last_close as year_end_close, low, high,
       round((last_close / lag(last_close) over (order by y) - 1) * 100, 1) as return_pct
from y order by y;
'@

Run-Sql 'Second-source spot check: 20 random universe stock-days. Compare with NSE website historical data (raw columns) or a broker chart (adjusted close). NSE close is the official closing price (average of the last 30 minutes); many websites show the last traded price instead' @'
\o /dev/null
select setseed(0.2026);
\o
with picks as (
  select m.symbol, f.trade_date
  from universe_member m
  join universe_build b using (effective_from)
  join import_file f on f.trade_date >= b.effective_from
                    and f.trade_date < coalesce((select min(x.effective_from) from universe_build x
                                                  where x.effective_from > b.effective_from), date '9999-12-31')
  order by random() limit 20
)
select p.trade_date, p.symbol, r.open, r.high, r.low, r.close, r.last_price as last_traded, r.traded_qty as volume,
       round(a.close, 2) as adjusted_close
from picks p
join price_raw r on r.trade_date = p.trade_date and r.symbol = p.symbol and r.series = 'EQ'
join price_adj a on a.trade_date = p.trade_date and a.symbol = p.symbol
order by p.trade_date;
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
