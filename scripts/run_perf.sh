#!/usr/bin/env bash
# Performance test for sql/indexes.sql. Builds a scratch database (toolcrib_perf) that
# repeats the sample data COPIES times, times Q1-Q8 (queries.sql) and the app's lookups
# A1-A7 (perf_app_queries.sql) with EXPLAIN ANALYZE, adds the indexes, and times them again.
# The real toolcrib database is not touched; the scratch one is dropped at the end.
#
#   scripts/run_perf.sh          100 copies (323,200 checkouts). The 3 runs without indexes
#                                take about 13 minutes: three screens of the app run a
#                                subquery per row that reads the whole checkout table.
#   scripts/run_perf.sh 1        the sample data as it is
#   RUNS=5 scripts/run_perf.sh   run each query 5 times instead of 3 (the median is kept)
#
# Writes results/perf/summary_xCOPIES.txt (the timing table) and plans_before_xCOPIES.txt /
# plans_after_xCOPIES.txt (the full EXPLAIN ANALYZE output of the last run).
set -euo pipefail
cd "$(dirname "$0")/.."
COPIES="${1:-100}"
RUNS="${RUNS:-3}"
DB="${DB_NAME:-toolcrib}_perf"
OUT=results/perf
TMP="$(mktemp -d)"
VARS=(-v today=2026-11-18 -v month_start=2026-10-01 -v job=25 -v tag=T-00054 -v emp=24 -v term=drill)
PSQL=(psql -X -q -v ON_ERROR_STOP=1 -d "$DB")
trap 'rm -rf "$TMP"; dropdb --if-exists "$DB"' EXIT
mkdir -p "$OUT"

echo "Building $DB with $COPIES cop$([ "$COPIES" = 1 ] && echo y || echo ies) of the sample data ..."
dropdb --if-exists "$DB"
createdb "$DB"
"${PSQL[@]}" -f sql/schema.sql
"${PSQL[@]}" -f sql/data.sql > /dev/null
if [ "$COPIES" -gt 1 ]; then
  "${PSQL[@]}" -v copies="$COPIES" -f sql/perf_scale.sql
else
  "${PSQL[@]}" -c 'VACUUM ANALYZE'
fi

# The queries as the app runs them, each with EXPLAIN ANALYZE in front. Every top-level
# SELECT in both files starts at the beginning of a line; subqueries are indented.
sed 's/^SELECT /EXPLAIN (ANALYZE, BUFFERS) SELECT /' sql/queries.sql sql/perf_app_queries.sql > "$TMP/explain.sql"

# Runs every query RUNS times; writes "key time_ms title" lines to $TMP/times_$1
# and keeps the plans of the last run.
timed_pass() {
  : > "$TMP/times_$1"
  for r in $(seq "$RUNS"); do
    echo "  $1 indexes, run $r of $RUNS"
    "${PSQL[@]}" "${VARS[@]}" -f "$TMP/explain.sql" > "$TMP/run.txt"
    awk '/^[QA][0-9]\. / { key = substr($1, 1, 2); title = substr($0, 5) }
         /Execution Time:/ { print key, $3, title }' "$TMP/run.txt" >> "$TMP/times_$1"
  done
  cp "$TMP/run.txt" "$OUT/plans_$1_x$COPIES.txt"
}

echo "Timing without indexes ..."
timed_pass before
echo "Adding indexes ..."
"${PSQL[@]}" -f sql/indexes.sql
echo "Timing with indexes ..."
timed_pass after

{
  echo "Tool Crib query times, without and with sql/indexes.sql"
  echo "Data: $COPIES cop$([ "$COPIES" = 1 ] && echo y || echo ies) of the sample data. Median of $RUNS runs of EXPLAIN ANALYZE (execution time, ms)."
  echo "Parameters: today 2026-11-18, Q4 October 2026, Q5 job 25, A1/A2/A4 tool T-00054, A3 employee 24, A5 search 'drill'."
  "${PSQL[@]}" -At -c "SELECT version()"
  echo
  "${PSQL[@]}" -c "
    SELECT 'checkout' AS table_name, COUNT(*) AS rows FROM checkout UNION ALL
    SELECT 'maintenance_record', COUNT(*) FROM maintenance_record UNION ALL
    SELECT 'tool_item', COUNT(*) FROM tool_item UNION ALL
    SELECT 'employee', COUNT(*) FROM employee UNION ALL
    SELECT 'employee_cert', COUNT(*) FROM employee_cert UNION ALL
    SELECT 'job_assignment', COUNT(*) FROM job_assignment UNION ALL
    SELECT 'job', COUNT(*) FROM job"
  "${PSQL[@]}" -c "
    SELECT indexrelname AS index_name, relname AS table_name,
           pg_size_pretty(pg_relation_size(indexrelid)) AS size
    FROM pg_stat_user_indexes
    WHERE indexrelname NOT LIKE '%key'
    ORDER BY relname, indexrelname"
  # Which of the new indexes (names ending in _idx) each query's plan uses, after indexing.
  awk '/^[QA][0-9]\. / { key = substr($1, 1, 2); used[key] = "" }
       match($0, /[a-z_]+_idx/) { i = substr($0, RSTART, RLENGTH)
                                  if (index(" " used[key] " ", " " i " ") == 0) used[key] = used[key] " " i }
       END { for (k in used) print k, (used[k] == "" ? "none (same plan)" : substr(used[k], 2)) }' \
    "$OUT/plans_after_x$COPIES.txt" > "$TMP/used"
  echo
  # Median per query, in the order the queries ran, before vs after, and the indexes used.
  awk '
    function median(list,   v, n, i, j, t) {
      n = split(list, v, " ")
      for (i = 2; i <= n; i++) for (j = i; j > 1 && v[j-1] + 0 > v[j] + 0; j--) { t = v[j]; v[j] = v[j-1]; v[j-1] = t }
      return v[int((n + 1) / 2)]
    }
    FILENAME ~ /used$/ { k = $1; $1 = ""; used[k] = substr($0, 2); next }
    { key = $1; t = $2; title = $0; sub(/^[^ ]+ [^ ]+ /, "", title) }
    FILENAME ~ /before$/ { if (!(key in b)) { order[++n] = key; name[key] = title }; b[key] = b[key] " " t; next }
    { a[key] = a[key] " " t }
    END {
      printf "%-4s %-70s %12s %12s %9s   %s\n", "", "Query", "Before (ms)", "After (ms)", "Speedup", "New indexes in the plan"
      for (i = 1; i <= n; i++) {
        k = order[i]; mb = median(b[k]); ma = median(a[k])
        printf "%-4s %-70s %12.2f %12.2f %8.1fx   %s\n", k, substr(name[k], 1, 70), mb, ma, mb / ma, used[k]
      }
    }' "$TMP/used" "$TMP/times_before" "$TMP/times_after"
} > "$OUT/summary_x$COPIES.txt"

cat "$OUT/summary_x$COPIES.txt"
echo
echo "Saved $OUT/summary_x$COPIES.txt, plans_before_x$COPIES.txt, plans_after_x$COPIES.txt"
