# k6 load scripts

None of these call an AI or model endpoint, and none can reach a paid provider.
`alerts.js` writes rows: run it only against a disposable local stack.

`bash scripts/perf/measure.sh` does everything: it creates a team, loads 50,000 incidents, runs all four scripts, saves the query plans, repeats the dashboard test with Redis stopped and writes [the results](../docs/performance/results.md).

To run one script by hand:

```sh
export BASE_URL=http://localhost:8080 EMAIL=<user> PASSWORD=<password> TEAM_ID=<team uuid> SERVICE_ID=<service uuid>
export K6_SUMMARY_TREND_STATS="p(50),p(95),p(99),max"
k6 run --summary-export=docs/performance/raw/login.json loadtest/login.js
k6 run --summary-export=docs/performance/raw/incidents.json loadtest/incidents.js
k6 run --summary-export=docs/performance/raw/dashboard.json loadtest/dashboard.js
k6 run --summary-export=docs/performance/raw/alerts.json loadtest/alerts.js
```

