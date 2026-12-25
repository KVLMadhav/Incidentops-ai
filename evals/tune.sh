#!/usr/bin/env bash
# Tunes retrieval one setting at a time on the tuning queries, then reports the held-back queries once.
# Needs a running stack started with: EMBEDDING_PROVIDER=ollama and the embeddings profile (see evals/README.md).
set -euo pipefail
cd "$(dirname "$0")/.."
CASES=${CASES:-evals/cases}
PREFIX=${PREFIX:-$(basename "$CASES")}
restart() { env "$@" docker compose up -d --no-build --wait --wait-timeout 180 api >/dev/null; }
best() { python3 - "$@" <<'PY'
import json, sys
# Highest hybrid MRR on the tuning queries; recall@5 breaks ties, then the earlier file (listed first) wins.
runs = [(json.load(open(f)), f) for f in sys.argv[2:]]
for r, f in runs: print(f, r["metrics"]["tuning"]["HYBRID"], file=sys.stderr)
top = max(runs, key=lambda x: (x[0]["metrics"]["tuning"]["HYBRID"]["mrr"], x[0]["metrics"]["tuning"]["HYBRID"]["recallAt5"]))
print(top[0]["config"][sys.argv[1]])
PY
}
run() { python3 evals/run_retrieval.py --cases "$CASES" --label "$1"; }

echo "== before: hashing vectors, original settings"
restart EMBEDDING_PROVIDER=hashing
run "$PREFIX-hashing-c800-w0.4" | tee /tmp/before.txt
team=$(sed -n 's/^TEAM //p' /tmp/before.txt)

echo "== learned vectors on the SAME documents, filled in by the re-embedding command"
restart EMBEDDING_PROVIDER=ollama KNOWLEDGE_REEMBED_ON_START=true
python3 - "$team" <<'PY'
import sys, time
sys.path.insert(0, "evals")
import common
api = common.Api()
for _ in range(120):
    docs = api.call("GET", f"/teams/{sys.argv[1]}/knowledge/documents", query={"size": 100})["items"]
    if all(d["embeddingModel"].startswith("ollama/") for d in docs): break
    time.sleep(1)
else: sys.exit("re-embedding did not finish")
print("re-embedded", len(docs), "documents")
PY
python3 evals/run_retrieval.py --cases "$CASES" --label "$PREFIX-learned-c800-w0.4" --team "$team"

echo "== step 1: chunk size (weight stays 0.4)"
for c in 400 1200; do restart EMBEDDING_PROVIDER=ollama KNOWLEDGE_CHUNK_MAX_CHARS=$c; run "$PREFIX-learned-c$c-w0.4"; done
chunk=$(best chunkMaxChars evals/runs/$PREFIX-learned-c{800,400,1200}-w0.4.json); echo "chosen chunk size: $chunk"

echo "== step 2: hybrid weight (chunk size stays $chunk)"
files=(evals/runs/$PREFIX-learned-c$chunk-w0.4.json)
for w in 0.0 0.1 0.2 0.3 0.5 0.6; do
  restart EMBEDDING_PROVIDER=ollama KNOWLEDGE_CHUNK_MAX_CHARS=$chunk KNOWLEDGE_HYBRID_KEYWORD_WEIGHT=$w
  run "$PREFIX-learned-c$chunk-w$w"; files+=("evals/runs/$PREFIX-learned-c$chunk-w$w.json")
done
weight=$(best hybridKeywordWeight "${files[@]}"); echo "chosen keyword weight: $weight"
python3 evals/report.py --prefix "$PREFIX" --before "$PREFIX-hashing-c800-w0.4" --chosen "$PREFIX-learned-c$chunk-w$weight"
