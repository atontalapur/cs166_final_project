#!/usr/bin/env bash
# Runs the eight Phase 1 queries (sql/queries.sql) in psql.
#   scripts/run_queries.sh [today] [month_start] [job]
#   scripts/run_queries.sh                          # 2026-11-18, October 2026, job 25 (matches the write-up)
#   scripts/run_queries.sh 2026-12-01 2026-11-01 26
set -euo pipefail
cd "$(dirname "$0")/.."
psql -d "${DB_NAME:-toolcrib}" \
     -v today="${1:-2026-11-18}" -v month_start="${2:-2026-10-01}" -v job="${3:-25}" \
     -f sql/queries.sql
