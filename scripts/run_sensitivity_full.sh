#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

MODE="${1:-all}"
ROOT_OUT="${PAPER_SENSITIVITY_OUT:-results/paper_sensitivity_full}"
MAIN_ANCHOR_DIR="${PAPER_MAIN_ANCHOR_DIR:-results/paper_main_rmws_scale_mixed}"
case "$MODE" in
  all|alpha|beta|gamma)
    ;;
  results/*|outputs/*|/*)
    ROOT_OUT="$MODE"
    MODE="${2:-all}"
    ;;
  *)
    echo "usage: $0 [all|alpha|beta|gamma] [set PAPER_SENSITIVITY_OUT=/path if needed]" >&2
    exit 2
    ;;
esac
SEEDS="${PAPER_SEEDS:-311,313,317,331,337}"
COMMON_ARGS=(--seeds="$SEEDS" --scales=200,1000 --methods=NOSF,RMWS-style,GPOPS --arrival-lambda=0.2)

scripts/build.sh

run_or_block() {
  local axis="$1"
  local value="$2"
  local out_dir="$3"
  shift 3
  mkdir -p "$out_dir"
  local start_ms
  start_ms="$(python3 - <<'PY'
import time
print(int(time.time() * 1000))
PY
)"
  set +e
  "$@" 2>&1 | tee "$out_dir/run.log"
  local status=${PIPESTATUS[0]}
  set -e
  local end_ms elapsed_ms
  end_ms="$(python3 - <<'PY'
import time
print(int(time.time() * 1000))
PY
)"
  elapsed_ms=$((end_ms - start_ms))
  if [[ "$status" -ne 0 ]]; then
    {
      echo "axis,parameterValue,status,elapsedMs,blockerReason"
      echo "$axis,$value,FAILED,$elapsed_ms,runner-failed-see-run-log"
    } > "$out_dir/sensitivity_blockers.csv"
    cat > "$out_dir/algorithm44_summary.json" <<EOF
{
  "status": "sensitivity-parameter-blocked",
  "axis": "$axis",
  "parameterValue": "$value",
  "elapsedMs": $elapsed_ms,
  "blockerReason": "runner-failed-see-run-log",
  "performanceClaim": false
}
EOF
    cat > "$out_dir/algorithm44_summary.md" <<EOF
# Sensitivity Parameter Blocked

- axis: $axis
- parameterValue: $value
- elapsedMs: $elapsed_ms
- blockerReason: runner-failed-see-run-log
- performanceClaim=false
EOF
    echo "Sensitivity blocked: axis=$axis value=$value status=$status; continuing"
    return 0
  fi
  python3 scripts/summarize_results.py "$out_dir"
}

write_anchor_note() {
  local axis="$1"
  local value="$2"
  local out_dir="$3"
  mkdir -p "$out_dir"
  cat > "$out_dir/reuse_note.json" <<EOF
{
  "status": "anchor-reused-from-main-mixed",
  "axis": "$axis",
  "parameterValue": "$value",
  "anchorDir": "$MAIN_ANCHOR_DIR",
  "anchorLongCsv": "$MAIN_ANCHOR_DIR/algorithm44_long.csv",
  "reason": "This common default parameter is already covered by the paper main RMWS-scale mixed experiment.",
  "performanceClaim": false
}
EOF
  cat > "$out_dir/summary.md" <<EOF
# Sensitivity Anchor Reused

- axis: $axis
- parameterValue: $value
- anchor: \`$MAIN_ANCHOR_DIR/algorithm44_long.csv\`
- No runner was executed for this anchor point.
- performanceClaim=false
EOF
  echo "Sensitivity anchor reused: axis=$axis value=$value from $MAIN_ANCHOR_DIR"
}

if [[ "$MODE" == "all" || "$MODE" == "alpha" ]]; then
  for alpha in 0.10 0.15 0.20 0.25 0.30 0.35 0.40 0.45 0.50; do
    OUT_DIR="$ROOT_OUT/alpha/alpha-$alpha"
    if [[ "$alpha" == "0.20" ]]; then
      write_anchor_note alpha "$alpha" "$OUT_DIR"
      continue
    fi
    run_or_block alpha "$alpha" "$OUT_DIR" \
      java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
      "${COMMON_ARGS[@]}" \
      --deadline-factor=4.0 \
      --execution-variance="$alpha" \
      --transfer-variance=0.2 \
      --output-dir="$OUT_DIR" \
      --resume
  done
fi

if [[ "$MODE" == "all" || "$MODE" == "beta" ]]; then
  for beta in 0.10 0.15 0.20 0.25 0.30 0.35 0.40 0.45 0.50; do
    OUT_DIR="$ROOT_OUT/beta/beta-$beta"
    if [[ "$beta" == "0.20" ]]; then
      write_anchor_note beta "$beta" "$OUT_DIR"
      continue
    fi
    run_or_block beta "$beta" "$OUT_DIR" \
      java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
      "${COMMON_ARGS[@]}" \
      --deadline-factor=4.0 \
      --execution-variance=0.2 \
      --transfer-variance="$beta" \
      --output-dir="$OUT_DIR" \
      --resume
  done
fi

if [[ "$MODE" == "all" || "$MODE" == "gamma" ]]; then
  for gamma in 1 2 3 4 5 6 7 8; do
    OUT_DIR="$ROOT_OUT/gamma/gamma-$gamma"
    if [[ "$gamma" == "4" ]]; then
      write_anchor_note gamma "$gamma" "$OUT_DIR"
      continue
    fi
    run_or_block gamma "$gamma" "$OUT_DIR" \
      java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
      "${COMMON_ARGS[@]}" \
      --deadline-factor="$gamma" \
      --execution-variance=0.2 \
      --transfer-variance=0.2 \
      --output-dir="$OUT_DIR" \
      --resume
  done
fi
