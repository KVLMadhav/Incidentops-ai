# Code guide

Every file of [IncidentOps Mini](incidentops-mini), in reading order. With only ten minutes, read `schema.sql`, `AlertService.java` and `IncidentRepository.java`.

## The build and containers

### [pom.xml](incidentops-mini/pom.xml)

- **Importance:** Without it Maven does not know which libraries to download, so nothing compiles.
- **Purpose:** Names the project, picks Java 21 and Spring Boot, and lists five libraries for the app and one for tests.
- **Connections:** `Dockerfile` runs Maven with it.
- **What to notice:** `spring-boot-starter-jdbc` instead of JPA. We want to see the SQL.

**Parent** gives tested versions for every library, which is why most entries have no version number.

### [Dockerfile](incidentops-mini/Dockerfile)

- **Importance:** Without it there is no app image, so Docker Compose has nothing to start.
- **Purpose:** Builds the app in one image, then copies only the finished file into a smaller one.
- **Connections:** Reads `pom.xml` and `src`. `compose.yaml` calls it.
- **What to notice:** Two `FROM` lines. This is a **multi-stage build**: build tools stay out of the image we run. Unit tests also run here, so a failing test stops the build.

### [compose.yaml](incidentops-mini/compose.yaml)

- **Importance:** Without it you would start each container by hand and wire up the network yourself.
- **Purpose:** Starts PostgreSQL, waits until it is ready, then starts the app.
- **Connections:** Builds `Dockerfile` and passes `DB_URL` to `application.yaml`. Runs `demo/StormDemo.java` on request.
- **What to notice:** `condition: service_healthy`. "Started" and "ready to answer" are different things, and databases need a few seconds between them.

Inside Docker the app reaches the database by the name `db`. From your computer, the app is on port **8081**.

### [.dockerignore](incidentops-mini/.dockerignore)

- **Importance:** Low importance. The build works without it, only slower.
- **Purpose:** Keeps old build output and Git history out of the build.
- **Connections:** Used by `Dockerfile`.
- **What to notice:** Less to send means faster builds.

## Configuration and database

### [application.yaml](incidentops-mini/src/main/resources/application.yaml)

- **Importance:** Without it the app cannot find the database.
- **Purpose:** Database address, pool size, and how long to wait for a connection.
- **Connections:** `compose.yaml` supplies the values. `schema.sql` is run because of the `sql.init` setting.
- **What to notice:** `connection-timeout: 3000`. Failing after 3 seconds is kinder than leaving a sender waiting for 30.

`${DB_URL:...}` means "use the environment variable, or this default". A **connection pool** keeps a few database connections open and lends them out, because opening one is slow.

### [schema.sql](incidentops-mini/src/main/resources/schema.sql)

- **Importance:** **The most important file.** Without the partial unique index, Storm Guard is only a hope.
- **Purpose:** Creates three tables, their rules and their indexes.
- **Connections:** Both repositories depend on these exact column names.
- **What to notice:** `WHERE status <> 'RESOLVED'` on the unique index. One line turns "one incident ever" into "one open incident".

## Starting the app

### [IncidentOpsMiniApplication.java](incidentops-mini/src/main/java/com/incidentops/mini/IncidentOpsMiniApplication.java)

- **Importance:** Without a main class the program cannot start.
- **Purpose:** Starts Spring Boot.
- **Connections:** Spring scans this package and finds every other class.
- **What to notice:** Nothing clever, and that is good.

`@SpringBootApplication` tells Spring to look through this package, create the classes marked as controllers, services and repositories, and pass them to each other. That passing is called **dependency injection**.

## Receiving alerts: Storm Guard

### [AlertModels.java](incidentops-mini/src/main/java/com/incidentops/mini/alert/AlertModels.java)

- **Importance:** Without it, wrong data would reach the database.
- **Purpose:** Defines what an alert looks like coming in, inside, and going out.
- **Connections:** Used by every class in the alert package, and by `IncidentRepository`.
- **What to notice:** `AlertRequest` is what a stranger sent. `Alert` is what we trust after cleaning. Two types make it hard to mix them up.

A **record** is a short way to write a class that only holds data. `@NotBlank`, `@Size`, `@Min`, `@Max` and `@Pattern` are checked by Spring before our code runs.

### [Fingerprint.java](incidentops-mini/src/main/java/com/incidentops/mini/alert/Fingerprint.java)

- **Importance:** Without it the system cannot say what "the same problem" means.
- **Purpose:** Turns a service and an alert type into one text key.
- **Connections:** Called by `AlertService`. The result goes into `incidents.fingerprint`.
- **What to notice:** What is **left out**: severity and message. If they were included, a worsening outage would open a second incident.

`of` builds the key. `normalize` makes "Payment API" and "payment-api" equal.

### [AlertRepository.java](incidentops-mini/src/main/java/com/incidentops/mini/alert/AlertRepository.java)

- **Importance:** Without it no alert is stored and no repeat is noticed.
- **Purpose:** All SQL for the `alerts` table.
- **Connections:** Called by `AlertService` and `IncidentService`.
- **What to notice:** `insertIfNew` does not ask "does it exist?" first. It tries, and lets the unique constraint answer.

`@Repository` marks a database class. `JdbcClient` is Spring's simple tool for SQL. `:source` is a **parameter**: the value travels separately from the SQL, so text from outside can never become a command. `Optional` means "a value or nothing".

### [AlertService.java](incidentops-mini/src/main/java/com/incidentops/mini/alert/AlertService.java)

- **Importance:** This is the feature. Without it, alerts are just rows.
- **Purpose:** Runs the Storm Guard steps in the right order, in one transaction.
- **Connections:** Uses `Fingerprint`, `AlertRepository` and `IncidentRepository`. Called by `AlertController`.
- **What to notice:** The order. The retry check comes **before** the incident is touched, or a retry would raise the count.

`@Transactional` starts a transaction before `receive` and commits after it. If the method throws a runtime exception, everything is undone.

- `receive`: store, open or join, link, record.
- `answerRetry`: same content gets the original answer. Different content gets 409.
- `clean`: trims text and normalises names, so the rest of the code sees one spelling.

### [AlertController.java](incidentops-mini/src/main/java/com/incidentops/mini/alert/AlertController.java)

- **Importance:** Without it there is no URL to send alerts to.
- **Purpose:** Accepts the POST and chooses 201 or 200.
- **Connections:** Calls `AlertService`.
- **What to notice:** It contains no business rule. You could replace HTTP with a queue and keep the service.

`@RestController` means "methods return data, sent as JSON". `@RequestBody` turns the JSON into a record. `@Valid` runs the annotation checks.

## Handling incidents

### [IncidentModels.java](incidentops-mini/src/main/java/com/incidentops/mini/incident/IncidentModels.java)

- **Importance:** Without it, incident data has no defined shape.
- **Purpose:** Records for incidents, the timeline and the two actions.
- **Connections:** Used by the incident controller, service and repository.
- **What to notice:** `IncidentDetail` puts the whole story in one response.

### [IncidentRepository.java](incidentops-mini/src/main/java/com/incidentops/mini/incident/IncidentRepository.java)

- **Importance:** Holds the statement that Storm Guard stands on.
- **Purpose:** All SQL for `incidents` and `incident_events`.
- **Connections:** Called by both services. Depends on `ux_one_active_incident_per_problem`.
- **What to notice:** `openOrJoin` is one statement. Split it in two and the bug comes back.

- `openOrJoin`: returns the incident and whether we opened it.
- `acknowledge` and `resolve`: return true only if this call made the change.
- `INCIDENT` is a **row mapper**: it turns one database row into one Java record.

### [IncidentService.java](incidentops-mini/src/main/java/com/incidentops/mini/incident/IncidentService.java)

- **Importance:** Without it two people could own one incident.
- **Purpose:** Ownership rules, closing rules and the timeline.
- **Connections:** Uses both repositories. Called by `IncidentController`.
- **What to notice:** It tries the change first and asks questions later. Checking first would leave a gap between the check and the change.

- `acknowledge`: if our update changed the row, record it. If not, work out why and explain it.
- `resolve`: the same pattern, plus "someone must own it first".
- `readOnly = true` tells the database that this method only reads.

### [IncidentController.java](incidentops-mini/src/main/java/com/incidentops/mini/incident/IncidentController.java)

- **Importance:** Without it responders cannot reach the system.
- **Purpose:** Four endpoints: queue, detail, acknowledge, resolve.
- **Connections:** Calls `IncidentService`.
- **What to notice:** `acknowledge` and `resolve` are separate actions, because their rules differ.

`@PathVariable` takes the ID out of the URL.

## Errors

### [ApiException.java](incidentops-mini/src/main/java/com/incidentops/mini/web/ApiException.java)

- **Importance:** Without it, services could not say *why* they refused.
- **Purpose:** Carries an HTTP status, a stable code and a message.
- **Connections:** Thrown by both services, caught by `ApiErrorHandler`.
- **What to notice:** The code is for programs, and the message is for people. You can improve the message without breaking anyone.

### [ApiErrorHandler.java](incidentops-mini/src/main/java/com/incidentops/mini/web/ApiErrorHandler.java)

- **Importance:** Without it, callers would get a different error format for each failure.
- **Purpose:** Turns every known failure into the same JSON.
- **Connections:** Catches errors from all controllers.
- **What to notice:** `databaseDown`. The 503 message tells the sender exactly how to recover.

`@RestControllerAdvice` means "apply to every controller". `@ExceptionHandler` says which failures a method handles.

## Test and demo

### [FingerprintTest.java](incidentops-mini/src/test/java/com/incidentops/mini/alert/FingerprintTest.java)

- **Importance:** Protects the definition of "same problem" from accidental change.
- **Purpose:** Two quick unit tests.
- **Connections:** Tests `Fingerprint`. Runs during the Docker build.
- **What to notice:** It needs no database, so it runs in milliseconds.

### [StormDemo.java](incidentops-mini/demo/StormDemo.java)

- **Importance:** Your proof. Without it, Storm Guard is only a claim.
- **Purpose:** Sends 200 alerts and 50 repeats, 32 at a time, then checks the result.
- **Connections:** Calls the real API. `compose.yaml` runs it as `storm-demo`.
- **What to notice:** It checks two numbers: how many incidents opened, and whether the count is exactly 200.

It is plain Java with no libraries. Read `main` from top to bottom.

### [setup.sql](incidentops-mini/experiments/setup.sql)

- **Importance:** Without it the two experiments have no tables to use.
- **Purpose:** Creates practice tables in a separate schema.
- **Connections:** Run by hand in [Run and verify](04-run-and-verify.md). Copies the structure of the real tables.
- **What to notice:** A **schema** is like a folder for tables. The experiments cannot damage your incidents.

### [naive-race.sql](incidentops-mini/experiments/naive-race.sql)

- **Importance:** Shows that the problem is real. Without it, Storm Guard solves a problem nobody has seen.
- **Purpose:** The obvious "look, then insert" version.
- **Connections:** Uses `experiment.naive_incidents` from `setup.sql`. Run by `pgbench`.
- **What to notice:** The gap between `SELECT` and `INSERT`. All fifty clients are inside it together.

`\gset` and `\if` belong to `pgbench`. They store a result and branch on it, as an `if` in Java would.

### [hot-row.sql](incidentops-mini/experiments/hot-row.sql)

- **Importance:** Measures the main bottleneck.
- **Purpose:** Runs the real Storm Guard statements as fast as possible.
- **Connections:** Uses the copied tables. The upsert is the same one as in `IncidentRepository`.
- **What to notice:** The only thing that changes between the two runs is how many problems share the work.

## Sample requests

Each file in [`requests`](incidentops-mini/requests) is one request body, so the same `curl` command works in PowerShell and in Linux shells.

| File | What it shows |
|---|---|
| [`alert-first.json`](incidentops-mini/requests/alert-first.json) | The first alert. Opens incident 1 |
| [`alert-second.json`](incidentops-mini/requests/alert-second.json) | Same problem, worse, spelled differently. Joins incident 1 |
| [`alert-reused-id.json`](incidentops-mini/requests/alert-reused-id.json) | Reuses `pay-1001` for something else. Expect 409 |
| [`alert-invalid.json`](incidentops-mini/requests/alert-invalid.json) | Three bad fields. Expect 400 |
| [`ack-asha.json`](incidentops-mini/requests/ack-asha.json) | Asha takes ownership |
| [`ack-ravi.json`](incidentops-mini/requests/ack-ravi.json) | Ravi tries to. Expect 409 |
| [`resolve-asha.json`](incidentops-mini/requests/resolve-asha.json) | Asha closes it with a note |
---

[Previous: Deep design](02-deep-design.md) | [Contents](README.md) | [Next: Run and verify](04-run-and-verify.md)
