#!/usr/bin/env bash
# Runs every measurement behind docs/performance/results.md against the running local stack and saves the raw output.
# Needs docker compose, k6, curl, jq and python3. It writes test data: use a disposable database.
set -euo pipefail
cd "$(dirname "$0")/../.."
RAW=docs/performance/raw; mkdir -p "$RAW"
ROWS=${ROWS:-50000}
export BASE_URL=${BASE_URL:-http://localhost:8080}
EMAIL=${EMAIL:-$(sed -n 's/^BOOTSTRAP_ADMIN_EMAIL=//p' .env)}; PASSWORD=${PASSWORD:-$(sed -n 's/^BOOTSTRAP_ADMIN_PASSWORD=//p' .env)}
export K6_NO_USAGE_REPORT=true EMAIL PASSWORD K6_SUMMARY_TREND_STATS="p(50),p(95),p(99),max"
post() { curl -fsS -X POST "$BASE_URL/api/v1$1" -H 'Content-Type: application/json' ${TOKEN:+-H "Authorization: Bearer $TOKEN"} -d "$2"; }
sql() { docker compose exec -T postgres psql -U incident_ops -d incident_ops "$@"; }
TOKEN=$(post /auth/login "$(jq -n --arg e "$EMAIL" --arg p "$PASSWORD" '{email:$e,password:$p}')" | jq -r .accessToken)
TEAM_ID=$(post /teams "{\"name\":\"Load $(date +%s)\"}" | jq -r .id); export TEAM_ID
SERVICE_ID=$(post "/teams/$TEAM_ID/services" '{"name":"Load target"}' | jq -r .id); export SERVICE_ID
ACTOR=$(curl -fsS "$BASE_URL/api/v1/users/me" -H "Authorization: Bearer $TOKEN" | jq -r .id)
echo "== loading $ROWS incidents"
sql -v n="$ROWS" -v team="$TEAM_ID" -v service="$SERVICE_ID" -v actor="$ACTOR" < scripts/perf/seed-incidents.sql | tee "$RAW/seed.txt"
python3 - "$ROWS" > "$RAW/environment.json" <<'PY'
import json, sys, subprocess, datetime
sys.path.insert(0, "evals")
import common
mem = int(subprocess.run(["docker", "info", "--format", "{{.MemTotal}}"], capture_output=True, text=True).stdout or 0)
k6 = subprocess.run(["k6", "version"], capture_output=True, text=True).stdout.strip()
print(json.dumps({**common.machine(), "dockerMemoryGiB": round(mem / 2**30, 1), "incidentRows": int(sys.argv[1]), "slaTargetRows": 3 * int(sys.argv[1]),
                  "k6": k6, "date": common.now(), "commit": common.commit(), "note": "k6 and all containers share this machine"}, indent=1))
PY
k6run() { echo "== k6 $2"; k6 run --quiet --summary-export="$RAW/$2.json" "loadtest/$1.js" || echo "k6 exit $? for $2 (99 means a threshold was missed)" | tee -a "$RAW/k6-exits.txt"; }
rm -f "$RAW/k6-exits.txt"
k6run dashboard warmup; rm -f "$RAW/warmup.json"
k6run login login; k6run incidents incidents; k6run dashboard dashboard; k6run alerts alerts
echo "== query plans"
{ sql -v team="$TEAM_ID" < scripts/perf/explain-incident-list.sql; } > "$RAW/explain-incident-list.txt"
{ sql -v team="$TEAM_ID" < scripts/perf/explain-hot-queries.sql; } > "$RAW/explain-hot-queries.txt"
echo "== Redis experiment"
bash scripts/perf/redis-cache-experiment.sh || true
python3 scripts/perf/render-results.py
