# Read replica is behind the primary
## Symptoms
Users save a change and then see the old value. The difference disappears after some seconds or minutes.
## Diagnosis
Compare replay positions in pg_stat_replication. A long report on the replica or a bulk update on the primary usually delays the replay.
## Mitigation
Send reads that must be fresh to the primary. Cancel the long report on the replica.
## Prevention
Split bulk updates into small batches and route read-after-write traffic to the primary.
