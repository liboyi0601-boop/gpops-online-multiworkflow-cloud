#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

echo "Sensitivity runner placeholder: gamma/alpha/beta/lambda sweeps are documented for the paper artifact roadmap."
echo "Use scripts/run_main_mixed_scale.sh for the current reproducible main experiment."
