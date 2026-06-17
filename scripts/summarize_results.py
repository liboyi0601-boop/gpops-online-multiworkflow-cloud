#!/usr/bin/env python3
import csv
import json
import sys
from pathlib import Path


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: summarize_results.py <result-dir>", file=sys.stderr)
        return 2
    result_dir = Path(sys.argv[1])
    long_csv = result_dir / "algorithm44_long.csv"
    method_csv = result_dir / "algorithm44_method_summary.csv"
    summary_json = result_dir / "algorithm44_summary.json"
    for path in (long_csv, method_csv, summary_json):
        if not path.exists():
            raise SystemExit(f"missing expected result file: {path}")

    with summary_json.open() as fh:
        summary = json.load(fh)
    print("status:", summary.get("status"))
    print("methodRows:", summary.get("methodRows"))
    print("runtimeBlockedRows:", summary.get("runtimeBlockedRows"))
    print("performanceClaim:", summary.get("performanceClaim"))
    print()
    with method_csv.open(newline="") as fh:
        reader = csv.DictReader(fh)
        for row in reader:
            print(
                row["methodKey"],
                "rows=", row["rowCount"],
                "costDelta=", row["meanCostDeltaVsNosf"],
                "positiveDelta=", row["meanPositiveTimeViolationDeltaVsNosf"],
                "countDelta=", row["meanCountViolationDeltaVsNosf"],
                "successDelta=", row["meanSuccessRateDeltaVsNosf"],
                "runtimeRatio=", row["meanRuntimeRatioVsNosf"],
            )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
