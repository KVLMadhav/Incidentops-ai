# Customers charged twice
## Symptoms
Two payment records exist for one order, a few seconds apart, usually after a timeout on the first attempt.
## Diagnosis
Compare the idempotency key of both calls. Two different keys for one order mean the client created a new key when it retried.
## Mitigation
Stop the retry job, refund the second payment and mark the pair in the ledger. Do not delete payment rows.
## Prevention
Create the idempotency key once per order and store it before the first call.
