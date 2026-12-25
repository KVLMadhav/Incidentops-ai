# Retrieval results: starter cases

> **These cases were drafted by a tool, not written or reviewed by the repository owner.** The same author wrote the runbooks and the
> queries, so the numbers are probably optimistic. They prove that the harness works and compare settings with each other. They are not the final evaluation.

Machine: AMD EPYC 7763 64-Core Processor, 4 cores, 15.6 GiB RAM, GitHub Actions runner (ubuntu-latest). Date: 2026-12-25T07:35:42Z. Cases digest `df38c755527a`.
A hit means the right section of the right runbook. MRR is the mean of 1/rank over the first 10 results.

## Before and after, on the 15 held-back queries

| Run | Mode | recall@5 | MRR | File |
|---|---|---|---|---|
| Hashing vectors, original settings | KEYWORD | 0.733 | 0.541 | `evals/runs/starter-hashing-c800-w0.4.json` |
| Hashing vectors, original settings | VECTOR | 0.467 | 0.365 | `evals/runs/starter-hashing-c800-w0.4.json` |
| Hashing vectors, original settings | HYBRID | 0.667 | 0.573 | `evals/runs/starter-hashing-c800-w0.4.json` |
| Learned vectors, original settings | KEYWORD | 0.733 | 0.541 | `evals/runs/starter-learned-c800-w0.4.json` |
| Learned vectors, original settings | VECTOR | 0.800 | 0.734 | `evals/runs/starter-learned-c800-w0.4.json` |
| Learned vectors, original settings | HYBRID | 0.733 | 0.624 | `evals/runs/starter-learned-c800-w0.4.json` |
| Learned vectors, tuned | KEYWORD | 0.733 | 0.522 | `evals/runs/starter-learned-c800-w0.0.json` |
| Learned vectors, tuned | VECTOR | 0.800 | 0.734 | `evals/runs/starter-learned-c800-w0.0.json` |
| Learned vectors, tuned | HYBRID | 0.800 | 0.734 | `evals/runs/starter-learned-c800-w0.0.json` |

One query is worth 0.067 of recall on 15 queries, so small differences mean nothing.

## Tuning, on the other 35 queries (hybrid mode)

| Embedding | Chunk size | Chunks made | Keyword weight | recall@5 | MRR |
|---|---|---|---|---|---|
| local-hashing-v1 | 800 | 75 | 0.4 | 0.771 | 0.666 |
| ollama/nomic-embed-text | 400 | 75 | 0.4 | 0.886 | 0.776 |
| ollama/nomic-embed-text | 800 | 75 | 0.0 | 0.943 | 0.891 |
| ollama/nomic-embed-text | 800 | 75 | 0.1 | 0.914 | 0.837 |
| ollama/nomic-embed-text | 800 | 75 | 0.2 | 0.886 | 0.781 |
| ollama/nomic-embed-text | 800 | 75 | 0.3 | 0.886 | 0.780 |
| ollama/nomic-embed-text | 800 | same documents, re-embedded | 0.4 | 0.886 | 0.776 |
| ollama/nomic-embed-text | 800 | 75 | 0.5 | 0.886 | 0.774 |
| ollama/nomic-embed-text | 800 | 75 | 0.6 | 0.857 | 0.772 |
| ollama/nomic-embed-text | 1200 | 75 | 0.4 | 0.886 | 0.776 |

Every chunk size produced the same number of chunks: all sections are shorter than the smallest size, so **these cases say nothing about chunk size**. Longer runbooks are needed for that.

Chosen: chunk size 800, keyword weight 0.0.

## Queries that share no word with their section

Rank of the correct section; `-` means it was not in the first 10. This is the test of meaning: keyword search has nothing to match in the right section.

| Query | Correct section | Keyword | Hashing vectors | Learned vectors |
|---|---|---|---|---|
| pages are sluggish but the numbers are right | redis-outage / Symptoms | - | - | 1 |
| storage is filling up, what is eating it | disk-full / Diagnosis | - | - | 6 |
| the app keeps dying because it uses too much RAM | jvm-out-of-memory / Symptoms | - | - | 5 |
| limit how much data we hold on to in the process | jvm-out-of-memory / Prevention | - | - | 10 |
| how to slow down and space out repeated attempts | rate-limited-provider / Mitigation | - | - | 1 |
| change the secret without logging everybody out | login-failures / Prevention | - | - | - |
| I edited my profile and it shows the previous version | replication-lag / Symptoms | - | - | 1 |
| the whole site hangs yet the processor is nearly idle | thread-pool-saturated / Symptoms | - | - | 2 |

## The 10 worst hybrid results to read

The owner reads these and fills in the cause (wording, chunking, two sections that both answer, wrong label).

| Id | Query | Correct section | Rank | What came first | Cause |
|---|---|---|---|---|---|
| q08 | we added more workers but some of them do nothing | kafka-consumer-lag / Mitigation | - | scheduled-job-stuck#Mitigation 0.587 | |
| q17 | everybody lost secure access at midnight at the same second | tls-certificate-expired / Symptoms | - | db-connection-pool#Mitigation 0.595 | |
| q35 | change the secret without logging everybody out | login-failures / Prevention | - | db-connection-pool#Mitigation 0.608 | |
| q24 | limit how much data we hold on to in the process | jvm-out-of-memory / Prevention | 10 | jvm-out-of-memory#Mitigation 0.713 | |
| q20 | storage is filling up, what is eating it | disk-full / Diagnosis | 6 | jvm-out-of-memory#Mitigation 0.605 | |
| q23 | the app keeps dying because it uses too much RAM | jvm-out-of-memory / Symptoms | 5 | thread-pool-saturated#Symptoms 0.618 | |
| q27 | only one screen takes forever to load | slow-query / Symptoms | 4 | kafka-consumer-lag#Symptoms 0.643 | |
| q46 | the whole site hangs yet the processor is nearly idle | thread-pool-saturated / Symptoms | 2 | db-connection-pool#Mitigation 0.670 | |
| q48 | the job started and never ended | scheduled-job-stuck / Symptoms | 2 | scheduled-job-stuck#Nightly job did not finish 0.616 | |
| q50 | can I run the nightly job a second time without damage | scheduled-job-stuck / Mitigation | 2 | scheduled-job-stuck#Nightly job did not finish 0.607 | |
