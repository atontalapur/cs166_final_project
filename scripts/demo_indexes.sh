#!/usr/bin/env bash
# Live index demo. Runs a few queries on the sample data repeated 100 times, without and with
# the indexes from sql/indexes.sql, and prints the median of 3 runs of each. The indexes are
# dropped inside a transaction that is rolled back, so they are still there afterwards and
# the script can be run again.
#
# The first run builds the scratch database toolcrib_x100 and keeps it, so later runs only
# time the queries. The real toolcrib database is not touched.
#
#   scripts/demo_indexes.sh            A1 (is this tool out?), Q1 (tools out now), Q8 (can issue now)
#   scripts/demo_indexes.sh Q2 A4      any of Q1-Q8 (queries.sql) or A1-A7 (perf_app_queries.sql)
#   scripts/demo_indexes.sh --clean    drop toolcrib_x100
#   RUNS=1 scripts/demo_indexes.sh     one run of each instead of 3
#
# A5, A6 and A7 take one to two minutes each without the indexes.
set -euo pipefail
cd "$(dirname "$0")/.."
DB="${DB_NAME:-toolcrib}_x100"
RUNS="${RUNS:-3}"
PSQL=(psql -X -q -v ON_ERROR_STOP=1 -d "$DB")
VARS=(-v today=2026-11-18 -v month_start=2026-10-01 -v job=25 -v tag=T-00054 -v emp=24 -v term=drill)
SOURCES=(sql/queries.sql sql/perf_app_queries.sql)

if [ "${1:-}" = --clean ]; then
  dropdb --if-exists "$DB"
  exit
fi

if ! psql -X -At -d postgres -c "SELECT 1 FROM pg_database WHERE datname = '$DB'" | grep -q 1; then
  echo "Building $DB, the sample data repeated 100 times (only the first time) ..."
  trap 'dropdb --if-exists "$DB"' EXIT    # no half-built database if this fails
  createdb "$DB"
  "${PSQL[@]}" -f sql/schema.sql
  "${PSQL[@]}" -f sql/data.sql > /dev/null
  "${PSQL[@]}" -v copies=100 -f sql/perf_scale.sql
  "${PSQL[@]}" -f sql/indexes.sql
  trap - EXIT
fi

# The seven index names, read from sql/indexes.sql.
INDEXES="$(sed -n 's/^CREATE INDEX IF NOT EXISTS \([a-z_]*\) .*/\1/p' sql/indexes.sql | paste -sd, -)"

# The title of query $1, from its \echo line.
title() {
  awk -v key="$1" -v q="'" '
    index($0, "\\echo " q key ". ") == 1 {
      t = substr($0, 8, length($0) - 8); gsub(q q, q, t); print t; exit
    }' "${SOURCES[@]}"
}

# The statement of query $1: the lines after its \echo, up to the first one ending in ";".
statement() {
  awk -v key="$1" -v q="'" '
    index($0, "\\echo " q key ". ") == 1 { on = 1; next }
    on { print; if ($0 ~ /;[[:space:]]*$/) exit }' "${SOURCES[@]}"
}

# RUNS x EXPLAIN ANALYZE of statement $2 in one session; with $1 = without, the indexes are
# dropped first.
explain() {
  {
    [ "$1" = with ] || printf 'BEGIN;\nDROP INDEX %s;\n' "$INDEXES"
    for _ in $(seq "$RUNS"); do printf 'EXPLAIN ANALYZE %s\n' "$2"; done
    [ "$1" = with ] || printf 'ROLLBACK;\n'
  } | "${PSQL[@]}" "${VARS[@]}" -f -
}

# The median execution time of the runs.
ms() {
  sed -n 's/.*Execution Time: \([0-9.]*\) ms.*/\1/p' | sort -n | awk '{ t[NR] = $1 } END { print t[int((NR + 1) / 2)] }'
}

# Which of the seven indexes a plan uses.
used() {
  grep -oE 'Scan (using|on) [a-z_]+' | awk '{ print $3 }' | grep -xE "${INDEXES//,/|}" | sort -u | paste -sd, - | sed 's/,/, /g'
}

"${PSQL[@]}" -At -F ' ' -c "
  SELECT to_char(COUNT(*), 'FM999,999') || ' checkouts,' FROM checkout UNION ALL
  SELECT to_char(COUNT(*), 'FM999,999') || ' tools,' FROM tool_item UNION ALL
  SELECT to_char(COUNT(*), 'FM999,999') || ' employees (the sample data x100)' FROM employee" | paste -sd' ' -
echo "Median of $RUNS run$([ "$RUNS" = 1 ] || echo s) of EXPLAIN ANALYZE, execution time."

[ $# -gt 0 ] || set -- A1 Q1 Q8
for k in "$@"; do
  sql="$(statement "$k")"
  if [ -z "$sql" ]; then echo "No query $k. Use Q1-Q8 or A1-A7." >&2; exit 1; fi
  echo
  title "$k"
  before="$(explain without "$sql" | ms)"
  printf '  without indexes  %10.2f ms\n' "$before"
  plan="$(explain with "$sql")"
  after="$(ms <<< "$plan")"
  idx="$(used <<< "$plan" || true)"
  printf '  with indexes     %10.2f ms   %s, using %s\n' "$after" \
    "$(awk -v b="$before" -v a="$after" 'BEGIN { r = b / a
       if (r >= 2) printf "%.0fx faster", r; else if (r >= 1.2) printf "%.1fx faster", r; else print "no faster" }')" \
    "${idx:-none of the new indexes}"
done
