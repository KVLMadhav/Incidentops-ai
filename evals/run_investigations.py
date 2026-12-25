#!/usr/bin/env python3
"""Creates one incident per case, runs the investigation and saves validity, refusal, latency and token numbers.

Causes are graded by a person: the script writes a CSV with an empty 'grade' column, and evals/grade.py turns it into a rate.
A live provider costs money, so the script prints an estimate and stops unless --yes is given.
"""
import argparse, csv, time
import common

# Measured from this repository's prompt: system text, fences and five chunks. Used only for the estimate, never reported as usage.
CHARS_PER_TOKEN = 3.2
EST_OUTPUT_TOKENS = 1500


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--cases", default=str(common.ROOT / "evals" / "cases"))
    p.add_argument("--label", required=True)
    p.add_argument("--limit", type=int, help="run only the first N cases")
    p.add_argument("--price-in", type=float, help="USD per million input tokens")
    p.add_argument("--price-out", type=float, help="USD per million output tokens")
    p.add_argument("--yes", action="store_true", help="I accept the estimated cost")
    a = p.parse_args()
    runbooks, _, incidents, digest = common.load_cases(a.cases)
    incidents = incidents[:a.limit]
    api = common.Api()
    team = common.new_team(api, a.label)
    status = api.call("GET", f"/teams/{team}/ai/status")
    if not status["enabled"]:
        raise SystemExit("AI_ENABLED is false")
    if not status["fakeProvider"]:
        if a.price_in is None or a.price_out is None:
            raise SystemExit("A live provider needs --price-in and --price-out so the cost can be estimated first")
        tokens_in = (2200 + 5 * min(1200, status["chunkMaxChars"]) + 900) / CHARS_PER_TOKEN
        each = (tokens_in * a.price_in + EST_OUTPUT_TOKENS * a.price_out) / 1e6
        print(f"ESTIMATE {status['model']}: about {tokens_in:.0f} input and {EST_OUTPUT_TOKENS} output tokens, USD {each:.4f} per investigation, USD {each * len(incidents):.2f} for {len(incidents)}")
        if not a.yes:
            raise SystemExit("Nothing was called. Add --yes to accept this cost.")
    common.ingest(api, team, runbooks)
    rows = []
    for case in incidents:
        # One service per case: otherwise earlier cases would show up in the prompt as similar incidents.
        service = api.call("POST", f"/teams/{team}/services", {"name": f"Service {case['id']}"})["id"]
        incident = api.call("POST", f"/teams/{team}/incidents", {"serviceId": service, "title": case["title"], "description": case["description"], "severity": case["severity"], "alertIds": []})["id"]
        started, code = time.monotonic(), None
        try:
            api.call("POST", f"/teams/{team}/incidents/{incident}/ai-investigation", {})
        except common.ApiError as error:
            code = error.code
        seconds = time.monotonic() - started
        view = api.call("GET", f"/teams/{team}/incidents/{incident}/ai-investigations")[0]
        result = view["result"] or {}
        refused = view["status"] == "INSUFFICIENT_EVIDENCE"
        rows.append({"id": case["id"], "expected": case["expected_cause"], "expectedRunbook": case["runbook"], "status": view["status"], "errorCode": code,
                     "refused": refused, "shouldRefuse": case["runbook"] is None, "causes": [c["cause"] for c in result.get("probableCauses", [])],
                     "retrieved": [s["documentTitle"] + "#" + s["heading"] for s in view["sources"]], "apiSeconds": round(seconds, 3),
                     "modelLatencyMs": view["latencyMs"], "inputTokens": view["inputTokens"], "outputTokens": view["outputTokens"]})
        print(case["id"], view["status"], code or "")
    n = len(rows)
    rate = lambda some: round(len(some) / n, 4)
    refuse, answer = [r for r in rows if r["shouldRefuse"]], [r for r in rows if not r["shouldRefuse"]]
    known = [r for r in rows if r["inputTokens"] is not None]
    latencies = [r["modelLatencyMs"] for r in rows if r["modelLatencyMs"] is not None]
    metrics = {"n": n, "fakeProvider": status["fakeProvider"],
               # A citation is only checked once the shape is right, so the two rates are reported separately.
               "schemaValid": rate([r for r in rows if r["errorCode"] in (None, "AI_CITATION_INVALID")]), "schemaAndCitationValid": rate([r for r in rows if r["errorCode"] is None]),
               "correctRefusal": f"{sum(r['refused'] for r in refuse)}/{len(refuse)}", "wrongRefusal": f"{sum(r['refused'] for r in answer)}/{len(answer)}",
               "expectedRunbookRetrieved": f"{sum(any(x.startswith(r['expectedRunbook'] + '#') for x in r['retrieved']) for r in answer)}/{len(answer)}",
               "correctCause": "PENDING: grade the CSV by hand, then run evals/grade.py",
               "modelLatencyMsP50": common.percentile(latencies, 50), "modelLatencyMsP95": common.percentile(latencies, 95),
               "inputTokens": sum(r["inputTokens"] for r in known) if known else None, "outputTokens": sum(r["outputTokens"] or 0 for r in known) if known else None}
    if known and a.price_in is not None:
        metrics["costUsd"] = round((metrics["inputTokens"] * a.price_in + metrics["outputTokens"] * a.price_out) / 1e6, 4)
    common.save(a.label, {"kind": "investigation", "date": common.now(), "commit": common.commit(), "cases": common.pathlib.Path(a.cases).name, "casesDigest": digest,
                          "machine": common.machine(), "config": status, "metrics": metrics, "incidents": rows})
    with open(common.RUNS / f"{a.label}-grading.csv", "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["id", "expected_cause", "model_causes", "status", "grade (yes/no)", "note"])
        w.writerows([r["id"], r["expected"], " | ".join(r["causes"]), r["status"], "", ""] for r in answer)
    print(metrics)


if __name__ == "__main__":
    main()
