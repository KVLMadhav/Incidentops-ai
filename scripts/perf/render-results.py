#!/usr/bin/env python3
"""Writes the generated tables of docs/performance/results.md from the raw files, so no number is typed by hand."""
import json, pathlib, re

ROOT = pathlib.Path(__file__).resolve().parents[2]
RAW, DOC = ROOT / "docs/performance/raw", ROOT / "docs/performance/results.md"
load = lambda name: json.loads((RAW / f"{name}.json").read_text()) if (RAW / f"{name}.json").exists() else None


def row(title, name, tag):
    run = load(name)
    if not run:
        return f"| {title} | - | - | - | - | - | - | NOT TESTED: raw/{name}.json is missing |"
    m = run["metrics"]; t = m.get(f"http_req_duration{{name:{tag}}}") or m["http_req_duration"]
    failed = m["http_req_failed"]; rate = failed.get("value", failed.get("rate", 0))
    ms = lambda k: f"{t[k]:.1f} ms"
    return f"| {title} | {ms('p(50)')} | {ms('p(95)')} | {ms('p(99)')} | {ms('max')} | {m['http_reqs']['rate']:.1f} req/s | {100 * rate:.2f} % | [raw](raw/{name}.json) |"


env = load("environment")
lines = [f"Machine: {env['cpu']}, {env['cores']} cores, {env['ramGiB']} GiB RAM, {env['where']}; Docker may use {env['dockerMemoryGiB']} GiB.",
         f"Data: {env['incidentRows']:,} incidents and {env['slaTargetRows']:,} SLA targets in one team. {env['k6'].split(' (')[0]}. Date: {env['date']}.", "",
         "| Scenario | p50 | p95 | p99 | max | Requests in the whole run | Failed | File |", "|---|---|---|---|---|---|---|---|",
         row("Login (5 users)", "login", "login"), row("Incident list, first page (10 users)", "incidents", "incident_list"),
         row("Incident detail (same run)", "incidents", "incident_detail"), row("Dashboard summary (10 users)", "dashboard", "dashboard"),
         row("Alert submission (5 users)", "alerts", "alert_submit"), "",
         "Redis experiment, dashboard summary with 10 users:", "",
         "| Redis | p50 | p95 | p99 | max | Requests in the whole run | Failed | File |", "|---|---|---|---|---|---|---|---|",
         row("Running", "dashboard-redis-up", "dashboard"), row("Stopped, before the cache pause was added (commit `b876134`)", "dashboard-redis-down-before-fix", "dashboard"), row("Stopped, now", "dashboard-redis-down", "dashboard")]
text = DOC.read_text()
new = re.sub(r"(<!-- generated:start -->\n).*?(<!-- generated:end -->)", lambda m: m.group(1) + "\n".join(lines) + "\n" + m.group(2), text, flags=re.S)
assert "generated:start" in text, "results.md needs the generated markers"
DOC.write_text(new)
print("\n".join(lines))
