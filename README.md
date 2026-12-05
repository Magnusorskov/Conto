# Conto

Personal finance app for our household: bank transactions from Nordea (via Enable Banking),
semi-automatic categorisation, and virtual accounts on top of the joint everyday account.

## Structure

| Folder | What |
| --- | --- |
| `backend/` | Spring Boot (Kotlin) server: sync, database, REST API. Compiles only against `bank` |
| `bank/` | `BankDataProvider` interface and Conto's bank types. Plain Kotlin, no frameworks |
| `bank-enablebanking/` | Enable Banking adapter implementing `BankDataProvider`. Runtime-only for the backend, wired in by Spring Boot auto-configuration |
| `docs/` | ERD, sprint journal and retros |

The Android app will be added as its own module.

## Run the backend

Needs Java 21 and Docker.

```sh
docker compose up -d              # local PostgreSQL (see compose.yaml)
./gradlew :backend:bootRun        # starts on http://localhost:8080
curl localhost:8080/actuator/health
./gradlew build                   # compile + tests (tests start their own PostgreSQL in Docker)
```

## Enable Banking access

Create `backend/application-local.yml` (git-ignored):

```yaml
conto:
  enable-banking:
    application-id: <application id from the Enable Banking Control Panel>
    private-key-path: /absolute/path/to/<application-id>.pem
```

and run `./gradlew :backend:bootRun --args='--spring.profiles.active=local'`.

## Secrets and bank data

Never commit the Enable Banking private key (`*.pem`) or fetched bank data (`.data/`).
Both are in `.gitignore`.
