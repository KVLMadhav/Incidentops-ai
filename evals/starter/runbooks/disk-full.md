# Disk almost full on a database or log volume
## Symptoms
Writes fail with "No space left on device". PostgreSQL may stop accepting writes while reads continue.
## Diagnosis
Find the largest directories with du. On a database host check for a replication slot that keeps old WAL files, and for logs that are not rotated.
## Mitigation
Extend the volume if possible. Remove rotated logs, never files inside pg_wal by hand. Drop an abandoned replication slot so the server can recycle WAL.
## Prevention
Alert at seventy and eighty-five percent and cap log retention.
