#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

mkdir -p build/classes
find src/main/java -name '*.java' | sort > build/sources.list

javac -encoding UTF-8 -source 8 -target 8 \
  -cp "lib/*" \
  -d build/classes \
  @build/sources.list

echo "Build completed: $ROOT_DIR/build/classes"
