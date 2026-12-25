# Java service killed for memory
## Symptoms
The container restarts with exit code 137, or the log ends with java.lang.OutOfMemoryError. Garbage collection pauses grow longer before each restart.
## Diagnosis
Exit code 137 means the kernel killed the process, so compare the container limit with heap plus off-heap memory. For an OutOfMemoryError take a heap dump and look for the class that keeps growing.
## Mitigation
Raise the container limit or lower the maximum heap to seventy percent of it. Restart the service to win time while the dump is analysed.
## Prevention
Bound every in-memory cache and page every query that can return many rows.
