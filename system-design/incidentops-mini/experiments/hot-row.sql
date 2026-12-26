-- The real Storm Guard statements. problems=1 sends every alert to one incident (the hot row);
-- problems=1000 spreads them out. Comparing the two shows what waiting in line costs.
\set problem random(1, :problems)
\set a random(1, 2000000000)
\set b random(1, 2000000000)
BEGIN;
INSERT INTO experiment.alerts (source, external_id, service, alert_type, severity, message)
VALUES ('experiment', concat(:a, '-', :b), 'service', 'type', 2, 'Experiment')
ON CONFLICT (source, external_id) DO NOTHING
RETURNING id AS alert_id \gset
INSERT INTO experiment.incidents (fingerprint, service, alert_type, title, severity)
VALUES (concat('problem-', :problem), 'service', 'type', 'Experiment', 2)
ON CONFLICT (fingerprint) WHERE status <> 'RESOLVED'
DO UPDATE SET
    alert_count   = incidents.alert_count + 1,
    severity      = LEAST(incidents.severity, EXCLUDED.severity),
    last_alert_at = GREATEST(incidents.last_alert_at, EXCLUDED.last_alert_at)
RETURNING id AS incident_id \gset
UPDATE experiment.alerts SET incident_id = :incident_id WHERE id = :alert_id;
COMMIT;
