#!/usr/bin/env python3
"""Compare two LLM evaluation reports, e.g. before and after a prompt change
or between two models.

Usage:
    scripts/llm-eval/diff-runs.py <old-report-dir> <new-report-dir>

Each directory is a folder under geo-ai-explorer-api/target/llm-eval/ holding a
summary.json. Prints one row per scenario with the pass rate in each run and
the change, worst regressions first.
"""
import json
import sys
from pathlib import Path


def load(directory):
    summary = json.loads((Path(directory) / "summary.json").read_text())
    return summary, {s["id"]: s for s in summary["scenarios"]}


def rate(scenario):
    if scenario is None or scenario["runs"] == 0:
        return None
    return scenario["passRate"]


def pct(value):
    return "-" if value is None else f"{round(value * 100)}%"


def main():
    if len(sys.argv) != 3:
        print(__doc__)
        sys.exit(1)

    old_summary, old = load(sys.argv[1])
    new_summary, new = load(sys.argv[2])

    print(f"old: {old_summary['model']} ({sys.argv[1]})")
    print(f"new: {new_summary['model']} ({sys.argv[2]})")
    print()

    rows = []
    for scenario_id in sorted(set(old) | set(new)):
        before, after = rate(old.get(scenario_id)), rate(new.get(scenario_id))
        change = None if before is None or after is None else after - before
        verdict = (new.get(scenario_id) or {}).get("verdict", "-")
        failures = (new.get(scenario_id) or {}).get("failureTypes", {})
        rows.append((change if change is not None else 0, scenario_id, before, after, change, verdict, failures))

    rows.sort(key=lambda row: (row[0], row[1]))

    width = max(len(row[1]) for row in rows) if rows else 10
    print(f"{'scenario':<{width}}  {'old':>5}  {'new':>5}  {'change':>7}  {'verdict':<11}  failure types (new)")
    for _, scenario_id, before, after, change, verdict, failures in rows:
        delta = "-" if change is None else f"{round(change * 100):+d}pt"
        kinds = ", ".join(f"{k} x{v}" for k, v in failures.items()) or "-"
        print(f"{scenario_id:<{width}}  {pct(before):>5}  {pct(after):>5}  {delta:>7}  {verdict:<11}  {kinds}")


if __name__ == "__main__":
    main()
