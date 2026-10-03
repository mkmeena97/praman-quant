# Praman Quant

Recommendation-only research system for Indian equities. It proposes trades with reasons,
risk in rupees, and entry/exit rules. You place every order yourself.

First priority is survival, then consistency, then return. NO-TRADE is the default answer.

## Status

Phase 0 (setup). See the development roadmap for the full plan and the exit gate of each phase.

## Requirements

- JDK 25
- Maven 3.9+
- Docker (PostgreSQL for the app and for integration tests)

## Run

```
docker compose up -d
mvn verify
mvn spring-boot:run
```

The local database listens on port 5433 (not 5432, which is often taken or reserved on Windows).
Database settings come from environment variables (`PRAMAN_DB_URL`, `PRAMAN_DB_USER`,
`PRAMAN_DB_PASSWORD`). Defaults are for local development only.

## One-command check

`scripts\pq.bat` starts the database, downloads prices, corporate actions (NSE PR archives, into
`D:\Pramaan\pr`) and index closes (into `D:\Pramaan\index`), imports all three, rebuilds adjusted prices, rebuilds the monthly universe, explains any refused file and prints a database
report, saving everything to `logs\pq-latest.txt`. It finds Java 25 by itself.

```
scripts\pq.bat                                   (small test range)
scripts\pq.bat -From 2024-07-01 -To 2024-07-19
scripts\pq.bat -Full                             (2016 until today, resumable)
scripts\pq.bat -SkipDownload                     (import only)
scripts\pq.bat -ReportOnly                       (database checks only)
```

## Loading NSE price history

### Downloading the files

```
mvn spring-boot:run "-Dspring-boot.run.arguments=--praman.download.dir=D:\\Pramaan\\bhav --praman.download.from=2024-06-01 --praman.download.to=2024-06-14 --spring.main.web-application-type=none"
```

Try a short range first. The downloader is slow on purpose (about 2 seconds per file), skips files
already on disk, remembers holidays in `missing-days.txt`, and can be stopped and restarted. It stops
with a message if NSE refuses requests or the address pattern stops working. Without `--praman.download.from`
it starts at 2016-01-01. It only downloads; the load step below puts the files in the database.

### Loading the files

Download the daily equity files (`cmDDMONYYYYbhav.csv.zip` before 9 July 2024, then
`BhavCopy_NSE_CM_0_0_0_YYYYMMDD_F_0000.csv.zip`) into one folder, then run:

```
mvn spring-boot:run "-Dspring-boot.run.arguments=--praman.import.dir=D:\\data\\bhav --spring.main.web-application-type=none"
```

Each file loads in its own transaction. Loading a file twice does nothing. A file that disagrees
with one already loaded for the same date is refused. Raw prices are never overwritten. Rows that
fail a data-quality check are kept and listed in the `dq_flag` table.

## Config

Risk limits and cost rates live in `src/main/resources/config/`. The app records each file's
version and SHA-256 hash in the `config_version` table at startup and refuses to start if a
file changed without a version bump.

## Modules

Spring Modulith checks module boundaries on every build (`ModularityTest`).

## Design decisions

Choices that change what the system does are recorded in [docs/decisions.md](docs/decisions.md).
