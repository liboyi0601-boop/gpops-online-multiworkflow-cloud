#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

ROOT_OUT="${1:-results/paper_arrival_sensitivity}"
METHODS="NOSF,RMWS-style,GPOPS"
MAIN_ANCHOR_DIR="${PAPER_MAIN_ANCHOR_DIR:-results/paper_main_rmws_scale_mixed}"

scripts/build.sh

for lambda in 0.05 0.10 0.20 0.40 0.80; do
  OUT_DIR="$ROOT_OUT/lambda-$lambda"
  if [[ "$lambda" == "0.20" ]]; then
    mkdir -p "$OUT_DIR"
    cat > "$OUT_DIR/reuse_note.json" <<EOF
{
  "status": "anchor-reused-from-main-mixed",
  "axis": "arrivalLambda",
  "parameterValue": "$lambda",
  "anchorDir": "$MAIN_ANCHOR_DIR",
  "anchorLongCsv": "$MAIN_ANCHOR_DIR/algorithm44_long.csv",
  "reason": "This common default arrival rate is already covered by the paper main RMWS-scale mixed experiment.",
  "performanceClaim": false
}
EOF
    cat > "$OUT_DIR/summary.md" <<EOF
# Arrival Sensitivity Anchor Reused

- arrivalLambda: $lambda
- anchor: \`$MAIN_ANCHOR_DIR/algorithm44_long.csv\`
- No runner was executed for this anchor point.
- performanceClaim=false
EOF
    echo "Arrival sensitivity anchor reused: lambda=$lambda from $MAIN_ANCHOR_DIR"
    continue
  fi
  java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
    --seeds=311,313,317,331,337 \
    --scales=200,500 \
    --methods="$METHODS" \
    --arrival-lambda="$lambda" \
    --deadline-factor=4.0 \
    --execution-variance=0.2 \
    --transfer-variance=0.2 \
    --output-dir="$OUT_DIR" \
    --resume
  python3 scripts/summarize_results.py "$OUT_DIR"
done
