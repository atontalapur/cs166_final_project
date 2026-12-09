@echo off
rem Builds the app if needed and starts it.
rem Connection settings: PGHOST, PGPORT, PGUSER, PGPASSWORD, DB_NAME (same names psql uses).
rem If PGPASSWORD is not set, the app uses the PASSWORD constant at the top of ToolCribApp.java.
cd /d "%~dp0.."
if not exist out\ToolCribApp.class call scripts\build.bat || exit /b 1
if "%PGHOST%"=="" (set H=localhost) else (set H=%PGHOST%)
if "%PGPORT%"=="" (set P=5432) else (set P=%PGPORT%)
if "%PGUSER%"=="" (set U=postgres) else (set U=%PGUSER%)
if "%DB_NAME%"=="" (set D=toolcrib) else (set D=%DB_NAME%)
if defined PGPASSWORD (
  java -Ddb.url=jdbc:postgresql://%H%:%P%/%D% -Ddb.user=%U% -Ddb.password=%PGPASSWORD% -cp out;lib\postgresql-42.7.2.jar ToolCribApp
) else (
  java -Ddb.url=jdbc:postgresql://%H%:%P%/%D% -Ddb.user=%U% -cp out;lib\postgresql-42.7.2.jar ToolCribApp
)
