# Interview defence: 10 questions about this repository

Each answer has three sentences and points to the file that proves it. Say it in your own words, then open the file.

**1. Why an outbox? Why not just send to Kafka after saving?**
If the application crashes between the database commit and the Kafka send, the incident exists but nobody is told, and nothing remembers that. The outbox writes the event as a row in the same transaction as the state change, so both exist or neither does, and a separate publisher sends it later. File: `IncidentService.event()` in `backend/src/main/java/com/incidentops/incident/IncidentService.java` and `events/OutboxPublisher.java`.

**2. Does that give you exactly-once delivery?**
No, it is at least once: the publisher can crash after Kafka accepted the event and before the row is marked, and then it sends the event again. The consumer inserts the event id into `processed_events` in the same transaction as its effect, so the second copy changes nothing. File: `events/NotificationService.java`, proven by `theSameEventDeliveredTwiceIsAppliedOnce` in `InfrastructureIT.java`.

**3. What really happened when you stopped Kafka?**
For 240 seconds all alerts were still accepted at the usual speed, 455 events waited in PostgreSQL, and all 610 arrived after the restart. It also showed two weaknesses: the publisher clears only about 17 events per second, and some events had already used 4 of their 5 attempts. File: `docs/performance/raw/drill-kafka-long.json`, produced by `scripts/drill/reliability_drill.py`.

**4. What did you learn from measuring the Redis outage?**
The fallback was correct but slow: each dashboard request waited for two 200 ms timeouts before it used the database, so p50 went from 6 to 442 ms (first run, commit `f10ccf4`). After a failure the cache now skips Redis for 5 seconds, except for deletes, because a skipped delete could serve old data, and p50 during an outage fell to 167 ms, measured on a different runner CPU. File: `incident/ReliabilityCache.java` and `docs/performance/results.md`.

**5. Two people change the same incident at the same moment. What happens?**
Every command carries the version the person saw, and the transaction compares it with the current version. The second person gets a 409 `STALE_VERSION`, the UI reloads the incident, and nobody's change is silently overwritten. File: `IncidentService.version()`, and `IncidentLifecycleIntegrationTest.java`.

**6. How do you stop one team from reading another team's data?**
Every query filters on the team inside the SQL, and a request for another team's id answers 404, so it does not even confirm that the id exists. For knowledge search the team filter is part of both the keyword and the vector query, so foreign text is never ranked, and never reaches a model. File: `knowledge/KnowledgeService.java`, and `anotherTeamsKnowledgeIsNeverReturnedOrReadable` in `KnowledgeAndAiIT.java`.

**7. How do you know the search is any good?**
I count how often the correct runbook section is in the first five results and how high it ranks, tune on 35 queries and report the 15 that tuning never saw. On the starter cases learned vectors reached 0.800 recall@5 against 0.467 for hashing vectors, but those cases were drafted by a tool, so I treat them as a test of the harness until my own cases are in. File: `evals/run_retrieval.py` and `evals/starter-results.md`.

**8. Hybrid search was worse than plain vector search. Why?**
The formula divides keyword scores by the best one, so the best keyword match always gets the full keyword share, even when it matched only one common word. Learned similarities lie close together, so that bonus can push a wrong section above the right one. File: `knowledge/HybridRanker.java`; the next experiment would be to combine ranks instead of scores.

**9. How do you keep the model from inventing things or obeying text in a runbook?**
The model has no tools and may cite only the chunk ids it was given; one unknown id, or a cause without a citation, and the whole answer is thrown away. Runbook text is fenced as data, and a test uses a model double that obeys a planted instruction to show that the answer is rejected and the incident stays unchanged. File: `ai/InvestigationValidator.java`, and `aModelThatObeysInjectedRunbookTextIsRejectedAndChangesNothing` in `KnowledgeAndAiIT.java`.

**10. What is not finished, and what would you do first?**
No live model has been called, and the evaluation still runs on starter cases, so I make no claim about answer quality. First I would write my own 50 queries, then let the publisher keep sending until the outbox is empty, because the drill showed that this is the slowest part. File: `docs/progress.md` and the Limitations in `README.md`.
