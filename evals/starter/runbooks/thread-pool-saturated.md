# Web server threads all busy
## Symptoms
Every endpoint is slow, even the health check, while CPU usage stays low. Busy Tomcat threads equal the maximum.
## Diagnosis
Take three thread dumps ten seconds apart. Many threads waiting at the same remote call show which dependency is slow.
## Mitigation
Set or shorten the timeout of that remote call and open the circuit breaker. Adding threads only hides the problem for a short time.
## Prevention
Give every outgoing call a timeout and give slow dependencies a separate pool.
