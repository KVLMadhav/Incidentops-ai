# Run and verify

## Part 13: Run, verify and explore

You need Docker Desktop, running. You do not need Java or Maven on your computer.

> ℹ️ On **Windows**, type `curl.exe`, exactly as below. In older PowerShell, plain `curl` is a different program. On Mac or Linux, type `curl`.

### 1. Prepare

Open a terminal in `system-design/incidentops-mini`, and check Docker:

```text
docker compose version
```

Expect a version number. If you see "cannot connect", start Docker Desktop.

### 2. Build and start

```text
docker compose up --build -d
```

This builds the app, starts PostgreSQL, waits for it, then starts the app. The first run takes a few minutes, because it downloads images and libraries. Expect both containers to say `Started`.

### 3. Check that both are running

```text
docker compose ps
curl.exe http://localhost:8081/actuator/health
```

Expect `db` marked `healthy`, `app` marked `Up`, and then `{"status":"UP"}`. If the second command fails, wait ten seconds and try again.

### 4. A normal request

```text
curl.exe -i -X POST http://localhost:8081/api/alerts -H "Content-Type: application/json" -d "@requests/alert-first.json"
```

Expect **201** and:

```json
{"alertId":1,"incidentId":1,"outcome":"OPENED_INCIDENT"}
```

The IDs assume a fresh database.

### 5. Storm Guard by hand

**A second alert for the same problem:**

```text
curl.exe -i -X POST http://localhost:8081/api/alerts -H "Content-Type: application/json" -d "@requests/alert-second.json"
```

```json
{"alertId":2,"incidentId":1,"outcome":"JOINED_INCIDENT"}
```

**The first alert again, like a retry.** Repeat the command from step 4. Now expect **200**:

```json
{"alertId":1,"incidentId":1,"outcome":"DUPLICATE_DELIVERY"}
```

**Look at the queue:**

```text
curl.exe http://localhost:8081/api/incidents
```

Expect one incident with `"severity":1` and `"alertCount":2`. Three requests, two real alerts, one problem.

### 6. Storm Guard under pressure

```text
docker compose run --rm storm-demo
```

```text
Requests sent:       250
Outcomes:            {DUPLICATE_DELIVERY=50, JOINED_INCIDENT=199, OPENED_INCIDENT=1}
Incident 5 counted: 200 alerts
PASS: one problem, one incident
```

Your incident number will differ. **This is your standard for success:** exactly 1 opened, 199 joined, 50 duplicates.

### 7. Failures and edge cases

Each line uses the same `curl.exe -i -X POST … -d "@requests/…"` pattern. In order:

```text
curl.exe -i -X POST http://localhost:8081/api/alerts -H "Content-Type: application/json" -d "@requests/alert-invalid.json"
curl.exe -i -X POST http://localhost:8081/api/alerts -H "Content-Type: application/json" -d "@requests/alert-reused-id.json"
curl.exe -i -X POST http://localhost:8081/api/incidents/1/resolve -H "Content-Type: application/json" -d "@requests/resolve-asha.json"
curl.exe -i -X POST http://localhost:8081/api/incidents/1/acknowledge -H "Content-Type: application/json" -d "@requests/ack-asha.json"
curl.exe -i -X POST http://localhost:8081/api/incidents/1/acknowledge -H "Content-Type: application/json" -d "@requests/ack-ravi.json"
curl.exe -i -X POST http://localhost:8081/api/incidents/1/resolve -H "Content-Type: application/json" -d "@requests/resolve-asha.json"
```

| Request | Expect |
|---|---|
| Invalid alert | 400 `INVALID_REQUEST`, three fields listed |
| Reused ID | 409 `ALERT_ID_REUSED` |
| Resolve too early | 409 `ACKNOWLEDGE_FIRST` |
| Asha acknowledges | 200, `"status":"ACKNOWLEDGED"` |
| Ravi acknowledges | 409, "Incident 1 is already owned by asha" |
| Asha resolves | 200, `"status":"RESOLVED"` |

**Database outage:**

```text
docker compose stop db
curl.exe -i -X POST http://localhost:8081/api/alerts -H "Content-Type: application/json" -d "@requests/alert-first.json"
docker compose start db
```

Expect 503 `DATABASE_UNAVAILABLE` and `Retry-After: 5`. Start the database, wait a few seconds, and send it again. You get 200 `DUPLICATE_DELIVERY`, because this alert was saved in step 4. That is a safe retry.

### 8. Look inside PostgreSQL

```text
docker compose exec db psql -U incidentops -d incidentops -c "SELECT id, service, severity, status, alert_count FROM incidents ORDER BY id"
docker compose exec db psql -U incidentops -d incidentops -c "SELECT id, external_id, incident_id, severity FROM alerts WHERE incident_id = 1"
docker compose exec db psql -U incidentops -d incidentops -c "SELECT event_type, actor, note FROM incident_events WHERE incident_id = 1 ORDER BY id"
```

The last one shows the whole story:

```text
  event_type  |    actor    |              note
--------------+-------------+--------------------------------
 OPENED       | storm-guard | Error rate is 12%
 ACKNOWLEDGED | asha        | Took ownership
 RESOLVED     | asha        | Rolled back payment-api to v41
```

**Try to break the rule yourself.** While an incident is open, insert a second one with the same fingerprint. PostgreSQL answers `duplicate key value violates unique constraint "ux_one_active_incident_per_problem"`.

### 9. Two experiments

These use separate tables, so your incidents stay untouched. Prepare them:

```text
docker compose exec db psql -U incidentops -d incidentops -f /experiments/setup.sql
```

**Experiment A: the version without protection.** Fifty clients each send one alert for the same problem.

```text
docker compose exec db pgbench -U incidentops -n -c 50 -t 1 -f /experiments/naive-race.sql incidentops
docker compose exec db psql -U incidentops -d incidentops -c "SELECT count(*) FROM experiment.naive_incidents"
```

The right answer is 1. One test machine gave 50, 44, 47, 50 and 35. Run `setup.sql` again before each repeat. `pgbench` is a load tool that comes with PostgreSQL.

**Experiment B: the cost of one hot row.** The first command sends every alert to one incident. The second spreads them over 1,000.

```text
docker compose exec db pgbench -U incidentops -n -c 10 -T 10 -D problems=1 -f /experiments/hot-row.sql incidentops
docker compose exec db pgbench -U incidentops -n -c 10 -T 10 -D problems=1000 -f /experiments/hot-row.sql incidentops
```

Compare the two `tps` numbers (transactions per second). A 2-core test machine gave about 2,600 and 5,600. Yours will differ. The gap is the lesson.

### 10. Stop

```text
docker compose down
```

This stops everything and keeps your data. Use `docker compose down -v` to delete the data and start again from incident 1.

### Quick fixes

| Problem | Fix |
|---|---|
| `port is already allocated` | Change `8081` in `compose.yaml` to `8082`, and use it in the URLs |
| The build cannot download libraries | Check the internet connection or VPN, then run the build again |
| `password authentication failed` | An old data volume exists. Run `docker compose down -v` |
| The app stops at startup | Run `docker compose logs app` and read the first `Caused by` line |
| `Failed to open` a requests file | You are in the wrong folder. Go to the one that has `compose.yaml` |

## Part 14: Connect the design to the code

| Design decision | Why it matters | Diagram or database element | Code file and method | How to see it running |
|---|---|---|---|---|
| **Storm Guard:** one open incident per problem | Stops 200 pages for one outage | `ux_one_active_incident_per_problem` | `IncidentRepository.openOrJoin` | Storm demo: `OPENED_INCIDENT=1`. Compare with the race experiment |
| **Storm Guard:** define "same problem" | Wrong rule, wrong groups | `incidents.fingerprint` | `Fingerprint.of` | Send both sample alerts. They share an incident |
| **Storm Guard:** a retry counts once | Networks repeat messages | `uq_alert_delivery` | `AlertRepository.insertIfNew` | Send `alert-first.json` twice |
| **Storm Guard:** keep the worst severity | A growing outage must rise in the queue | `incidents.severity` | `IncidentRepository.openOrJoin` | Severity goes from 3 to 1 |
| All or nothing | A half-saved alert would be lost | Transaction | `AlertService.receive` | Stop `db`, send, start, resend |
| One owner | Two owners waste time | `status` in the `UPDATE` | `IncidentRepository.acknowledge` | Ravi gets 409 |
| Fast queue | It is opened all day | `ix_active_queue` | `IncidentRepository.activeQueue` | Run `EXPLAIN` on the query, with enough rows |
| History is kept | Learn from the last outage | `incident_events` | `IncidentRepository.addEvent` | `GET /api/incidents/1` |
| Honest failure | The sender must know to retry | None | `ApiErrorHandler.databaseDown` | 503 while `db` is stopped |

**What Mini demonstrates:** safe retries, concurrent grouping, single ownership, transactions, useful indexes and clear errors.

**Discussed but not built:** login and teams, notifications, SLA tracking, queue and outbox, cache and replicas, live updates, partitioning and AI investigation.

**Why they were left out:** each one hides the main lesson, and most need extra infrastructure. Several already exist in the main application.

### What to build next, in this order

1. **A concurrency test in the build.** Use Testcontainers to start PostgreSQL and send 50 parallel alerts through `AlertService`. This turns the demo into a permanent safety net. Done when removing the unique index makes the test fail.
2. **A flapping rule.** If the last incident was resolved under 10 minutes ago, reopen it. Done when you can explain which race this creates.
3. **Teams.** Add `team_id` to every table, index and query. Done when team A gets 404 for team B's incident.

Number 1 comes first, because it is the biggest gap in the project.

---

[Previous: Code guide](03-code-guide.md) | [Contents](README.md)
