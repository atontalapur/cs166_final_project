-- Tool Crib: grows a freshly loaded database for the performance tests.
--
-- Repeats the sample data :copies times (default 100), as if the shop were that many
-- times bigger. Copy k gets its own employees, tools, jobs, checkouts and maintenance
-- records, with ids shifted by k * a fixed step. Copies never point at each other, so
-- each one keeps every business rule and rule_checks.sql still passes.
--
-- Reference tables (tool_type, certification, tooltype_cert, location, supplier) are
-- not copied: a bigger shop has more tools, not more kinds of tool.
--
-- Run only on a scratch database, never on the real toolcrib database:
--   psql -d toolcrib_perf -v copies=100 -f perf_scale.sql
--
-- Id steps: emp_id +1000, job_id +100, checkout_id +10000, record_id +1000, and the
-- number in the asset tag +200 (T-00007 in copy 3 becomes T-00607). They fit as long
-- as the sample data stays under those sizes and copies stays at or below 499.

\if :{?copies}
\else
  \set copies 100
\endif

BEGIN;

INSERT INTO employee (emp_id, first_name, last_name, role, email, phone, hire_date, is_active)
SELECT E.emp_id + k * 1000, E.first_name, E.last_name, E.role,
       'c' || k || '.' || RTRIM(E.email), E.phone, E.hire_date, E.is_active
FROM employee E, generate_series(1, :copies - 1) AS k;

INSERT INTO employee_cert (emp_id, cert_id, earned_on)
SELECT H.emp_id + k * 1000, H.cert_id, H.earned_on
FROM employee_cert H, generate_series(1, :copies - 1) AS k;

INSERT INTO tool_item (asset_tag, type_id, location_id, supplier_id, serial_no,
                       purchase_date, purchase_cost, condition, status)
SELECT 'T-' || LPAD((SUBSTR(I.asset_tag, 3)::int + k * 200)::text, 5, '0'),
       I.type_id, I.location_id, I.supplier_id,
       RTRIM(I.serial_no) || '-' || k,          -- keeps UNIQUE (type_id, serial_no)
       I.purchase_date, I.purchase_cost, I.condition, I.status
FROM tool_item I, generate_series(1, :copies - 1) AS k;

INSERT INTO job (job_id, name, description, start_date, end_date, status)
SELECT J.job_id + k * 100, J.name, J.description, J.start_date, J.end_date, J.status
FROM job J, generate_series(1, :copies - 1) AS k;

INSERT INTO job_assignment (emp_id, job_id, assigned_on)
SELECT A.emp_id + k * 1000, A.job_id + k * 100, A.assigned_on
FROM job_assignment A, generate_series(1, :copies - 1) AS k;

INSERT INTO job_tooltype (job_id, type_id, quantity)
SELECT N.job_id + k * 100, N.type_id, N.quantity
FROM job_tooltype N, generate_series(1, :copies - 1) AS k;

INSERT INTO checkout (checkout_id, asset_tag, borrower_id, issued_by_id, job_id,
                      out_date, due_date, return_date, return_condition)
SELECT C.checkout_id + k * 10000,
       'T-' || LPAD((SUBSTR(C.asset_tag, 3)::int + k * 200)::text, 5, '0'),
       C.borrower_id + k * 1000, C.issued_by_id + k * 1000, C.job_id + k * 100,
       C.out_date, C.due_date, C.return_date, C.return_condition
FROM checkout C, generate_series(1, :copies - 1) AS k;

INSERT INTO maintenance_record (record_id, asset_tag, performed_by_id, service_date,
                                kind, passed, cost, notes)
SELECT M.record_id + k * 1000,
       'T-' || LPAD((SUBSTR(M.asset_tag, 3)::int + k * 200)::text, 5, '0'),
       M.performed_by_id + k * 1000, M.service_date, M.kind, M.passed, M.cost, M.notes
FROM maintenance_record M, generate_series(1, :copies - 1) AS k;

COMMIT;

-- Fresh statistics, so the planner sees the new table sizes.
VACUUM ANALYZE;
