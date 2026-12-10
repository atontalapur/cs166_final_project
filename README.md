# Tool Crib Manager: CS 166 Phase 2

A Java Swing + JDBC app for the Phase 1 tool crib database. It enforces business rules 1-14 before every write. It follows the same pattern as the IMDb Explorer sample.

## What's in this folder

```
<project folder>/
|-- src/
|   |-- ToolCribApp.java      GUI: sign in as an employee, role-based tabs
|   `-- CribService.java      all SQL; every write is one transaction that checks the rules first
|-- sql/
|   |-- schema.sql            the 13 tables (from Phase 1, unchanged)
|   |-- data.sql              4,172 sample rows (from Phase 1, unchanged)
|   |-- indexes.sql           7 secondary indexes, each with the queries it serves
|   |-- queries.sql           Q1-Q8, with today / month / job as psql variables
|   |-- rule_checks.sql       checks C01-C20; every row should say PASS
|   |-- perf_scale.sql        repeats the sample data 100 times in a scratch database, for the performance test
|   `-- perf_app_queries.sql  A1-A7: lookups the app's screens run, timed along with Q1-Q8
|-- scripts/
|   |-- setup_db.sh / .bat    create or reset the database, load it, add the indexes, run the checks
|   |-- build.sh / .bat       compile into out/
|   |-- run.sh / .bat         build if needed and start the app
|   |-- run_queries.sh        run Q1-Q8 in psql
|   |-- run_checks.sh         run C01-C20 in psql
|   |-- run_tests.sh          run the 75 automated tests on a scratch copy of the database
|   |-- run_perf.sh           time Q1-Q8 and A1-A7 with EXPLAIN ANALYZE, without and with the indexes
|   `-- export_results.sh     regenerate everything in results/ except perf/
|-- tests/RuleTests.java      the automated tests
|-- lib/postgresql-42.7.2.jar the PostgreSQL JDBC driver (no download needed)
`-- results/                  query results as CSV, plus text output of the queries, checks and tests
    `-- perf/                 timing summaries and EXPLAIN ANALYZE plans, at 1x and 100x the sample data
```

## Quick start

You need PostgreSQL (with `psql`, `createdb` and `dropdb` on your PATH) and Java 11 or newer.

macOS / Linux:
```
cd cs166_final_project
export PGUSER=postgres PGPASSWORD=yourpassword   # skip if your local setup needs none
scripts/setup_db.sh
scripts/run.sh
```

Windows (Command Prompt):
```
cd cs166_final_project
set PGUSER=postgres
set PGPASSWORD=yourpassword
scripts\setup_db.bat
scripts\run.bat
```

The scripts read the standard PostgreSQL settings `PGHOST`, `PGPORT`, `PGUSER` and `PGPASSWORD`. `DB_NAME` changes the database name (default `toolcrib`). If you'd rather not use the scripts, set `URL`, `USER` and `PASSWORD` at the top of `ToolCribApp.java` and compile by hand:

```
javac -d out -cp lib/postgresql-42.7.2.jar src/CribService.java src/ToolCribApp.java
java  -cp out:lib/postgresql-42.7.2.jar ToolCribApp        (Windows: out;lib\...)
```

## "Today"

Phase 1 says the app passes in today's date. The sample data ends on **2026-11-18**, so the app starts on that date and the results match the Phase 1 write-up. To try another date, change the **Today** box in the app and click **Set date**, or pass a date to the query script:

```
scripts/run_queries.sh 2026-12-01 2026-11-01 26     # today, Q4 month start, Q5 job
```

## Screens by role

| Tab | Who sees it | What it does |
|---|---|---|
| Find tools | everyone | Search tools. **Can issue** says why a tool can't go out. **Tool details** shows certifications needed, the current loan and history. **Available tool types** runs Q8. |
| My tools | everyone | Your checkouts (overdue in red) and your certifications with expiry dates. |
| Issue / Return | attendant, supervisor | Issue a tool or record a return. **Check** explains a refusal without saving anything. The job list only shows open jobs the borrower is on. |
| Jobs | supervisor | New job (with its first person), assign or remove people, tool needs, status. **Who is certified?** runs Q5. |
| Employees | supervisor | Make an employee active or inactive, record a certification, view checkouts. |
| Maintenance | maintenance | Work list of repairs and calibrations due. Log maintenance, take tools in or out of service. |
| Reports | supervisor | Q1-Q8. |

## Where each business rule is enforced

| Rule | What it says | In `CribService.java` |
|---|---|---|
| 1, 4, 10 | Tool in service, not damaged, not already out, inside its calibration window | `checkIssue` (locks the tool row with `FOR UPDATE`) |
| 2, 9 | Borrower active, already hired, holds every required certification, current | `checkIssue` |
| 3 | Only an active attendant or supervisor issues, never to themselves | `checkIssue`, plus the Issue tab shows only for those roles |
| 5 | Job not cancelled, open on the out date, borrower assigned | `checkIssue`, `openJobsFor` |
| 6 | Return recorded once, with date and condition together | `returnTool` |
| 7 | Damaged return goes to repair; a damaged tool is never in service | `returnTool`, `setToolStatus` |
| 8 | A tool that is out can't be retired or sent to repair; retired stays retired | `setToolStatus` |
| 11 | Maintenance by an active maintenance technician, not before the purchase date | `logMaintenance` |
| 12 | Every job has at least one person | `createJob` (job and first assignment in one transaction), `unassignFromJob` |
| 13 | An employee with tools out can't be made inactive | `setActive` |
| 14 | Dates in order, costs >= 0, quantities >= 1 | `checkIssue`, `returnTool`, `logMaintenance`, `setJobNeed` |
| Allowed values | Coded fields hold only their listed values | Fixed drop-downs, checked again before writing |

New ids come from `MAX(id) + 1` after `LOCK TABLE ... IN EXCLUSIVE MODE`, so two users can't get the same id.

## Changes from the Phase 1 queries

- **Q7** uses a `LEFT JOIN`, so a tool that needs calibration but never passed one is listed too.
- **Q8** also leaves out damaged tools.
- All eight take today's date as a parameter instead of a fixed '2026-11-18'.

Neither change alters the results on the sample data.

## Results (as of 2026-11-18)

| File | Rows |
|---|---|
| `q1_tools_out_now.csv` | 17 |
| `q2_overdue_checkouts.csv` | 6 |
| `q3_checkouts_per_employee_90_days.csv` | 35 |
| `q4_top10_tool_types_month.csv` (October 2026) | 11 (a tie at 10th) |
| `q5_certified_for_job.csv` (job 25) | 5 |
| `q6_unused_180_days.csv` | 12 |
| `q7_calibration_due.csv` | 10 |
| `q8_available_tool_types.csv` | 37 |
| `rule_checks.txt` | 20 checks, all PASS |
| `test_output.txt` | 75 passed, 0 failed |

## Demo script (about 5 minutes)

1. `scripts/setup_db.sh` to start from clean data, then `scripts/run.sh`.
2. Sign in as **Young, Hannah (supervisor)**. **Reports**: run Q2, then Q5 for job 25.
3. **Issue / Return**: enter `T-00078`, pick **Zamora, Tessa**, click **Check**. It's refused because she lacks Abrasive Wheel Safety (rules 2, 9).
4. Try `T-00054`. It's refused because it's already out (rule 4). Try `T-00115`. It's refused because it's out of calibration (rule 10).
5. Issue `T-00001` to Zamora, Tessa for job 26. Then select it, choose **damaged**, and click **Record return**. The tool goes to repair (rule 7).
6. **Employees**: try to make **Castillo, Sofia** inactive. It's refused because she has a tool out (rule 13).
7. **Switch user** to **Patel, Grace (maintenance)**. Log a passed repair on `T-00001`. Try putting it in service as *damaged*, which is refused, then as *good*, which goes through.
8. **Switch user** to a technician. They see only Find tools and My tools.
9. Close the app and run `scripts/run_checks.sh`. All 20 checks still pass after the demo.
Student 1 - Advaith Tontalapur | atont002 

Student 2 - Satya Prakash Kothamasu | skoth017
