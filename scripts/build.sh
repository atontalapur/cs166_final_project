#!/usr/bin/env bash
# Compiles the app into out/. Needs Java 11 or newer.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p out
javac -d out -cp lib/postgresql-42.7.2.jar src/CribService.java src/ToolCribApp.java
echo "Built into out/. Start the app with scripts/run.sh"
