#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

SEEDS="311,313,317,331,337,353,359,367,373,379,383,389,397,401,409,419,421,431,433,439,443,449,457,461,463,467,479,487,491,499"
METHODS="NOSF,RMWS-style,GPOPS"

scripts/build.sh

java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
  --template-filter=small-medium \
  --seeds="$SEEDS" \
  --scales=1000 \
  --methods="$METHODS" \
  --arrival-lambda=0.01 \
  --deadline-factor=2.0 \
  --execution-variance=0.2 \
  --transfer-variance=0.2 \
  --output-dir=results/paper_nosf_style_medium1000 \
  --resume
python3 scripts/summarize_results.py results/paper_nosf_style_medium1000

java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
  --template-filter=large \
  --seeds="$SEEDS" \
  --scales=200 \
  --methods="$METHODS" \
  --arrival-lambda=0.01 \
  --deadline-factor=2.0 \
  --execution-variance=0.2 \
  --transfer-variance=0.2 \
  --output-dir=results/paper_nosf_style_large200 \
  --resume
python3 scripts/summarize_results.py results/paper_nosf_style_large200
