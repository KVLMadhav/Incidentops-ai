# System design: IncidentOps AI

How an incident platform is designed, and a small runnable project that proves its hardest rule: **200 alerts about one problem must become exactly one incident, even when they arrive together.**

| Read | What is inside |
|---|---|
| [1. Design](01-design.md) | Scope, the Storm Guard feature, requirements, estimates, architecture, API |
| [2. Deep design](02-deep-design.md) | Database, request flows, concurrency, failures, trade-offs, scaling |
| [3. Code guide](03-code-guide.md) | What each file does and why it exists |
| [4. Run and verify](04-run-and-verify.md) | Exact commands, expected output, experiments |
| [IncidentOps Mini](incidentops-mini) | The project: Java 21, Spring Boot, PostgreSQL, Docker |

![Architecture of IncidentOps Mini](images/arch.png)

## Mini and the main application

IncidentOps Mini is a separate learning project. It does not share code or a database with the main application, and it uses port 8081, so both can run together.

| | Main application | IncidentOps Mini |
|---|---|---|
| Purpose | The full platform | One idea, small enough to explain line by line |
| Grouping rule | Locks one of 256 rows per team, then links an alert when exactly one open incident matches | A partial unique index allows one open incident per problem |
| Also has | Login, roles, SLA, Kafka, Redis, AI investigation | None of these |

## Quick start

From `system-design/incidentops-mini`:

```text
docker compose up --build -d
docker compose run --rm storm-demo
```

The demo should end with `PASS: one problem, one incident`.

## Verification status

| Check | Result |
|---|---|
| SQL, services, controllers and error handling on PostgreSQL 16 | Passed, using small stand-ins for the Spring classes |
| Storm demo: 250 requests, 32 at a time, 3 runs | 1 incident each time |
| The unprotected version: 50 alerts at once, 5 runs | 35 to 50 incidents |
| Unit tests | 2 of 2 passed |
| Docker image build and Spring Boot startup | **Not tested yet** |
