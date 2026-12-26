# IncidentOps Mini

A small Java 21, Spring Boot and PostgreSQL project about one hard problem:
**200 alerts about one outage must become exactly one incident, even when they arrive together.**

## Run it

You need Docker only.

    docker compose up --build -d
    docker compose run --rm storm-demo

The demo sends 250 requests (200 alerts and 50 repeats), 32 at a time. It should end with
`PASS: one problem, one incident`.

`experiments/` holds two optional measurements: the race without protection, and the cost of one busy row.

The API is on http://localhost:8081. Sample request bodies are in `requests/`.

## How it works

- A partial unique index allows one unresolved incident per problem.
- `INSERT ... ON CONFLICT DO UPDATE` opens or joins an incident in one statement.
- `(source, externalId)` is unique, so a network retry is never counted twice.
- One transaction covers storing the alert and updating the incident.

## Limits

No login, one team, no notifications and no AI. This is a learning project, not a production system.

Stop with `docker compose down`. Add `-v` to delete the data too.
