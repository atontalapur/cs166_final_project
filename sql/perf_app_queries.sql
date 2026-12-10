-- Tool Crib: lookups the Java app runs on every screen, for the performance tests.
--
-- Each query is copied from the CribService.java method named above it, with its ?
-- parameters replaced by the psql settings below. scripts/run_perf.sh times these
-- together with Q1-Q8 from queries.sql.
--   psql -d toolcrib -f perf_app_queries.sql

\if :{?today}
\else
  \set today '2026-11-18'
\endif
\if :{?tag}
\else
  \set tag 'T-00054'
\endif
\if :{?emp}
\else
  \set emp 24
\endif
\if :{?term}
\else
  \set term 'drill'
\endif

\echo 'A1. Issue / Return, rule 4: is this tool already out? (checkIssue)'
SELECT TRIM(E.first_name) || ' ' || TRIM(E.last_name), C.due_date
FROM checkout C, employee E
WHERE C.asset_tag = :'tag' AND C.return_date IS NULL AND E.emp_id = C.borrower_id;

\echo 'A2. Issue / Return, rule 10: when did this tool last pass calibration? (checkIssue)'
SELECT MAX(service_date)
FROM maintenance_record
WHERE asset_tag = :'tag' AND kind = 'calibration' AND passed = 'Y' AND service_date <= :'today'::date;

\echo 'A3. My tools: one employee''s checkouts (checkoutsFor)'
SELECT C.checkout_id, C.asset_tag, T.name, C.out_date, C.due_date, C.return_date, C.return_condition,
       J.name, CASE WHEN C.return_date IS NULL AND C.due_date < :'today'::date THEN 'OVERDUE'
                    WHEN C.return_date IS NULL THEN 'out' ELSE '' END
FROM checkout C JOIN tool_item I ON I.asset_tag = C.asset_tag JOIN tool_type T ON T.type_id = I.type_id
     LEFT JOIN job J ON J.job_id = C.job_id
WHERE C.borrower_id = :emp
ORDER BY (C.return_date IS NULL) DESC, C.out_date DESC, C.checkout_id DESC LIMIT 100;

\echo 'A4. Tool details: last 10 checkouts of one tool (toolDetails)'
SELECT C.out_date || ' to ' || COALESCE(C.return_date::text, '(out)') || '  ' ||
       TRIM(E.first_name) || ' ' || TRIM(E.last_name) || COALESCE('  returned ' || TRIM(C.return_condition), '')
FROM checkout C, employee E
WHERE C.asset_tag = :'tag' AND E.emp_id = C.borrower_id
ORDER BY C.out_date DESC, C.checkout_id DESC LIMIT 10;

\echo 'A5. Find tools: search by name, with "can issue" for each tool (searchTools)'
SELECT * FROM (
 SELECT X.asset_tag, X.tool, X.category, X.condition, X.status, X.location,
  CASE WHEN X.status <> 'in_service' THEN 'No: ' || TRIM(X.status)
       WHEN X.out_to IS NOT NULL THEN 'No: out'
       WHEN X.cal_interval IS NOT NULL AND (X.last_cal IS NULL OR :'today'::date > X.last_cal + X.cal_interval)
            THEN 'No: calibration'
       ELSE 'Yes' END AS available,
  X.out_to, X.due_date, X.last_cal + X.cal_interval AS calibration_due
 FROM (SELECT I.asset_tag, T.name AS tool, T.category, I.condition, I.status,
        TRIM(L.area) || ' ' || TRIM(L.shelf) || '-' || TRIM(L.bin) AS location,
        T.calibration_interval_days AS cal_interval,
        (SELECT MAX(M.service_date) FROM maintenance_record M WHERE M.asset_tag = I.asset_tag
           AND M.kind = 'calibration' AND M.passed = 'Y' AND M.service_date <= :'today'::date) AS last_cal,
        (SELECT TRIM(E.first_name) || ' ' || TRIM(E.last_name) FROM checkout C, employee E
           WHERE C.asset_tag = I.asset_tag AND C.return_date IS NULL AND E.emp_id = C.borrower_id) AS out_to,
        (SELECT C.due_date FROM checkout C WHERE C.asset_tag = I.asset_tag AND C.return_date IS NULL) AS due_date
       FROM tool_item I, tool_type T, location L
       WHERE I.type_id = T.type_id AND I.location_id = L.location_id
         AND LOWER(I.asset_tag || ' ' || T.name || ' ' || T.category) LIKE LOWER('%' || :'term' || '%')) X
) Y
ORDER BY Y.asset_tag;

\echo 'A6. Employees tab: every employee with tools out and current certifications (employeeList)'
SELECT E.emp_id, E.last_name, E.first_name, E.role, E.is_active, E.email, E.phone, E.hire_date,
       (SELECT COUNT(*) FROM checkout C WHERE C.borrower_id = E.emp_id AND C.return_date IS NULL),
       (SELECT COUNT(*) FROM employee_cert H, certification Z WHERE H.emp_id = E.emp_id AND Z.cert_id = H.cert_id
          AND H.earned_on <= :'today'::date AND (Z.valid_days IS NULL OR :'today'::date < H.earned_on + Z.valid_days))
FROM employee E ORDER BY E.last_name, E.first_name;

\echo 'A7. Jobs tab: every job with its people, tool needs and checkouts (jobList)'
SELECT J.job_id, J.name, J.status, J.start_date, J.end_date,
       (SELECT COUNT(*) FROM job_assignment A WHERE A.job_id = J.job_id),
       (SELECT COUNT(*) FROM job_tooltype N WHERE N.job_id = J.job_id),
       (SELECT COUNT(*) FROM checkout C WHERE C.job_id = J.job_id)
FROM job J ORDER BY J.start_date DESC, J.job_id DESC;
