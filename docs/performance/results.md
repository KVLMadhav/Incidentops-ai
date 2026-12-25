# Performance results

Measured on one shared machine where the load generator, the API, PostgreSQL, Kafka and Redis compete for the same cores.
They show how the parts of this project compare with each other. They say little about production.
The numbers between the markers are written by `scripts/perf/render-results.py` from the raw files.

<!-- generated:start -->
Machine: AMD EPYC 7763 64-Core Processor, 4 cores, 15.6 GiB RAM, GitHub Actions runner (ubuntu-latest); Docker may use 15.6 GiB. K6 and all containers share this machine.
Data: 50,000 incidents and 150,000 SLA targets in one team. k6 v1.3.0. Date: 2026-12-25T07:32:57Z.

| Scenario | p50 | p95 | p99 | max | Requests in the whole run | Failed | File |
|---|---|---|---|---|---|---|---|
| Login (5 users) | 525.1 ms | 803.2 ms | 954.2 ms | 1048.4 ms | 9.0 req/s | 0.00 % | [raw](raw/login.json) |
| Incident list, first page (10 users) | 51.0 ms | 82.8 ms | 101.6 ms | 210.9 ms | 298.5 req/s | 0.00 % | [raw](raw/incidents.json) |
| Incident detail (same run) | 11.0 ms | 27.1 ms | 39.3 ms | 74.0 ms | 298.5 req/s | 0.00 % | [raw](raw/incidents.json) |
| Dashboard summary (10 users) | 6.4 ms | 11.1 ms | 14.2 ms | 318.6 ms | 1394.9 req/s | 0.00 % | [raw](raw/dashboard.json) |
| Alert submission (5 users) | 13.8 ms | 20.5 ms | 27.1 ms | 81.6 ms | 347.7 req/s | 0.00 % | [raw](raw/alerts.json) |

Redis experiment, dashboard summary with 10 users:

| Redis | p50 | p95 | p99 | max | Requests in the whole run | Failed | File |
|---|---|---|---|---|---|---|---|
| Running | 6.2 ms | 10.2 ms | 13.2 ms | 384.8 ms | 1462.1 req/s | 0.00 % | [raw](raw/dashboard-redis-up.json) |
| Stopped | 441.5 ms | 509.5 ms | 613.3 ms | 671.8 ms | 21.8 req/s | 0.00 % | [raw](raw/dashboard-redis-down.json) |
<!-- generated:end -->

## How to repeat
Start a disposable stack with `./scripts/start.sh`, install k6, then run `bash scripts/perf/measure.sh`. `ROWS=50000` sets the data volume.
The thresholds in `loadtest/common.js` are targets, not results.
