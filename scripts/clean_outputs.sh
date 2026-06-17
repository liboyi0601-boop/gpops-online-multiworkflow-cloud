#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

rm -rf build outputs results/main_mixed_scale results/tmp experiment-results
echo "Cleaned generated build and experiment outputs."
