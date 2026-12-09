@echo off
rem Compiles the app into out\. Needs Java 11 or newer.
cd /d "%~dp0.."
if not exist out mkdir out
javac -d out -cp lib\postgresql-42.7.2.jar src\CribService.java src\ToolCribApp.java || exit /b 1
echo Built into out\. Start the app with scripts\run.bat
