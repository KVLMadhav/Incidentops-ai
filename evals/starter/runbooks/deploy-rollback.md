# Error rate jumps after a release
## Symptoms
HTTP 500 responses start within minutes of a new version going live and only on the instances that run the new version.
## Diagnosis
Line up the start of the errors with the deployment time. Compare the error rate of old and new instances. Read the first stack trace, not the most frequent one.
## Mitigation
Roll back to the previous image tag at once and investigate afterwards. If the release contained a database migration, check that the old code can still read the new schema before rolling back.
## Prevention
Release to one instance first and wait ten minutes. Keep migrations backward compatible for one version.
