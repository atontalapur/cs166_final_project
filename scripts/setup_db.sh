#!/usr/bin/env bash
# Creates (or resets) the toolcrib database: drops it, loads schema.sql, data.sql and
# indexes.sql, prints the row counts, and runs the 20 business rule checks.
#
# Uses the standard psql settings from the environment: PGHOST, PGPORT, PGUSER, PGPASSWORD.
# DB_NAME picks the database name (default: toolcrib).
#   scripts/setup_db.sh
#   PGUSER=postgres PGPASSWORD=secret scripts/setup_db.sh
set -euo pipefail
cd "$(dirname "$0")/.."
DB_NAME="${DB_NAME:-toolcrib}"

echo "Recreating database $DB_NAME ..."
dropdb --if-exists "$DB_NAME"
createdb "$DB_NAME"
psql -q -v ON_ERROR_STOP=1 -d "$DB_NAME" -f sql/schema.sql
psql -q -v ON_ERROR_STOP=1 -d "$DB_NAME" -f sql/data.sql > /dev/null
psql -q -v ON_ERROR_STOP=1 -d "$DB_NAME" -f sql/indexes.sql

echo "Rows loaded:"
psql -d "$DB_NAME" -c "
  SELECT 'employee' AS relation, COUNT(*) AS rows FROM employee UNION ALL
  SELECT 'certification', COUNT(*) FROM certification UNION ALL
  SELECT 'tool_type', COUNT(*) FROM tool_type UNION ALL
  SELECT 'tool_item', COUNT(*) FROM tool_item UNION ALL
  SELECT 'location', COUNT(*) FROM location UNION ALL
  SELECT 'supplier', COUNT(*) FROM supplier UNION ALL
  SELECT 'job', COUNT(*) FROM job UNION ALL
  SELECT 'checkout', COUNT(*) FROM checkout UNION ALL
  SELECT 'maintenance_record', COUNT(*) FROM maintenance_record UNION ALL
  SELECT 'employee_cert', COUNT(*) FROM employee_cert UNION ALL
  SELECT 'tooltype_cert', COUNT(*) FROM tooltype_cert UNION ALL
  SELECT 'job_tooltype', COUNT(*) FROM job_tooltype UNION ALL
  SELECT 'job_assignment', COUNT(*) FROM job_assignment"

echo "Business rule checks:"
psql -d "$DB_NAME" -f sql/rule_checks.sql
