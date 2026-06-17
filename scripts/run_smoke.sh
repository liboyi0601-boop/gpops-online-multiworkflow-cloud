#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

scripts/build.sh
rm -rf outputs/smoke
mkdir -p outputs

java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
  --seed=311 \
  --scales=30 \
  --methods=NOSF,RMWS-style,GPOPS \
  --output-dir=outputs/smoke

test -s outputs/smoke/algorithm44_long.csv
test -s outputs/smoke/algorithm44_summary.json

python3 - <<'PY'
import csv, json, math
from pathlib import Path
root = Path("outputs/smoke")
with (root / "algorithm44_long.csv").open(newline="") as fh:
    rows = list(csv.DictReader(fh))
assert rows, "smoke long.csv has no rows"
expected_methods = {
    "nosf-original",
    "rmws-style-source-compatible",
    "global-potential-42a-pareto-v1",
}
observed_methods = {row["methodKey"] for row in rows}
assert observed_methods == expected_methods, observed_methods
assert len(rows) == 3, len(rows)
for row in rows:
    for field in ("totalRentalCost", "positiveTimeViolationRatio", "countViolationRatio", "runtimeMs"):
        value = float(row[field])
        assert math.isfinite(value), (field, value)
with (root / "algorithm44_summary.json").open() as fh:
    summary = json.load(fh)
assert summary["performanceClaim"] is False
print("Smoke passed:", len(rows), "rows")
PY
