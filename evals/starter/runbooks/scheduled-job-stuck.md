# Nightly job did not finish
## Symptoms
The morning report is missing or contains yesterday's numbers. The job table shows a run that started and never ended.
## Diagnosis
Check whether a lock row from a crashed run is still held. Look at the last checkpoint to see which step stopped.
## Mitigation
Release the stale lock, then start the job again from its checkpoint. The steps are safe to repeat.
## Prevention
Give the lock an expiry time and alert when a run has not finished by six in the morning.
