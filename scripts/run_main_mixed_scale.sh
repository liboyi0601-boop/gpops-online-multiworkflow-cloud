#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

scripts/build.sh

java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
  --seeds=311,313,317,331,337,353,359,367,373,379 \
  --scales=30,50,100,200,500,1000 \
  --methods=nosf,rmws,gpops,smwdsa \
  --output-dir=results/main_mixed_scale

python3 scripts/summarize_results.py results/main_mixed_scale
