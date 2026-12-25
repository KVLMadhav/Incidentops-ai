# Service name cannot be resolved
## Symptoms
Calls fail at once with UnknownHostException or "Name or service not known". Calls by IP address still work.
## Diagnosis
Resolve the name from inside the container, not from your laptop. Check whether the resolver is overloaded or a record was removed.
## Mitigation
Restart the resolver or restore the record. A Java process may keep a failed lookup in its cache, so restart it if errors continue after the fix.
## Prevention
Set a short positive and negative lookup cache time and monitor the resolver itself.
