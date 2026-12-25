#!/usr/bin/env python3
"""Fails when a new retrieval run is worse than the saved baseline by more than the tolerance. Free: no model is called.

The tolerance is 0.08 because identical runs differ: equal keyword scores are ordered by a random chunk id. Ten saved runs with the
same keyword settings gave recall@5 from 0.68 to 0.74. So this check catches a broken index or query, not a small loss of quality.
"""
import argparse, json, sys

p = argparse.ArgumentParser(description=__doc__)
p.add_argument("baseline"); p.add_argument("candidate"); p.add_argument("--tolerance", type=float, default=0.08)
a = p.parse_args()
old, new = (json.load(open(f)) for f in (a.baseline, a.candidate))
if old["casesDigest"] != new["casesDigest"]:
    sys.exit("The cases changed, so the numbers cannot be compared. Save a new baseline in the same commit and say why.")
same = ("embeddingModel", "chunkMaxChars", "hybridKeywordWeight")
if any(old["config"][k] != new["config"][k] for k in same):
    sys.exit(f"Different configuration: {[(k, old['config'][k], new['config'][k]) for k in same]}")
bad = 0
for mode, before in old["metrics"]["all"].items():
    after = new["metrics"]["all"][mode]
    for metric in ("recallAt5", "mrr"):
        ok = after[metric] >= before[metric] - a.tolerance
        bad += not ok
        print(f"{'ok  ' if ok else 'FAIL'} {mode:8} {metric:9} baseline={before[metric]:.4f} now={after[metric]:.4f}")
sys.exit(1 if bad else 0)
