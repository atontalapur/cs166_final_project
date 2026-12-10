@echo off
rem Creates (or resets) the toolcrib database, adds the indexes and runs the rule checks.
rem Set PGUSER / PGPASSWORD first if needed, e.g.:  set PGPASSWORD=secret
cd /d "%~dp0.."
if "%DB_NAME%"=="" set DB_NAME=toolcrib
dropdb --if-exists %DB_NAME%
createdb %DB_NAME% || exit /b 1
psql -q -v ON_ERROR_STOP=1 -d %DB_NAME% -f sql\schema.sql || exit /b 1
psql -q -v ON_ERROR_STOP=1 -d %DB_NAME% -f sql\data.sql > nul || exit /b 1
psql -q -v ON_ERROR_STOP=1 -d %DB_NAME% -f sql\indexes.sql || exit /b 1
psql -d %DB_NAME% -f sql\rule_checks.sql
