# Architecture and diagrams

Names below are taken from the code (classes under `backend/src/main/java/com/incidentops`, tables from `db/migration`).
Diagrams were drawn by reading the code and migrations. The main flow was later confirmed in a [browser walkthrough](demo-walkthrough.md) and a [reliability drill](performance/results.md#reliability-drill).
Diagrams marked **PROPOSED** describe something that does not exist yet.

## System architecture
```mermaid
flowchart LR
  Browser["React app (Vite, nginx on :5173)"] -->|"/api/v1 + Bearer JWT"| API["Spring Boot API :8080"]
  API --> PG[("PostgreSQL :55432")]
  API -->|"cache summary / detail"| Redis[("Redis :6379")]
  API -->|"OutboxPublisher"| Kafka[["Kafka :9094 incident topic + .DLT"]]
  Kafka -->|"NotificationListener"| API
  API -. "metrics (management port 9091)" .-> Prom["Prometheus :9090 (profile observability)"]
  Prom --> Graf["Grafana :3000"]
```

## Backend modules
```mermaid
flowchart TB
  security["security: SecurityConfig, SessionAuthentication"] --> controller
  controller["controller / identity.team / catalog / incident controllers"] --> service
  service["AuthService, UserService, TeamService, ServiceCatalogService, IncidentService, IncidentLifecycleService, SlaService, SLAPolicyService"] --> repo["Spring Data repositories"]
  repo --> db[("PostgreSQL via Flyway V1-V6, V9-V14")]
  service --> outbox["OutboxEvent table"]
  outbox --> events["events: OutboxPublisher, NotificationListener, NotificationService, NotificationDeliveryWorker, InAppDeliveryAdapter"]
  service --> cache["ReliabilityCache (Redis, falls back to database)"]
  config["config: OperationsMetrics, SlaNotificationMetrics, DependenciesHealthIndicator, AdminBootstrap"] --- service
```

## Entity relationships (main tables)
```mermaid
erDiagram
  users ||--o{ team_members : "belongs via"
  teams ||--o{ team_members : has
  teams ||--o{ monitored_services : owns
  teams ||--o{ alerts : receives
  teams ||--o{ incidents : owns
  monitored_services ||--o{ incidents : "affects"
  incidents ||--o{ incident_alerts : links
  alerts ||--o{ incident_alerts : "linked by"
  incidents ||--o{ incident_assignments : has
  incidents ||--o{ incident_notes : has
  incidents ||--o{ incident_status_history : records
  incidents ||--o{ audit_logs : "audited by"
  incidents ||--o{ incident_sla_targets : "has deadlines"
  teams ||--o{ sla_policies : defines
  incidents ||--o{ outbox_events : emits
  incident_notifications ||--o{ notification_deliveries : "delivered by"
  notification_deliveries ||--o{ notification_delivery_attempts : "tried in"
  users ||--o{ auth_sessions : has
  auth_sessions ||--o{ refresh_tokens : rotates
```

## HTTP request flow
```mermaid
sequenceDiagram
  participant B as Browser (api.js request())
  participant F as CorrelationIdFilter
  participant S as SecurityConfig (JWT)
  participant C as IncidentController
  participant V as IncidentLifecycleService
  participant D as PostgreSQL
  B->>F: POST /api/v1/teams/{id}/incidents/{id}/transitions + Bearer + X-Correlation-ID
  F->>S: add correlation id
  S->>C: authenticated user
  C->>V: team membership and role check, version, commandId
  V->>D: one transaction: update incident (version check), history, audit, outbox_events
  alt version is stale
    D-->>B: 409 STALE_VERSION (UI reloads current data)
  else ok
    D-->>B: 200 incident
  end
  Note over B: On 401: one shared refresh, one retry, otherwise sign out
```

## Outbox and Kafka replay
```mermaid
sequenceDiagram
  participant T as Business transaction
  participant O as outbox_events
  participant P as OutboxPublisher
  participant K as Kafka topic
  participant L as NotificationListener
  participant R as processed_events
  T->>O: insert event in the same transaction
  P->>O: claim due rows (lease)
  P->>K: send
  P->>O: mark published (or retry later, or dead-letter after the limit)
  K->>L: deliver (at least once)
  L->>R: insert event id; duplicate id means skip
  L->>L: business effect in same transaction as the marker
  L-->>K: on repeated failure the error handler publishes to topic.DLT
```

## SLA scheduling
```mermaid
flowchart TD
  create["Incident created"] --> targets["incident_sla_targets: ack and resolve deadlines (UTC elapsed time)"]
  tick["SlaService @Scheduled every app.sla.scan-delay-ms"] --> due["select pending targets with due_at passed"]
  due --> breach["record breach once, write sla_breaches, outbox event"]
  breach --> notify["notification flow"]
  transition["Acknowledge / resolve"] --> done["mark target completed (late completion still counts as breach)"]
```

## Notification delivery
```mermaid
flowchart LR
  ev["incident event"] --> n["incident_notifications"]
  n --> d["notification_deliveries (status, available_at, lease_until)"]
  d --> w["NotificationDeliveryWorker"]
  w --> a["InAppDeliveryAdapter (local only)"]
  w --> at["notification_delivery_attempts"]
  a -- failure --> d
```
No email or Slack adapter exists.

## Knowledge retrieval and AI investigation
```mermaid
flowchart LR
  doc["runbook (.md/.txt)"] --> ingest["KnowledgeService.ingest: TextChunker + EmbeddingClient (hashing | ollama)"]
  ingest --> store[("knowledge_documents / knowledge_chunks (embedding vector(64) or embedding_768 vector(768), search_vector tsvector)")]
  q["search or incident text"] --> scope["WHERE team_id, active, service scope"]
  scope --> kw["keyword: websearch_to_tsquery + ts_rank_cd"]
  scope --> vec["vector: embedding <=> query (cosine)"]
  store --> kw & vec
  kw & vec --> rank["HybridRanker: configurable keyword share, default 0.4"]
  rank --> hits["authorized hits with scores"]
  hits --> prompt["InvestigationPrompt (data fenced)"] --> model["AiModelClient (fake | http | anthropic | disabled)"]
  model --> check["InvestigationValidator: schema + every citation in retrieved set"]
  check --> saved[("ai_investigations + ai_investigation_sources")]
```
