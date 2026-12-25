# IncidentOps AI

**When something breaks at night, alerts arrive in bursts, several people act at once and nobody is sure who was told.**
IncidentOps turns alerts into incidents with an owner, a deadline and a full audit trail, and keeps that promise when Kafka or Redis fails.
An optional read-only investigator suggests causes, but only with citations from the team's own runbooks.

[![IncidentOps checks](https://github.com/KVLMadhav/incidentops-ai/actions/workflows/ci.yml/badge.svg)](https://github.com/KVLMadhav/incidentops-ai/actions/workflows/ci.yml)
[![Maven build and Docker stack](https://github.com/KVLMadhav/incidentops-ai/actions/workflows/build-and-stack.yml/badge.svg)](https://github.com/KVLMadhav/incidentops-ai/actions/workflows/build-and-stack.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange) ![Spring Boot 3.5](https://img.shields.io/badge/Spring_Boot-3.5-6DB33F) ![PostgreSQL 17 + pgvector](https://img.shields.io/badge/PostgreSQL-17_%2B_pgvector-blue) ![Kafka](https://img.shields.io/badge/Kafka-3.9-231F20) ![Redis](https://img.shields.io/badge/Redis-DC382D) ![React](https://img.shields.io/badge/React-Vite-61DAFB)

A portfolio project for local demos, not a hardened production service.

## Run it in 3 commands

Needs Docker with Compose. On Windows use `./scripts/start.ps1` as the third command.

```sh
git clone https://github.com/KVLMadhav/incidentops-ai
cd incidentops-ai
./scripts/start.sh
```

Open [http://localhost:5173](http://localhost:5173) and log in with the administrator from the new `.env` file (random local secrets, never committed). `docker compose down` stops the stack and keeps the data.
[Swagger](http://localhost:8080/swagger-ui.html) lists the API. `docker compose --profile observability up -d` adds [Grafana](http://localhost:3000) and Prometheus. Ports: 5173, 8080, 55432, 9094, 6379.

## Architecture

```mermaid
flowchart LR
  Browser["React app"] -->|"/api/v1 + JWT"| API["Spring Boot API"]
  API -->|"state change + outbox row in one transaction"| PG[("PostgreSQL + pgvector")]
  PG -->|"OutboxPublisher"| Kafka[["Kafka topic + dead-letter topic"]]
  Kafka -->|"consumer applies each event once"| Inbox["In-app notifications"]
  API -->|"cache, database fallback"| Redis[("Redis")]
  API -->|"runbook chunks + incident facts"| Model["AI model (off, fake or live)"]
  Model -->|"answer kept only if every citation is valid"| API
  Ollama["Ollama (optional)"] -->|"learned embeddings"| API
```

| Area | What it does | Details |
|---|---|---|
| Security | Login, refresh-token rotation, four team roles; another team's data answers 404 | [docs](docs/foundation-security-and-catalog.md) |
| Incidents | Alert deduplication and grouping, fixed lifecycle, optimistic locking, audit per incident | [docs](docs/incident-lifecycle.md) |
| Delivery | Transactional outbox, retries, dead letters with audited replay | [docs](docs/reliability-and-sla.md) |
| SLAs | Versioned policies, breach detection once per target, escalation to the inbox | [docs](docs/sla-notifications.md) |
| Knowledge and AI | Runbook chunks, keyword + vector search, cited investigations | [docs](docs/knowledge-and-ai.md) |

More diagrams: [architecture](docs/architecture.md). Screenshots of the whole flow: [browser walkthrough](docs/demo-walkthrough.md).

## Measured results

Measured on a 4-core GitHub Actions runner that also ran the load generator, with 50,000 incidents in one team. Method, query plans and raw files: [performance results](docs/performance/results.md).

| What | Result |
|---|---|
| Incident list, 10 users | p50 40 ms, p95 69 ms, p99 85 ms |
| Alert submission, 5 users | p50 11 ms, p95 17 ms, p99 26 ms |
| Dashboard, Redis running | p50 5 ms, p95 7 ms |
| Dashboard, Redis stopped | p50 167 ms, p95 294 ms, no failed request (p50 was 442 ms before the measurement led to a fix) |
| Kafka stopped for 240 s under load | 610 of 610 events delivered after recovery, none lost, none applied twice |

### Search quality

Correct section of the correct runbook, 15 held-back queries. **These are starter cases drafted by a tool, not yet the owner's own evaluation**, so they compare settings and do not prove quality. [Full report](evals/starter-results.md), [how it works](evals/README.md).

| Search | recall@5 | MRR |
|---|---|---|
| Keyword only | 0.733 | 0.541 |
| Hashing vectors only | 0.467 | 0.365 |
| Learned vectors only (`nomic-embed-text`) | **0.800** | **0.734** |
| Hybrid, 40 % keyword + learned vectors | 0.733 | 0.624 |

Learned vectors find "I edited my profile and it shows the previous version" in the replication-lag runbook at rank 1, although the two share no word. Mixing in keyword scores made the result worse on these cases, which is the first thing to look at next.

## Key decisions

| Decision | Instead of | Why, and what it costs |
|---|---|---|
| Transactional outbox | Sending to Kafka inside the request | A crash between the two writes cannot lose an event. Cost: delivery is at least once, so the consumer must recognise duplicates, and events arrive about a second later. |
| Keyword and vector search behind one ranker | Vector search only | Exact error codes need keywords, paraphrases need vectors. Cost: a weight that must be tuned, and the wrong weight hurts. |
| Rejecting the whole answer when one citation is invalid | Removing the bad citation | An answer whose evidence was invented should not be read at all. Cost: some paid calls end without a result. |
| Database fallback plus a 5 s pause when Redis fails | Failing the request, or trying Redis every time | The cache is only a copy, so an outage must cost time and not correctness. Cost: the dashboard is slower until Redis is back. |
| Separate vector column per embedding model | Overwriting the old vectors | Vectors of two models can never be compared by accident, and switching back is possible. Cost: more storage and a re-embedding step. |

## Demo in 3 minutes

1. **0:00** Log in. In *SLA policies* set the SEV1 acknowledge time to 5 seconds. "Policies are versioned; running incidents keep their old deadline."
2. **0:30** Submit an alert, then create a SEV1 incident from it. "This request wrote the incident, the audit entry and the outbox row in one transaction."
3. **1:00** Run `docker compose stop kafka`, add a note, run `docker compose start kafka`. "The request still worked. The event waits in the database."
4. **1:30** Show the breach on the incident and the escalation under *Notifications*. "It was detected once, although the scheduler runs every ten seconds."
5. **2:00** Add `evals/starter/runbooks/db-connection-pool.md` to the knowledge base and run an investigation. "The label says fake provider. What I show here is the validation, not a clever answer."
6. **2:40** Open [the results](docs/performance/results.md) and explain one number that surprised you.

The UI cannot create a team or a service yet. `scripts/smoke-incidents.ps1` or Swagger creates them.

## Optional: learned embeddings and a live model

```sh
docker compose --profile embeddings up -d --wait ollama
docker compose exec ollama ollama pull nomic-embed-text
EMBEDDING_PROVIDER=ollama KNOWLEDGE_REEMBED_ON_START=true docker compose up -d --wait api
```

Keep `EMBEDDING_PROVIDER=ollama` in `.env` afterwards. A live model needs `AI_PROVIDER=anthropic`, your own key and a model ID in `.env`, and it costs money: [settings](docs/knowledge-and-ai.md#configuration), [cost estimate and evaluation](evals/README.md#investigations).

## Tests

```sh
cd backend && ./mvnw -B -Ppostgres-it verify     # JDK 21 and Docker: real PostgreSQL, Kafka and Redis
cd frontend && npm ci && npm test && npm run build
```

CI runs both on every push, starts the whole stack and checks that search did not get worse than a saved baseline. On Windows use `./mvnw.cmd`. The *Evidence* workflow repeats every measurement above.

## Verification status

| Checked by running it | Evidence |
|---|---|
| Backend and frontend tests, Docker stack health | GitHub Actions badges above |
| Whole flow in a real browser, 11 of 11 steps | [walkthrough](docs/demo-walkthrough.md) |
| Load test, query plans, Redis outage, Kafka outage | [results](docs/performance/results.md) |
| Learned embeddings on real pgvector, before and after | [starter results](evals/starter-results.md) |
| Fresh clone with the three commands above | [log](docs/performance/raw/fresh-clone.txt) |

**Not tested:** a live AI model. The client, the schema and the error handling were tested against a local stub, which proves nothing about a real provider. Phase by phase status: [progress](docs/progress.md).

## Limitations

- Default vectors are hashed words, so without Ollama the vector search only finds shared words and word parts.
- The search evaluation still uses starter cases. The owner's own 50 queries and 25 incidents are missing.
- A document title without text becomes its own chunk and takes a place in the first results.
- Keyword results with equal scores are ordered by a random id, so repeated runs differ slightly.
- The outbox publisher sends about 17 events per second, and a Kafka outage of more than a few minutes can use up an event's 5 attempts. Dead-lettered events are kept but need a manual replay.
- An alert joins an open incident only when it carries grouping labels. It never opens an incident by itself.
- Notifications are in-app only; there is no email or Slack.
- A page reload logs you out, because the session lives only in browser memory (deliberate).
- No TLS, backups or high availability. All measurements come from one shared machine.

More: [interview questions about this repository](docs/interview-defense.md), [beginner guides](docs/guides/beginner-guides.md), [older reports](docs/history).
