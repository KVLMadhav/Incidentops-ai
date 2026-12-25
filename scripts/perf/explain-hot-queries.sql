-- Plans of the SQL behind the two read endpoints in the load test. Run with -v team=<uuid>.
\set ON_ERROR_STOP on
\echo === incident list, first page (GET /incidents)
EXPLAIN (ANALYZE, BUFFERS) SELECT * FROM incidents WHERE team_id = :'team' ORDER BY created_at DESC, id LIMIT 20;
\echo === incident list, total for the pager (GET /incidents)
EXPLAIN (ANALYZE, BUFFERS) SELECT count(id) FROM incidents WHERE team_id = :'team';
\echo === dashboard, active incidents (GET /summary)
EXPLAIN (ANALYZE, BUFFERS) SELECT count(*) FROM incidents WHERE team_id = :'team' AND status NOT IN ('RESOLVED','CLOSED');
\echo === dashboard, late SLA targets (GET /summary)
EXPLAIN (ANALYZE, BUFFERS) SELECT count(*) FROM incident_sla_targets s JOIN incidents i ON i.id = s.incident_id
WHERE i.team_id = :'team' AND s.due_at < now() AND (s.completed_at IS NULL OR s.completed_at > s.due_at);
