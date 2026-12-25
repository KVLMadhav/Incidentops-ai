#!/usr/bin/env python3
"""Reads a hand-graded CSV and writes the correct-cause rate into its run file. Every row must be graded yes or no."""
import csv, json, sys
import common

label = sys.argv[1] if len(sys.argv) == 2 else sys.exit("usage: grade.py <label>")
with open(common.RUNS / f"{label}-grading.csv", newline="") as f:
    rows = list(csv.DictReader(f))
grades = {r["id"]: r["grade (yes/no)"].strip().lower() for r in rows}
missing = [i for i, g in grades.items() if g not in ("yes", "no")]
if missing:
    sys.exit("not graded yet: " + ", ".join(missing))
path = common.RUNS / f"{label}.json"
run = json.loads(path.read_text())
run["metrics"]["correctCause"] = f"{sum(g == 'yes' for g in grades.values())}/{len(grades)}"
run["grades"] = grades
path.write_text(json.dumps(run, indent=1, ensure_ascii=False) + "\n")
print("correct cause", run["metrics"]["correctCause"])
