# Performance results

Measured on one shared machine where the load generator, the API, PostgreSQL, Kafka and Redis compete for the same cores.
They show how the parts of this project compare with each other. They say little about production.
The numbers between the markers are written by `scripts/perf/render-results.py` from the raw files.

<!-- generated:start -->
Machine: AMD EPYC 9V74 80-Core Processor, 4 cores, 15.6 GiB RAM, GitHub Actions runner (ubuntu-latest); Docker may use 15.6 GiB.
Data: 50,000 incidents and 150,000 SLA targets in one team. k6 v1.3.0. Date: 2026-12-25T07:43:08Z.

| Scenario | p50 | p95 | p99 | max | Requests in the whole run | Failed | File |
|---|---|---|---|---|---|---|---|
| Login (5 users) | 465.9 ms | 681.8 ms | 811.8 ms | 891.8 ms | 10.2 req/s | 0.00 % | [raw](raw/login.json) |
| Incident list, first page (10 users) | 40.2 ms | 69.2 ms | 85.3 ms | 126.1 ms | 380.0 req/s | 0.00 % | [raw](raw/incidents.json) |
| Incident detail (same run) | 8.7 ms | 20.8 ms | 31.1 ms | 60.6 ms | 380.0 req/s | 0.00 % | [raw](raw/incidents.json) |
| Dashboard summary (10 users) | 4.6 ms | 7.9 ms | 10.4 ms | 352.7 ms | 1933.9 req/s | 0.00 % | [raw](raw/dashboard.json) |
| Alert submission (5 users) | 10.9 ms | 16.8 ms | 25.8 ms | 274.3 ms | 411.0 req/s | 0.00 % | [raw](raw/alerts.json) |

Redis experiment, dashboard summary with 10 users:

| Redis | p50 | p95 | p99 | max | Requests in the whole run | Failed | File |
|---|---|---|---|---|---|---|---|
| Running | 4.5 ms | 7.4 ms | 9.7 ms | 368.5 ms | 1996.4 req/s | 0.00 % | [raw](raw/dashboard-redis-up.json) |
| Stopped, before the cache pause was added (commit `b876134`) | 441.5 ms | 509.5 ms | 613.3 ms | 671.8 ms | 21.8 req/s | 0.00 % | [raw](raw/dashboard-redis-down-before-fix.json) |
| Stopped, now | 167.1 ms | 294.2 ms | 374.0 ms | 475.4 ms | 55.9 req/s | 0.00 % | [raw](raw/dashboard-redis-down.json) |
<!-- generated:end -->

## What the numbers say

**Login is slow on purpose.** BCrypt with cost 12 takes most of the time, so five users at once keep the CPU busy. p95 was 803 ms in the first run (raw file in commit `f10ccf4`), which missed the 800 ms target; the saved second run, on a faster runner, met it.

**Redis outage, found and improved here.** Before, every dashboard request waited for two 200 ms Redis timeouts (one read, one write) and only then used the database. `ReliabilityCache` now skips Redis for 5 seconds after a failure. What remains is the cost of the three database counts below.
The two "stopped" rows ran on different runner CPUs ([before](raw/environment-before-fix.json), [now](raw/environment.json)), so read the direction, not the exact ratio. Writes still try to delete the cached value during an outage and wait for one timeout: a skipped delete could serve old data.

**Query plans** (raw: [hot queries](raw/explain-hot-queries.txt), [index experiment](raw/explain-incident-list.txt)):

| Query | Time | Plan in two lines |
|---|---|---|
| Incident list, first page | 0.2 ms | `ix_incident_team_created` already has the rows in the right order, so PostgreSQL reads 20 rows and stops.<br>The cost does not grow with the table. |
| Total for the pager | 11.7 ms | A sequential scan counts all 50,000 rows, because every row belongs to the team and an index would not skip any.<br>This count, not the page itself, is the database cost of the list endpoint; "has a next page" instead of a total would remove it. |
| Dashboard, active incidents | 5.8 ms | An index-only scan of `ix_incident_team_filter` reads all of the team's entries and drops the closed ones.<br>`NOT IN` cannot jump to a range; a partial index on active incidents would read about 5,000 entries instead of 50,000. |
| Dashboard, late SLA targets | 36.8 ms | Two parallel sequential scans and a hash join, because the targets table has no team column to filter on.<br>This is the slowest query and the reason the summary is cached for 10 seconds. |

**The index experiment gave a negative result.** `ix_incident_team_filter` was expected to serve the filtered list (`OPEN` and `SEV1`). PostgreSQL ignores it and walks `ix_incident_team_created` instead, so dropping it changes nothing for that query.
The two plans are identical; the first run is slower only because its pages were touched for the first time. The index still serves the dashboard count above.

## Reliability drill

`scripts/drill/reliability_drill.py` sends 600 alerts at 10 per second while a dependency is stopped. Each accepted alert joins one of 10 open incidents and writes one outbox event in the same transaction, so 610 events must exist.

| Stopped | For | Alerts accepted | Events created | Consumed after recovery | Dead-lettered | Twice applied | Time to catch up | File |
|---|---|---|---|---|---|---|---|---|
| Kafka | 45 s | 600 of 600 | 610 | 610 | 0 | 0 | 27.3 s | [raw](raw/drill-kafka.json) |
| Kafka | 240 s | 600 of 600 | 610 | 610 | 0 | 0 | 27.3 s | [raw](raw/drill-kafka-long.json) |
| Redis | 30 s | 600 of 600 | 610 | 610 | 0 | 0 | 2.2 s | [raw](raw/drill-redis.json) |

- **No event was lost**, and requests did not slow down while Kafka was stopped (p50 9.1 to 10.1 ms), because a request only writes to PostgreSQL.
- **The publisher is the bottleneck.** It cleared 455 waiting events in 27.3 s, about 17 per second, because it sends at most 20 events and then sleeps for a second.
- **A longer outage would dead-letter events.** After 240 s some events had used 4 of their 5 attempts. Dead-lettered events stay in the database and can be replayed through the API, but someone has to do it. An outage of the broker should not use up the attempts of a single event.
- While Redis was stopped, alert writes took 208 ms at p50 because of the delete described above.

## How to repeat
Start a disposable stack with `./scripts/start.sh`, install k6, then run `bash scripts/perf/measure.sh`. `ROWS=50000` sets the data volume.
The thresholds in `loadtest/common.js` are targets, not results.
