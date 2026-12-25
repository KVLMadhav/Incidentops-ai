# Database connection pool exhausted
## Symptoms
Requests wait and then fail with "Connection is not available, request timed out". Hikari active connections sit at the maximum and the pending count keeps rising.
## Diagnosis
Compare hikaricp_connections_active with the configured maximum. Then list sessions in pg_stat_activity that are "idle in transaction". One endpoint that holds a transaction open during a remote call is the usual reason.
## Mitigation
Restart the instances one at a time to release the leaked connections. Terminate idle-in-transaction sessions older than five minutes. Do not raise the pool size first: it moves the queue into PostgreSQL.
## Prevention
Never call another service inside a transaction. Set a leak detection threshold of twenty seconds.
