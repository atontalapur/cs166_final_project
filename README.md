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
|   |-- run_tests.sh          run the 98 automated tests on a scratch copy of the database
|   |-- run_perf.sh           time Q1-Q8 and A1-A7 with EXPLAIN ANALYZE, without and with the indexes
|   |-- demo_indexes.sh       the same comparison for a few queries, live, in about 10 seconds
|   `-- export_results.sh     regenerate everything in results/ except perf/
|-- tests/RuleTests.java      the automated tests
|-- docs/
|   |-- report.md             the final report
|   `-- er_diagram.pdf / .png the ER diagram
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
| Find tools | everyone | Search tools. **Can issue** says why a tool can't go out. **Tool details** shows certifications needed, the current loan and history. **Available tool types** runs Q8. Supervisors also get **New tool** and **Delete tool**. |
| My tools | everyone | Your checkouts (overdue in red) and your certifications with expiry dates. |
| Issue / Return | attendant, supervisor | Issue a tool or record a return. **Check** explains a refusal without saving anything. The job list only shows open jobs the borrower is on. |
| Jobs | supervisor | New job (with its first person), assign or remove people, tool needs, status, delete a job. **Who is certified?** runs Q5. |
| Employees | supervisor | New employee, make an employee active or inactive, record a certification, view checkouts. |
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
| Unique values | Employee email (any case), asset tag, serial number within a tool type | `createEmployee`, `createTool` check first for a clear message; the UNIQUE and PRIMARY KEY constraints are the backstop |
| Deletes | A tool or job that other rows still refer to can't be deleted | `deleteTool`, `deleteJob` run the DELETE at a savepoint; PostgreSQL's foreign key refuses it (SQLState 23503) and the app says what still refers to the row |

New ids come from `MAX(id) + 1` after `LOCK TABLE ... IN EXCLUSIVE MODE`, so two users can't get the same id.

## Changes from Phase 1

The 13 tables and the sample data are unchanged.

- **Q7** uses a `LEFT JOIN`, so a tool that needs calibration but never passed one is listed too.
- **Q8** also leaves out damaged tools.
- All eight queries take today's date as a parameter instead of a fixed '2026-11-18'.
- Q1, Q2, Q3 and Q7 sort ties by id (or asset tag), so rows with the same date or count always come out in the same order.
- `sql/indexes.sql` adds seven secondary indexes (see "Indexes and performance").

None of the query changes alters which rows come back on the sample data.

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
| `test_output.txt` | 98 passed, 0 failed |
| `perf/summary_x100.txt`, `perf/summary_x1.txt` | Q1-Q8 and A1-A7 timed without and with the indexes |

## Demo test cases

Each operation has a success case and an error case. Start from clean data (`scripts/setup_db.sh`), run `scripts/run.sh`, sign in as **Young, Hannah (supervisor)**, and keep the date at 2026-11-18. Go top to bottom: later rows use the checkout, tool and job that earlier rows create. `tests/RuleTests.java` runs the same cases against `CribService`.

| # | Operation | Success | Error |
|---|---|---|---|
| 1 | Search: Find tools | Type `grinder`, **Search**: 6 tools, each with a **Can issue** answer. Select one, **Tool details**. | **Tool details** with no row selected: "Select a tool first." `T-00054` with **Only tools that can be issued now** ticked: no rows, because it's out. |
| 2 | Search: Reports | Q1 (four-table join): 17 tools out. Q3 (`COUNT` per employee): 35 rows. Q5 for job 25: 5 people. Q4 for `2026-10`: 11 rows (a tie at 10th). | Q4 with month `October`: "Enter the month as YYYY-MM, e.g. 2026-10." Today box `2026-13-01`, **Set date**: "Enter the date as YYYY-MM-DD." |
| 3 | Insert: issue a tool | **Issue / Return**: tag `T-00001`, borrower **Zamora, Tessa**, job 26, **Issue tool**: checkout 3233. | Tag `T-00078`, same borrower, **Check**: she has no current Abrasive Wheel Safety certification (rules 2, 9). `T-00054`: already out to Sofia Castillo (rule 4). `T-00115`: out of calibration (rule 10). |
| 4 | Update: record a return | Select checkout 3233, condition **damaged**, **Record return**: "T-00001 returned damaged and was sent to repair." (rule 7) | Before that, return date `2026-11-17`: "The return date cannot be before the out date (2026-11-18)." (rule 14) |
| 5 | Insert: new employee | **Employees**, **New employee...**: Jo Lee, technician, `jlee@toolcrib.example.com`: employee 41. | Email `oortiz@toolcrib.example.com`: "An employee with email oortiz@toolcrib.example.com already exists." (UNIQUE) |
| 6 | Insert: new tool | **Find tools**, **New tool...**: keep the suggested tag `T-00170`, any type: "Added T-00170." | Tag `T-00001`: "Asset tag T-00001 is already used." (primary key) |
| 7 | Delete: tool | Select `T-00170`, **Delete tool**: it's gone. | `T-00001`: "T-00001 can't be deleted: 20 checkout(s) and 0 maintenance record(s) still refer to it." The foreign key refuses the delete. |
| 8 | Insert: new job (`job` and `job_assignment` in one transaction) | **Jobs**, **New job...**: `Demo job`, start `2026-11-18`, active, first person **Lopez, Carlos**: job 27 with 1 person. | End date `2026-11-01`: "The end date cannot be before the start date." Blank name: "The job needs a name." |
| 9 | Insert and delete: tool need | Job 27, **Add / change tool need...**, quantity 2. Then select it and **Remove tool need**. | The quantity spinner stops at 1, and `setJobNeed` refuses anything lower: "Quantity must be at least 1." (rule 14) |
| 10 | Delete: remove a person from a job | Job 26, **Xu, Victor**, **Remove person**. | Job 27, **Lopez, Carlos**: "Every job needs at least one assigned employee." (rule 12) Job 26, **Zamora, Tessa**: "That employee still has a tool out for this job." |
| 11 | Delete: job | Job 27, **Delete job**: its person goes with it (`ON DELETE CASCADE`). | Job 26: "Job 26 can't be deleted: 5 checkout(s) are charged to it." (foreign key) |
| 12 | Update: employee active or inactive | **Employees**, **Xu, Victor**, **Make active / inactive** twice. | **Castillo, Sofia**: "This employee still has 1 tool(s) out. They must be returned first." (rule 13) |
| 13 | Insert: log maintenance | **Switch user** to **Patel, Grace (maintenance)**. Tag `T-00001`, repair, passed, cost `25.00`, **Log record**. | Cost `-5`: "Cost cannot be negative." Cost `abc`: "Enter the cost as a number, e.g. 25.00" |
| 14 | Update: tool status | `T-00001`, in_service, good, **Set status**. | Same with condition damaged: "A damaged tool cannot be in service. Repair it and set its condition first." (rule 7) |
| 15 | Roles | **Switch user** to any technician: only **Find tools** and **My tools** show. | |

Afterwards, close the app and run `scripts/run_checks.sh`. All 20 checks still pass.

## Indexes and performance

PostgreSQL indexes primary keys and UNIQUE columns by itself, but not foreign keys, and nearly every query here joins or filters on one. `sql/indexes.sql` adds seven indexes. The comment above each one names the queries it serves.

| Index | Used by |
|---|---|
| `checkout_open_idx`: `checkout(asset_tag) WHERE return_date IS NULL` | Is this tool out? (rule 4), Find tools, Q1, Q2, Q8 |
| `checkout_tag_idx`: `checkout(asset_tag)` | Tool details history, the foreign key check when a tool is deleted |
| `checkout_borrower_idx`: `checkout(borrower_id)` | My tools, Employees tab, rule 13 |
| `checkout_job_idx`: `checkout(job_id)` | Jobs tab, removing a person from a job, the foreign key check when a job is deleted |
| `checkout_out_date_idx`: `checkout(out_date)` | Q4, Q6 (and Q3, see below) |
| `maintenance_tag_kind_date_idx`: `maintenance_record(asset_tag, kind, service_date)` | Rule 10 calibration check, Find tools, Q8 |
| `job_assignment_job_idx`: `job_assignment(job_id)` | Jobs tab, a job's people, rule 12 |

`scripts/run_perf.sh` measures them. On the sample data every query takes under 11 ms with or without indexes (`results/perf/summary_x1.txt`), so the script also builds a scratch database with the sample data repeated 100 times: 323,200 checkouts, 16,900 tools, 4,000 employees. It times Q1-Q8 and seven lookups the app's screens run (A1-A7, in `sql/perf_app_queries.sql`) with `EXPLAIN ANALYZE`, median of 3 runs, before and after the indexes. Some rows from `results/perf/summary_x100.txt`:

| Query | Before (ms) | After (ms) |
|---|---|---|
| A5 Find tools, search for "drill" | 116,364 | 36 |
| A6 Employees tab | 83,414 | 51 |
| A7 Jobs tab | 43,201 | 10 |
| Q8 Tool types that can be issued now | 4,265 | 26 |
| Q1 Tools out now | 41.3 | 4.7 |
| Q4 Top 10 tool types in a month | 48.6 | 27.1 |
| A1 Rule 4: is this tool out? | 16.5 | 0.03 |
| A2 Rule 10: last passed calibration | 1.6 | 0.01 |

Without indexes, the three app screens run a subquery for every tool, employee or job, and each one scanned all 323,200 checkouts. With the indexes each subquery is one index lookup. Q8 had the same problem: an `EXISTS` on `maintenance_record` for every tool.

Where the indexes don't help:

- Q5 and Q7 keep the same plan. Q5 only needs the primary keys of `job_tooltype` and `employee_cert`. Q7 needs the latest calibration of every tool, so one hash join over the whole table beats a lookup per tool.
- Q3 covers the last 90 days, about a quarter of all checkouts. The planner uses `checkout_out_date_idx`, but Q3 runs about 3 ms slower than with a plain scan (19.5 vs 16 ms, timed with index scans switched off). The index stays because Q4 (48 to 29 ms) and Q6 (39 to 26 ms) gain more.
- The first version indexed `checkout(asset_tag, out_date)`. The planner then used it for Q6 with one probe per tool, and Q6 got 1.8x slower (64 vs 35 ms). Indexing `asset_tag` alone fixed that.

The cost: on the 100x data the seven indexes take about 15 MB, and every new checkout also updates five more indexes on `checkout`. Screens load far more often than tools are issued, so the trade is worth it.

To show the difference live, run `scripts/demo_indexes.sh`. The first run builds a 100x database, `toolcrib_x100`, and keeps it. Each run drops the indexes inside a transaction that it rolls back, times A1, Q1 and Q8 without and with them (median of 3), and names the indexes each plan used:

```
A1. Issue / Return, rule 4: is this tool already out? (checkIssue)
  without indexes       12.31 ms
  with indexes           0.03 ms   474x faster, using checkout_open_idx
...
Q8. Which tool types can be issued right now, and how many of each?
  without indexes     3381.74 ms
  with indexes          25.12 ms   135x faster, using checkout_open_idx, maintenance_tag_kind_date_idx
```

`scripts/demo_indexes.sh Q3 Q5` times other queries instead, and `--clean` drops the database.

## Team

Student 1 - Advaith Tontalapur | atont002

Student 2 - Satya Prakash Kothamasu | skoth017
