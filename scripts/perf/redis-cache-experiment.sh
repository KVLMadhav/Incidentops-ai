#!/bin/sh
# Compares dashboard summary latency with Redis running and stopped. Needs a running stack, k6, and docker compose.
# Run on a disposable local stack. It stops and restarts the redis container; data volumes are untouched.
set -eu
: "${EMAIL:?}" "${PASSWORD:?}" "${TEAM_ID:?}"
export K6_SUMMARY_TREND_STATS="${K6_SUMMARY_TREND_STATS:-p(50),p(95),p(99),max}"
mkdir -p docs/performance/raw
# k6 exits with 99 when a threshold is missed. The numbers are still saved, and Redis must be started again in every case.
echo "== Redis up";   k6 run --quiet --summary-export=docs/performance/raw/dashboard-redis-up.json loadtest/dashboard.js || echo "k6 exit $?"
docker compose stop redis
trap 'docker compose start redis' EXIT
echo "== Redis down (the API should fall back to the database)"; k6 run --quiet --summary-export=docs/performance/raw/dashboard-redis-down.json loadtest/dashboard.js || echo "k6 exit $?"
