-- Tool Crib: business rule checks C01-C20 (Phase 1, section 4.6).
--
-- Each check counts the rows that BREAK a rule, so every count should be 0.
-- Run after loading the data, and again after using the app, to show the app keeps the rules:
--   psql -d toolcrib -f rule_checks.sql
-- To see the offending rows for one check, run its inner SELECT on its own.

SELECT check_id, rule, what_it_checks, rows_breaking_rule,
       CASE WHEN rows_breaking_rule = 0 THEN 'PASS' ELSE 'FAIL' END AS result
FROM (

  -- Rule 4: a tool is out on at most one open checkout.
  SELECT 'C01' AS check_id, '4' AS rule, 'No tool has more than one open checkout' AS what_it_checks,
         (SELECT COUNT(*) FROM (SELECT asset_tag FROM checkout WHERE return_date IS NULL
                                GROUP BY asset_tag HAVING COUNT(*) > 1) x) AS rows_breaking_rule

  UNION ALL -- Rule 1: only in-service tools are out.
  SELECT 'C02', '1', 'No open checkout is for a tool that is not in service',
         (SELECT COUNT(*) FROM checkout C, tool_item I
          WHERE C.asset_tag = I.asset_tag AND C.return_date IS NULL AND I.status <> 'in_service')

  UNION ALL -- Rules 1 and 10: calibrated tools were inside their window on the out date.
  SELECT 'C03', '1, 10', 'Every checkout of a calibrated tool was inside its calibration window',
         (SELECT COUNT(*) FROM checkout C, tool_item I, tool_type T
          WHERE C.asset_tag = I.asset_tag AND I.type_id = T.type_id
            AND T.calibration_interval_days IS NOT NULL
            AND NOT EXISTS (SELECT * FROM maintenance_record M
                            WHERE M.asset_tag = C.asset_tag AND M.kind = 'calibration' AND M.passed = 'Y'
                              AND M.service_date <= C.out_date
                              AND C.out_date <= M.service_date + T.calibration_interval_days))

  UNION ALL -- Rules 2 and 9: the borrower held every required certification, current on the out date.
  SELECT 'C04', '2, 9', 'Every borrower held a current certification for each one the tool type requires',
         (SELECT COUNT(*) FROM checkout C, tool_item I, tooltype_cert R
          WHERE C.asset_tag = I.asset_tag AND I.type_id = R.type_id
            AND NOT EXISTS (SELECT * FROM employee_cert H, certification Z
                            WHERE H.emp_id = C.borrower_id AND H.cert_id = R.cert_id AND Z.cert_id = H.cert_id
                              AND H.earned_on <= C.out_date
                              AND (Z.valid_days IS NULL OR C.out_date < H.earned_on + Z.valid_days)))

  UNION ALL -- Rule 2: no borrowing before being hired.
  SELECT 'C05', '2', 'No checkout is dated before the borrower was hired',
         (SELECT COUNT(*) FROM checkout C, employee E
          WHERE C.borrower_id = E.emp_id AND C.out_date < E.hire_date)

  UNION ALL -- Rule 3: only attendants and supervisors issue.
  SELECT 'C06', '3', 'Every issuer is an attendant or supervisor',
         (SELECT COUNT(*) FROM checkout C, employee E
          WHERE C.issued_by_id = E.emp_id AND E.role NOT IN ('attendant', 'supervisor'))

  UNION ALL -- Rule 3: nobody issues to themselves.
  SELECT 'C07', '3', 'Nobody issued a tool to themselves',
         (SELECT COUNT(*) FROM checkout WHERE borrower_id = issued_by_id)

  UNION ALL -- Rule 5: job checkouts are for an open job, inside its dates, by an assigned borrower.
  SELECT 'C08', '5', 'Every job checkout is for a job that is not cancelled, inside its dates, by an assigned borrower',
         (SELECT COUNT(*) FROM checkout C, job J
          WHERE C.job_id = J.job_id
            AND (J.status = 'cancelled'
                 OR C.out_date < J.start_date
                 OR (J.end_date IS NOT NULL AND C.out_date > J.end_date)
                 OR NOT EXISTS (SELECT * FROM job_assignment A
                                WHERE A.job_id = C.job_id AND A.emp_id = C.borrower_id)))

  UNION ALL -- Rule 6: a return has both its date and its condition, or neither.
  SELECT 'C09', '6', 'return_date and return_condition are both set or both empty',
         (SELECT COUNT(*) FROM checkout WHERE (return_date IS NULL) <> (return_condition IS NULL))

  UNION ALL -- Rule 14: dates in order.
  SELECT 'C10', '14', 'No due date or return date is before the out date',
         (SELECT COUNT(*) FROM checkout WHERE due_date < out_date OR return_date < out_date)

  UNION ALL -- Rule 7: a damaged tool is never in service.
  SELECT 'C11', '7', 'No damaged tool is in service',
         (SELECT COUNT(*) FROM tool_item WHERE condition = 'damaged' AND status = 'in_service')

  UNION ALL -- Rule 11: maintenance is logged by maintenance technicians.
  SELECT 'C12', '11', 'All maintenance was logged by a maintenance technician',
         (SELECT COUNT(*) FROM maintenance_record M, employee E
          WHERE M.performed_by_id = E.emp_id AND E.role <> 'maintenance')

  UNION ALL -- Rule 11: no maintenance before the tool was bought.
  SELECT 'C13', '11', 'No maintenance is dated before the tool was bought',
         (SELECT COUNT(*) FROM maintenance_record M, tool_item I
          WHERE M.asset_tag = I.asset_tag AND M.service_date < I.purchase_date)

  UNION ALL -- Rule 12: every job has someone assigned.
  SELECT 'C14', '12', 'Every job has at least one assigned employee',
         (SELECT COUNT(*) FROM job J
          WHERE NOT EXISTS (SELECT * FROM job_assignment A WHERE A.job_id = J.job_id))

  UNION ALL -- Rule 13: inactive employees have nothing out.
  SELECT 'C15', '13', 'No inactive employee still has a tool out',
         (SELECT COUNT(*) FROM checkout C, employee E
          WHERE C.borrower_id = E.emp_id AND C.return_date IS NULL AND E.is_active = 'N')

  UNION ALL -- Rule 14: no negative numbers.
  SELECT 'C16', '14', 'No negative costs, days or quantities',
         (SELECT COUNT(*) FROM tool_item WHERE purchase_cost < 0)
       + (SELECT COUNT(*) FROM maintenance_record WHERE cost < 0)
       + (SELECT COUNT(*) FROM certification WHERE valid_days < 0)
       + (SELECT COUNT(*) FROM tool_type WHERE calibration_interval_days < 0)

  UNION ALL -- Rule 14: quantities are at least 1.
  SELECT 'C17', '14', 'No job needs a quantity below 1',
         (SELECT COUNT(*) FROM job_tooltype WHERE quantity < 1)

  UNION ALL -- Allowed values: employee and maintenance codes.
  SELECT 'C18', '-', 'Every employee role, is_active, return condition and passed flag is an allowed value',
         (SELECT COUNT(*) FROM employee
          WHERE role NOT IN ('attendant', 'technician', 'supervisor', 'maintenance') OR is_active NOT IN ('Y', 'N'))
       + (SELECT COUNT(*) FROM checkout WHERE return_condition NOT IN ('new', 'good', 'worn', 'damaged'))
       + (SELECT COUNT(*) FROM maintenance_record WHERE passed NOT IN ('Y', 'N'))

  UNION ALL -- Allowed values: tool items.
  SELECT 'C19', '-', 'Every tool item status and condition is an allowed value',
         (SELECT COUNT(*) FROM tool_item
          WHERE status NOT IN ('in_service', 'in_repair', 'retired')
             OR condition NOT IN ('new', 'good', 'worn', 'damaged'))

  UNION ALL -- Allowed values: jobs and maintenance kinds.
  SELECT 'C20', '-', 'Every job status and maintenance kind is an allowed value',
         (SELECT COUNT(*) FROM job WHERE status NOT IN ('planned', 'active', 'completed', 'cancelled'))
       + (SELECT COUNT(*) FROM maintenance_record WHERE kind NOT IN ('repair', 'inspection', 'calibration'))

) checks
ORDER BY check_id;
