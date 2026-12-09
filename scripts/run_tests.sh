#!/usr/bin/env bash
# Runs the automated tests (tests/RuleTests.java) on a scratch copy of the database,
# so the real toolcrib database is not changed. Load it first with scripts/setup_db.sh.
# Close the app and any psql session on toolcrib first: PostgreSQL can't copy a database in use.
set -euo pipefail
cd "$(dirname "$0")/.."
SRC_DB="${DB_NAME:-toolcrib}"
TEST_DB="${SRC_DB}_test"

dropdb --if-exists "$TEST_DB"
createdb -T "$SRC_DB" "$TEST_DB"
trap 'dropdb --if-exists "$TEST_DB"' EXIT

mkdir -p out-tests
javac -d out-tests -cp lib/postgresql-42.7.2.jar src/CribService.java tests/RuleTests.java

URL="jdbc:postgresql://${PGHOST:-localhost}:${PGPORT:-5432}/$TEST_DB"
java -cp out-tests:lib/postgresql-42.7.2.jar RuleTests "$URL" "${PGUSER:-postgres}" "${PGPASSWORD:-}"
