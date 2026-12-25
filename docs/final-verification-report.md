# Final verification report

> **Update 2026-12-25:** the rows about the browser walkthrough, load tests, query plans, Redis experiment and learned embeddings below are out of date. Current status: [progress.md](progress.md). Still not tested: a live AI provider.

> **Update 2026-12-08:** GitHub Actions passed on commit `b5851d1`: backend build, unit and integration tests (PostgreSQL with pgvector, Kafka, Redis), frontend, config checks, and a Docker stack health check. This supersedes the matching NOT TESTED rows below. Still not tested: a live AI provider, a browser walkthrough and load tests.

Date: 2026-12-07. Environment of this verification: Linux sandbox, Node 22, Java 21 JDK; **Maven Central blocked (403), no Docker daemon, no PostgreSQL/pgvector/Kafka/Redis, no k6, no browser**.
Status words: **PASS** = command run here and output observed. **FAIL** = run and failed. **NOT TESTED** = not run here; no claim is made.

## Ready for a local portfolio demo?
**Not yet proven.** All stages are now in the repository, but the Spring backend (including the new knowledge and AI code) has never been compiled or started in this verification, and the stack was never run.
On a machine with Docker and Maven access run gates B1 to D2 below, in order, and fix what they find. The new framework-free logic (chunking, embedding, ranking, prompt, validation, fake model) and the frontend are verified.

## Gate table
| # | Gate | Command | Expected | Observed | Status | Evidence / limitation |
|---|---|---|---|---|---|---|
| F1 | Frontend clean install | `cd frontend && npm ci --no-audit --no-fund` | exit 0 | installed | PASS | uses `package-lock.json` |
| F2 | API-layer tests | `npm run test:api` | all pass | 7 passed, 0 failed | PASS | refresh single-flight, retry, sign-out |
| F3 | UI tests | `npm run test:ui` | all pass | 22 passed, 0 failed | PASS | `fetch` is mocked; proves UI logic, not the server |
| F4 | Production build | `npm run build` | exit 0 | built, 300 kB JS (93 kB gzip) | PASS | |
| K1 | Knowledge/AI core logic tests | `javac` of `knowledge/` + `ai/` core classes and 7 test classes, run with a JUnit stand-in | all pass | 37 executed, 37 passed, 0 failed | PASS (with caveat) | not real JUnit/Maven; same test source files will run under `mvn test` |
| K2 | Fixture retrieval evaluation | part of K1 (`RetrievalEvaluationTest`) | expected runbook in top 3 | rank 1 for all 6 queries | PASS (in-memory only) | does not exercise PostgreSQL FTS or pgvector |
| C1 | Compose valid | `sh scripts/check-compose.sh` | valid with throwaway env, rejects blank secrets | both "OK" | PASS | static; nothing started; includes the new pgvector build context and AI variables |
| C2 | No committed secrets | `sh scripts/check-no-secrets.sh` | OK | OK | PASS | pattern check, not a full audit |
| C3 | CI file parses | `python3 -c "import yaml; yaml.safe_load(open('.github/workflows/ci.yml'))"` | parses | parsed | PASS | never run on GitHub |
| C4 | k6 scripts parse | `node --check --input-type=module < loadtest/*.js` | exit 0 | 5 files ok | PASS | syntax only |
| C5 | Java parse check | `javac -proc:none` over all main and new test sources | no syntax errors | none in new files; remaining errors are only missing-library symbols | PASS (syntax only) | says nothing about types or Spring wiring |
| B1 | Backend compile + unit tests | `cd backend && sh ./mvnw -B package` | build success | could not download Maven or dependencies (403) | **NOT TESTED** | environment limit |
| B2 | Backend integration tests | `sh ./mvnw -B -Ppostgres-it verify` | pass | not run | **NOT TESTED** | needs Docker; includes `KnowledgeAndAiIT` (pgvector image) and `AiDisabledIT` |
| B3 | Flyway V1 to V11 on H2 and V1 to V12 on pgvector PostgreSQL | covered by B2 | all apply | not run | **NOT TESTED** | `CREATE EXTENSION vector`, HNSW and generated `tsvector` untested |
| D1 | pgvector image builds, stack healthy | `./scripts/start.ps1` | healthchecks pass | not run | **NOT TESTED** | `docker/postgres/Dockerfile` never built |
| D2 | Smoke scripts | `./scripts/smoke-auth-catalog.ps1`, `./scripts/smoke-incidents.ps1` | pass | not run | **NOT TESTED** | |
| E1 | End-to-end incident + knowledge + AI flow | see `docs/reports/verification-and-handover.md` | works | not run | **NOT TESTED** | |
| P1 | Load tests, EXPLAIN, Redis experiment | `docs/performance/results.md` | numbers | none | **NOT TESTED** | |
| A1 | Live AI provider | `AI_PROVIDER=http` with your key | works | never called | **NOT TESTED** | `HttpAiModelClient` written, not exercised |

Counts per command are never added together across kinds: frontend executed 7 + 22 = 29; knowledge/AI core executed 37 (stand-in runner). Backend Maven tests executed: **0**.
The backend now has 23 Java test classes: 14 earlier, 2 new integration classes (`KnowledgeAndAiIT`, `AiDisabledIT`) and 7 new unit-test classes. They were counted by reading files, not by running Maven.

## Feature classification
| Feature | Status | Basis |
|---|---|---|
| Login, refresh rotation, logout, registration as viewer | IMPLEMENTED_NOT_FULLY_VERIFIED | code and ITs exist; backend not run here |
| Team roles, cross-team isolation, service catalog | IMPLEMENTED_NOT_FULLY_VERIFIED | ITs exist; not run here |
| Alerts, deduplication, retry conflicts | IMPLEMENTED_NOT_FULLY_VERIFIED | tests exist; not run here |
| Incident lifecycle, optimistic locking, audit | IMPLEMENTED_NOT_FULLY_VERIFIED | tests exist; UI 409 path verified with mocks |
| Outbox, Kafka, idempotent consumer, DLT, Redis fallback | IMPLEMENTED_NOT_FULLY_VERIFIED | `KafkaDeliveryIT`, `InfrastructureIT`; not run here |
| SLA policies, breach scheduler, in-app notifications | IMPLEMENTED_NOT_FULLY_VERIFIED | `SlaOperationsIntegrationTest`, `PostgresSlaIT`; not run here |
| Prometheus/Grafana | IMPLEMENTED_NOT_FULLY_VERIFIED | config exists; never started |
| Chunking, hashing embedding, hybrid ranking, prompt building, output and citation validation, fake provider | IMPLEMENTED_AND_VERIFIED (unit level) | K1 |
| Knowledge ingestion and search APIs (team and service scoped SQL, reingestion versions) | IMPLEMENTED_NOT_FULLY_VERIFIED | code and `KnowledgeAndAiIT` written; never compiled or run |
| pgvector/tsvector migration and indexes | IMPLEMENTED_NOT_FULLY_VERIFIED | SQL written; never applied |
| Read-only AI investigation, AI-off behaviour, failure codes, provenance storage | IMPLEMENTED_NOT_FULLY_VERIFIED | code, `KnowledgeAndAiIT`, `AiDisabledIT` written; never run |
| Live AI provider (`HttpAiModelClient`) | PARTIAL | written; never called; no live evidence exists |
| Learned embeddings | NOT_FOUND | only the local hashing embedding exists |
| React routes, protected routes, role-aware UI, knowledge and AI screens | IMPLEMENTED_AND_VERIFIED (mocked) | F3 |
| Docker/Compose (incl. pgvector image), CI | IMPLEMENTED_NOT_FULLY_VERIFIED | static checks pass; never run |
| k6 scripts, SQL/Redis experiments | PARTIAL | written, parse-checked, never executed; no results |
| Team-wide audit list API and screen | NOT_FOUND | per-incident audit only; screen says so |
| Screenshots | NOT_FOUND | none captured |

## Critical gaps and risks
- **Backend unverified in this pass** (compile, tests, migrations, pgvector). Highest priority. Likely first-run problems: SQL in `KnowledgeService` (`websearch_to_tsquery` join form, `?::vector` casts), pgvector image build, HNSW with team filtering (with a few rows it is fine; at scale filtered HNSW queries can return fewer than K rows).
- Default embedding is a hashing function, so vector search is word and stem overlap, not meaning. This is disclosed in the UI docs and code.
- UI tests mock the network; field-name drift between UI and API would not be caught by them. `KnowledgeAndAiIT` is the real check once it runs.
- Session lives in memory: reload logs the user out (deliberate).
- Only in-app notifications; no external delivery.
- No evidence yet that the live provider path works, and it must not be claimed.

## Scenario checklist (expected behaviour; none re-run end to end here)
| Scenario | Where it is covered | Status |
|---|---|---|
| Stale incident update → 409, UI reloads | lifecycle IT; UI test | backend NOT TESTED; UI PASS (mock) |
| Duplicate alert, Kafka redelivery, outbox recovery, Redis outage, scheduler concurrency, notification retry | existing ITs | NOT TESTED here |
| Expired/revoked token, role bypass, invalid transition | existing ITs | NOT TESTED here |
| Cross-team knowledge probing returns nothing / 404 | `KnowledgeAndAiIT` | NOT TESTED here |
| Prompt injection in a runbook cannot add a citation or change state | prompt/validator/fake unit tests (PASS); `KnowledgeAndAiIT` (NOT TESTED) | split |
| Malformed model output, forged citation | validator unit tests (PASS); IT (NOT TESTED) | split |
| Provider timeout (one retry), rate limit (no retry) | IT only | NOT TESTED here |
| Empty retrieval → no model call | IT only | NOT TESTED here |
| AI off keeps ordinary APIs healthy | `AiDisabledIT` (H2) and UI test | IT NOT TESTED; UI PASS |
