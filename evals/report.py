#!/usr/bin/env python3
"""Turns saved retrieval runs into evals/<prefix>-results.md. It only copies numbers from evals/runs, it never computes new claims."""
import argparse, json
import common

MODES = ("KEYWORD", "VECTOR", "HYBRID")
p = argparse.ArgumentParser(description=__doc__)
p.add_argument("--prefix", required=True); p.add_argument("--before", required=True); p.add_argument("--chosen", required=True)
a = p.parse_args()
load = lambda label: json.loads((common.RUNS / f"{label}.json").read_text())
runs = {f.stem: json.loads(f.read_text()) for f in sorted(common.RUNS.glob(f"{a.prefix}-*.json"))}
runs = {k: r for k, r in runs.items() if r.get("kind") == "retrieval" and r["casesDigest"] == load(a.chosen)["casesDigest"]}
before, chosen = load(a.before), load(a.chosen)
m = chosen["machine"]
own = chosen["cases"] == "cases"
out = [f"# Retrieval results: {'owner-written' if own else chosen['cases']} cases", ""]
if not own:
    out += ["> **These cases were drafted by a tool, not written or reviewed by the repository owner.** The same author wrote the runbooks and the",
            "> queries, so the numbers are probably optimistic. They prove that the harness works and compare settings with each other. They are not the final evaluation.", ""]
out += [f"Machine: {m['cpu']}, {m['cores']} cores, {m['ramGiB']} GiB RAM, {m['where']}. Date: {chosen['date']}. Cases digest `{chosen['casesDigest']}`.",
        "A hit means the right section of the right runbook. MRR is the mean of 1/rank over the first 10 results.", "",
        "## Before and after, on the 15 held-back queries", "",
        "| Run | Mode | recall@5 | MRR | File |", "|---|---|---|---|---|"]
first = f"{a.prefix}-learned-c800-w0.4"
for title, label in dict([("Hashing vectors, original settings", a.before), ("Learned vectors, original settings", first), ("Learned vectors, tuned", a.chosen)]).items():
    r = load(label)
    for mode in MODES:
        v = r["metrics"]["held-back"][mode]
        out.append(f"| {title} | {mode} | {v['recallAt5']:.3f} | {v['mrr']:.3f} | `evals/runs/{label}.json` |")
out += ["", "One query is worth 0.067 of recall on 15 queries, so small differences mean nothing.", "",
        "## Tuning, on the other 35 queries (hybrid mode)", "", "| Embedding | Chunk size | Chunks made | Keyword weight | recall@5 | MRR |", "|---|---|---|---|---|---|"]
for r in sorted(runs.values(), key=lambda r: (r["config"]["embeddingModel"], r["config"]["chunkMaxChars"], r["config"]["hybridKeywordWeight"])):
    c, v = r["config"], r["metrics"]["tuning"]["HYBRID"]
    out.append(f"| {c['embeddingModel']} | {c['chunkMaxChars']} | {c['chunks'] or 'same documents, re-embedded'} | {c['hybridKeywordWeight']} | {v['recallAt5']:.3f} | {v['mrr']:.3f} |")
c = chosen["config"]
if len({r["config"]["chunks"] for r in runs.values() if r["config"]["chunks"]}) == 1 and len({r["config"]["chunkMaxChars"] for r in runs.values()}) > 1:
    out += ["", "Every chunk size produced the same number of chunks: all sections are shorter than the smallest size, so **these cases say nothing about chunk size**. Longer runbooks are needed for that."]
out += ["", f"Chosen: chunk size {c['chunkMaxChars']}, keyword weight {c['hybridKeywordWeight']}.", "",
        "## Queries that share no word with their section", "",
        "Rank of the correct section; `-` means it was not in the first 10. This is the test of meaning: keyword search has nothing to match in the right section.", "",
        "| Query | Correct section | Keyword | Hashing vectors | Learned vectors |", "|---|---|---|---|---|"]
old = {q["id"]: q for q in before["queries"]}
for q in load(first)["queries"]:
    if not q["sharedWords"]:
        out.append(f"| {q['query']} | {q['runbook']} / {q['section']} | {q['rank']['KEYWORD'] or '-'} | {old[q['id']]['rank']['VECTOR'] or '-'} | {q['rank']['VECTOR'] or '-'} |")
worst = sorted((q for q in chosen["queries"] if q["rank"]["HYBRID"] != 1), key=lambda q: -(q["rank"]["HYBRID"] or 99))[:10]
out += ["", f"## The {len(worst)} worst hybrid results to read", "", "The owner reads these and fills in the cause (wording, chunking, two sections that both answer, wrong label).", "",
        "| Id | Query | Correct section | Rank | What came first | Cause |", "|---|---|---|---|---|---|"]
for q in worst:
    out.append(f"| {q['id']} | {q['query']} | {q['runbook']} / {q['section']} | {q['rank']['HYBRID'] or '-'} | {q['top']['HYBRID'][0] if q['top']['HYBRID'] else 'nothing'} | |")
path = common.ROOT / "evals" / f"{a.prefix}-results.md"
path.write_text("\n".join(out) + "\n")
print("saved", path.relative_to(common.ROOT))
