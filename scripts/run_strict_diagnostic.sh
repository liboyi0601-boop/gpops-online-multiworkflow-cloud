#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

OUT_DIR="${1:-results/paper_strict_diagnostic}"
SCALES="${PAPER_STRICT_SCALES:-100,200}"
SEEDS="${PAPER_SEEDS:-311,313,317,331,337}"
TIMEOUT_SECONDS="${PAPER_STRICT_ROW_TIMEOUT_SECONDS:-1800}"

scripts/build.sh

mkdir -p "$OUT_DIR"
BLOCKERS="$OUT_DIR/runtime_blockers.csv"
if [[ ! -f "$BLOCKERS" ]]; then
  echo "methodKey,scale,seed,status,elapsedMs,blockerReason" > "$BLOCKERS"
fi

run_with_timeout() {
  local timeout_seconds="$1"
  shift
  "$@" &
  local pid="$!"
  local start
  start="$(date +%s)"
  while kill -0 "$pid" 2>/dev/null; do
    local now
    now="$(date +%s)"
    if (( now - start >= timeout_seconds )); then
      kill -TERM "$pid" 2>/dev/null || true
      sleep 5
      kill -KILL "$pid" 2>/dev/null || true
      wait "$pid" 2>/dev/null || true
      return 124
    fi
    sleep 5
  done
  wait "$pid"
}

run_one() {
  local method="$1"
  local scale="$2"
  local seed="$3"
  java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
    --seeds="$seed" \
    --scales="$scale" \
    --methods="$method" \
    --arrival-lambda=0.2 \
    --deadline-factor=4.0 \
    --execution-variance=0.2 \
    --transfer-variance=0.2 \
    --output-dir="$OUT_DIR" \
    --resume
}

IFS=',' read -r -a scale_values <<< "$SCALES"
IFS=',' read -r -a seed_values <<< "$SEEDS"

for scale in "${scale_values[@]}"; do
  for seed in "${seed_values[@]}"; do
    run_one NOSF "$scale" "$seed"
    run_one GPOPS "$scale" "$seed"
    start_ms="$(python3 - <<'PY'
import time
print(int(time.time() * 1000))
PY
)"
    if ! run_with_timeout "$TIMEOUT_SECONDS" run_one GPOPS-strict "$scale" "$seed"; then
      end_ms="$(python3 - <<'PY'
import time
print(int(time.time() * 1000))
PY
)"
      elapsed_ms=$((end_ms - start_ms))
      echo "global-potential-strict,$scale,$seed,TIMEOUT,$elapsed_ms,strict-runtime-prohibitive" >> "$BLOCKERS"
      echo "Strict diagnostic timeout: seed=$seed scale=$scale elapsedMs=$elapsed_ms"
    fi
  done
done

python3 scripts/summarize_results.py "$OUT_DIR"
python3 scripts/summarize_paper_results.py --strict-diagnostic "$OUT_DIR" --output "$OUT_DIR/tables"
