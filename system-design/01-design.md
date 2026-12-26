# Design: scope, requirements, architecture and API

## Part 1: Understand the title and set the scope

### What the system does

When software breaks, monitoring tools shout. They send **alerts**: "error rate is high", "disk is full". One broken database can cause hundreds of alerts in a minute.

IncidentOps AI turns that noise into something people can act on. It groups related alerts into one **incident**, shows who owns it, tracks it until it is fixed, and helps find the likely cause.

- An **alert** is one signal from a machine.
- An **incident** is one problem that a human must handle. It can own many alerts.
- A **runbook** is a written guide that says how to fix a known problem.

### Who uses it

| User | What they need |
|---|---|
| Monitoring tool (Prometheus, CloudWatch) | Send alerts, and retry safely when the network fails |
| On-call responder | See the worst problem first, take ownership, fix it |
| Incident manager | Know who owns what, and what is late |
| Next week's on-call engineer | Read what happened and what fixed it |

### The main problem it solves

People fail during outages for two reasons. They are flooded with repeated messages, and nobody is sure who is handling the problem. The system must give **one problem, one incident, one owner**.

### One story, start to finish

1. At 02:00 a bad release breaks `payment-api`. Prometheus sends "Error rate is 12%".
2. The system opens incident 1 with severity 3.
3. Seconds later: "Error rate is 31%", severity 1. The system adds it to incident 1 and raises incident 1 to severity 1.
4. Asha opens the queue. Incident 1 is at the top. She acknowledges it.
5. Ravi tries to acknowledge it too. He is told that Asha already owns it, so he goes back to sleep.
6. Asha rolls back the release and resolves the incident with the note "Rolled back payment-api to v41".
7. Next week the same problem returns. A **new** incident opens, and the old note is still there to read.

These are the exact requests in [Run and verify](04-run-and-verify.md).

### Why it is interesting to design

- **It is busiest when everything else is broken.** Traffic is quiet for hours, then jumps in seconds.
- **Alerts about one problem arrive at the same moment.** That is a concurrency problem, not just a volume problem.
- **Losing an alert is worse than being slow.** A lost alert can mean an unnoticed outage.
- **AI advice can be wrong.** A confident wrong answer at 02:00 wastes the most expensive minutes of the outage.

### Questions that shape the design

| Question | Assumption used here |
|---|---|
| Do we detect problems, or receive alerts from other tools? | We receive alerts |
| What makes two alerts "the same problem"? | Same service and same alert type |
| Can a resolved problem come back? | Yes, as a new incident |
| Is losing an alert acceptable? | No |
| Must AI act by itself? | No. It suggests, and a human decides |
| Do we serve one company or many? | Many teams at interview scale, one team in Mini |

### Two scopes

**A. Large-scale design.** Many teams, login and roles, notifications, SLA deadlines, live dashboards, and AI investigation that quotes runbooks.

**B. Working learning project (Mini).** Receive alerts, group them, show the queue, acknowledge, resolve, show the timeline. It uses only Java, PostgreSQL and Docker.

> ℹ️ **Mini contains no AI and no login.** A real model needs an outside service, and this project is limited to Java, PostgreSQL and Docker. The main application in this repository has a read-only AI investigator: see [knowledge and AI](../docs/knowledge-and-ai.md).

## Part 2: The unique feature, Storm Guard

### Three candidates

| | Storm Guard | SLA escalation | Similar past incidents |
|---|---|---|---|
| Idea | Many alerts about one problem become one incident | Escalate exactly once when nobody responds in time | Show old incidents that look alike |
| Fit with the title | Very strong: this is why the product exists | Strong | Medium |
| Real usefulness | High, in every outage | High | Medium: poor until there is history |
| Concept it teaches | Concurrency, idempotency, partial unique index | Scheduling, time, exactly-once effects | Text search, ranking |
| Difficulty with Java and PostgreSQL | Low code, deep reasoning | Medium: needs a scheduler and a clock you can control | Medium |

**Selected: Storm Guard.** It has the best ratio of small code to deep reasoning, and you can prove it works in ten seconds. The other two are rejected and are not in Mini.

### 1. Name in simple language

**Storm Guard: one problem, one open incident.**

### 2. The exact problem

An **alert storm** is a burst of alerts with one root cause. If every alert opens an incident, the responder gets 200 pages for one outage. Real problems hide in the pile.

The obvious code is "look for an open incident; if there is none, create one". It works on a laptop and fails in a storm, because many requests look at the same moment and all see nothing.

In a test with 50 simultaneous alerts, run five times, the obvious version created **50, 44, 47, 50 and 35 incidents** instead of 1. To repeat it, see [Run and verify](04-run-and-verify.md), step 9.

### 3. Before and after

| | Without Storm Guard | With Storm Guard |
|---|---|---|
| 200 alerts, one cause | Up to 200 incidents | 1 incident with `alertCount` 200 |
| Asha's phone | Rings again and again | Rings once |
| Ownership | Asha and Ravi work on "different" incidents that are the same | One incident, one owner |
| Lost information | Hard to see the pattern | Every alert is stored and linked |

### 4. Requirements and expected behaviour

1. The first alert for a problem opens an incident.
2. Later alerts for the same problem join it while it is not resolved.
3. The incident takes the **worst** severity it has seen. It never becomes milder by itself.
4. The same alert delivered twice is counted once.
5. After the incident is resolved, the next alert opens a new incident.
6. All of this holds when requests arrive together, and with several copies of the app running.

### 5. Edge cases

| Case | What happens |
|---|---|
| Two first alerts at the same instant | One opens, the other waits a moment and joins |
| The sender times out and resends | `DUPLICATE_DELIVERY`, and the count does not change |
| The same `externalId` arrives with different content | 409 `ALERT_ID_REUSED`, because silence would lose an alert |
| An alert arrives while someone is resolving | The alert waits for that decision, then opens a new incident |
| "Payment API" and "payment-api" | Treated as the same service |
| Service `a:b` with type `c`, versus `a` with `b:c` | Colons are rejected, so the two can never be confused |

### 6. Data it stores

- `incidents.fingerprint`: the identity of the problem, such as `payment-api:high-error-rate`.
- `incidents.alert_count`, `severity` and `last_alert_at`.
- `alerts.source` and `alerts.external_id`: the identity of one delivery.
- `alerts.incident_id`: which incident the alert joined.

Notice the two identities. The **fingerprint** answers "is this the same problem?" The **external ID** answers "is this the same message?" Mixing them up is the most common design mistake here.

### 7. API operations

`POST /api/alerts` does the work. `GET /api/incidents/{id}` shows the count and the linked alerts.

### 8. How a request moves through the code

`AlertController.receive` → `AlertService.receive` → `AlertRepository.insertIfNew` → `IncidentRepository.openOrJoin` → `AlertRepository.attachToIncident`. All the database work is in one transaction.

### 9 and 10. What could go wrong, and the answer

| Failure | How the design handles it |
|---|---|
| Two requests both create an incident | A partial unique index makes the second row impossible |
| A retry inflates the count | A unique constraint on the delivery is checked first |
| A crash between "alert saved" and "incident updated" | One transaction: both happen or neither does |
| The database is down | 503 with "retry with the same externalId", which is always safe |

### 11. Trade-offs and limits

- **The rule is simple, so it can be wrong.** Two different bugs with the same service and alert type share one incident.
- **It does not link causes.** If a database failure breaks five services, you get five incidents.
- **Flapping makes repeats.** A problem that comes and goes opens a new incident after each resolution.
- **One busy row.** All alerts in a storm update the same incident, so they queue behind each other.

### 12. The engineering lesson

How to let the database protect a rule that application code cannot protect alone, and how to make retries harmless.

### Traceability checklist

| Step | Where Storm Guard appears |
|---|---|
| Requirement | Part 3, F2, F3 and F4 |
| Architecture | Part 5, the service layer plus one index in PostgreSQL |
| API | `POST /api/alerts` |
| Database | `ux_one_active_incident_per_problem`, `uq_alert_delivery` |
| Java files | `Fingerprint`, `AlertService`, `AlertRepository`, `IncidentRepository` |
| Demonstration | `StormDemo.java`, Part 13 |

## Part 3: Requirements and design goals

### Functional requirements, in priority order

| # | The system must | In Mini? |
|---|---|---|
| F1 | Accept an alert and store it safely | Yes |
| F2 | **Storm Guard:** group alerts for one problem into one open incident | Yes |
| F3 | **Storm Guard:** count a repeated delivery once | Yes |
| F4 | **Storm Guard:** raise severity to the worst alert seen | Yes |
| F5 | Show unresolved incidents, worst and oldest first | Yes |
| F6 | Let exactly one person take ownership | Yes |
| F7 | Resolve an incident with a note about the fix | Yes |
| F8 | Keep a timeline of who did what | Yes |
| F9 | Notify people and track SLA deadlines | Future design option |
| F10 | Suggest a cause with quoted evidence (AI) | Future design option |

### Non-functional requirements that matter here

| Requirement | Why it matters here | How we know it is met |
|---|---|---|
| **Correctness** | Duplicate incidents bring back the noise that we exist to remove | 200 parallel alerts give 1 incident and a count of 200 |
| **No lost alerts** | A lost alert can hide an outage | A success response is sent only after the commit |
| **Safe under concurrency** | Alerts arrive together by nature | 20 people acknowledge at once: 1 succeeds, 19 get 409 |
| **Fast enough** | Monitoring tools give up after a few seconds | Goal: 95% of alerts are accepted in under 300 ms |
| **Clear failure** | The sender must know whether to retry | 503 within about 3 seconds when the database is down |
| **Privacy between teams** | Incidents contain internal details | Team A gets 404 for Team B's incident. Future design option in Mini |
| **History** | Old notes shorten the next outage | Timeline rows are only added, never edited |

Choose correctness over speed when they conflict. A page that arrives one second late is fine. Two owners for one outage is not.

**Not on the list on purpose:** search ranking, offline mode and worldwide low latency. They sound impressive, but no user story above needs them.

### The two hardest challenges

1. **For the title:** the system must work best at the moment when everything around it is failing.
2. **For Storm Guard:** "check, then create" must behave as one step, even across several app servers.

## Part 4: Capacity estimation

All inputs below are **assumptions for learning**, not real measurements.

**Assume:** 1,000 teams, 20 services each, 50 alerts per service per day, and 5,000 responders with the dashboard open.

| Quantity | Calculation | Result | What it means |
|---|---|---|---|
| Alerts per day | 1,000 × 20 × 50 | 1,000,000 | |
| Average rate | 1,000,000 ÷ 86,400 seconds | about 12 per second | Tiny |
| Peak rate | 12 × 50 | about 600 per second | A shared cloud outage hits many teams together |
| Incidents per day | 1,000,000 ÷ 20 alerts each | 50,000 | Grouping removes 95% of the noise |
| Alert storage | 1,000,000 × 500 bytes | 500 MB per day | Row plus its indexes |
| Storage per year | 500 MB × 365 | about 180 GB | Old alerts need a plan |
| Dashboard reads | 5,000 ÷ 10 seconds | 500 per second | Each screen refreshes every 10 seconds |
| AI investigations | 10% of 50,000 | 5,000 per day | Only for serious incidents |
| AI running at once | 5,000 ÷ 86,400 × 20 seconds | 1 to 2 on average | Few, but each one is slow |

### What the numbers decide

- **Average is a trap.** Design for 600 per second, not 12. A peak multiplier of 50 is unusual, and it is the signature of this system.
- **One PostgreSQL server is enough for writes at first.** On a 2-core test machine the grouping SQL alone ran about 5,600 times per second across many incidents. That was raw SQL without HTTP, so treat it as "same order of magnitude is fine", not as a promise.
- **The storm hurts one row, not the whole table.** When every alert hit the *same* incident, the rate fell to about 2,600 per second. That is the first bottleneck, and it is discussed in Part 9.
- **Reads are steady, writes are bursty.** The queue query runs all day, so it deserves its own index.
- **180 GB a year is mostly old alerts.** Later, split the table by month and archive old months.
- **AI takes seconds, so it must not run inside the alert request.** It belongs in a background job.

## Part 5: High-level design

### The working project

![Architecture of IncidentOps Mini](images/arch.png)

| Component | Its job | Rule it owns |
|---|---|---|
| Controllers | Speak HTTP: read JSON, check fields, choose status codes | "This request is well formed" |
| `AlertService` | Runs Storm Guard in one transaction | "Check for a retry before touching the incident" |
| `IncidentService` | Ownership and closing | "Only one owner. Own it before you close it" |
| Repositories | The only classes that contain SQL | None. They ask PostgreSQL |
| PostgreSQL | Stores everything and settles every race | "One open incident per problem" |

**A normal request.** Asha opens the queue. `IncidentController` calls `IncidentService`, which calls `IncidentRepository`. PostgreSQL returns up to 50 unresolved incidents. Spring turns the records into JSON.

**A Storm Guard request.** Prometheus posts an alert. `AlertController` checks the fields. `AlertService` starts a transaction and stores the alert. Then it asks PostgreSQL to open or join an incident. PostgreSQL decides, the transaction commits, and only then does the sender get 201.

**Why this structure?**

- **One app.** A small team can understand, test and deploy it. Splitting it now would add network failures and give nothing back.
- **Rules live in two places on purpose.** Java gives friendly messages. PostgreSQL gives guarantees. With three app copies running, Java code in one copy cannot see the others. The database sees them all.
- **The app keeps nothing in memory.** Any copy can answer any request, so you can restart or add copies freely.

### The larger system (future design option)

![Future interview-scale architecture](images/future.png)

Mini has the alert intake, the incident API and PostgreSQL, all inside one app. It has no outbox table and none of the dashed boxes.

Follow one serious alert through the larger system:

1. The gateway checks the team's key and passes the alert on.
2. Alert intake groups it, exactly as in Mini. In the same transaction it writes an **outbox** row: a note that says "tell people about incident 1".
3. The outbox publisher reads committed notes and puts them on the queue.
4. Workers page Asha, start the SLA clock and begin the AI investigation. Each works at its own speed.

The key idea is the split. **Grouping happens immediately, inside the request, because it must be correct. Everything slow happens afterwards, because it can wait and retry.** If the AI service is down, alerts still arrive and people still get paged.

## Part 6: API design

Five endpoints. Each one is needed by the story in Part 1.

| Method and path | Purpose | Success | Safe to call twice? |
|---|---|---|---|
| `POST /api/alerts` | Receive one alert | 201 new, 200 repeat | Yes, by `source` + `externalId` |
| `GET /api/incidents` | Unresolved incidents, worst first | 200 | Yes, it only reads |
| `GET /api/incidents/{id}` | One incident, timeline, latest 10 alerts | 200 | Yes, it only reads |
| `POST /api/incidents/{id}/acknowledge` | Take ownership | 200 | Yes, for the same person |
| `POST /api/incidents/{id}/resolve` | Close with a note | 200 | Yes, for the same person |

**Idempotent** means that doing it twice has the same effect as doing it once. It matters because networks fail in a nasty way: the server may save your request while the reply gets lost. The sender cannot tell, so it must be safe to try again.

### POST /api/alerts

| Field | Rule |
|---|---|
| `source` | Required, up to 60 characters. Which tool sent it |
| `externalId` | Required, up to 120. The tool's own ID for this alert |
| `service`, `alertType` | Required, up to 80. Letters, digits, spaces, `.`, `_`, `-` |
| `severity` | 1 (worst) to 4 |
| `message` | Required, up to 500 |

```json
{"source":"prometheus","externalId":"pay-1001","service":"Payment API",
 "alertType":"high-error-rate","severity":3,"message":"Error rate is 12%"}
```

Response, 201:

```json
{"alertId":1,"incidentId":1,"outcome":"OPENED_INCIDENT"}
```

`outcome` tells you what Storm Guard decided: `OPENED_INCIDENT`, `JOINED_INCIDENT` or `DUPLICATE_DELIVERY`.

| Error | When |
|---|---|
| 400 `INVALID_REQUEST` | A field breaks a rule. All bad fields are listed together |
| 409 `ALERT_ID_REUSED` | The same `externalId` with different content |
| 503 `DATABASE_UNAVAILABLE` | Not saved. Retry with the same `externalId` |

**Why does the sender supply the ID?** Only the sender knows that its second request is a retry. If we created the ID, every retry would look new.

### GET /api/incidents

```json
[{"id":1,"service":"payment-api","alertType":"high-error-rate","title":"Error rate is 12%",
  "severity":1,"status":"OPEN","alertCount":2,"openedAt":"2026-12-26T21:23:34.468523Z",
  "lastAlertAt":"2026-12-26T21:23:34.570738Z","acknowledgedBy":null,"resolvedBy":null}]
```

At most 50 rows. The title is the first alert's message, so the name of the incident stays stable while it grows.

### GET /api/incidents/{id}

Returns `incident`, `timeline` and `latestAlerts`. An unknown ID gives 404 `INCIDENT_NOT_FOUND`. This is everything known about the problem in one response. An AI investigator would start from the same bundle (future design option).

### POST /api/incidents/{id}/acknowledge

Request: `{"responder":"asha"}`. Response: the incident with `status` `ACKNOWLEDGED`.

| Error | When |
|---|---|
| 409 `ALREADY_ACKNOWLEDGED` | Someone else owns it. The message names them |
| 409 `INCIDENT_RESOLVED` | It is already closed |

### POST /api/incidents/{id}/resolve

Request: `{"responder":"asha","note":"Rolled back payment-api to v41"}`. The note is required.

| Error | When |
|---|---|
| 409 `ACKNOWLEDGE_FIRST` | Nobody owns it yet |
| 409 `INCIDENT_RESOLVED` | Someone else already resolved it |

**Why not one `PATCH /incidents/{id}` with a status field?** Acknowledge and resolve have different rules and different inputs. Two named actions make those rules visible.

> ⚠️ Mini trusts the `responder` name in the body. A real system must take it from the login token, or anyone could act as Asha.

---

[Contents](README.md) | [Next: Deep design](02-deep-design.md)
