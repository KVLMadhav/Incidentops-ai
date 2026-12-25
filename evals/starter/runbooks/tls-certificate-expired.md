# TLS certificate expired
## Symptoms
Every client fails at the same moment with "certificate has expired" or PKIX path validation errors. The service itself is healthy when called over plain HTTP inside the network.
## Diagnosis
Print the notAfter date with openssl s_client. Check the whole chain: an intermediate can run out before the leaf.
## Mitigation
Issue a new certificate, install it with the full chain and reload the proxy. Do not switch off verification in clients.
## Prevention
Alert thirty days before the expiry date and renew automatically.
