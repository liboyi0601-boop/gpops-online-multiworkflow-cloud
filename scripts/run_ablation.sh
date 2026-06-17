#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

OUT_DIR="${1:-results/ablation}"

scripts/build.sh

java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
  --seeds=311,313,317 \
  --scales=100,200 \
  --methods=NOSF,GPOPS,GPOPS-strict,GPOPS-without-committed-cost,GPOPS-without-positive-risk,GPOPS-without-successor-critical-path,GPOPS-without-resource-opportunity-cost,GPOPS-without-paid-residual-reuse \
  --output-dir="$OUT_DIR"

python3 scripts/summarize_results.py "$OUT_DIR"
