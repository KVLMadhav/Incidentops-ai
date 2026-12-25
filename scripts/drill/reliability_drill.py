#!/usr/bin/env python3
"""Reliability drill: sends alerts while a dependency is stopped, starts it again, then counts every event.

  python3 scripts/drill/reliability_drill.py --stop kafka --alerts 600 --outage 45

Every accepted alert joins an open incident, which writes exactly one outbox event in the same transaction. The drill therefore
knows how many events must exist and compares: accepted -> created -> published -> consumed -> dead-lettered.
Dead-lettered events are not lost: they stay in the database and are replayed through the audited API in the last step.
Run it on a disposable local stack only. Python standard library, docker compose, a running stack.
"""
import argparse, json, pathlib, subprocess, sys, threading, time

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "evals"))
import common  # noqa: E402

GROUPS = 10


def compose(*args):
    return subprocess.run(["docker", "compose", *args], cwd=ROOT, capture_output=True, text=True, check=True).stdout


def sql(query):
    return compose("exec", "-T", "postgres", "psql", "-U", "incident_ops", "-d", "incident_ops", "-tA", "-c", query).strip()


def counts(team):
    row = sql(f"""SELECT json_build_object(
        'created', count(*), 'published', count(published_at), 'outboxDeadLettered', count(dead_lettered_at),
        'pending', count(*) FILTER (WHERE published_at IS NULL AND dead_lettered_at IS NULL),
        'consumed', count(p.event_id), 'maxAttempts', max(attempts),
        'notifications', (SELECT count(*) FROM incident_notifications n WHERE n.team_id='{team}'),
        'eventsWithTwoNotifications', (SELECT count(*) FROM (SELECT event_id FROM incident_notifications WHERE team_id='{team}' GROUP BY event_id HAVING count(*)>1) x))
        FROM outbox_events o LEFT JOIN processed_events p ON p.event_id=o.id AND p.consumer_name='notifications-v1' WHERE o.team_id='{team}'""")
    return json.loads(row)


def topic_dead_letters():
    try:
        out = compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-get-offsets.sh", "--bootstrap-server", "localhost:9092", "--topic", "incidentops.incidents.v1.DLT")
        return sum(int(line.rsplit(":", 1)[1]) for line in out.splitlines() if line.count(":") >= 2)
    except (subprocess.CalledProcessError, ValueError):
        return None


def settle(team, limit):
    """Waits until no event is pending and everything published was consumed, or until nothing has moved for a while."""
    start, last, moved = time.monotonic(), None, time.monotonic()
    while time.monotonic() - start < limit:
        now = counts(team)
        if now["pending"] == 0 and now["consumed"] == now["published"]:
            return now, round(time.monotonic() - start, 1)
        if now != last:
            last, moved = now, time.monotonic()
        if time.monotonic() - moved > 90:
            break
        time.sleep(2)
    return counts(team), round(time.monotonic() - start, 1)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--stop", choices=("kafka", "redis"), required=True)
    p.add_argument("--alerts", type=int, default=600)
    p.add_argument("--outage", type=int, default=45, help="seconds the service stays down")
    p.add_argument("--rate", type=float, default=10, help="alerts per second")
    p.add_argument("--label")
    a = p.parse_args()
    api = common.Api()
    team = common.new_team(api, "drill")
    service = api.call("POST", f"/teams/{team}/services", {"name": "Drill target"})["id"]

    def alert(number, group):
        return {"serviceId": service, "source": "drill", "externalAlertId": f"drill-{number}", "title": f"Drill alert {number}", "description": None, "severity": "SEV4",
                "occurredAt": common.now(), "metadata": {"alertType": "drill", "stableLabels": {"group": str(group)}}}

    for g in range(GROUPS):
        first = api.call("POST", f"/teams/{team}/alerts", alert(f"seed-{g}", g))
        api.call("POST", f"/teams/{team}/incidents", {"serviceId": service, "title": f"Drill incident {g}", "description": None, "severity": "SEV4", "alertIds": [first["id"]]})
    dlt_before = topic_dead_letters()
    log, lock, state = [], threading.Lock(), {"phase": "before"}
    began = time.monotonic()

    def worker(offset, workers):
        for n in range(offset, a.alerts, workers):
            wait = began + n / a.rate - time.monotonic()
            if wait > 0:
                time.sleep(wait)
            phase, start = state["phase"], time.monotonic()
            try:
                api.call("POST", f"/teams/{team}/alerts", alert(n, n % GROUPS), timeout=30)
                outcome = "accepted"
            except Exception as error:  # every failure is counted, whatever its type
                outcome = type(error).__name__ + " " + str(error)[:80]
            with lock:
                log.append((phase, outcome, time.monotonic() - start))

    threads = [threading.Thread(target=worker, args=(i, 10)) for i in range(10)]
    [t.start() for t in threads]
    time.sleep(a.alerts / a.rate / 4)
    print(f"stopping {a.stop}"); state["phase"] = "outage"; down = time.monotonic(); compose("stop", a.stop)
    time.sleep(max(0, a.outage - (time.monotonic() - down)))
    at_end_of_outage = counts(team)
    print(f"starting {a.stop}"); compose("start", a.stop); state["phase"] = "after"; outage = round(time.monotonic() - down, 1)
    [t.join() for t in threads]
    after, drain = settle(team, 900)
    dead = [r for r in sql(f"SELECT id FROM outbox_events WHERE team_id='{team}' AND dead_lettered_at IS NOT NULL").splitlines() if r]
    for event in dead:
        api.call("POST", f"/teams/{team}/delivery/outbox/{event}/replay", {"reason": f"Drill: {a.stop} was down"})
    final, replay_drain = settle(team, 900) if dead else (after, 0)
    accepted = sum(o == "accepted" for _, o, _ in log)
    expected = accepted + GROUPS
    phases = {}
    for name in ("before", "outage", "after"):
        times = [s * 1000 for ph, o, s in log if ph == name]
        phases[name] = {"requests": len(times), "failed": sum(1 for ph, o, _ in log if ph == name and o != "accepted"),
                        "p50Ms": round(common.percentile(times, 50) or 0, 1), "p95Ms": round(common.percentile(times, 95) or 0, 1)}
    result = {"date": common.now(), "commit": common.commit(), "machine": common.machine(), "stopped": a.stop, "outageSeconds": outage, "alertsSent": len(log), "alertsPerSecond": a.rate,
              "alertsAccepted": accepted, "eventsExpected": expected, "atEndOfOutage": at_end_of_outage, "afterRecovery": after, "secondsToDrain": drain,
              "replayed": len(dead), "afterReplay": final, "secondsToDrainReplay": replay_drain, "newRecordsInKafkaDeadLetterTopic": None if dlt_before is None else (topic_dead_letters() or 0) - dlt_before,
              "requestLatency": phases, "failures": sorted({o for _, o, _ in log if o != "accepted"}),
              "lostEvents": expected - final["consumed"], "unaccountedAfterRecovery": expected - after["consumed"] - after["outboxDeadLettered"] - after["pending"]}
    out = ROOT / "docs/performance/raw" / f"drill-{a.label or a.stop}.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(result, indent=1) + "\n")
    print(json.dumps(result, indent=1))
    ok = result["lostEvents"] == 0 and final["created"] == expected and final["eventsWithTwoNotifications"] == 0
    print("DRILL", "PASS" if ok else "FAIL", out.relative_to(ROOT))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
