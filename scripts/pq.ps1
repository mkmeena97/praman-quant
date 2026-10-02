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
# Forward slashes survive Maven's argument handling; Java accepts them on Windows.
$dirArg = $Dir.Replace('\', '/')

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
        ForEach-Object { if ($_ -match 'Bhavcopy|WARN|ERROR|BUILD|Exception') { Write-Host $_ } }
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
        Step "2. Download $From to $To into $Dir"
        $null = Run-App 'download' "--praman.download.dir=$dirArg --praman.download.from=$From --praman.download.to=$To"
    }
    Step '3. Folder contents'
    $files = Get-ChildItem $Dir -File | Where-Object { $_.Name -match '\.(zip|csv)$' }
    Write-Host "$($files.Count) data files in $Dir"
    if (Test-Path (Join-Path $Dir 'missing-days.txt')) {
        Write-Host "Known holidays remembered: $((Get-Content (Join-Path $Dir 'missing-days.txt')).Count)"
    }

    # ------------------------------------------------------------ 4. import
    Step '4. Import into the database'
    $importLog = Run-App 'import' "--praman.import.dir=$dirArg"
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
            try {
                if ($path -match '\.zip$') {
                    $zip = [IO.Compression.ZipFile]::OpenRead($path)
                    $reader = New-Object IO.StreamReader($zip.Entries[0].Open())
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

Run-Sql 'Weekdays with no file between first and last day (holidays, or gaps to investigate)' @'
select d::date as weekday_without_data, to_char(d, 'Dy') as day
from generate_series((select min(trade_date) from import_file),
                     (select max(trade_date) from import_file), interval '1 day') d
where extract(dow from d) between 1 and 5
  and not exists (select 1 from import_file f where f.trade_date = d::date)
order by 1;
'@

Run-Sql 'Data-quality flags by series and check' @'
select series, check_name, count(*) from dq_flag group by 1,2 order by 3 desc;
'@

Run-Sql 'Flags on EQ, the only series we will trade (should be few and explainable)' @'
select * from dq_flag where series = 'EQ' order by trade_date, symbol;
'@

Run-Sql 'Flags on T0 (price outside the day range)' @'
select * from dq_flag where series = 'T0' order by trade_date, symbol;
'@

Run-Sql 'Latest 5 imported days' @'
select trade_date, format, row_count, flag_count from import_file order by trade_date desc limit 5;
'@

Step 'Done'
Write-Host "Full output saved to: $logFile"
Stop-Transcript | Out-Null
