# Kafka consumer lag keeps growing
## Symptoms
Notifications arrive minutes late. Consumer group lag rises on one partition while the other partitions stay near zero.
## Diagnosis
Describe the consumer group and compare lag per partition. A single hot partition points to one busy key or to a poison message that is retried again and again.
## Mitigation
If a poison message blocks the partition, let it go to the dead-letter topic and continue. If all partitions lag, add consumers up to the partition count; more consumers than partitions stay idle.
## Prevention
Choose a key with many distinct values and alert on lag age, not only on lag count.
