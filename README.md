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
`PRAMAN_DB_PASSWORD`). Defaults are for local development only. Never commit secrets.

## Config

Risk limits and cost rates live in `src/main/resources/config/`. The app records each file's
version and SHA-256 hash in the `config_version` table at startup and refuses to start if a
file changed without a version bump.

## Modules

Spring Modulith checks module boundaries on every build (`ModularityTest`).
