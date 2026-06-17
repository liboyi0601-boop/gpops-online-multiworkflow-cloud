#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

ROOT_OUT="${1:-results/sensitivity}"
COMMON_ARGS=(--seeds=311,317 --scales=100 --methods=NOSF,RMWS-style,GPOPS)

scripts/build.sh

for gamma in 2.0 4.0 6.0; do
  OUT_DIR="$ROOT_OUT/deadline-gamma-$gamma"
  java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
    "${COMMON_ARGS[@]}" \
    --deadline-factor="$gamma" \
    --output-dir="$OUT_DIR"
  python3 scripts/summarize_results.py "$OUT_DIR"
done

for alpha in 0.1 0.2 0.4; do
  OUT_DIR="$ROOT_OUT/execution-alpha-$alpha"
  java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
    "${COMMON_ARGS[@]}" \
    --execution-variance="$alpha" \
    --output-dir="$OUT_DIR"
  python3 scripts/summarize_results.py "$OUT_DIR"
done

for beta in 0.0 0.2 0.4; do
  OUT_DIR="$ROOT_OUT/transfer-beta-$beta"
  java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
    "${COMMON_ARGS[@]}" \
    --transfer-variance="$beta" \
    --output-dir="$OUT_DIR"
  python3 scripts/summarize_results.py "$OUT_DIR"
done

for lambda in 0.1 0.2 0.4; do
  OUT_DIR="$ROOT_OUT/arrival-lambda-$lambda"
  java -cp "build/classes:lib/*" main.Algorithm44PaperScaleMixedMainRunner \
    "${COMMON_ARGS[@]}" \
    --arrival-lambda="$lambda" \
    --output-dir="$OUT_DIR"
  python3 scripts/summarize_results.py "$OUT_DIR"
done
