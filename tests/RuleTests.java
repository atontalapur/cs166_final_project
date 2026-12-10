import java.sql.*;
import java.time.LocalDate;
import java.time.YearMonth;

/*
 * Headless checks of CribService: the eight queries, every business rule (refused and accepted cases),
 * and the rule checks afterwards. It WRITES to the database, so run it on a scratch copy:
 *   scripts/run_tests.sh   (makes toolcrib_test from toolcrib, runs this, then drops it)
 * Arguments: jdbc-url [user] [password]
 */
public class RuleTests {
    static int pass = 0, fail = 0;
    static final LocalDate TODAY = LocalDate.of(2026, 11, 18);

    interface Step { void run() throws Exception; }

    static void expectReject(String name, String mustContain, Step s) {
        try { s.run(); fail++; System.out.println("FAIL  " + name + "  (was accepted)"); }
        catch (CribService.RuleException e) {
            if (e.getMessage().contains(mustContain)) { pass++; System.out.println("ok    " + name + "  -> " + e.getMessage().replace('\n', ' ')); }
            else { fail++; System.out.println("FAIL  " + name + "  wrong message: " + e.getMessage()); }
        } catch (Exception e) { fail++; System.out.println("FAIL  " + name + "  " + e); }
    }

    static void expectOk(String name, Step s) {
        try { s.run(); pass++; System.out.println("ok    " + name); }
        catch (Exception e) { fail++; System.out.println("FAIL  " + name + "  " + e.getMessage()); }
    }

    static void check(String name, boolean cond) {
        if (cond) { pass++; System.out.println("ok    " + name); } else { fail++; System.out.println("FAIL  " + name); }
    }

    static Object first(CribService.Table t, int col) { return t.rows.isEmpty() ? null : t.rows.get(0)[col]; }

    public static void main(String[] args) throws Exception {
        String url = args[0];
        String user = args.length > 1 ? args[1] : "postgres";
        String password = args.length > 2 ? args[2] : "";
        CribService s = new CribService(url, user, password);
        Connection raw = DriverManager.getConnection(url, user, password);

        // ---- Queries match the Phase 1 write-up (as of 18 Nov 2026) ----
        check("Q1 first row Castillo T-00054 22 days",
            "Castillo".equals(first(s.q1ToolsOut(TODAY), 0)) && Integer.valueOf(22).equals(first(s.q1ToolsOut(TODAY), 5)));
        check("Q2 first row checkout 3029", Integer.valueOf(3029).equals(first(s.q2Overdue(TODAY), 0)));
        check("Q3 first row Okafor 43", "Okafor".equals(first(s.q3CheckoutsPerEmployee(TODAY), 1))
            && Long.valueOf(43).equals(first(s.q3CheckoutsPerEmployee(TODAY), 3)));
        check("Q4 Oct 2026 first row Cordless Drill 50", "Cordless Drill 20V".equals(first(s.q4TopTypes(YearMonth.of(2026, 10)), 0)));
        check("Q5 job 25 first row Fatima Duarte", Integer.valueOf(22).equals(first(s.q5CertifiedForJob(25, TODAY), 0)));
        check("Q6 first row T-00085", "T-00085".equals(first(s.q6Unused(TODAY), 0)));
        check("Q7 first row T-00115", "T-00115".equals(first(s.q7CalibrationDue(TODAY), 0)));
        check("Q8 first row Clamp Meter 4", "Clamp Meter".equals(first(s.q8AvailableTypes(TODAY), 1))
            && Long.valueOf(4).equals(first(s.q8AvailableTypes(TODAY), 2)));
        System.out.println("      Q1-Q8 rows: " + s.q1ToolsOut(TODAY).rows.size() + ", " + s.q2Overdue(TODAY).rows.size() + ", "
            + s.q3CheckoutsPerEmployee(TODAY).rows.size() + ", " + s.q4TopTypes(YearMonth.of(2026, 10)).rows.size() + ", "
            + s.q5CertifiedForJob(25, TODAY).rows.size() + ", " + s.q6Unused(TODAY).rows.size() + ", "
            + s.q7CalibrationDue(TODAY).rows.size() + ", " + s.q8AvailableTypes(TODAY).rows.size());

        // ---- Issue: rejections ----
        int attendant = 1, supervisor = 5, maint = 9, tech = 23, inactive = 15, noGrinderCert = 14, castillo = 39;
        LocalDate due = TODAY.plusDays(7);
        expectReject("R3 technician cannot issue", "Only an active attendant", () -> s.issueTool(tech, "T-00001", 24, null, TODAY, due));
        expectReject("R3 no self-issue", "yourself", () -> s.issueTool(supervisor, "T-00001", supervisor, null, TODAY, due));
        expectReject("R2 inactive borrower", "not an active", () -> s.issueTool(attendant, "T-00001", inactive, null, TODAY, due));
        expectReject("R4 tool already out", "already out", () -> s.issueTool(attendant, "T-00054", tech, null, TODAY, due));
        expectReject("R1 tool in repair", "in_repair", () -> s.issueTool(attendant, "T-00048", tech, null, TODAY, due));
        expectReject("R1 retired tool", "retired", () -> s.issueTool(attendant, "T-00003", tech, null, TODAY, due));
        expectReject("R10 out of calibration", "out of calibration", () -> s.issueTool(attendant, "T-00115", tech, null, TODAY, due));
        expectReject("R2/9 missing certification", "Abrasive Wheel", () -> s.issueTool(attendant, "T-00078", noGrinderCert, null, TODAY, due));
        expectReject("R14 due before out", "due date", () -> s.issueTool(attendant, "T-00001", tech, null, TODAY, TODAY.minusDays(1)));
        expectReject("R5 not assigned to job", "not assigned", () -> s.issueTool(attendant, "T-00001", tech, 26, TODAY, due));
        expectReject("R5 cancelled job", "cancelled", () -> s.issueTool(attendant, "T-00001", tech, 10, TODAY, due));
        expectReject("R5 out date outside job dates", "does not include", () -> s.issueTool(attendant, "T-00001", 14, 26, LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 6)));
        expectReject("unknown asset tag", "No tool", () -> s.issueTool(attendant, "T-99999", tech, null, TODAY, due));
        check("whyCannotIssue explains without writing", s.whyCannotIssue(attendant, "T-00054", tech, null, TODAY, due) != null);
        check("openJobsFor(14) offers job 26", s.openJobsFor(14, TODAY).stream().anyMatch(o -> o.id == 26));
        check("openJobsFor(23) does not offer job 26", s.openJobsFor(23, TODAY).stream().noneMatch(o -> o.id == 26));

        // ---- Issue accepted, then return damaged ----
        final int[] co = new int[1];
        expectOk("issue T-00001 to emp 14 for job 26", () -> co[0] = s.issueTool(attendant, "t-00001", 14, 26, TODAY, due));
        check("new checkout id is 3233", co[0] == 3233);
        expectReject("R4 second issue of same tool", "already out", () -> s.issueTool(supervisor, "T-00001", tech, null, TODAY, due));
        expectReject("R8 cannot retire a tool that is out", "checked out", () -> s.setToolStatus(maint, "T-00001", "retired", "good"));
        expectReject("R13 cannot deactivate emp with tools out", "still has", () -> s.setActive(castillo, false));
        expectReject("R14 return before out date", "before the out date", () -> s.returnTool(co[0], TODAY.minusDays(1), "good", TODAY));
        expectOk("return damaged", () -> System.out.println("      " + s.returnTool(co[0], TODAY, "damaged", TODAY)));
        Object[] t1 = s.table(null, "SELECT status, condition FROM tool_item WHERE asset_tag = 'T-00001'").rows.get(0);
        check("R7 damaged return -> in_repair + damaged", "in_repair".equals(t1[0]) && "damaged".equals(t1[1]));
        expectReject("R6 return recorded once", "already returned", () -> s.returnTool(co[0], TODAY, "good", TODAY));
        expectReject("R7 damaged tool cannot go in service", "damaged tool cannot", () -> s.setToolStatus(maint, "T-00001", "in_service", "damaged"));
        expectReject("R1 issue a tool in repair", "in_repair", () -> s.issueTool(attendant, "T-00001", tech, null, TODAY, due));

        // ---- Maintenance ----
        expectReject("R11 non-maintenance cannot log", "maintenance technician", () -> s.logMaintenance(attendant, "T-00001", TODAY, "repair", true, 10, "x", TODAY));
        expectReject("R11 date before purchase", "purchase date", () -> s.logMaintenance(maint, "T-00001", LocalDate.of(2000, 1, 1), "repair", true, 10, "x", TODAY));
        expectReject("R14 negative cost", "negative", () -> s.logMaintenance(maint, "T-00001", TODAY, "repair", true, -5, "x", TODAY));
        expectReject("notes too long", "60", () -> s.logMaintenance(maint, "T-00001", TODAY, "repair", true, 5, "x".repeat(61), TODAY));
        expectReject("status change by non-maintenance", "maintenance technician", () -> s.setToolStatus(supervisor, "T-00001", "in_service", "good"));
        expectOk("log repair", () -> s.logMaintenance(maint, "T-00001", TODAY, "repair", true, 12.5, "Replaced head", TODAY));
        expectOk("back in service as good", () -> s.setToolStatus(maint, "T-00001", "in_service", "good"));
        expectReject("R8 retired stays retired", "stays retired", () -> s.setToolStatus(maint, "T-00003", "in_service", "good"));
        int calBefore = s.q7CalibrationDue(TODAY).rows.size();
        expectOk("log passed calibration on T-00115", () -> s.logMaintenance(maint, "T-00115", TODAY, "calibration", true, 40, null, TODAY));
        check("Q7 shrinks after calibration", s.q7CalibrationDue(TODAY).rows.size() == calBefore - 1);
        expectOk("T-00115 is no longer refused for calibration", () -> {
            String why = s.whyCannotIssue(attendant, "T-00115", 22, null, TODAY, due);
            if (why != null && why.contains("calibration")) throw new Exception(why);
        });

        // ---- Jobs ----
        final int[] job = new int[1];
        expectReject("job needs a name", "name", () -> s.createJob(" ", null, TODAY, null, "planned", 23, TODAY));
        expectReject("job end before start", "end date", () -> s.createJob("X", null, TODAY, TODAY.minusDays(1), "planned", 23, TODAY));
        expectReject("job first person inactive", "active employee", () -> s.createJob("X", null, TODAY, null, "planned", inactive, TODAY));
        expectOk("create job with first assignment", () -> job[0] = s.createJob("Demo job", "Test", TODAY, TODAY.plusDays(10), "active", 23, TODAY));
        check("R12 new job has 1 assignment", s.jobAssignments(job[0]).rows.size() == 1);
        expectReject("R12 cannot remove last person", "at least one", () -> s.unassignFromJob(23, job[0]));
        expectReject("R14 quantity >= 1", "at least 1", () -> s.setJobNeed(job[0], 13, 0));
        expectOk("add tool need", () -> s.setJobNeed(job[0], 13, 2));
        expectOk("update tool need", () -> s.setJobNeed(job[0], 13, 3));
        expectOk("assign second person", () -> s.assignToJob(24, job[0], TODAY));
        expectReject("assign twice", "already assigned", () -> s.assignToJob(24, job[0], TODAY));
        expectOk("unassign second person", () -> s.unassignFromJob(24, job[0]));
        expectReject("bad job status", "must be one of", () -> s.setJobStatus(job[0], "done"));

        // ---- Employees and certifications ----
        expectOk("deactivate and reactivate an employee with nothing out", () -> {
            int id = ((Number) s.table(null, "SELECT MIN(emp_id) FROM employee E WHERE is_active = 'Y' AND role = 'technician' " +
                "AND NOT EXISTS (SELECT * FROM checkout C WHERE C.borrower_id = E.emp_id AND C.return_date IS NULL)").rows.get(0)[0]).intValue();
            s.setActive(id, false); s.setActive(id, true);
        });
        expectOk("record new certification", () -> s.recordCertification(14, 5, TODAY, TODAY));
        expectReject("older certification date rejected", "later date", () -> s.recordCertification(14, 5, TODAY.minusDays(30), TODAY));
        check("emp 14 can now take an angle grinder", s.whyCannotIssue(attendant, "T-00078", 14, null, TODAY, due) == null);

        // ---- New employees (email is UNIQUE) ----
        final int[] emp = new int[1];
        expectReject("employee needs a name", "first and last name", () -> s.createEmployee(" ", "Lee", "technician", "jlee@toolcrib.example.com", null, TODAY, TODAY));
        expectReject("employee email format", "valid email", () -> s.createEmployee("Jo", "Lee", "technician", "jlee.example.com", null, TODAY, TODAY));
        expectReject("employee role from the list", "must be one of", () -> s.createEmployee("Jo", "Lee", "boss", "jlee@toolcrib.example.com", null, TODAY, TODAY));
        expectReject("employee hired after today", "hire date", () -> s.createEmployee("Jo", "Lee", "technician", "jlee@toolcrib.example.com", null, TODAY.plusDays(1), TODAY));
        expectReject("duplicate email (any case)", "already", () -> s.createEmployee("Jo", "Lee", "technician", "OOrtiz@toolcrib.example.com", null, TODAY, TODAY));
        expectOk("add employee", () -> emp[0] = s.createEmployee("Jo", "Lee", "technician", "jlee@toolcrib.example.com", "951-555-0199", TODAY, TODAY));
        check("new employee is 41 and active", emp[0] == 41 && s.activeEmployees().stream().anyMatch(o -> o.id == 41));

        // ---- New tools (asset tag is the key; serial is UNIQUE within a type) ----
        String newTag = s.nextAssetTag();
        check("next asset tag is T-00170", "T-00170".equals(newTag));
        Object[] t001 = s.table(null, "SELECT type_id, serial_no FROM tool_item WHERE asset_tag = 'T-00001'").rows.get(0);
        int t001Type = ((Number) t001[0]).intValue();
        String t001Serial = (String) t001[1];
        expectReject("asset tag format", "5 digits", () -> s.createTool("X-1", 13, 1, null, null, null, null, "new", TODAY));
        expectReject("duplicate asset tag", "already used", () -> s.createTool("T-00001", 13, 1, null, null, null, null, "new", TODAY));
        expectReject("duplicate serial within a type", "serial", () -> s.createTool(newTag, t001Type, 1, null, t001Serial, null, null, "new", TODAY));
        expectReject("unknown tool type", "not found", () -> s.createTool(newTag, 999, 1, null, null, null, null, "new", TODAY));
        expectReject("negative purchase cost", "negative", () -> s.createTool(newTag, 13, 1, null, null, TODAY, -1.0, "new", TODAY));
        expectReject("new tool cannot be damaged", "must be one of", () -> s.createTool(newTag, 13, 1, null, null, null, null, "damaged", TODAY));
        expectOk("add tool", () -> s.createTool(newTag, 13, 1, 1, "NEW-0001", TODAY, 49.99, "new", TODAY));
        check("new tool is in service and found by search", "in_service".equals(first(s.searchTools(newTag, false, TODAY), 4)));

        // ---- Deletes the foreign keys refuse ----
        expectReject("FK: tool with history cannot be deleted", "can't be deleted", () -> s.deleteTool("T-00001"));
        expectReject("delete unknown tool", "No tool", () -> s.deleteTool("T-99999"));
        expectOk("delete tool with no history", () -> s.deleteTool(newTag));
        check("deleted tool is gone", s.searchTools(newTag, false, TODAY).rows.isEmpty());
        expectReject("FK: job with checkouts cannot be deleted", "can't be deleted", () -> s.deleteJob(26));
        expectOk("delete job with no checkouts", () -> s.deleteJob(job[0]));
        check("its assignments and tool needs went with it (ON DELETE CASCADE)",
            s.jobAssignments(job[0]).rows.isEmpty() && s.jobNeeds(job[0]).rows.isEmpty());

        // ---- Business rule checks still return 0 rows (subset of Phase 1 C-checks) ----
        String[][] checks = {
            {"C01 one open checkout per tool", "SELECT asset_tag FROM checkout WHERE return_date IS NULL GROUP BY asset_tag HAVING COUNT(*) > 1"},
            {"C02 open checkouts are in service", "SELECT * FROM checkout C, tool_item I WHERE C.asset_tag = I.asset_tag AND C.return_date IS NULL AND I.status <> 'in_service'"},
            {"C07 nobody issued to themselves", "SELECT * FROM checkout WHERE borrower_id = issued_by_id"},
            {"C09 return date + condition together", "SELECT * FROM checkout WHERE (return_date IS NULL) <> (return_condition IS NULL)"},
            {"C11 no damaged tool in service", "SELECT * FROM tool_item WHERE condition = 'damaged' AND status = 'in_service'"},
            {"C12 maintenance by maintenance techs", "SELECT * FROM maintenance_record M, employee E WHERE M.performed_by_id = E.emp_id AND E.role <> 'maintenance'"},
            {"C14 every job has someone", "SELECT * FROM job J WHERE NOT EXISTS (SELECT * FROM job_assignment A WHERE A.job_id = J.job_id)"},
            {"C15 no inactive employee has a tool out", "SELECT * FROM checkout C, employee E WHERE C.borrower_id = E.emp_id AND C.return_date IS NULL AND E.is_active = 'N'"},
        };
        for (String[] c : checks) {
            try (ResultSet rs = raw.createStatement().executeQuery(c[1])) { check(c[0] + " (0 rows)", !rs.next()); }
        }

        // ---- Tool search and details run ----
        check("search 'grinder' finds at least 6", s.searchTools("grinder", false, TODAY).rows.size() >= 6);
        check("available-only filter excludes out tools", s.searchTools("T-00054", true, TODAY).rows.isEmpty());
        String d = s.toolDetails("T-00080", TODAY);
        check("tool details mention Abrasive Wheel cert", d != null && d.contains("Abrasive Wheel"));
        System.out.println(d.substring(0, Math.min(d.length(), 900)));
        s.maintenanceQueue(TODAY); s.employeeList(TODAY); s.certificationsOf(14, TODAY); s.jobList(); s.jobNeeds(25); s.checkoutsFor(39, TODAY);
        check("other lists run", true);

        System.out.println("\n" + pass + " passed, " + fail + " failed");
        s.close(); raw.close();
        System.exit(fail == 0 ? 0 : 1);
    }
}
