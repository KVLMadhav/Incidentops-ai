#!/usr/bin/env python3
"""Runs every query against the running API in KEYWORD, VECTOR and HYBRID mode and saves recall@5 and MRR.

A result is correct when its document title and section heading match the marked section. MRR looks at the first 10 results.
"""
import argparse, re
import common

MODES = ("KEYWORD", "VECTOR", "HYBRID")
STOP = set("a an and are as at be but by can do does for from had has have how i if in into is it its me my no not of on or our should so that the their them then there they this to up us was we what when where which who why will with without you your".split())


def stems(text):
    """Rough word stems, only used to report how many words a query shares with its target section."""
    out = set()
    for w in re.findall(r"[a-z0-9]+", text.lower()):
        if w not in STOP and len(w) > 1:
            out.add(re.sub(r"(ing|ed|es|s|e)$", "", w) if len(w) > 4 else w)
    return out


def section_text(markdown, heading):
    return re.search(r"^## " + re.escape(heading) + r"$(.*?)(?=^## |\Z)", markdown, re.M | re.S).group(0)


def score(ranks):
    return {"n": len(ranks), "recallAt5": round(sum(1 for r in ranks if r and r <= 5) / len(ranks), 4),
            "mrr": round(sum(1 / r for r in ranks if r) / len(ranks), 4)}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--cases", default=str(common.ROOT / "evals" / "cases"))
    p.add_argument("--label", required=True, help="name of the saved run, for example learned-800-w0.4")
    p.add_argument("--team", help="reuse an existing team instead of ingesting again")
    a = p.parse_args()
    runbooks, queries, _, digest = common.load_cases(a.cases)
    held = common.split(queries)
    api = common.Api()
    team = a.team or common.new_team(api, a.label)
    chunks = None if a.team else common.ingest(api, team, runbooks)
    status = api.call("GET", f"/teams/{team}/ai/status")
    rows = []
    for q in queries:
        row = {**q, "split": "held-back" if q["id"] in held else "tuning", "rank": {}, "top": {}}
        row["sharedWords"] = sorted(stems(q["query"]) & stems(q["runbook"].replace("-", " ") + " " + section_text(runbooks[q["runbook"]], q["section"])))
        for mode in MODES:
            hits = api.call("GET", f"/teams/{team}/knowledge/search", query={"q": q["query"], "mode": mode, "limit": 10})["hits"]
            found = [i for i, h in enumerate(hits, 1) if (h["documentTitle"], h["heading"]) == (q["runbook"], q["section"])]
            row["rank"][mode] = found[0] if found else None
            row["top"][mode] = [f"{h['documentTitle']}#{h['heading']} {h['score']:.3f}" for h in hits[:3]]
        rows.append(row)
    metrics = {name: {m: score([r["rank"][m] for r in rows if name in ("all", r["split"])]) for m in MODES} for name in ("tuning", "held-back", "all")}
    config = {k: status[k] for k in ("embeddingModel", "embeddingDimension", "chunkMaxChars", "hybridKeywordWeight")}
    common.save(a.label, {"kind": "retrieval", "date": common.now(), "commit": common.commit(), "cases": common.pathlib.Path(a.cases).name, "casesDigest": digest,
                          "machine": common.machine(), "config": {**config, "chunks": chunks}, "team": team, "metrics": metrics, "queries": rows})
    for name, by_mode in metrics.items():
        print(f"{name:10}", "  ".join(f"{m} recall@5={v['recallAt5']:.3f} mrr={v['mrr']:.3f}" for m, v in by_mode.items()))
    print("TEAM", team)


if __name__ == "__main__":
    main()
