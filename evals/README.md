# Evaluation

Measures two things against the running API: does search find the right runbook section, and does an investigation give a valid, correct or honestly refused answer.
Python 3.10+ only, no packages to install.

## Write your own cases
The final numbers must come from cases written by the repository owner. Put them in `evals/cases/`; the `*.example` files show each format.

| File | Amount | Content |
|---|---|---|
| `cases/runbooks/<name>.md` | at least 15 | `# Title`, then `## Section` headings |
| `cases/queries.jsonl` | 50 | `query`, `runbook` (file name without `.md`) and the one correct `section` |
| `cases/incidents.jsonl` | 25 | `title`, `description`, `severity`, `runbook`, `expected_cause`; 5 of them with `"runbook": null` and `NOT_ENOUGH_EVIDENCE` |

Write the queries **before** you reread the runbook, in the words of a tired person at night. If you copy words from the runbook, you only test keyword search.
`evals/starter/` holds cases that were drafted by a tool to prove that the harness works. Do not quote its numbers as the quality of the project.

## Retrieval
```sh
./scripts/start.sh
docker compose --profile embeddings up -d --wait ollama
docker compose exec ollama ollama pull nomic-embed-text     # 274 MB, once
CASES=evals/cases ./evals/tune.sh                           # about 5 minutes
```
`tune.sh` measures hashing vectors first, re-embeds the same documents with the learned model, then changes one setting at a time (chunk size, then keyword weight) using 35 tuning queries.
The other 15 are held back by a fixed shuffle and reported once. Every run is saved in `evals/runs/` with its settings, commit, machine and the rank of every query. The report lands in `evals/cases-results.md` with a table of the 10 worst results: read them and fill in the cause.

- **recall@5**: share of queries whose correct section is in the first 5 results.
- **MRR**: mean of 1/rank, so rank 1 counts 1, rank 2 counts 0.5. It rewards putting the answer first.

`check_regression.py` compares a run with a saved baseline. CI runs it with hashing vectors, which needs no download and costs nothing.

## Investigations
```sh
python3 evals/run_investigations.py --cases evals/cases --label my-run --price-in <USD> --price-out <USD>        # prints the estimated cost and stops
python3 evals/run_investigations.py --cases evals/cases --label my-run --price-in <USD> --price-out <USD> --yes  # paid calls
python3 evals/grade.py my-run                                                                                      # after you filled in my-run-grading.csv by hand
```
It needs `AI_ENABLED=true`, `AI_PROVIDER=anthropic`, `AI_ANTHROPIC_API_KEY`, `AI_ANTHROPIC_MODEL` and `AI_TIMEOUT_MS=60000` in your private `.env`. It reports schema-valid, citation-valid and refusal rates, latency and tokens.
Correct cause is graded by a person, because a script cannot tell whether two sentences describe the same cause.
The saved run `starter-investigations-fake` used the fake provider: it proves that the harness works and says nothing about a model.
