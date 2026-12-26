-- What most people write first: look, then insert if nothing was found.
-- Run it with 50 clients at once and count the rows. There should be one. There won't be.
BEGIN;
SELECT count(*) = 0 AS missing FROM experiment.naive_incidents
WHERE fingerprint = 'payment-api:high-error-rate' AND status <> 'RESOLVED' \gset
\if :missing
INSERT INTO experiment.naive_incidents (fingerprint) VALUES ('payment-api:high-error-rate');
\else
UPDATE experiment.naive_incidents SET alert_count = alert_count + 1
WHERE id = (SELECT min(id) FROM experiment.naive_incidents);
\endif
COMMIT;
