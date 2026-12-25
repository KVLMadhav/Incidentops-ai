# One database query became slow
## Symptoms
A single endpoint is slow while others are fine. Database CPU is high and one statement dominates pg_stat_statements.
## Diagnosis
Run EXPLAIN (ANALYZE, BUFFERS) for the statement. A sequential scan on a large table or a row estimate that is wrong by a factor of a hundred shows the reason.
## Mitigation
Run ANALYZE when the estimates are wrong. Create the missing index with CREATE INDEX CONCURRENTLY so writes are not blocked.
## Prevention
Review the plan of each new query on production-sized data.
