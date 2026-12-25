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

## How to repeat
Start a disposable stack with `./scripts/start.sh`, install k6, then run `bash scripts/perf/measure.sh`. `ROWS=50000` sets the data volume.
The thresholds in `loadtest/common.js` are targets, not results.
