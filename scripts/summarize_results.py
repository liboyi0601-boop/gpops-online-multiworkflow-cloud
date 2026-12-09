#!/usr/bin/env python3
"""Print the method summaries for a completed simulator run."""
import csv
import json
import sys
from pathlib import Path


def main():
    if len(sys.argv) != 2:
        print("usage: summarize_results.py <result-dir>", file=sys.stderr)
        return 2
    root = Path(sys.argv[1])
    with (root / "algorithm44_summary.json").open() as handle:
        summary = json.load(handle)
    print(f"{summary['status']} — {summary['methodRows']} method rows")
    with (root / "algorithm44_long.csv").open(newline="") as handle:
        rows = list(csv.DictReader(handle))
    print("method\truns\tmean rental cost\tmean deadline-miss ratio")
    for method in dict.fromkeys(row["methodKey"] for row in rows):
        matched = [row for row in rows if row["methodKey"] == method]
        cost = sum(float(row["totalRentalCost"]) for row in matched) / len(matched)
        miss = sum(float(row["countViolationRatio"]) for row in matched) / len(matched)
        print(f"{method}\t{len(matched)}\t{cost:.4f}\t{miss:.4%}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
