#!/usr/bin/env bash
# Runs the 20 business rule checks (sql/rule_checks.sql). Every row should say PASS.
# Run it after a demo to show the app kept every rule.
set -euo pipefail
cd "$(dirname "$0")/.."
psql -d "${DB_NAME:-toolcrib}" -f sql/rule_checks.sql
