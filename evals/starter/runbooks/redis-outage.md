# Redis cache unavailable
## Symptoms
Dashboard reads become slower but still return correct data. The log repeats "Redis fallback to PostgreSQL" and database CPU goes up.
## Diagnosis
Ping Redis from the application host. Check memory usage and the eviction policy, then look for a restart of the container.
## Mitigation
Bring Redis back first. Until then shorten the client timeout so each read does not wait before it falls back. No data has to be restored, because the cache is a copy.
## Prevention
Load test with the cache switched off so the database is known to survive without it.
