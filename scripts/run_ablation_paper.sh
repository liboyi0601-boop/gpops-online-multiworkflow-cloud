#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

OUT_DIR="${1:-results/paper_ablation}"
SCALES="${PAPER_ABLATION_SCALES:-200,1000}"
METHODS="${PAPER_ABLATION_METHODS:-NOSF,GPOPS,GPOPS-without-committed-cost,GPOPS-without-positive-risk,GPOPS-without-successor-critical-path,GPOPS-without-resource-opportunity-cost,GPOPS-without-paid-residual-reuse}"

scripts/build.sh

java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
  --seeds=311,313,317,331,337 \
  --scales="$SCALES" \
  --methods="$METHODS" \
  --arrival-lambda=0.2 \
  --deadline-factor=4.0 \
  --execution-variance=0.2 \
  --transfer-variance=0.2 \
  --output-dir="$OUT_DIR" \
  --resume

python3 scripts/summarize_results.py "$OUT_DIR"
python3 scripts/summarize_paper_results.py --ablation "$OUT_DIR" --output results/paper_tables

cat >> "$OUT_DIR/algorithm44_summary.md" <<'EOF'

## Strict Diagnostic Boundary

`global-potential-strict` is a conservative diagnostic variant. It is not the
proposed paper method and is excluded from `component_ablation_summary.csv`.
Its runtime overhead at large scale supports the use of Pareto-style GPOPS as
the main algorithm.
EOF
