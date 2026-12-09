#!/usr/bin/env bash
# Regenerates everything in results/: one CSV per query, plus text copies of the
# query output, the rule checks and the test run. Uses a freshly loaded database.
#   scripts/export_results.sh [today] [month_start] [job]
set -euo pipefail
cd "$(dirname "$0")/.."
DB="${DB_NAME:-toolcrib}"
TODAY="${1:-2026-11-18}"; MONTH="${2:-2026-10-01}"; JOB="${3:-25}"
VARS=(-v today="$TODAY" -v month_start="$MONTH" -v job="$JOB")
mkdir -p results

# One CSV per query: run queries.sql in CSV mode and split the output at each "Qn." heading.
psql -q -d "$DB" --csv "${VARS[@]}" -f sql/queries.sql | awk '
  /^Q[1-8]\./ { n = substr($0, 2, 1); file = "results/" names[n]; next }
  BEGIN { names[1]="q1_tools_out_now.csv"; names[2]="q2_overdue_checkouts.csv";
          names[3]="q3_checkouts_per_employee_90_days.csv"; names[4]="q4_top10_tool_types_month.csv";
          names[5]="q5_certified_for_job.csv"; names[6]="q6_unused_180_days.csv";
          names[7]="q7_calibration_due.csv"; names[8]="q8_available_tool_types.csv" }
  NF && file { gsub(/ +,/, ","); sub(/ +$/, ""); print > file }   # drop CHAR(n) padding'

{ echo "Tool Crib queries as of $TODAY (Q4 month starting $MONTH, Q5 job $JOB)"
  psql -d "$DB" "${VARS[@]}" -f sql/queries.sql; } > results/queries_output.txt
psql -d "$DB" -f sql/rule_checks.sql > results/rule_checks.txt
scripts/run_tests.sh > results/test_output.txt 2>&1 || true

ls -1 results
