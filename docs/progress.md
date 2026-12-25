# Progress

One line per phase. "Owner" means a step that only the repository owner can do.

| Phase | Status | Date | Gate | Evidence |
|---|---|---|---|---|
| 1. Baseline and walkthrough | Done | 2026-12-25 | PASS: both builds pass, 11 of 11 browser steps pass | [demo-walkthrough.md](demo-walkthrough.md), Actions |
| 2. Measure | Done | 2026-12-25 | PASS: every row filled, each slow query explained | [performance/results.md](performance/results.md) |
| 3. Real embeddings | Done | 2026-12-25 | PASS: tests pass; three queries that share no word with their section rank it first | [evals/starter-results.md](../evals/starter-results.md) |
| 4. Evaluation | **Open (owner)** | 2026-12-25 | NOT PASSED: harness, starter run and CI check work; the owner's own cases and the reading of 10 failures are missing | [evals/README.md](../evals/README.md) |
| 5. Real model | **Open (owner)** | 2026-12-25 | NOT PASSED: client, schema, usage recording and injection test work against a local stub; no live call was made (needs a key and a yes to the cost) | `AnthropicModelClientTest`, `KnowledgeAndAiIT` |
| 6. Reliability drill | Done | 2026-12-25 | PASS: 610 of 610 events consumed after each of three outages | [performance/raw](performance/raw) |
| 7. Hand-over | Done, except the live-model numbers | 2026-12-25 | PASS: a fresh clone starts with the README commands | [fresh-clone.txt](performance/raw/fresh-clone.txt) |

Next step: write the cases in `evals/cases/` (see [evals/README.md](../evals/README.md)).
