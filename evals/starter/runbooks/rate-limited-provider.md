# Third-party API answers 429
## Symptoms
Calls to an outside provider fail with HTTP 429 Too Many Requests, often at the start of each minute.
## Diagnosis
Read the Retry-After header and count calls per minute. Look for a retry loop without a delay, which multiplies the traffic.
## Mitigation
Honour Retry-After, add exponential backoff with jitter and pause the batch job that shares the quota.
## Prevention
Keep a client-side limiter below the agreed quota and give batch work its own key.
