#!/usr/bin/env bash
# Builds the app if needed and starts it.
#
# Connection settings come from the environment (same names psql uses):
#   PGHOST (localhost), PGPORT (5432), PGUSER (postgres), PGPASSWORD, DB_NAME (toolcrib)
#   PGPASSWORD=secret scripts/run.sh
# If PGPASSWORD is not set, the app uses the PASSWORD constant at the top of ToolCribApp.java.
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f out/ToolCribApp.class ] || scripts/build.sh

URL="jdbc:postgresql://${PGHOST:-localhost}:${PGPORT:-5432}/${DB_NAME:-toolcrib}"
ARGS=(-Ddb.url="$URL" -Ddb.user="${PGUSER:-postgres}")
if [ -n "${PGPASSWORD+set}" ]; then ARGS+=(-Ddb.password="$PGPASSWORD"); fi

exec java "${ARGS[@]}" -cp out:lib/postgresql-42.7.2.jar ToolCribApp
