import java.sql.*;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/*
 * CribService: every database read and write the Tool Crib app makes.
 *
 * The schema only has PRIMARY KEY, FOREIGN KEY, UNIQUE and NOT NULL
 * constraints (Phase 1, section 3.5). The business rules that depend on other
 * rows are checked here, inside a transaction, before anything is written.
 * A broken rule throws RuleException with a message for the user, and the
 * transaction is rolled back.
 *
 * "Today" is always passed in by the caller (Phase 1, assumption 7).
 */
public class CribService implements AutoCloseable {

    public static final String[] ROLES = {"attendant", "technician", "supervisor", "maintenance"};
    public static final String[] CONDITIONS = {"new", "good", "worn", "damaged"};
    public static final String[] RETURN_CONDITIONS = {"good", "worn", "damaged"};
    public static final String[] NEW_TOOL_CONDITIONS = {"new", "good", "worn"};
    public static final String[] TOOL_STATUSES = {"in_service", "in_repair", "retired"};
    public static final String[] JOB_STATUSES = {"planned", "active", "completed", "cancelled"};
    public static final String[] MAINT_KINDS = {"repair", "inspection", "calibration"};

    /** A business rule was broken. The message is shown to the user as is. */
    public static class RuleException extends Exception {
        private static final long serialVersionUID = 1L;
        public RuleException(String message) { super(message); }
    }

    /** Query result: column headers plus rows, with CHAR padding trimmed. */
    public static class Table {
        public final String[] columns;
        public final List<Object[]> rows;
        Table(String[] columns, List<Object[]> rows) { this.columns = columns; this.rows = rows; }
    }

    /** One choice for a combo box: an id plus the text shown. */
    public static class Option {
        public final int id;
        public final String label;
        public final String extra;   // e.g. the employee's role
        Option(int id, String label, String extra) { this.id = id; this.label = label; this.extra = extra; }
        @Override public String toString() { return label; }
    }

    private final Connection db;

    public CribService(String url, String user, String password) throws SQLException {
        db = DriverManager.getConnection(url, user, password);
    }

    @Override public void close() throws SQLException { db.close(); }

    // ------------------------------------------------------------------
    // Low-level helpers
    // ------------------------------------------------------------------

    private PreparedStatement prepare(String sql, Object... params) throws SQLException {
        PreparedStatement ps = db.prepareStatement(sql);
        for (int i = 0; i < params.length; i++) {
            Object p = params[i];
            if (p instanceof LocalDate) ps.setDate(i + 1, Date.valueOf((LocalDate) p));
            else if (p == null) ps.setNull(i + 1, Types.VARCHAR);
            else ps.setObject(i + 1, p);
        }
        return ps;
    }

    private static Object clean(Object v) {
        if (v instanceof String) return ((String) v).trim();   // CHAR(n) columns come back padded
        if (v instanceof Date) return v.toString();             // yyyy-mm-dd
        return v;
    }

    /** Runs a SELECT. If headers is null, the column labels from the query are used. */
    public Table table(String[] headers, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = prepare(sql, params); ResultSet rs = ps.executeQuery()) {
            ResultSetMetaData md = rs.getMetaData();
            int n = md.getColumnCount();
            String[] cols = headers;
            if (cols == null) {
                cols = new String[n];
                for (int i = 0; i < n; i++) cols[i] = md.getColumnLabel(i + 1);
            }
            List<Object[]> rows = new ArrayList<>();
            while (rs.next()) {
                Object[] row = new Object[n];
                for (int i = 0; i < n; i++) row[i] = clean(rs.getObject(i + 1));
                rows.add(row);
            }
            return new Table(cols, rows);
        }
    }

    /** First row of a SELECT, or null if there are no rows. */
    private Object[] one(String sql, Object... params) throws SQLException {
        List<Object[]> rows = table(null, sql, params).rows;
        return rows.isEmpty() ? null : rows.get(0);
    }

    private boolean exists(String sql, Object... params) throws SQLException {
        return one(sql, params) != null;
    }

    private int update(String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = prepare(sql, params)) { return ps.executeUpdate(); }
    }

    private List<String> strings(String sql, Object... params) throws SQLException {
        List<String> out = new ArrayList<>();
        for (Object[] r : table(null, sql, params).rows) out.add(String.valueOf(r[0]));
        return out;
    }

    private interface Work<T> { T run() throws SQLException, RuleException; }

    /** Runs work in one transaction: commit if it finishes, roll back on any error. */
    private <T> T transaction(Work<T> work) throws SQLException, RuleException {
        db.setAutoCommit(false);
        try {
            T result = work.run();
            db.commit();
            return result;
        } catch (SQLException | RuleException | RuntimeException e) {
            db.rollback();
            throw e;
        } finally {
            db.setAutoCommit(true);
        }
    }

    /** Next id for a table whose key is a plain INTEGER. Call inside a transaction. */
    private int nextId(String table, String column) throws SQLException {
        try (Statement s = db.createStatement()) {
            s.execute("LOCK TABLE " + table + " IN EXCLUSIVE MODE");
        }
        Object[] r = one("SELECT COALESCE(MAX(" + column + "), 0) + 1 FROM " + table);
        return ((Number) r[0]).intValue();
    }

    /**
     * Runs a DELETE inside a transaction and returns true. If a foreign key still points at the
     * row, PostgreSQL refuses the delete (SQLState 23503, foreign_key_violation); this rolls back
     * to a savepoint so the transaction stays usable, and returns false.
     */
    private boolean deleteUnlessReferenced(String sql, Object... params) throws SQLException {
        Savepoint sp = db.setSavepoint();
        try {
            update(sql, params);
            db.releaseSavepoint(sp);
            return true;
        } catch (SQLException e) {
            if (!"23503".equals(e.getSQLState())) throw e;
            db.rollback(sp);
            return false;
        }
    }

    private static void require(boolean ok, String message) throws RuleException {
        if (!ok) throw new RuleException(message);
    }

    private static void checkLength(String label, String value, int max) throws RuleException {
        require(value == null || value.length() <= max, label + " can be at most " + max + " characters.");
    }

    private static void checkAllowed(String label, String value, String[] allowed) throws RuleException {
        require(Arrays.asList(allowed).contains(value),
            label + " must be one of " + String.join(", ", allowed) + ".");
    }

    private static String emptyToNull(String s) {
        return s == null || s.trim().isEmpty() ? null : s.trim();
    }

    // ------------------------------------------------------------------
    // Lists for combo boxes
    // ------------------------------------------------------------------

    private List<Option> options(String sql, Object... params) throws SQLException {
        List<Option> out = new ArrayList<>();
        for (Object[] r : table(null, sql, params).rows)
            out.add(new Option(((Number) r[0]).intValue(), String.valueOf(r[1]),
                               r.length > 2 ? String.valueOf(r[2]) : null));
        return out;
    }

    public List<Option> activeEmployees() throws SQLException {
        return options(
            "SELECT emp_id, TRIM(last_name) || ', ' || TRIM(first_name) || '  (' || TRIM(role) || ')', TRIM(role) " +
            "FROM employee WHERE is_active = 'Y' ORDER BY last_name, first_name");
    }

    public List<Option> allEmployees() throws SQLException {
        return options(
            "SELECT emp_id, TRIM(last_name) || ', ' || TRIM(first_name) || '  (' || TRIM(role) || " +
            "CASE WHEN is_active = 'N' THEN ', inactive' ELSE '' END || ')', TRIM(role) " +
            "FROM employee ORDER BY last_name, first_name");
    }

    public List<Option> jobs() throws SQLException {
        return options("SELECT job_id, job_id || ' - ' || TRIM(name) || '  [' || TRIM(status) || ']' " +
                       "FROM job ORDER BY job_id DESC");
    }

    public List<Option> toolTypes() throws SQLException {
        return options("SELECT type_id, TRIM(name), TRIM(category) FROM tool_type ORDER BY name");
    }

    public List<Option> certifications() throws SQLException {
        return options("SELECT cert_id, TRIM(name) FROM certification ORDER BY name");
    }

    public List<Option> locations() throws SQLException {
        return options("SELECT location_id, TRIM(area) || ' ' || TRIM(shelf) || '-' || TRIM(bin) " +
                       "FROM location ORDER BY area, shelf, bin");
    }

    public List<Option> suppliers() throws SQLException {
        return options("SELECT supplier_id, TRIM(name) FROM supplier ORDER BY name");
    }

    /** Rule 5: only jobs that are not cancelled, open on that date, and that the borrower is assigned to. */
    public List<Option> openJobsFor(int borrowerId, LocalDate onDate) throws SQLException {
        return options(
            "SELECT J.job_id, J.job_id || ' - ' || TRIM(J.name) FROM job J, job_assignment A " +
            "WHERE A.job_id = J.job_id AND A.emp_id = ? AND J.status <> 'cancelled' " +
            "  AND J.start_date <= ? AND (J.end_date IS NULL OR ? <= J.end_date) " +
            "ORDER BY J.name", borrowerId, onDate, onDate);
    }

    // ------------------------------------------------------------------
    // Tool lookup
    // ------------------------------------------------------------------

    /**
     * Searches tools by asset tag, type name or category. Each row says whether the tool
     * can be issued right now and, if not, why.
     */
    public Table searchTools(String term, boolean availableOnly, LocalDate today) throws SQLException {
        String sql =
            "SELECT * FROM (" +
            " SELECT X.asset_tag, X.tool, X.category, X.condition, X.status, X.location, " +
            "  CASE WHEN X.status <> 'in_service' THEN 'No: ' || TRIM(X.status) " +
            "       WHEN X.out_to IS NOT NULL THEN 'No: out' " +
            "       WHEN X.cal_interval IS NOT NULL AND (X.last_cal IS NULL OR ? > X.last_cal + X.cal_interval) " +
            "            THEN 'No: calibration' " +
            "       ELSE 'Yes' END AS available, " +
            "  X.out_to, X.due_date, X.last_cal + X.cal_interval AS calibration_due " +
            " FROM (SELECT I.asset_tag, T.name AS tool, T.category, I.condition, I.status, " +
            "        TRIM(L.area) || ' ' || TRIM(L.shelf) || '-' || TRIM(L.bin) AS location, " +
            "        T.calibration_interval_days AS cal_interval, " +
            "        (SELECT MAX(M.service_date) FROM maintenance_record M WHERE M.asset_tag = I.asset_tag " +
            "           AND M.kind = 'calibration' AND M.passed = 'Y' AND M.service_date <= ?) AS last_cal, " +
            "        (SELECT TRIM(E.first_name) || ' ' || TRIM(E.last_name) FROM checkout C, employee E " +
            "           WHERE C.asset_tag = I.asset_tag AND C.return_date IS NULL AND E.emp_id = C.borrower_id) AS out_to, " +
            "        (SELECT C.due_date FROM checkout C WHERE C.asset_tag = I.asset_tag AND C.return_date IS NULL) AS due_date " +
            "       FROM tool_item I, tool_type T, location L " +
            "       WHERE I.type_id = T.type_id AND I.location_id = L.location_id " +
            "         AND LOWER(I.asset_tag || ' ' || T.name || ' ' || T.category) LIKE LOWER(?)) X" +
            ") Y " + (availableOnly ? "WHERE Y.available = 'Yes' " : "") +
            "ORDER BY Y.asset_tag";
        return table(new String[]{"Asset tag", "Tool", "Category", "Condition", "Status", "Location",
                                  "Can issue", "Out to", "Due back", "Calibration due"},
                     sql, today, today, "%" + term.trim() + "%");
    }

    /** A text summary of one tool: details, required certifications, current loan, history. */
    public String toolDetails(String assetTag, LocalDate today) throws SQLException {
        Object[] t = one(
            "SELECT I.asset_tag, T.name, T.category, I.serial_no, I.condition, I.status, " +
            "  TRIM(L.area) || ' ' || TRIM(L.shelf) || '-' || TRIM(L.bin), S.name, I.purchase_date, I.purchase_cost, " +
            "  T.calibration_interval_days " +
            "FROM tool_item I JOIN tool_type T ON T.type_id = I.type_id " +
            "JOIN location L ON L.location_id = I.location_id " +
            "LEFT JOIN supplier S ON S.supplier_id = I.supplier_id WHERE I.asset_tag = ?", assetTag);
        if (t == null) return null;
        StringBuilder s = new StringBuilder();
        s.append(t[0]).append("  ").append(t[1]).append("  (").append(t[2]).append(")\n\n");
        s.append("Serial no:      ").append(nz(t[3])).append('\n');
        s.append("Condition:      ").append(t[4]).append('\n');
        s.append("Status:         ").append(t[5]).append('\n');
        s.append("Location:       ").append(t[6]).append('\n');
        s.append("Supplier:       ").append(nz(t[7])).append('\n');
        s.append("Purchased:      ").append(nz(t[8])).append(t[9] == null ? "" : String.format("  ($%.2f)", ((Number) t[9]).doubleValue())).append('\n');
        if (t[10] != null) {
            Object[] c = one("SELECT MAX(service_date) FROM maintenance_record WHERE asset_tag = ? " +
                             "AND kind = 'calibration' AND passed = 'Y' AND service_date <= ?", assetTag, today);
            Object last = c == null ? null : c[0];
            s.append("Calibration:    every ").append(t[10]).append(" days, last passed ")
             .append(last == null ? "never" : last);
            if (last != null) s.append(", due ").append(LocalDate.parse(last.toString()).plusDays(((Number) t[10]).longValue()));
            s.append('\n');
        }

        s.append("\nREQUIRED CERTIFICATIONS\n");
        List<String> certs = strings(
            "SELECT TRIM(Z.name) || CASE WHEN Z.valid_days IS NULL THEN ' (never expires)' " +
            "  ELSE ' (valid ' || Z.valid_days || ' days)' END " +
            "FROM tool_item I, tooltype_cert R, certification Z " +
            "WHERE I.asset_tag = ? AND R.type_id = I.type_id AND Z.cert_id = R.cert_id ORDER BY Z.name", assetTag);
        appendList(s, certs, "None");

        s.append("\nCURRENT CHECKOUT\n");
        List<String> open = strings(
            "SELECT '#' || C.checkout_id || '  ' || TRIM(E.first_name) || ' ' || TRIM(E.last_name) || " +
            "  ', out ' || C.out_date || ', due ' || C.due_date || " +
            "  CASE WHEN C.due_date < ? THEN '  (OVERDUE)' ELSE '' END " +
            "FROM checkout C, employee E WHERE C.asset_tag = ? AND C.return_date IS NULL AND E.emp_id = C.borrower_id",
            today, assetTag);
        appendList(s, open, "In the crib");

        s.append("\nLAST 10 CHECKOUTS\n");
        appendList(s, strings(
            "SELECT C.out_date || ' to ' || COALESCE(C.return_date::text, '(out)') || '  ' || " +
            "  TRIM(E.first_name) || ' ' || TRIM(E.last_name) || COALESCE('  returned ' || TRIM(C.return_condition), '') " +
            "FROM checkout C, employee E WHERE C.asset_tag = ? AND E.emp_id = C.borrower_id " +
            "ORDER BY C.out_date DESC, C.checkout_id DESC LIMIT 10", assetTag), "Never checked out");

        s.append("\nMAINTENANCE HISTORY\n");
        appendList(s, strings(
            "SELECT M.service_date || '  ' || RPAD(TRIM(M.kind), 12) || CASE WHEN M.passed = 'Y' THEN 'passed' ELSE 'FAILED' END || " +
            "  '  $' || TO_CHAR(M.cost, 'FM9990.00') || '  by ' || TRIM(E.first_name) || ' ' || TRIM(E.last_name) || " +
            "  COALESCE('  - ' || TRIM(M.notes), '') " +
            "FROM maintenance_record M, employee E WHERE M.asset_tag = ? AND E.emp_id = M.performed_by_id " +
            "ORDER BY M.service_date DESC, M.record_id DESC", assetTag), "No records");
        return s.toString();
    }

    private static String nz(Object o) { return o == null ? "-" : o.toString(); }

    private static void appendList(StringBuilder s, List<String> items, String empty) {
        if (items.isEmpty()) s.append("  (").append(empty).append(")\n");
        for (String i : items) s.append("  \u2022 ").append(i).append('\n');
    }

    /** Checkouts for one employee: open ones first, then the most recent returns. */
    public Table checkoutsFor(int empId, LocalDate today) throws SQLException {
        return table(new String[]{"Checkout", "Asset tag", "Tool", "Out", "Due", "Returned", "Condition", "Job", "Note"},
            "SELECT C.checkout_id, C.asset_tag, T.name, C.out_date, C.due_date, C.return_date, C.return_condition, " +
            "  J.name, CASE WHEN C.return_date IS NULL AND C.due_date < ? THEN 'OVERDUE' " +
            "               WHEN C.return_date IS NULL THEN 'out' ELSE '' END " +
            "FROM checkout C JOIN tool_item I ON I.asset_tag = C.asset_tag JOIN tool_type T ON T.type_id = I.type_id " +
            "LEFT JOIN job J ON J.job_id = C.job_id " +
            "WHERE C.borrower_id = ? " +
            "ORDER BY (C.return_date IS NULL) DESC, C.out_date DESC, C.checkout_id DESC LIMIT 100", today, empId);
    }

    /** Every open checkout, for the return screen. */
    public Table openCheckouts(LocalDate today) throws SQLException {
        return table(new String[]{"Checkout", "Asset tag", "Tool", "Borrower", "Out", "Due", "Days out", "Note"},
            "SELECT C.checkout_id, C.asset_tag, T.name, TRIM(E.first_name) || ' ' || TRIM(E.last_name), " +
            "  C.out_date, C.due_date, ? - C.out_date, CASE WHEN C.due_date < ? THEN 'OVERDUE' ELSE '' END " +
            "FROM checkout C, tool_item I, tool_type T, employee E " +
            "WHERE C.return_date IS NULL AND I.asset_tag = C.asset_tag AND T.type_id = I.type_id " +
            "  AND E.emp_id = C.borrower_id ORDER BY C.due_date, C.checkout_id", today, today);
    }

    // ------------------------------------------------------------------
    // Issue a tool  (rules 1, 2, 3, 4, 5, 9, 10, 14)
    // ------------------------------------------------------------------

    /** Checks everything for an issue without writing. Returns null if the issue is allowed. */
    public String whyCannotIssue(int issuerId, String assetTag, int borrowerId, Integer jobId,
                                 LocalDate outDate, LocalDate dueDate) throws SQLException {
        try {
            checkIssue(issuerId, assetTag, borrowerId, jobId, outDate, dueDate, false);
            return null;
        } catch (RuleException e) {
            return e.getMessage();
        }
    }

    public int issueTool(int issuerId, String assetTag, int borrowerId, Integer jobId,
                         LocalDate outDate, LocalDate dueDate) throws SQLException, RuleException {
        String tag = assetTag.trim().toUpperCase();
        return transaction(() -> {
            checkIssue(issuerId, tag, borrowerId, jobId, outDate, dueDate, true);
            int id = nextId("checkout", "checkout_id");
            try (PreparedStatement ps = db.prepareStatement(
                    "INSERT INTO checkout (checkout_id, asset_tag, borrower_id, issued_by_id, job_id, " +
                    "out_date, due_date, return_date, return_condition) VALUES (?, ?, ?, ?, ?, ?, ?, NULL, NULL)")) {
                ps.setInt(1, id);
                ps.setString(2, tag);
                ps.setInt(3, borrowerId);
                ps.setInt(4, issuerId);
                if (jobId == null) ps.setNull(5, Types.INTEGER); else ps.setInt(5, jobId);
                ps.setDate(6, Date.valueOf(outDate));
                ps.setDate(7, Date.valueOf(dueDate));
                ps.executeUpdate();
            }
            return id;
        });
    }

    private void checkIssue(int issuerId, String assetTag, int borrowerId, Integer jobId,
                            LocalDate outDate, LocalDate dueDate, boolean lock) throws SQLException, RuleException {
        String tag = assetTag.trim().toUpperCase();

        // Rule 3: only an active attendant or supervisor issues, and never to themselves.
        Object[] issuer = one("SELECT role, is_active FROM employee WHERE emp_id = ?", issuerId);
        require(issuer != null, "Issuer not found.");
        require("Y".equals(issuer[1]) && ("attendant".equals(issuer[0]) || "supervisor".equals(issuer[0])),
            "Only an active attendant or supervisor can issue tools.");
        require(issuerId != borrowerId, "You cannot issue a tool to yourself. Ask another attendant or supervisor.");

        // Rule 2: active borrower, already hired.
        Object[] b = one("SELECT TRIM(first_name) || ' ' || TRIM(last_name), is_active, hire_date FROM employee WHERE emp_id = ?", borrowerId);
        require(b != null, "Borrower not found.");
        require("Y".equals(b[1]), b[0] + " is not an active employee.");
        require(!LocalDate.parse(b[2].toString()).isAfter(outDate), b[0] + " was not hired yet on " + outDate + ".");

        // Rule 14: due date not before the out date.
        require(dueDate != null && !dueDate.isBefore(outDate), "The due date cannot be before the out date (" + outDate + ").");

        // Rule 1: the tool is in service and not damaged.  (lock the row so two issues cannot race)
        Object[] t = one("SELECT I.status, I.condition, T.name, T.calibration_interval_days FROM tool_item I, tool_type T " +
                         "WHERE I.type_id = T.type_id AND I.asset_tag = ?" + (lock ? " FOR UPDATE OF I" : ""), tag);
        require(t != null, "No tool has asset tag " + tag + ".");
        String toolName = t[2] + " " + tag;
        require("in_service".equals(t[0]), toolName + " is " + t[0] + ", not in service.");
        require(!"damaged".equals(t[1]), toolName + " is damaged and cannot be issued.");

        // Rule 4: at most one open checkout per tool.
        Object[] open = one("SELECT TRIM(E.first_name) || ' ' || TRIM(E.last_name), C.due_date FROM checkout C, employee E " +
                            "WHERE C.asset_tag = ? AND C.return_date IS NULL AND E.emp_id = C.borrower_id", tag);
        require(open == null, open == null ? "" : toolName + " is already out to " + open[0] + " (due " + open[1] + ").");

        // Rule 10: inside the calibration window from the latest passed calibration.
        if (t[3] != null) {
            int interval = ((Number) t[3]).intValue();
            Object[] c = one("SELECT MAX(service_date) FROM maintenance_record WHERE asset_tag = ? " +
                             "AND kind = 'calibration' AND passed = 'Y' AND service_date <= ?", tag, outDate);
            require(c != null && c[0] != null, toolName + " needs calibration and has never passed one.");
            LocalDate due = LocalDate.parse(c[0].toString()).plusDays(interval);
            require(!outDate.isAfter(due), toolName + " is out of calibration (was due " + due + ").");
        }

        // Rules 2 and 9: a current certification for every one the tool type requires.
        List<String> missing = strings(
            "SELECT TRIM(Z.name) FROM tool_item I, tooltype_cert R, certification Z " +
            "WHERE I.asset_tag = ? AND R.type_id = I.type_id AND Z.cert_id = R.cert_id " +
            "  AND NOT EXISTS (SELECT * FROM employee_cert H WHERE H.emp_id = ? AND H.cert_id = R.cert_id " +
            "                    AND H.earned_on <= ? AND (Z.valid_days IS NULL OR ? < H.earned_on + Z.valid_days)) " +
            "ORDER BY Z.name", tag, borrowerId, outDate, outDate);
        require(missing.isEmpty(), b[0] + " does not hold a current certification for " + toolName + ".\nMissing: "
                                   + String.join(", ", missing));

        // Rule 5: a job that is not cancelled, open on the out date, with the borrower assigned.
        if (jobId != null) {
            Object[] j = one("SELECT TRIM(name), status, start_date, end_date FROM job WHERE job_id = ?", jobId);
            require(j != null, "Job " + jobId + " not found.");
            require(!"cancelled".equals(j[1]), "Job " + j[0] + " is cancelled.");
            require(!LocalDate.parse(j[2].toString()).isAfter(outDate)
                    && (j[3] == null || !outDate.isAfter(LocalDate.parse(j[3].toString()))),
                "Job " + j[0] + " runs " + j[2] + " to " + nz(j[3]) + ", which does not include " + outDate + ".");
            require(exists("SELECT 1 FROM job_assignment WHERE emp_id = ? AND job_id = ?", borrowerId, jobId),
                b[0] + " is not assigned to job " + j[0] + ".");
        }
    }

    // ------------------------------------------------------------------
    // Return a tool  (rules 6, 7, 14)
    // ------------------------------------------------------------------

    /** Records a return. Returns a short message describing what happened to the tool. */
    public String returnTool(int checkoutId, LocalDate returnDate, String condition, LocalDate today)
            throws SQLException, RuleException {
        checkAllowed("Return condition", condition, RETURN_CONDITIONS);
        return transaction(() -> {
            Object[] c = one("SELECT asset_tag, out_date, return_date FROM checkout WHERE checkout_id = ? FOR UPDATE", checkoutId);
            require(c != null, "Checkout " + checkoutId + " not found.");
            // Rule 6: a return is recorded once.
            require(c[2] == null, "Checkout " + checkoutId + " was already returned on " + c[2] + ".");
            // Rule 14: not before the out date.
            LocalDate out = LocalDate.parse(c[1].toString());
            require(returnDate != null && !returnDate.isBefore(out), "The return date cannot be before the out date (" + out + ").");
            require(!returnDate.isAfter(today), "The return date cannot be after today (" + today + ").");

            // Rule 6: date and condition are set together.
            update("UPDATE checkout SET return_date = ?, return_condition = ? WHERE checkout_id = ?",
                   returnDate, condition, checkoutId);
            // Rule 7: a damaged return goes to repair.
            if ("damaged".equals(condition)) {
                update("UPDATE tool_item SET condition = 'damaged', status = 'in_repair' WHERE asset_tag = ?", c[0]);
                return c[0] + " returned damaged and was sent to repair.";
            }
            update("UPDATE tool_item SET condition = ? WHERE asset_tag = ?", condition, c[0]);
            return c[0] + " returned in " + condition + " condition and is back in the crib.";
        });
    }

    // ------------------------------------------------------------------
    // Maintenance  (rules 7, 8, 11, 14)
    // ------------------------------------------------------------------

    public int logMaintenance(int techId, String assetTag, LocalDate serviceDate, String kind, boolean passed,
                              double cost, String notes, LocalDate today) throws SQLException, RuleException {
        String tag = assetTag.trim().toUpperCase();
        String note = emptyToNull(notes);
        checkAllowed("Kind", kind, MAINT_KINDS);
        checkLength("Notes", note, 60);
        require(cost >= 0, "Cost cannot be negative.");
        require(serviceDate != null && !serviceDate.isAfter(today), "The service date cannot be after today (" + today + ").");
        return transaction(() -> {
            // Rule 11: logged by an active maintenance technician ...
            require(exists("SELECT 1 FROM employee WHERE emp_id = ? AND role = 'maintenance' AND is_active = 'Y'", techId),
                "Only an active maintenance technician can log maintenance.");
            Object[] t = one("SELECT purchase_date FROM tool_item WHERE asset_tag = ?", tag);
            require(t != null, "No tool has asset tag " + tag + ".");
            // ... and not dated before the tool was bought.
            require(t[0] == null || !serviceDate.isBefore(LocalDate.parse(t[0].toString())),
                "The service date cannot be before the purchase date (" + t[0] + ").");
            int id = nextId("maintenance_record", "record_id");
            try (PreparedStatement ps = db.prepareStatement(
                    "INSERT INTO maintenance_record (record_id, asset_tag, performed_by_id, service_date, kind, passed, cost, notes) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setInt(1, id);
                ps.setString(2, tag);
                ps.setInt(3, techId);
                ps.setDate(4, Date.valueOf(serviceDate));
                ps.setString(5, kind);
                ps.setString(6, passed ? "Y" : "N");
                ps.setFloat(7, (float) cost);
                if (note == null) ps.setNull(8, Types.CHAR); else ps.setString(8, note);
                ps.executeUpdate();
            }
            return id;
        });
    }

    /** Takes a tool in or out of service. Rules 7 and 8. */
    public void setToolStatus(int actorId, String assetTag, String status, String condition)
            throws SQLException, RuleException {
        String tag = assetTag.trim().toUpperCase();
        checkAllowed("Status", status, TOOL_STATUSES);
        checkAllowed("Condition", condition, CONDITIONS);
        transaction(() -> {
            require(exists("SELECT 1 FROM employee WHERE emp_id = ? AND role = 'maintenance' AND is_active = 'Y'", actorId),
                "Only an active maintenance technician can change a tool's status.");
            Object[] t = one("SELECT status FROM tool_item WHERE asset_tag = ? FOR UPDATE", tag);
            require(t != null, "No tool has asset tag " + tag + ".");
            // Rule 8: a retired tool stays retired.
            require(!"retired".equals(t[0]) || "retired".equals(status), tag + " is retired and stays retired.");
            // Rule 8: a tool that is out cannot be retired or sent to repair.
            if (!"in_service".equals(status))
                require(!exists("SELECT 1 FROM checkout WHERE asset_tag = ? AND return_date IS NULL", tag),
                    tag + " is checked out. It must be returned before it can be set to " + status + ".");
            // Rule 7: a damaged tool is never in service.
            require(!("in_service".equals(status) && "damaged".equals(condition)),
                "A damaged tool cannot be in service. Repair it and set its condition first.");
            update("UPDATE tool_item SET status = ?, condition = ? WHERE asset_tag = ?", status, condition, tag);
            return null;
        });
    }

    /** Suggests the next free asset tag: one more than the highest T-nnnnn in use. */
    public String nextAssetTag() throws SQLException {
        Object[] r = one("SELECT COALESCE(MAX(SUBSTR(asset_tag, 3)::int), 0) + 1 FROM tool_item WHERE asset_tag ~ '^T-[0-9]{5}$'");
        return String.format("T-%05d", ((Number) r[0]).intValue());
    }

    /**
     * Adds a tool to the crib, in service. asset_tag is the primary key and (type_id, serial_no)
     * is UNIQUE, so both are checked first to give a clear message instead of a database error.
     */
    public void createTool(String assetTag, int typeId, int locationId, Integer supplierId, String serialNo,
                           LocalDate purchaseDate, Double purchaseCost, String condition, LocalDate today)
            throws SQLException, RuleException {
        String tag = assetTag == null ? "" : assetTag.trim().toUpperCase();
        String serial = emptyToNull(serialNo);
        require(tag.matches("T-\\d{5}"), "The asset tag must be T- followed by 5 digits, like T-00170.");
        checkLength("Serial no", serial, 12);
        require(purchaseDate == null || !purchaseDate.isAfter(today),
            "The purchase date cannot be after today (" + today + ").");
        require(purchaseCost == null || purchaseCost >= 0, "Cost cannot be negative.");
        checkAllowed("Condition of a new tool", condition, NEW_TOOL_CONDITIONS);
        transaction(() -> {
            require(!exists("SELECT 1 FROM tool_item WHERE asset_tag = ?", tag), "Asset tag " + tag + " is already used.");
            require(exists("SELECT 1 FROM tool_type WHERE type_id = ?", typeId), "Tool type " + typeId + " not found.");
            require(exists("SELECT 1 FROM location WHERE location_id = ?", locationId), "Location " + locationId + " not found.");
            require(supplierId == null || exists("SELECT 1 FROM supplier WHERE supplier_id = ?", supplierId),
                "Supplier " + supplierId + " not found.");
            require(serial == null || !exists("SELECT 1 FROM tool_item WHERE type_id = ? AND serial_no = ?", typeId, serial),
                "Another tool of this type already has serial number " + serial + ".");
            try (PreparedStatement ps = db.prepareStatement(
                    "INSERT INTO tool_item (asset_tag, type_id, location_id, supplier_id, serial_no, " +
                    "purchase_date, purchase_cost, condition, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'in_service')")) {
                ps.setString(1, tag);
                ps.setInt(2, typeId);
                ps.setInt(3, locationId);
                if (supplierId == null) ps.setNull(4, Types.INTEGER); else ps.setInt(4, supplierId);
                ps.setString(5, serial);
                if (purchaseDate == null) ps.setNull(6, Types.DATE); else ps.setDate(6, Date.valueOf(purchaseDate));
                if (purchaseCost == null) ps.setNull(7, Types.REAL); else ps.setFloat(7, purchaseCost.floatValue());
                ps.setString(8, condition);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /**
     * Deletes a tool entered by mistake. checkout and maintenance_record reference tool_item with
     * no ON DELETE action, so PostgreSQL itself refuses to delete a tool with any history. Such a
     * tool is retired instead, and rule 8 keeps it retired.
     */
    public void deleteTool(String assetTag) throws SQLException, RuleException {
        String tag = assetTag.trim().toUpperCase();
        transaction(() -> {
            require(exists("SELECT 1 FROM tool_item WHERE asset_tag = ?", tag), "No tool has asset tag " + tag + ".");
            if (!deleteUnlessReferenced("DELETE FROM tool_item WHERE asset_tag = ?", tag)) {
                Object[] n = one("SELECT (SELECT COUNT(*) FROM checkout WHERE asset_tag = ?), " +
                                 "(SELECT COUNT(*) FROM maintenance_record WHERE asset_tag = ?)", tag, tag);
                throw new RuleException(tag + " can't be deleted: " + n[0] + " checkout(s) and " + n[1] +
                    " maintenance record(s) still refer to it.\nTo take it out of use, have maintenance set its status to retired.");
            }
            return null;
        });
    }

    /** Tools in repair, damaged, or due for calibration: the maintenance work list. */
    public Table maintenanceQueue(LocalDate today) throws SQLException {
        return table(new String[]{"Asset tag", "Tool", "Condition", "Status", "Reason", "Due"},
            "SELECT * FROM (" +
            " SELECT I.asset_tag, T.name, I.condition, I.status, 'In repair' AS reason, NULL::date AS due " +
            " FROM tool_item I, tool_type T WHERE I.type_id = T.type_id AND I.status = 'in_repair' " +
            " UNION ALL " +
            " SELECT I.asset_tag, T.name, I.condition, I.status, " +
            "   CASE WHEN MAX(M.service_date) IS NULL THEN 'Never calibrated' " +
            "        WHEN MAX(M.service_date) + T.calibration_interval_days < ? THEN 'Calibration overdue' " +
            "        ELSE 'Calibration due soon' END, " +
            "   MAX(M.service_date) + T.calibration_interval_days " +
            " FROM tool_item I JOIN tool_type T ON T.type_id = I.type_id " +
            " LEFT JOIN maintenance_record M ON M.asset_tag = I.asset_tag AND M.kind = 'calibration' " +
            "   AND M.passed = 'Y' AND M.service_date <= ? " +
            " WHERE T.calibration_interval_days IS NOT NULL AND I.status = 'in_service' " +
            " GROUP BY I.asset_tag, T.name, I.condition, I.status, T.calibration_interval_days " +
            " HAVING MAX(M.service_date) IS NULL OR MAX(M.service_date) + T.calibration_interval_days <= ?" +
            ") Q ORDER BY Q.due NULLS FIRST, Q.asset_tag", today, today, today.plusDays(30));
    }

    // ------------------------------------------------------------------
    // Jobs  (rules 12, 14)
    // ------------------------------------------------------------------

    public Table jobList() throws SQLException {
        return table(new String[]{"Job", "Name", "Status", "Start", "End", "People", "Tool needs", "Checkouts"},
            "SELECT J.job_id, J.name, J.status, J.start_date, J.end_date, " +
            "  (SELECT COUNT(*) FROM job_assignment A WHERE A.job_id = J.job_id), " +
            "  (SELECT COUNT(*) FROM job_tooltype N WHERE N.job_id = J.job_id), " +
            "  (SELECT COUNT(*) FROM checkout C WHERE C.job_id = J.job_id) " +
            "FROM job J ORDER BY J.start_date DESC, J.job_id DESC");
    }

    public Table jobAssignments(int jobId) throws SQLException {
        return table(new String[]{"Emp", "Name", "Role", "Active", "Assigned on"},
            "SELECT E.emp_id, TRIM(E.first_name) || ' ' || TRIM(E.last_name), E.role, E.is_active, A.assigned_on " +
            "FROM job_assignment A, employee E WHERE A.emp_id = E.emp_id AND A.job_id = ? ORDER BY E.last_name", jobId);
    }

    public Table jobNeeds(int jobId) throws SQLException {
        return table(new String[]{"Type", "Tool type", "Quantity", "Certifications required"},
            "SELECT T.type_id, T.name, N.quantity, " +
            "  COALESCE((SELECT STRING_AGG(TRIM(Z.name), ', ' ORDER BY Z.name) FROM tooltype_cert R, certification Z " +
            "            WHERE R.type_id = T.type_id AND Z.cert_id = R.cert_id), '') " +
            "FROM job_tooltype N, tool_type T WHERE N.type_id = T.type_id AND N.job_id = ? ORDER BY T.name", jobId);
    }

    /** Rule 12: a new job is inserted together with its first assignment, in one transaction. */
    public int createJob(String name, String description, LocalDate start, LocalDate end, String status,
                         int firstEmpId, LocalDate today) throws SQLException, RuleException {
        String n = emptyToNull(name);
        String d = emptyToNull(description);
        require(n != null, "The job needs a name.");
        checkLength("Name", n, 40);
        checkLength("Description", d, 80);
        require(start != null, "The job needs a start date.");
        require(end == null || !end.isBefore(start), "The end date cannot be before the start date.");
        checkAllowed("Status", status, JOB_STATUSES);
        return transaction(() -> {
            require(exists("SELECT 1 FROM employee WHERE emp_id = ? AND is_active = 'Y'", firstEmpId),
                "The first person on the job must be an active employee.");
            int id = nextId("job", "job_id");
            try (PreparedStatement ps = db.prepareStatement(
                    "INSERT INTO job (job_id, name, description, start_date, end_date, status) VALUES (?, ?, ?, ?, ?, ?)")) {
                ps.setInt(1, id);
                ps.setString(2, n);
                if (d == null) ps.setNull(3, Types.CHAR); else ps.setString(3, d);
                ps.setDate(4, Date.valueOf(start));
                if (end == null) ps.setNull(5, Types.DATE); else ps.setDate(5, Date.valueOf(end));
                ps.setString(6, status);
                ps.executeUpdate();
            }
            update("INSERT INTO job_assignment (emp_id, job_id, assigned_on) VALUES (?, ?, ?)", firstEmpId, id, today);
            return id;
        });
    }

    public void assignToJob(int empId, int jobId, LocalDate today) throws SQLException, RuleException {
        transaction(() -> {
            require(exists("SELECT 1 FROM job WHERE job_id = ?", jobId), "Job " + jobId + " not found.");
            require(exists("SELECT 1 FROM employee WHERE emp_id = ? AND is_active = 'Y'", empId),
                "Only active employees can be assigned to a job.");
            require(!exists("SELECT 1 FROM job_assignment WHERE emp_id = ? AND job_id = ?", empId, jobId),
                "That employee is already assigned to this job.");
            update("INSERT INTO job_assignment (emp_id, job_id, assigned_on) VALUES (?, ?, ?)", empId, jobId, today);
            return null;
        });
    }

    /** Rule 12 again: the last person cannot be removed from a job. */
    public void unassignFromJob(int empId, int jobId) throws SQLException, RuleException {
        transaction(() -> {
            Object[] r = one("SELECT COUNT(*) FROM job_assignment WHERE job_id = ?", jobId);
            require(((Number) r[0]).intValue() > 1, "Every job needs at least one assigned employee.");
            require(!exists("SELECT 1 FROM checkout WHERE job_id = ? AND borrower_id = ? AND return_date IS NULL", jobId, empId),
                "That employee still has a tool out for this job.");
            update("DELETE FROM job_assignment WHERE emp_id = ? AND job_id = ?", empId, jobId);
            return null;
        });
    }

    /** Adds a tool need, or changes its quantity if the job already lists that type. Rule 14. */
    public void setJobNeed(int jobId, int typeId, int quantity) throws SQLException, RuleException {
        require(quantity >= 1, "Quantity must be at least 1.");
        transaction(() -> {
            require(exists("SELECT 1 FROM job WHERE job_id = ?", jobId), "Job " + jobId + " not found.");
            if (update("UPDATE job_tooltype SET quantity = ? WHERE job_id = ? AND type_id = ?", quantity, jobId, typeId) == 0)
                update("INSERT INTO job_tooltype (job_id, type_id, quantity) VALUES (?, ?, ?)", jobId, typeId, quantity);
            return null;
        });
    }

    public void removeJobNeed(int jobId, int typeId) throws SQLException {
        update("DELETE FROM job_tooltype WHERE job_id = ? AND type_id = ?", jobId, typeId);
    }

    public void setJobStatus(int jobId, String status) throws SQLException, RuleException {
        checkAllowed("Status", status, JOB_STATUSES);
        update("UPDATE job SET status = ? WHERE job_id = ?", status, jobId);
    }

    /**
     * Deletes a job. Its assignments and tool needs go with it (ON DELETE CASCADE). checkout
     * references job with no ON DELETE action, so PostgreSQL refuses if any checkout is charged
     * to the job. Such a job is cancelled or completed instead.
     */
    public void deleteJob(int jobId) throws SQLException, RuleException {
        transaction(() -> {
            require(exists("SELECT 1 FROM job WHERE job_id = ?", jobId), "Job " + jobId + " not found.");
            if (!deleteUnlessReferenced("DELETE FROM job WHERE job_id = ?", jobId)) {
                Object[] n = one("SELECT COUNT(*) FROM checkout WHERE job_id = ?", jobId);
                throw new RuleException("Job " + jobId + " can't be deleted: " + n[0] +
                    " checkout(s) are charged to it.\nSet its status to cancelled or completed instead.");
            }
            return null;
        });
    }

    // ------------------------------------------------------------------
    // Employees and certifications  (rules 9, 13)
    // ------------------------------------------------------------------

    public Table employeeList(LocalDate today) throws SQLException {
        return table(new String[]{"Emp", "Last name", "First name", "Role", "Active", "Email", "Phone", "Hired",
                                  "Tools out", "Current certs"},
            "SELECT E.emp_id, E.last_name, E.first_name, E.role, E.is_active, E.email, E.phone, E.hire_date, " +
            "  (SELECT COUNT(*) FROM checkout C WHERE C.borrower_id = E.emp_id AND C.return_date IS NULL), " +
            "  (SELECT COUNT(*) FROM employee_cert H, certification Z WHERE H.emp_id = E.emp_id AND Z.cert_id = H.cert_id " +
            "     AND H.earned_on <= ? AND (Z.valid_days IS NULL OR ? < H.earned_on + Z.valid_days)) " +
            "FROM employee E ORDER BY E.last_name, E.first_name", today, today);
    }

    public Table certificationsOf(int empId, LocalDate today) throws SQLException {
        return table(new String[]{"Certification", "Earned on", "Expires", "Status"},
            "SELECT Z.name, H.earned_on, H.earned_on + Z.valid_days, " +
            "  CASE WHEN H.earned_on > ? THEN 'not yet' " +
            "       WHEN Z.valid_days IS NULL THEN 'current (never expires)' " +
            "       WHEN ? < H.earned_on + Z.valid_days THEN 'current' ELSE 'EXPIRED' END " +
            "FROM employee_cert H, certification Z WHERE H.cert_id = Z.cert_id AND H.emp_id = ? ORDER BY Z.name",
            today, today, empId);
    }

    /** Rule 13: an employee with tools out cannot be made inactive. */
    public void setActive(int empId, boolean active) throws SQLException, RuleException {
        transaction(() -> {
            if (!active) {
                Object[] r = one("SELECT COUNT(*) FROM checkout WHERE borrower_id = ? AND return_date IS NULL", empId);
                int out = ((Number) r[0]).intValue();
                require(out == 0, "This employee still has " + out + " tool(s) out. They must be returned first.");
            }
            update("UPDATE employee SET is_active = ? WHERE emp_id = ?", active ? "Y" : "N", empId);
            return null;
        });
    }

    /** Adds an active employee. email is UNIQUE, so it is checked first (ignoring case) for a clear message. */
    public int createEmployee(String firstName, String lastName, String role, String email, String phone,
                              LocalDate hireDate, LocalDate today) throws SQLException, RuleException {
        String first = emptyToNull(firstName), last = emptyToNull(lastName), ph = emptyToNull(phone);
        String mail = emptyToNull(email) == null ? null : email.trim().toLowerCase();
        require(first != null && last != null, "Enter a first and last name.");
        checkLength("First name", first, 30);
        checkLength("Last name", last, 30);
        checkAllowed("Role", role, ROLES);
        require(mail != null && mail.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+"),
            "Enter a valid email address, like name@toolcrib.example.com.");
        checkLength("Email", mail, 60);
        checkLength("Phone", ph, 12);
        require(hireDate != null && !hireDate.isAfter(today), "The hire date cannot be after today (" + today + ").");
        return transaction(() -> {
            require(!exists("SELECT 1 FROM employee WHERE LOWER(TRIM(email)) = ?", mail),
                "An employee with email " + mail + " already exists.");
            int id = nextId("employee", "emp_id");
            update("INSERT INTO employee (emp_id, first_name, last_name, role, email, phone, hire_date, is_active) " +
                   "VALUES (?, ?, ?, ?, ?, ?, ?, 'Y')", id, first, last, role, mail, ph, hireDate);
            return id;
        });
    }

    /** Records a certification. Only the latest earned date is kept (assumption 4). */
    public void recordCertification(int empId, int certId, LocalDate earnedOn, LocalDate today)
            throws SQLException, RuleException {
        require(earnedOn != null && !earnedOn.isAfter(today), "The earned date cannot be after today (" + today + ").");
        transaction(() -> {
            Object[] e = one("SELECT hire_date FROM employee WHERE emp_id = ?", empId);
            require(e != null, "Employee not found.");
            Object[] old = one("SELECT earned_on FROM employee_cert WHERE emp_id = ? AND cert_id = ?", empId, certId);
            if (old == null) {
                update("INSERT INTO employee_cert (emp_id, cert_id, earned_on) VALUES (?, ?, ?)", empId, certId, earnedOn);
            } else {
                require(earnedOn.isAfter(LocalDate.parse(old[0].toString())),
                    "This employee already earned it on " + old[0] + ". Only a later date can replace it.");
                update("UPDATE employee_cert SET earned_on = ? WHERE emp_id = ? AND cert_id = ?", earnedOn, empId, certId);
            }
            return null;
        });
    }

    // ------------------------------------------------------------------
    // The eight queries from Phase 1 (section 1.6), with "today" passed in
    // ------------------------------------------------------------------

    /** Q1. Who has which tools out right now, and for how long? */
    public Table q1ToolsOut(LocalDate today) throws SQLException {
        return table(new String[]{"Last name", "First name", "Asset tag", "Tool", "Out date", "Days out"},
            "SELECT E.last_name, E.first_name, C.asset_tag, T.name AS tool, C.out_date, ? - C.out_date AS days_out " +
            "FROM checkout C, employee E, tool_item I, tool_type T " +
            "WHERE C.borrower_id = E.emp_id AND C.asset_tag = I.asset_tag AND I.type_id = T.type_id " +
            "  AND C.return_date IS NULL ORDER BY C.out_date, C.checkout_id", today);
    }

    /** Q2. Which checkouts are overdue? */
    public Table q2Overdue(LocalDate today) throws SQLException {
        return table(new String[]{"Checkout", "Asset tag", "Tool", "Last name", "First name", "Phone", "Due date", "Days late"},
            "SELECT C.checkout_id, C.asset_tag, T.name AS tool, E.last_name, E.first_name, E.phone, C.due_date, " +
            "  ? - C.due_date " +
            "FROM checkout C, employee E, tool_item I, tool_type T " +
            "WHERE C.borrower_id = E.emp_id AND C.asset_tag = I.asset_tag AND I.type_id = T.type_id " +
            "  AND C.return_date IS NULL AND C.due_date < ? ORDER BY C.due_date, C.checkout_id", today, today);
    }

    /** Q3. How many checkouts did each employee make in the last 90 days? */
    public Table q3CheckoutsPerEmployee(LocalDate today) throws SQLException {
        return table(new String[]{"Emp", "Last name", "First name", "Checkouts"},
            "SELECT E.emp_id, E.last_name, E.first_name, COUNT(*) AS checkouts " +
            "FROM checkout C, employee E WHERE C.borrower_id = E.emp_id AND C.out_date BETWEEN ? AND ? " +
            "GROUP BY E.emp_id, E.last_name, E.first_name ORDER BY checkouts DESC, E.last_name, E.first_name, E.emp_id",
            today.minusDays(90), today);
    }

    /** Q4. The 10 most borrowed tool types in a given month (ties at 10th place are kept). */
    public Table q4TopTypes(YearMonth month) throws SQLException {
        LocalDate first = month.atDay(1), last = month.atEndOfMonth();
        String counts =
            "SELECT T.name AS tool_type, COUNT(*) AS times_borrowed " +
            "FROM checkout C, tool_item I, tool_type T " +
            "WHERE C.asset_tag = I.asset_tag AND I.type_id = T.type_id AND C.out_date BETWEEN ? AND ? GROUP BY T.name";
        return table(new String[]{"Tool type", "Times borrowed"},
            "SELECT X.tool_type, X.times_borrowed FROM (" + counts + ") X " +
            "WHERE 10 > (SELECT COUNT(*) FROM (" + counts + ") Y WHERE Y.times_borrowed > X.times_borrowed) " +
            "ORDER BY X.times_borrowed DESC, X.tool_type", first, last, first, last);
    }

    /** Q5. Which active employees are certified for every tool type a given job needs? */
    public Table q5CertifiedForJob(int jobId, LocalDate today) throws SQLException {
        return table(new String[]{"Emp", "Last name", "First name", "Role", "On this job"},
            "SELECT E.emp_id, E.last_name, E.first_name, E.role, " +
            "  CASE WHEN EXISTS (SELECT * FROM job_assignment A WHERE A.emp_id = E.emp_id AND A.job_id = ?) " +
            "       THEN 'assigned' ELSE '' END " +
            "FROM employee E WHERE E.is_active = 'Y' AND E.role IN ('technician', 'supervisor') " +
            "  AND NOT EXISTS (SELECT * FROM job_tooltype N, tooltype_cert R " +
            "    WHERE N.job_id = ? AND N.type_id = R.type_id " +
            "      AND NOT EXISTS (SELECT * FROM employee_cert H, certification Z " +
            "        WHERE H.emp_id = E.emp_id AND H.cert_id = R.cert_id AND Z.cert_id = H.cert_id " +
            "          AND H.earned_on <= ? AND (Z.valid_days IS NULL OR ? < H.earned_on + Z.valid_days))) " +
            "ORDER BY E.last_name, E.first_name", jobId, jobId, today, today);
    }

    /** Q6. Which in-service tools has nobody borrowed in the last 180 days? */
    public Table q6Unused(LocalDate today) throws SQLException {
        return table(new String[]{"Asset tag", "Tool", "Area", "Shelf", "Bin"},
            "SELECT I.asset_tag, T.name AS tool, L.area, L.shelf, L.bin " +
            "FROM tool_item I, tool_type T, location L " +
            "WHERE I.type_id = T.type_id AND I.location_id = L.location_id AND I.status = 'in_service' " +
            "  AND NOT EXISTS (SELECT * FROM checkout C WHERE C.asset_tag = I.asset_tag AND C.out_date >= ?) " +
            "ORDER BY I.asset_tag", today.minusDays(180));
    }

    /**
     * Q7. Which tools are overdue for calibration or due within 30 days?
     * Uses a LEFT JOIN so a calibrated tool type with no passed calibration at all is listed too.
     */
    public Table q7CalibrationDue(LocalDate today) throws SQLException {
        return table(new String[]{"Asset tag", "Tool", "Last calibrated", "Calibration due", "Days left"},
            "SELECT I.asset_tag, T.name AS tool, MAX(M.service_date) AS last_calibrated, " +
            "  MAX(M.service_date) + T.calibration_interval_days AS calibration_due, " +
            "  MAX(M.service_date) + T.calibration_interval_days - ? AS days_left " +
            "FROM tool_item I JOIN tool_type T ON I.type_id = T.type_id " +
            "LEFT JOIN maintenance_record M ON M.asset_tag = I.asset_tag AND M.kind = 'calibration' " +
            "  AND M.passed = 'Y' AND M.service_date <= ? " +
            "WHERE T.calibration_interval_days IS NOT NULL AND I.status <> 'retired' " +
            "GROUP BY I.asset_tag, T.name, T.calibration_interval_days " +
            "HAVING MAX(M.service_date) IS NULL OR MAX(M.service_date) + T.calibration_interval_days <= ? " +
            "ORDER BY calibration_due NULLS FIRST, I.asset_tag", today, today, today.plusDays(30));
    }

    /** Q8. Which tool types can be issued right now, and how many of each? */
    public Table q8AvailableTypes(LocalDate today) throws SQLException {
        return table(new String[]{"Category", "Tool type", "Available"},
            "SELECT T.category, T.name AS tool_type, COUNT(*) AS available " +
            "FROM tool_item I, tool_type T " +
            "WHERE I.type_id = T.type_id AND I.status = 'in_service' AND I.condition <> 'damaged' " +
            "  AND NOT EXISTS (SELECT * FROM checkout C WHERE C.asset_tag = I.asset_tag AND C.return_date IS NULL) " +
            "  AND (T.calibration_interval_days IS NULL " +
            "       OR EXISTS (SELECT * FROM maintenance_record M WHERE M.asset_tag = I.asset_tag " +
            "                    AND M.kind = 'calibration' AND M.passed = 'Y' AND M.service_date <= ? " +
            "                    AND ? <= M.service_date + T.calibration_interval_days)) " +
            "GROUP BY T.category, T.name ORDER BY T.category, T.name", today, today);
    }
}
