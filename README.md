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

In the Control Panel, add `http://localhost:8080/bank/callback` as a redirect URL. Then link (or renew) accounts:

```sh
curl -X POST localhost:8080/api/bank/consents   # returns {"url": ...}: open it and approve with MitID
```

The bank sends the browser back to `/bank/callback`, which stores the accounts and syncs them right away.
There is no authentication yet, so only run the backend locally.

After each sync, transfers between your own accounts are marked so they don't count as spending.
Household accounts you don't link (e.g. a spouse's personal account) can be listed so transfers to them count too:

```yaml
conto:
  transfers:
    other-own-accounts: ["DK50 2000 0123456789"]
```

## Secrets and bank data

Never commit the Enable Banking private key (`*.pem`) or fetched bank data (`.data/`).
Both are in `.gitignore`.
