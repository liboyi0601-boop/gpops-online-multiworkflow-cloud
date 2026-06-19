#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

ROOT_OUT="${1:-results/paper_family_stress}"
METHODS="NOSF,RMWS-style,GPOPS"

scripts/build.sh

for family in cybershake montage inspiral sipht epigenomics; do
  OUT_DIR="$ROOT_OUT/$family"
  java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
    --template-family="$family" \
    --seeds=311,313,317,331,337 \
    --scales=100,500 \
    --methods="$METHODS" \
    --arrival-lambda=0.2 \
    --deadline-factor=4.0 \
    --execution-variance=0.2 \
    --transfer-variance=0.2 \
    --output-dir="$OUT_DIR" \
    --resume
  python3 scripts/summarize_results.py "$OUT_DIR"
done
