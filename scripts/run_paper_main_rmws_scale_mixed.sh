#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

OUT_DIR="${1:-results/paper_main_rmws_scale_mixed}"

scripts/build.sh

java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
  --seeds=311,313,317,331,337,353,359,367,373,379 \
  --scales=30,50,100,200,500,1000 \
  --methods=nosf,rmws,gpops,smwdsa \
  --arrival-lambda=0.2 \
  --deadline-factor=4.0 \
  --execution-variance=0.2 \
  --transfer-variance=0.2 \
  --output-dir="$OUT_DIR" \
  --resume

python3 scripts/summarize_results.py "$OUT_DIR"
