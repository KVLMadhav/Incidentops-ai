# Users cannot sign in
## Symptoms
Login returns 401 for everyone, or users are signed out right after signing in. Other endpoints work for sessions that already exist.
## Diagnosis
If all tokens fail, compare the signing key on every instance: a changed or different JWT secret makes valid tokens look forged. If only new tokens fail, check for clock drift between hosts.
## Mitigation
Put the same signing key on all instances and restart them. Correct the clock with NTP.
## Prevention
Rotate keys with an overlap period in which both old and new are accepted.
