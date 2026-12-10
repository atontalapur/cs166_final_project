-- Tool Crib: secondary indexes, loaded after schema.sql and data.sql by scripts/setup_db.sh.
--
-- PostgreSQL already keeps a unique index for every PRIMARY KEY and UNIQUE constraint,
-- so lookups by emp_id, asset_tag, job_id, (emp_id, cert_id), (job_id, type_id) and so on
-- are covered. It does NOT index foreign key columns, and nearly every query here joins or
-- filters on one. Each index below names the queries it serves (Q1-Q8 in queries.sql,
-- A1-A7 in perf_app_queries.sql). scripts/run_perf.sh measures them; the numbers are in
-- results/perf/.
--
-- None is UNIQUE: each column repeats (one tool has many checkouts, and so on).

-- Open checkouts only (return_date IS NULL): about 0.5% of all checkouts, so the index stays
-- small however long the history grows. Serves "is this tool out?" (rule 4, A1), the
-- "Out to" and "Due back" columns of Find tools (A5), Q1, Q2, Q8, and the check that a
-- tool is back before it can be retired or sent to repair (rule 8).
CREATE INDEX IF NOT EXISTS checkout_open_idx ON checkout (asset_tag) WHERE return_date IS NULL;

-- A tool's whole checkout history: Tool details (A4) shows its last 10 checkouts, and the
-- foreign key check when a tool is deleted looks for any checkout of it.
-- (asset_tag, out_date) would let A4 skip its sort, but the planner then used it for Q6,
-- probing it once per tool, and Q6 ran about 1.8x slower (64 vs 35 ms) than with its hash
-- anti-join. On asset_tag alone, Q6 keeps the hash join and A4 sorts the few dozen rows one
-- tool has.
CREATE INDEX IF NOT EXISTS checkout_tag_idx ON checkout (asset_tag);

-- One employee's checkouts: My tools (A3), the "Tools out" column of the Employees tab (A6),
-- and rule 13 (an employee with tools out can't be made inactive).
CREATE INDEX IF NOT EXISTS checkout_borrower_idx ON checkout (borrower_id);

-- Checkouts for one job: the "Checkouts" column of the Jobs tab (A7), the check that a
-- person has no tool out for a job before being removed from it, and the foreign key check
-- when a job is deleted.
CREATE INDEX IF NOT EXISTS checkout_job_idx ON checkout (job_id);

-- Checkouts in a date range: Q4 (one month, about 10% of checkouts) and Q6 (last 180 days).
-- On the 100x data, an A/B with index scans switched off: Q4 48 -> 29 ms, Q6 39 -> 26 ms.
-- Q3 (last 90 days, about a quarter of all checkouts) also uses it, but a bitmap scan over that
-- many rows reads most of the table anyway, and Q3 is about 3 ms slower (16 -> 19.5 ms).
-- Kept: Q4 and Q6 gain more than Q3 loses.
CREATE INDEX IF NOT EXISTS checkout_out_date_idx ON checkout (out_date);

-- A tool's last passed calibration: rule 10 when issuing (A2), Find tools (A5), Q8, and the
-- foreign key check when a tool is deleted. kind is in the key, so only calibration rows are
-- read; service_date is last, so the latest date is the last entry for (asset_tag,
-- 'calibration'). Q7 doesn't use it: it needs the latest calibration of every tool, so one
-- hash join over the whole table is cheaper than a lookup per tool.
CREATE INDEX IF NOT EXISTS maintenance_tag_kind_date_idx ON maintenance_record (asset_tag, kind, service_date);

-- People on one job: the primary key is (emp_id, job_id), which can't find rows by job_id
-- alone. Serves the Jobs tab (A7), the job's people list, and rule 12 (a job keeps at
-- least one person).
CREATE INDEX IF NOT EXISTS job_assignment_job_idx ON job_assignment (job_id);

-- Fresh statistics so the planner knows the indexes and table sizes, and an up-to-date
-- visibility map so it can use index-only scans.
VACUUM ANALYZE;
