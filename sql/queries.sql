-- Tool Crib: the eight queries from Phase 1 (section 1.6), as the Java app runs them.
--
-- Run with psql. The three settings below are the values the app passes in.
-- Change them, or override on the command line:
--   psql -d toolcrib -v today=2026-12-01 -v month_start=2026-11-01 -v job=26 -f queries.sql
--
-- The defaults match the Phase 1 write-up: today 2026-11-18, October 2026 for Q4, job 25 for Q5.

\if :{?today}
\else
  \set today '2026-11-18'
\endif
\if :{?month_start}
\else
  \set month_start '2026-10-01'
\endif
\if :{?job}
\else
  \set job 25
\endif

\echo
\echo 'Q1. Who has which tools out right now, and for how long?'
SELECT E.last_name, E.first_name, C.asset_tag, T.name AS tool,
       C.out_date, :'today'::date - C.out_date AS days_out
FROM checkout C, employee E, tool_item I, tool_type T
WHERE C.borrower_id = E.emp_id
  AND C.asset_tag = I.asset_tag
  AND I.type_id = T.type_id
  AND C.return_date IS NULL
ORDER BY C.out_date, C.checkout_id;

\echo 'Q2. Which checkouts are overdue?'
SELECT C.checkout_id, C.asset_tag, T.name AS tool, E.last_name, E.first_name,
       E.phone, C.due_date, :'today'::date - C.due_date AS days_late
FROM checkout C, employee E, tool_item I, tool_type T
WHERE C.borrower_id = E.emp_id
  AND C.asset_tag = I.asset_tag
  AND I.type_id = T.type_id
  AND C.return_date IS NULL
  AND C.due_date < :'today'::date
ORDER BY C.due_date, C.checkout_id;

\echo 'Q3. How many checkouts did each employee make in the last 90 days?'
SELECT E.emp_id, E.last_name, E.first_name, COUNT(*) AS checkouts
FROM checkout C, employee E
WHERE C.borrower_id = E.emp_id
  AND C.out_date BETWEEN :'today'::date - 90 AND :'today'::date
GROUP BY E.emp_id, E.last_name, E.first_name
ORDER BY checkouts DESC, E.last_name, E.first_name, E.emp_id;

\echo 'Q4. What are the 10 most borrowed tool types in a given month? (ties at 10th place are kept)'
SELECT X.tool_type, X.times_borrowed
FROM (SELECT T.name AS tool_type, COUNT(*) AS times_borrowed
      FROM checkout C, tool_item I, tool_type T
      WHERE C.asset_tag = I.asset_tag
        AND I.type_id = T.type_id
        AND C.out_date BETWEEN :'month_start'::date
                           AND (:'month_start'::date + INTERVAL '1 month' - INTERVAL '1 day')::date
      GROUP BY T.name) X
WHERE 10 > (SELECT COUNT(*)
            FROM (SELECT T.name AS tool_type, COUNT(*) AS times_borrowed
                  FROM checkout C, tool_item I, tool_type T
                  WHERE C.asset_tag = I.asset_tag
                    AND I.type_id = T.type_id
                    AND C.out_date BETWEEN :'month_start'::date
                                       AND (:'month_start'::date + INTERVAL '1 month' - INTERVAL '1 day')::date
                  GROUP BY T.name) Y
            WHERE Y.times_borrowed > X.times_borrowed)
ORDER BY X.times_borrowed DESC, X.tool_type;

\echo 'Q5. Which active employees are certified for every tool type a given job needs?'
SELECT E.emp_id, E.last_name, E.first_name, E.role
FROM employee E
WHERE E.is_active = 'Y'
  AND E.role IN ('technician', 'supervisor')
  AND NOT EXISTS (SELECT *
                  FROM job_tooltype N, tooltype_cert R
                  WHERE N.job_id = :job
                    AND N.type_id = R.type_id
                    AND NOT EXISTS (SELECT *
                                    FROM employee_cert H, certification Z
                                    WHERE H.emp_id = E.emp_id
                                      AND H.cert_id = R.cert_id
                                      AND Z.cert_id = H.cert_id
                                      AND H.earned_on <= :'today'::date
                                      AND (Z.valid_days IS NULL
                                           OR :'today'::date < H.earned_on + Z.valid_days)))
ORDER BY E.last_name, E.first_name;

\echo 'Q6. Which in-service tools has nobody borrowed in the last 180 days?'
SELECT I.asset_tag, T.name AS tool, L.area, L.shelf, L.bin
FROM tool_item I, tool_type T, location L
WHERE I.type_id = T.type_id
  AND I.location_id = L.location_id
  AND I.status = 'in_service'
  AND NOT EXISTS (SELECT *
                  FROM checkout C
                  WHERE C.asset_tag = I.asset_tag
                    AND C.out_date >= :'today'::date - 180)
ORDER BY I.asset_tag;

\echo 'Q7. Which tools are overdue for calibration or due within 30 days?'
-- LEFT JOIN so a tool that needs calibration but has never passed one is listed too.
SELECT I.asset_tag, T.name AS tool, MAX(M.service_date) AS last_calibrated,
       MAX(M.service_date) + T.calibration_interval_days AS calibration_due,
       MAX(M.service_date) + T.calibration_interval_days - :'today'::date AS days_left
FROM tool_item I JOIN tool_type T ON I.type_id = T.type_id
     LEFT JOIN maintenance_record M ON M.asset_tag = I.asset_tag
                                   AND M.kind = 'calibration'
                                   AND M.passed = 'Y'
                                   AND M.service_date <= :'today'::date
WHERE T.calibration_interval_days IS NOT NULL
  AND I.status <> 'retired'
GROUP BY I.asset_tag, T.name, T.calibration_interval_days
HAVING MAX(M.service_date) IS NULL
    OR MAX(M.service_date) + T.calibration_interval_days <= :'today'::date + 30
ORDER BY calibration_due NULLS FIRST, I.asset_tag;

\echo 'Q8. Which tool types can be issued right now, and how many of each?'
SELECT T.category, T.name AS tool_type, COUNT(*) AS available
FROM tool_item I, tool_type T
WHERE I.type_id = T.type_id
  AND I.status = 'in_service'
  AND I.condition <> 'damaged'
  AND NOT EXISTS (SELECT *
                  FROM checkout C
                  WHERE C.asset_tag = I.asset_tag
                    AND C.return_date IS NULL)
  AND (T.calibration_interval_days IS NULL
       OR EXISTS (SELECT *
                  FROM maintenance_record M
                  WHERE M.asset_tag = I.asset_tag
                    AND M.kind = 'calibration'
                    AND M.passed = 'Y'
                    AND M.service_date <= :'today'::date
                    AND :'today'::date <= M.service_date + T.calibration_interval_days))
GROUP BY T.category, T.name
ORDER BY T.category, T.name;
