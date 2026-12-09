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
  --methods=nosf,rmws,gpops,smwdsa \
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
    "nosf",
    "rmws",
    "gpops",
    "smwdsa",
}
observed_methods = {row["methodKey"] for row in rows}
assert observed_methods == expected_methods, observed_methods
assert len(rows) == 4, len(rows)
input_hashes = {row["inputSha256"] for row in rows}
assert len(input_hashes) == 1 and "" not in input_hashes, input_hashes
for row in rows:
    for field in ("totalRentalCost", "positiveTimeViolationRatio", "countViolationRatio", "runtimeMs"):
        value = float(row[field])
        assert math.isfinite(value), (field, value)
with (root / "algorithm44_summary.json").open() as fh:
    summary = json.load(fh)
assert summary["status"] == "complete" and summary["methodRows"] == 4, summary
print("Smoke passed:", len(rows), "rows")
PY
