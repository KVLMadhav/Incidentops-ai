# IncidentOps AI

**An incident-response platform: alerts become incidents with team-scoped permissions, SLA deadlines and escalation, reliable Kafka delivery, and an optional read-only AI investigator that must cite its sources.**

[![IncidentOps checks](https://github.com/KVLMadhav/incidentops-ai/actions/workflows/ci.yml/badge.svg)](https://github.com/KVLMadhav/incidentops-ai/actions/workflows/ci.yml)
[![Maven build and Docker stack](https://github.com/KVLMadhav/incidentops-ai/actions/workflows/build-and-stack.yml/badge.svg)](https://github.com/KVLMadhav/incidentops-ai/actions/workflows/build-and-stack.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange) ![Spring Boot 3.5](https://img.shields.io/badge/Spring_Boot-3.5-6DB33F) ![PostgreSQL 17 + pgvector](https://img.shields.io/badge/PostgreSQL-17_%2B_pgvector-blue) ![Kafka](https://img.shields.io/badge/Kafka-3.9-231F20) ![Redis](https://img.shields.io/badge/Redis-DC382D) ![React](https://img.shields.io/badge/React-Vite-61DAFB)

The Java backend enforces every permission; the React client calls the real APIs. A portfolio project for local demos, not a hardened production service.

## Features

| Area | What is implemented | Read more |
|---|---|---|
| Security and catalog | Login, refresh-token rotation, logout; team roles `ADMIN`, `INCIDENT_MANAGER`, `RESPONDER`, `VIEWER`; service catalog per team | [docs](docs/foundation-security-and-catalog.md) |
| Incident lifecycle | Alerts with deduplication, incident state machine, assignments, notes, per-incident audit history, optimistic locking (`409` on stale updates) | [docs](docs/incident-lifecycle.md) |
| Reliable delivery | Transactional outbox, Kafka publishing with a dead-letter topic, idempotent consumer receipts, Redis cache that falls back to the database | [docs](docs/reliability-and-sla.md#reliable-delivery-and-caching) |
| SLAs and notifications | Versioned SLA policies, deadlines in elapsed UTC time that survive policy edits, reopening and scheduler downtime, breach escalation, in-app notifications with retry | [docs](docs/sla-notifications.md) |
| Knowledge and AI | Runbook ingestion, hybrid full-text + pgvector retrieval scoped to team and service, read-only AI investigation whose citations are validated against retrieved chunks | [docs](docs/knowledge-and-ai.md) |
| Frontend | React/Vite routes for dashboard, incidents, alerts, services, teams, users, SLA policies, notifications, knowledge and AI investigation; role-aware UI | [report](docs/reports/react-deployment-quality-gates.md) |
| Operations | Prometheus metrics on a private management port, Grafana, Loki/Alloy config, OpenAPI/Swagger, k6 scripts | [architecture](docs/architecture.md) |

```mermaid
flowchart LR
  Browser["React app (Vite, nginx :5173)"] -->|"/api/v1 + Bearer JWT"| API["Spring Boot API :8080"]
  API --> PG[("PostgreSQL + pgvector")]
  API -->|"cache"| Redis[("Redis")]
  API -->|"OutboxPublisher"| Kafka[["Kafka topic + DLT"]]
  Kafka -->|"NotificationListener"| API
  API -. "metrics :9091" .-> Prom["Prometheus"]
  Prom --> Graf["Grafana"]
```

More diagrams (modules, entities, request flow) are in [docs/architecture.md](docs/architecture.md).

## Run locally

Needs Docker with Compose. The app uses ports 8080 and 5173; PostgreSQL 55432, Kafka 9094, Redis 6379.

**Windows (PowerShell)**, from the repository root:

```powershell
./scripts/start.ps1                 # creates .env with random secrets if missing, then starts the stack
./scripts/smoke-auth-catalog.ps1
./scripts/smoke-incidents.ps1
```

**Linux / macOS**: create `.env` yourself, then start the stack:

```sh
cat > .env <<EOF
DB_PASSWORD=$(openssl rand -hex 16)
JWT_SECRET_BASE64=$(openssl rand -base64 48 | tr -d '\n')
BOOTSTRAP_ADMIN_ENABLED=true
BOOTSTRAP_ADMIN_EMAIL=admin@incidentops.local
BOOTSTRAP_ADMIN_PASSWORD=$(openssl rand -hex 16)
EOF
docker compose up -d --build --wait
```

Open [IncidentOps](http://localhost:5173), [health](http://localhost:8080/actuator/health) or [Swagger](http://localhost:8080/swagger-ui.html), and log in with the bootstrap administrator from `.env`. After the first login set `BOOTSTRAP_ADMIN_ENABLED=false`; changing `.env` later does not rotate an existing password. `docker compose down` stops the stack and keeps data.

Optional monitoring: `docker compose --profile observability up -d`, then [Grafana](http://localhost:3000) (user `admin`, password `GRAFANA_ADMIN_PASSWORD` or the bootstrap password) and [Prometheus](http://localhost:9090). `/actuator/prometheus` is denied on the public port.

AI investigation is off by default (`AI_ENABLED=false`). `AI_PROVIDER=fake` gives deterministic output; `AI_PROVIDER=http` with `AI_HTTP_BASE_URL`, `AI_HTTP_API_KEY` and `AI_HTTP_MODEL` calls a real model, a path that has **not been tested live**.

## Tests

CI runs on every push:

- **IncidentOps checks**: backend unit, API and real PostgreSQL/Kafka/Redis integration tests (`-Ppostgres-it verify`), frontend tests and build, secret scan, Compose validation, k6 syntax check.
- **Maven build and Docker stack**: builds all images (including PostgreSQL with pgvector), starts the stack and checks health.

Run them yourself with JDK 21 and Node 22:

```sh
cd backend
sh ./mvnw -B package                  # unit tests
sh ./mvnw -B -Ppostgres-it verify     # needs Docker: PostgreSQL, Kafka, Redis
cd ../frontend
npm ci --no-audit --no-fund
npm test                              # API-layer tests (node --test) then UI tests (Vitest)
npm run build
```

On Windows use `./mvnw.cmd`. To run the backend outside Compose, set `DB_URL=jdbc:postgresql://localhost:55432/incident_ops`, `KAFKA_BOOTSTRAP_SERVERS=localhost:9094` and the secrets from `.env`; Maven does not read `.env`. Extra scripts: `scripts/verify-reliability.ps1`, `scripts/verify-sla.ps1`, `sh scripts/check-compose.sh`, `sh scripts/check-no-secrets.sh`, [loadtest](loadtest/README.md).

## Verification status

GitHub Actions passed on `main` for the backend build, unit and integration tests (PostgreSQL with pgvector, Kafka, Redis), frontend tests and build, config checks, and a Docker stack health check. See the [final verification report](docs/final-verification-report.md).

**Not tested yet:** a live AI provider, a full browser walkthrough of the running stack, and load tests (the k6 scripts exist but have [no results](docs/performance/results.md)).

## Limitations

- The default embedding is a local hashing function, so "semantic" search is word and stem overlap, not meaning. No learned embedding model is wired in.
- Only in-app notifications; no email or Slack delivery.
- Audit history is per incident; there is no team-wide audit list (the `/audit-logs` screen says so).
- The session lives in memory in the browser, so a reload logs you out (deliberate).
- UI tests mock the network, so field-name drift between UI and API is caught only by the backend integration tests.
- No dashboard analytics, no WebSockets, no production hardening (TLS, backups, HA).

## Project history

The work landed in seven stages, each with its own documentation: security and catalog; incident lifecycle; reliable delivery and caching; SLA and notifications; knowledge and AI; React routes and quality gates; verification and handover ([verification and handover report](docs/reports/verification-and-handover.md), [beginner guides](docs/guides/beginner-guides.md)). Flyway migrations are append-only; numbering gaps (V7, V8) belong to features outside this edition. Older evidence is archived in [docs/history](docs/history).

## License

Copyright 2026 KVL Madhav. Licensed under the [Apache License 2.0](LICENSE).
Third-party dependencies keep their own licenses.
