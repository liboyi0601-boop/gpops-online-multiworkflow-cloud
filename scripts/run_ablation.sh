#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

echo "Ablation runner placeholder: GPOPS ablation variants are documented but not yet wired into the clean runner."
echo "Use scripts/run_main_mixed_scale.sh for the current reproducible main experiment."
