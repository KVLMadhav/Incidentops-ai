-- Loads :n closed-looking and open incidents (plus 3 finished SLA targets each) for one team. Disposable local database only.
-- SLA targets are stored as finished (pending = FALSE), so the scheduler does not turn them into thousands of breach events.
\set ON_ERROR_STOP on
SELECT setseed(0.42);
CREATE TEMP TABLE seeded AS
SELECT gen_random_uuid()::text AS id, 'PERF-' || lpad(g::text, 8, '0') AS number,
  (ARRAY['SEV1','SEV2','SEV3','SEV4'])[1 + floor(random() * 4)::int] AS severity,
  CASE WHEN random() < 0.90 THEN 'CLOSED' WHEN random() < 0.5 THEN 'OPEN' ELSE 'INVESTIGATING' END AS status,
  now() - random() * interval '180 days' AS created_at
FROM generate_series(1, :n) g;
INSERT INTO incidents(id,team_id,service_id,incident_number,title,description,severity,status,version,creator_user_id,created_at,updated_at)
SELECT id, :'team', :'service', number, 'Seeded incident ' || number, 'Synthetic row for measurements', severity, status, 1, :'actor', created_at, created_at FROM seeded;
INSERT INTO incident_sla_targets(incident_id,target,policy_version,due_at,completed_at,breached_at,pending)
SELECT s.id, t.target, 'seed', s.created_at + t.due, s.created_at + t.due * (CASE WHEN random() < 0.1 THEN 1.5 ELSE 0.5 END), NULL, FALSE
FROM seeded s CROSS JOIN (VALUES ('ACKNOWLEDGE', interval '15 minutes'), ('MITIGATE', interval '2 hours'), ('RESOLVE', interval '8 hours')) AS t(target, due);
ANALYZE incidents; ANALYZE incident_sla_targets;
SELECT status, count(*) FROM incidents WHERE team_id = :'team' GROUP BY status ORDER BY status;
