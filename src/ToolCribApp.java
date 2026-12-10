import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;

/*
 * Tool Crib Manager: Java Swing + JDBC + PostgreSQL.  (CS 166 Phase 2)
 *
 * Build and run from the project folder (scripts/run.sh or scripts\run.bat does both):
 *   javac -d out -cp lib/postgresql-42.7.2.jar src/CribService.java src/ToolCribApp.java
 *   java  -cp out:lib/postgresql-42.7.2.jar ToolCribApp
 * On Windows use ; instead of : in the classpath.
 *
 * You sign in as an employee. Your role decides which tabs you see:
 *   everyone     Find tools, My tools
 *   attendant    + Issue / Return
 *   supervisor   + Issue / Return, Jobs, Employees, Reports
 *   maintenance  + Maintenance
 *
 * All SQL and all business-rule checks are in CribService.java.
 */
public class ToolCribApp {
    // Change these to match your PostgreSQL database, or pass -Ddb.url=... -Ddb.user=... -Ddb.password=...
    private static final String URL = System.getProperty("db.url", "jdbc:postgresql://localhost:5432/toolcrib");
    private static final String USER = System.getProperty("db.user", "postgres");
    private static final String PASSWORD = System.getProperty("db.password", "YOUR_PASSWORD");

    // The sample data ends on 18 Nov 2026 (Phase 1, assumption 7). Change "Today" in the app to test other dates.
    private static final LocalDate DEFAULT_TODAY = LocalDate.of(2026, 11, 18);

    private CribService crib;
    private JFrame frame;
    private JTabbedPane tabs;
    private JLabel who;
    private JTextField todayField;
    private JLabel status;

    private CribService.Option me;        // the signed-in employee; me.extra is the role
    private LocalDate today = DEFAULT_TODAY;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new ToolCribApp().start());
    }

    // ------------------------------------------------------------------
    // Start-up, sign-in and the main window
    // ------------------------------------------------------------------

    private void start() {
        try {
            crib = new CribService(URL, USER, PASSWORD);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(null,
                "Could not connect to PostgreSQL:\n" + e.getMessage()
                + "\n\nCheck the connection settings at the top of ToolCribApp.java.",
                "Connection error", JOptionPane.ERROR_MESSAGE);
            System.exit(1);
        }

        frame = new JFrame("Tool Crib Manager");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(1150, 720);
        frame.setLocationRelativeTo(null);
        frame.setLayout(new BorderLayout(8, 8));

        JPanel header = new JPanel(new BorderLayout());
        header.setBorder(BorderFactory.createEmptyBorder(12, 14, 4, 14));
        JLabel title = new JLabel("Tool Crib Manager");
        title.setFont(new Font("SansSerif", Font.BOLD, 24));
        header.add(title, BorderLayout.WEST);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        who = new JLabel();
        todayField = new JTextField(today.toString(), 9);
        JButton applyDate = new JButton("Set date");
        JButton switchUser = new JButton("Switch user");
        right.add(who);
        right.add(Box.createHorizontalStrut(12));
        right.add(new JLabel("Today:"));
        right.add(todayField);
        right.add(applyDate);
        right.add(switchUser);
        header.add(right, BorderLayout.EAST);
        frame.add(header, BorderLayout.NORTH);

        tabs = new JTabbedPane();
        frame.add(tabs, BorderLayout.CENTER);

        status = new JLabel("Connected to " + URL);
        status.setBorder(BorderFactory.createEmptyBorder(4, 14, 10, 14));
        frame.add(status, BorderLayout.SOUTH);

        applyDate.addActionListener(e -> changeDate());
        todayField.addActionListener(e -> changeDate());
        switchUser.addActionListener(e -> { if (signIn()) buildTabs(); });

        if (!signIn()) System.exit(0);
        buildTabs();
        frame.setVisible(true);
    }

    /** Asks who is using the app. Returns false if the user cancels. */
    private boolean signIn() {
        try {
            List<CribService.Option> people = crib.activeEmployees();
            JComboBox<CribService.Option> box = new JComboBox<>(people.toArray(new CribService.Option[0]));
            if (me != null) for (CribService.Option o : people) if (o.id == me.id) box.setSelectedItem(o);
            JPanel p = new JPanel(new BorderLayout(6, 6));
            p.add(new JLabel("Sign in as:"), BorderLayout.NORTH);
            p.add(box, BorderLayout.CENTER);
            p.add(new JLabel("Your role decides which screens you see."), BorderLayout.SOUTH);
            int ok = JOptionPane.showConfirmDialog(frame, p, "Sign in", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (ok != JOptionPane.OK_OPTION || box.getSelectedItem() == null) return false;
            me = (CribService.Option) box.getSelectedItem();
            who.setText("Signed in: " + me.label);
            return true;
        } catch (SQLException e) { sqlError(e); return false; }
    }

    private void changeDate() {
        try {
            today = LocalDate.parse(todayField.getText().trim());
            buildTabs();
            status.setText("Today is now " + today + ". All screens use this date.");
        } catch (DateTimeParseException ex) {
            message("Enter the date as YYYY-MM-DD.");
            todayField.setText(today.toString());
        }
    }

    private boolean is(String... roles) {
        for (String r : roles) if (r.equals(me.extra)) return true;
        return false;
    }

    /** (Re)builds the tabs for the signed-in role, so every screen reloads with the current date. */
    private void buildTabs() {
        String selected = tabs.getSelectedIndex() >= 0 ? tabs.getTitleAt(tabs.getSelectedIndex()) : null;
        tabs.removeAll();
        tabs.addTab("Find tools", findToolsTab());
        tabs.addTab("My tools", myToolsTab());
        if (is("attendant", "supervisor")) tabs.addTab("Issue / Return", issueReturnTab());
        if (is("supervisor")) tabs.addTab("Jobs", jobsTab());
        if (is("supervisor")) tabs.addTab("Employees", employeesTab());
        if (is("maintenance")) tabs.addTab("Maintenance", maintenanceTab());
        if (is("supervisor")) tabs.addTab("Reports", reportsTab());
        if (selected != null) {
            int i = tabs.indexOfTab(selected);
            if (i >= 0) tabs.setSelectedIndex(i);
        }
    }

    // ------------------------------------------------------------------
    // Find tools (everyone)
    // ------------------------------------------------------------------

    private JPanel findToolsTab() {
        JPanel p = basePanel();
        JTextField search = new JTextField();
        JButton find = new JButton("Search");
        JCheckBox onlyAvailable = new JCheckBox("Only tools that can be issued now");
        JTable results = table();

        Runnable run = () -> show(results, () -> crib.searchTools(search.getText(), onlyAvailable.isSelected(), today));
        find.addActionListener(e -> run.run());
        search.addActionListener(e -> run.run());
        onlyAvailable.addActionListener(e -> run.run());

        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(searchBar("Asset tag, tool or category:", search, find), BorderLayout.NORTH);
        top.add(onlyAvailable, BorderLayout.SOUTH);

        JButton details = new JButton("Tool details");
        details.addActionListener(e -> {
            String tag = selected(results, 0);
            if (tag == null) { message("Select a tool first."); return; }
            showToolDetails(tag);
        });
        JButton byType = new JButton("Available tool types");
        byType.addActionListener(e -> showTableDialog("Tool types that can be issued on " + today, () -> crib.q8AvailableTypes(today)));

        p.add(top, BorderLayout.NORTH);
        p.add(new JScrollPane(results), BorderLayout.CENTER);
        if (is("supervisor")) {
            JButton newTool = new JButton("New tool...");
            JButton deleteTool = new JButton("Delete tool");
            newTool.addActionListener(e -> newToolDialog(search, run));
            deleteTool.addActionListener(e -> {
                String tag = selected(results, 0);
                if (tag == null) { message("Select a tool first."); return; }
                if (JOptionPane.showConfirmDialog(frame, "Delete " + tag + "? This cannot be undone.", "Delete tool",
                        JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) return;
                act(() -> { crib.deleteTool(tag); status.setText("Deleted " + tag + "."); run.run(); });
            });
            p.add(buttons(details, byType, newTool, deleteTool), BorderLayout.SOUTH);
        } else {
            p.add(buttons(details, byType), BorderLayout.SOUTH);
        }
        run.run();
        return p;
    }

    /** New tool form (supervisor). The asset tag starts as the next free one; the tool goes in service. */
    private void newToolDialog(JTextField search, Runnable after) {
        try {
            JTextField tag = new JTextField(crib.nextAssetTag());
            JComboBox<CribService.Option> type = new JComboBox<>(crib.toolTypes().toArray(new CribService.Option[0]));
            JComboBox<CribService.Option> location = new JComboBox<>(crib.locations().toArray(new CribService.Option[0]));
            JComboBox<Object> supplier = new JComboBox<>();
            supplier.addItem("(none)");
            for (CribService.Option o : crib.suppliers()) supplier.addItem(o);
            JTextField serial = new JTextField();
            JTextField bought = new JTextField(today.toString());
            JTextField cost = new JTextField();
            JComboBox<String> condition = new JComboBox<>(CribService.NEW_TOOL_CONDITIONS);
            JPanel f = new JPanel(new GridLayout(0, 2, 6, 6));
            f.add(new JLabel("Asset tag (T- and 5 digits):")); f.add(tag);
            f.add(new JLabel("Tool type:")); f.add(type);
            f.add(new JLabel("Location:")); f.add(location);
            f.add(new JLabel("Supplier:")); f.add(supplier);
            f.add(new JLabel("Serial no (optional, max 12):")); f.add(serial);
            f.add(new JLabel("Purchase date (optional):")); f.add(bought);
            f.add(new JLabel("Purchase cost $ (optional):")); f.add(cost);
            f.add(new JLabel("Condition:")); f.add(condition);
            if (JOptionPane.showConfirmDialog(frame, f, "New tool", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
                    != JOptionPane.OK_OPTION) return;
            LocalDate d = null;
            if (!bought.getText().trim().isEmpty()) { d = date(bought, "Purchase date"); if (d == null) return; }
            Double c = null;
            if (!cost.getText().trim().isEmpty()) {
                try { c = Double.parseDouble(cost.getText().trim()); }
                catch (NumberFormatException ex) { message("Enter the cost as a number, e.g. 25.00"); return; }
            }
            LocalDate purchased = d;
            Double price = c;
            String newTag = tag.getText().trim().toUpperCase();
            act(() -> {
                crib.createTool(newTag, ((CribService.Option) type.getSelectedItem()).id,
                    ((CribService.Option) location.getSelectedItem()).id, optionId(supplier),
                    serial.getText(), purchased, price, (String) condition.getSelectedItem(), today);
                status.setText("Added " + newTag + ".");
                search.setText(newTag);
                after.run();
            });
        } catch (SQLException ex) { sqlError(ex); }
    }

    // ------------------------------------------------------------------
    // My tools (everyone)
    // ------------------------------------------------------------------

    private JPanel myToolsTab() {
        JPanel p = basePanel();
        JTable checkouts = table();
        JTable certs = table();
        highlightOverdue(checkouts, 8);
        show(checkouts, () -> crib.checkoutsFor(me.id, today));
        show(certs, () -> crib.certificationsOf(me.id, today));

        JPanel top = titled("My checkouts (open ones first)", new JScrollPane(checkouts));
        JPanel bottom = titled("My certifications", new JScrollPane(certs));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, bottom);
        split.setResizeWeight(0.65);
        p.add(split, BorderLayout.CENTER);
        return p;
    }

    // ------------------------------------------------------------------
    // Issue / Return (attendant, supervisor)
    // ------------------------------------------------------------------

    private JPanel issueReturnTab() {
        JPanel p = basePanel();

        // --- Issue form ---
        JTextField tag = new JTextField(10);
        JComboBox<CribService.Option> borrower = new JComboBox<>();
        JComboBox<Object> job = new JComboBox<>();
        JTextField due = new JTextField(today.plusDays(7).toString(), 10);
        JButton check = new JButton("Check");
        JButton issue = new JButton("Issue tool");
        JLabel verdict = new JLabel(" ");
        verdict.setFont(verdict.getFont().deriveFont(Font.BOLD));

        try {
            for (CribService.Option o : crib.activeEmployees()) if (o.id != me.id) borrower.addItem(o);  // rule 3
        } catch (SQLException e) { sqlError(e); }

        Runnable loadJobs = () -> {
            job.removeAllItems();
            job.addItem("(no job)");
            CribService.Option b = (CribService.Option) borrower.getSelectedItem();
            if (b == null) return;
            try {
                for (CribService.Option o : crib.openJobsFor(b.id, today)) job.addItem(o);   // rule 5
            } catch (SQLException e) { sqlError(e); }
        };
        borrower.addActionListener(e -> { loadJobs.run(); verdict.setText(" "); });
        loadJobs.run();

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;
        addRow(form, c, 0, "Asset tag:", tag, check);
        addRow(form, c, 1, "Borrower:", borrower, null);
        addRow(form, c, 2, "Charge to job:", job, null);
        addRow(form, c, 3, "Due date:", due, issue);
        c.gridx = 1; c.gridy = 4; c.gridwidth = 2;
        form.add(verdict, c);
        JPanel formLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        formLeft.add(form);
        JPanel issuePanel = titled("Issue a tool  (out date = today, " + today + ")", formLeft);

        check.addActionListener(e -> {
            CribService.Option b = (CribService.Option) borrower.getSelectedItem();
            LocalDate d = date(due, "Due date");
            if (b == null || d == null || tag.getText().trim().isEmpty()) { message("Enter an asset tag, borrower and due date."); return; }
            try {
                String why = crib.whyCannotIssue(me.id, tag.getText(), b.id, optionId(job), today, d);
                verdict.setForeground(why == null ? new Color(0, 120, 0) : new Color(170, 0, 0));
                verdict.setText(why == null ? "OK to issue." : "<html>" + why.replace("\n", "<br>") + "</html>");
            } catch (SQLException ex) { sqlError(ex); }
        });

        // --- Open checkouts and return form ---
        JTable open = table();
        highlightOverdue(open, 7);
        Runnable loadOpen = () -> show(open, () -> crib.openCheckouts(today));
        loadOpen.run();

        issue.addActionListener(e -> {
            CribService.Option b = (CribService.Option) borrower.getSelectedItem();
            LocalDate d = date(due, "Due date");
            if (b == null || d == null || tag.getText().trim().isEmpty()) { message("Enter an asset tag, borrower and due date."); return; }
            act(() -> {
                int id = crib.issueTool(me.id, tag.getText(), b.id, optionId(job), today, d);
                verdict.setForeground(new Color(0, 120, 0));
                verdict.setText("Issued as checkout #" + id + ".");
                status.setText("Checkout #" + id + ": " + tag.getText().trim().toUpperCase() + " issued to " + b.label + ", due " + d);
                tag.setText("");
                loadOpen.run();
            });
        });

        JTextField returnDate = new JTextField(today.toString(), 10);
        JComboBox<String> condition = new JComboBox<>(CribService.RETURN_CONDITIONS);
        JButton receive = new JButton("Record return");
        JButton details = new JButton("Tool details");
        receive.addActionListener(e -> {
            Object id = selected(open, 0);
            if (id == null) { message("Select the checkout being returned."); return; }
            LocalDate d = date(returnDate, "Return date");
            if (d == null) return;
            String cond = (String) condition.getSelectedItem();
            act(() -> {
                String result = crib.returnTool(Integer.parseInt(id.toString()), d, cond, today);
                status.setText(result);
                message(result);
                loadOpen.run();
            });
        });
        details.addActionListener(e -> {
            String t = selected(open, 1);
            if (t == null) { message("Select a checkout first."); return; }
            showToolDetails(t);
        });

        JPanel returnBar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        returnBar.add(new JLabel("Return date:"));
        returnBar.add(returnDate);
        returnBar.add(new JLabel("Condition:"));
        returnBar.add(condition);
        returnBar.add(receive);
        returnBar.add(Box.createHorizontalStrut(20));
        returnBar.add(details);

        JPanel openPanel = new JPanel(new BorderLayout(4, 4));
        openPanel.add(new JScrollPane(open), BorderLayout.CENTER);
        openPanel.add(returnBar, BorderLayout.SOUTH);

        p.add(issuePanel, BorderLayout.NORTH);
        p.add(titled("Tools out now  (select one to record its return; overdue in red)", openPanel), BorderLayout.CENTER);
        return p;
    }

    /** The id of the chosen Option, or null when a placeholder like "(no job)" is chosen. */
    private static Integer optionId(JComboBox<Object> box) {
        Object o = box.getSelectedItem();
        return o instanceof CribService.Option ? ((CribService.Option) o).id : null;
    }

    // ------------------------------------------------------------------
    // Jobs (supervisor)
    // ------------------------------------------------------------------

    private JPanel jobsTab() {
        JPanel p = basePanel();
        JTable jobs = table();
        JTable people = table();
        JTable needs = table();
        Runnable loadJobs = () -> show(jobs, () -> crib.jobList());
        Runnable loadDetail = () -> {
            Object id = selected(jobs, 0);
            if (id == null) { clear(people); clear(needs); return; }
            int j = Integer.parseInt(id.toString());
            show(people, () -> crib.jobAssignments(j));
            show(needs, () -> crib.jobNeeds(j));
        };
        jobs.getSelectionModel().addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) loadDetail.run(); });
        loadJobs.run();

        JButton newJob = new JButton("New job...");
        JButton setStatus = new JButton("Change status...");
        JButton certified = new JButton("Who is certified?");
        JButton assign = new JButton("Assign person...");
        JButton unassign = new JButton("Remove person");
        JButton addNeed = new JButton("Add / change tool need...");
        JButton removeNeed = new JButton("Remove tool need");
        JButton deleteJob = new JButton("Delete job");

        newJob.addActionListener(e -> newJobDialog(loadJobs));
        deleteJob.addActionListener(e -> {
            Integer j = selectedInt(jobs, 0);
            if (j == null) { message("Select a job first."); return; }
            if (JOptionPane.showConfirmDialog(frame, "Delete job " + j + "? Its assigned people and tool needs are removed too.",
                    "Delete job", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) return;
            act(() -> { crib.deleteJob(j); status.setText("Deleted job " + j + "."); loadJobs.run(); });
        });
        setStatus.addActionListener(e -> {
            Integer j = selectedInt(jobs, 0);
            if (j == null) { message("Select a job first."); return; }
            Object s = JOptionPane.showInputDialog(frame, "New status:", "Job status", JOptionPane.PLAIN_MESSAGE,
                null, CribService.JOB_STATUSES, selected(jobs, 2));
            if (s != null) act(() -> { crib.setJobStatus(j, s.toString()); loadJobs.run(); });
        });
        certified.addActionListener(e -> {
            Integer j = selectedInt(jobs, 0);
            if (j == null) { message("Select a job first."); return; }
            showTableDialog("Active technicians and supervisors certified for every tool job " + j + " needs",
                () -> crib.q5CertifiedForJob(j, today));
        });
        assign.addActionListener(e -> {
            Integer j = selectedInt(jobs, 0);
            if (j == null) { message("Select a job first."); return; }
            try {
                Object o = JOptionPane.showInputDialog(frame, "Assign to job " + j + ":", "Assign person",
                    JOptionPane.PLAIN_MESSAGE, null, crib.activeEmployees().toArray(), null);
                if (o != null) act(() -> { crib.assignToJob(((CribService.Option) o).id, j, today); loadJobs.run(); select(jobs, 0, j); });
            } catch (SQLException ex) { sqlError(ex); }
        });
        unassign.addActionListener(e -> {
            Integer j = selectedInt(jobs, 0), emp = selectedInt(people, 0);
            if (j == null || emp == null) { message("Select a job and a person on it."); return; }
            act(() -> { crib.unassignFromJob(emp, j); loadJobs.run(); select(jobs, 0, j); });
        });
        addNeed.addActionListener(e -> {
            Integer j = selectedInt(jobs, 0);
            if (j == null) { message("Select a job first."); return; }
            try {
                JComboBox<CribService.Option> type = new JComboBox<>(crib.toolTypes().toArray(new CribService.Option[0]));
                JSpinner qty = new JSpinner(new SpinnerNumberModel(1, 1, 99, 1));
                JPanel f = new JPanel(new GridLayout(0, 2, 6, 6));
                f.add(new JLabel("Tool type:")); f.add(type);
                f.add(new JLabel("Quantity:")); f.add(qty);
                if (JOptionPane.showConfirmDialog(frame, f, "Tool need for job " + j, JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
                    act(() -> { crib.setJobNeed(j, ((CribService.Option) type.getSelectedItem()).id, (Integer) qty.getValue());
                                loadJobs.run(); select(jobs, 0, j); });
            } catch (SQLException ex) { sqlError(ex); }
        });
        removeNeed.addActionListener(e -> {
            Integer j = selectedInt(jobs, 0), t = selectedInt(needs, 0);
            if (j == null || t == null) { message("Select a job and one of its tool needs."); return; }
            act(() -> { crib.removeJobNeed(j, t); loadJobs.run(); select(jobs, 0, j); });
        });

        JPanel left = new JPanel(new BorderLayout(4, 4));
        left.add(new JScrollPane(jobs), BorderLayout.CENTER);
        left.add(buttons(newJob, setStatus, certified, deleteJob), BorderLayout.SOUTH);

        JPanel peoplePanel = new JPanel(new BorderLayout(4, 4));
        peoplePanel.add(new JScrollPane(people), BorderLayout.CENTER);
        peoplePanel.add(buttons(assign, unassign), BorderLayout.SOUTH);
        JPanel needsPanel = new JPanel(new BorderLayout(4, 4));
        needsPanel.add(new JScrollPane(needs), BorderLayout.CENTER);
        needsPanel.add(buttons(addNeed, removeNeed), BorderLayout.SOUTH);
        JSplitPane rightSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
            titled("Assigned people", peoplePanel), titled("Tool needs (planning list)", needsPanel));
        rightSplit.setResizeWeight(0.5);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, titled("Jobs", left), rightSplit);
        split.setResizeWeight(0.55);
        p.add(split, BorderLayout.CENTER);
        return p;
    }

    /** Rule 12: the dialog asks for the first person, and the job and assignment are saved together. */
    private void newJobDialog(Runnable after) {
        try {
            JTextField name = new JTextField(30);
            JTextField desc = new JTextField(30);
            JTextField start = new JTextField(today.toString());
            JTextField end = new JTextField();
            JComboBox<String> st = new JComboBox<>(CribService.JOB_STATUSES);
            JComboBox<CribService.Option> first = new JComboBox<>(crib.activeEmployees().toArray(new CribService.Option[0]));
            JPanel f = new JPanel(new GridLayout(0, 2, 6, 6));
            f.add(new JLabel("Name (max 40):")); f.add(name);
            f.add(new JLabel("Description (max 80):")); f.add(desc);
            f.add(new JLabel("Start date:")); f.add(start);
            f.add(new JLabel("End date (optional):")); f.add(end);
            f.add(new JLabel("Status:")); f.add(st);
            f.add(new JLabel("First person on the job:")); f.add(first);
            if (JOptionPane.showConfirmDialog(frame, f, "New job", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
                    != JOptionPane.OK_OPTION) return;
            LocalDate s = date(start, "Start date");
            if (s == null) return;
            LocalDate e = null;
            if (!end.getText().trim().isEmpty()) { e = date(end, "End date"); if (e == null) return; }
            LocalDate endDate = e;
            act(() -> {
                int id = crib.createJob(name.getText(), desc.getText(), s, endDate, (String) st.getSelectedItem(),
                                        ((CribService.Option) first.getSelectedItem()).id, today);
                status.setText("Created job " + id + ".");
                after.run();
            });
        } catch (SQLException ex) { sqlError(ex); }
    }

    // ------------------------------------------------------------------
    // Employees (supervisor)
    // ------------------------------------------------------------------

    private JPanel employeesTab() {
        JPanel p = basePanel();
        JTable people = table();
        JTable certs = table();
        Runnable load = () -> show(people, () -> crib.employeeList(today));
        Runnable loadCerts = () -> {
            Integer id = selectedInt(people, 0);
            if (id == null) clear(certs); else show(certs, () -> crib.certificationsOf(id, today));
        };
        people.getSelectionModel().addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) loadCerts.run(); });
        load.run();

        JButton newEmployee = new JButton("New employee...");
        JButton toggle = new JButton("Make active / inactive");
        JButton addCert = new JButton("Record certification...");
        JButton history = new JButton("Checkouts");
        newEmployee.addActionListener(e -> newEmployeeDialog(people, load));
        toggle.addActionListener(e -> {
            Integer id = selectedInt(people, 0);
            if (id == null) { message("Select an employee first."); return; }
            boolean nowActive = "Y".equals(selected(people, 4));
            if (id == me.id && nowActive) { message("You cannot make yourself inactive."); return; }
            act(() -> { crib.setActive(id, !nowActive); load.run(); select(people, 0, id); });
        });
        addCert.addActionListener(e -> {
            Integer id = selectedInt(people, 0);
            if (id == null) { message("Select an employee first."); return; }
            try {
                JComboBox<CribService.Option> cert = new JComboBox<>(crib.certifications().toArray(new CribService.Option[0]));
                JTextField earned = new JTextField(today.toString());
                JPanel f = new JPanel(new GridLayout(0, 2, 6, 6));
                f.add(new JLabel("Certification:")); f.add(cert);
                f.add(new JLabel("Earned on:")); f.add(earned);
                if (JOptionPane.showConfirmDialog(frame, f, "Record certification for " + selected(people, 2) + " " + selected(people, 1),
                        JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
                LocalDate d = date(earned, "Earned on");
                if (d == null) return;
                act(() -> { crib.recordCertification(id, ((CribService.Option) cert.getSelectedItem()).id, d, today);
                            load.run(); select(people, 0, id); });
            } catch (SQLException ex) { sqlError(ex); }
        });
        history.addActionListener(e -> {
            Integer id = selectedInt(people, 0);
            if (id == null) { message("Select an employee first."); return; }
            showTableDialog("Checkouts for " + selected(people, 2) + " " + selected(people, 1), () -> crib.checkoutsFor(id, today));
        });

        JPanel top = new JPanel(new BorderLayout(4, 4));
        top.add(new JScrollPane(people), BorderLayout.CENTER);
        top.add(buttons(newEmployee, toggle, addCert, history), BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, titled("Employees", top),
            titled("Certifications of the selected employee", new JScrollPane(certs)));
        split.setResizeWeight(0.65);
        p.add(split, BorderLayout.CENTER);
        return p;
    }

    /** New employee form (supervisor). The employee starts active, with no certifications. */
    private void newEmployeeDialog(JTable people, Runnable after) {
        JTextField first = new JTextField(20);
        JTextField last = new JTextField(20);
        JComboBox<String> role = new JComboBox<>(CribService.ROLES);
        JTextField email = new JTextField(30);
        JTextField phone = new JTextField(12);
        JTextField hired = new JTextField(today.toString());
        JPanel f = new JPanel(new GridLayout(0, 2, 6, 6));
        f.add(new JLabel("First name (max 30):")); f.add(first);
        f.add(new JLabel("Last name (max 30):")); f.add(last);
        f.add(new JLabel("Role:")); f.add(role);
        f.add(new JLabel("Email (must be unique):")); f.add(email);
        f.add(new JLabel("Phone (optional, max 12):")); f.add(phone);
        f.add(new JLabel("Hire date:")); f.add(hired);
        if (JOptionPane.showConfirmDialog(frame, f, "New employee", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
                != JOptionPane.OK_OPTION) return;
        LocalDate d = date(hired, "Hire date");
        if (d == null) return;
        act(() -> {
            int id = crib.createEmployee(first.getText(), last.getText(), (String) role.getSelectedItem(),
                                         email.getText(), phone.getText(), d, today);
            status.setText("Added employee " + id + ". Record their certifications before they borrow tools.");
            after.run();
            select(people, 0, id);
        });
    }

    // ------------------------------------------------------------------
    // Maintenance (maintenance technician)
    // ------------------------------------------------------------------

    private JPanel maintenanceTab() {
        JPanel p = basePanel();
        JTable queue = table();
        Runnable load = () -> show(queue, () -> crib.maintenanceQueue(today));
        load.run();

        JTextField tag = new JTextField(10);
        JTextField date = new JTextField(today.toString(), 10);
        JComboBox<String> kind = new JComboBox<>(CribService.MAINT_KINDS);
        JCheckBox passed = new JCheckBox("Passed", true);
        JTextField cost = new JTextField("0.00", 8);
        JTextField notes = new JTextField(30);
        JButton log = new JButton("Log record");

        JComboBox<String> newStatus = new JComboBox<>(CribService.TOOL_STATUSES);
        JComboBox<String> newCondition = new JComboBox<>(CribService.CONDITIONS);
        newCondition.setSelectedItem("good");
        JButton setStatus = new JButton("Set status");
        JButton details = new JButton("Tool details");

        queue.getSelectionModel().addListSelectionListener(e -> {
            String t = selected(queue, 0);
            if (!e.getValueIsAdjusting() && t != null) {
                tag.setText(t);
                String reason = selected(queue, 4);
                kind.setSelectedItem(reason != null && reason.startsWith("Calibration") || "Never calibrated".equals(reason)
                                     ? "calibration" : "repair");
            }
        });

        log.addActionListener(e -> {
            LocalDate d = date(date, "Service date");
            if (d == null) return;
            double amount;
            try { amount = Double.parseDouble(cost.getText().trim()); }
            catch (NumberFormatException ex) { message("Enter the cost as a number, e.g. 25.00"); return; }
            act(() -> {
                int id = crib.logMaintenance(me.id, tag.getText(), d, (String) kind.getSelectedItem(),
                                             passed.isSelected(), amount, notes.getText(), today);
                status.setText("Logged maintenance record #" + id + " for " + tag.getText().trim().toUpperCase() + ".");
                notes.setText("");
                load.run();
            });
        });
        setStatus.addActionListener(e -> {
            if (tag.getText().trim().isEmpty()) { message("Enter or select an asset tag."); return; }
            act(() -> {
                crib.setToolStatus(me.id, tag.getText(), (String) newStatus.getSelectedItem(), (String) newCondition.getSelectedItem());
                status.setText(tag.getText().trim().toUpperCase() + " is now " + newStatus.getSelectedItem()
                               + " (" + newCondition.getSelectedItem() + ").");
                load.run();
            });
        });
        details.addActionListener(e -> {
            if (tag.getText().trim().isEmpty()) { message("Enter or select an asset tag."); return; }
            showToolDetails(tag.getText().trim().toUpperCase());
        });

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;
        addRow(form, c, 0, "Asset tag:", tag, details);
        JPanel rec = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        rec.add(new JLabel("Date:")); rec.add(date);
        rec.add(new JLabel("Kind:")); rec.add(kind);
        rec.add(passed);
        rec.add(new JLabel("Cost $:")); rec.add(cost);
        rec.add(new JLabel("Notes:")); rec.add(notes);
        addRow(form, c, 1, "Log maintenance:", rec, log);
        JPanel st = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        st.add(new JLabel("Status:")); st.add(newStatus);
        st.add(new JLabel("Condition:")); st.add(newCondition);
        addRow(form, c, 2, "Take in / out of service:", st, setStatus);

        p.add(titled("Work list: tools in repair, and calibrations overdue or due within 30 days", new JScrollPane(queue)),
              BorderLayout.CENTER);
        JPanel formLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        formLeft.add(form);
        p.add(titled("Record work  (select a row above to fill in the asset tag)", formLeft), BorderLayout.SOUTH);
        return p;
    }

    // ------------------------------------------------------------------
    // Reports (supervisor): the eight queries from Phase 1
    // ------------------------------------------------------------------

    private JPanel reportsTab() {
        JPanel p = basePanel();
        String[] names = {
            "Q1. Who has which tools out right now, and for how long?",
            "Q2. Which checkouts are overdue?",
            "Q3. How many checkouts did each employee make in the last 90 days?",
            "Q4. The 10 most borrowed tool types in a month",
            "Q5. Active employees certified for every tool type a job needs",
            "Q6. In-service tools nobody borrowed in the last 180 days",
            "Q7. Tools overdue for calibration or due within 30 days",
            "Q8. Tool types that can be issued now, and how many of each"};
        JComboBox<String> which = new JComboBox<>(names);
        JTextField month = new JTextField(YearMonth.from(today).minusMonths(1).toString(), 7);
        JComboBox<CribService.Option> job = new JComboBox<>();
        try { for (CribService.Option o : crib.jobs()) job.addItem(o); } catch (SQLException e) { sqlError(e); }
        JLabel monthLabel = new JLabel("Month (YYYY-MM):");
        JLabel jobLabel = new JLabel("Job:");
        JButton run = new JButton("Run");
        JLabel count = new JLabel(" ");
        JTable results = table();

        Runnable toggle = () -> {
            int i = which.getSelectedIndex();
            monthLabel.setVisible(i == 3); month.setVisible(i == 3);
            jobLabel.setVisible(i == 4); job.setVisible(i == 4);
        };
        which.addActionListener(e -> toggle.run());
        toggle.run();

        run.addActionListener(e -> {
            int i = which.getSelectedIndex();
            TableSource src;
            switch (i) {
                case 0: src = () -> crib.q1ToolsOut(today); break;
                case 1: src = () -> crib.q2Overdue(today); break;
                case 2: src = () -> crib.q3CheckoutsPerEmployee(today); break;
                case 3:
                    YearMonth m;
                    try { m = YearMonth.parse(month.getText().trim()); }
                    catch (DateTimeParseException ex) { message("Enter the month as YYYY-MM, e.g. 2026-10."); return; }
                    src = () -> crib.q4TopTypes(m); break;
                case 4:
                    CribService.Option j = (CribService.Option) job.getSelectedItem();
                    if (j == null) return;
                    src = () -> crib.q5CertifiedForJob(j.id, today); break;
                case 5: src = () -> crib.q6Unused(today); break;
                case 6: src = () -> crib.q7CalibrationDue(today); break;
                default: src = () -> crib.q8AvailableTypes(today);
            }
            if (show(results, src)) count.setText(results.getModel().getRowCount() + " row(s), as of " + today);
        });

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bar.add(which); bar.add(monthLabel); bar.add(month); bar.add(jobLabel); bar.add(job); bar.add(run);
        p.add(bar, BorderLayout.NORTH);
        p.add(new JScrollPane(results), BorderLayout.CENTER);
        p.add(count, BorderLayout.SOUTH);
        return p;
    }

    // ------------------------------------------------------------------
    // Shared helpers
    // ------------------------------------------------------------------

    private interface TableSource { CribService.Table get() throws SQLException; }
    private interface Action { void run() throws SQLException, CribService.RuleException; }

    /** Runs a write. A broken rule shows a warning; a database error shows an error. */
    private void act(Action a) {
        try {
            a.run();
        } catch (CribService.RuleException e) {
            JOptionPane.showMessageDialog(frame, e.getMessage(), "Not allowed", JOptionPane.WARNING_MESSAGE);
        } catch (SQLException e) {
            sqlError(e);
        }
    }

    /** Loads a query into a table. Returns false if the query failed. */
    private boolean show(JTable table, TableSource src) {
        try {
            CribService.Table t = src.get();
            table.setModel(new DefaultTableModel(t.rows.toArray(new Object[0][]), t.columns) {
                @Override public boolean isCellEditable(int r, int c) { return false; }
                @Override public Class<?> getColumnClass(int c) {      // so numbers sort as numbers
                    for (int r = 0; r < getRowCount(); r++) {
                        Object v = getValueAt(r, c);
                        if (v != null) return v instanceof Number ? Number.class : Object.class;
                    }
                    return Object.class;
                }
            });
            table.setFillsViewportHeight(true);
            fitColumns(table);
            return true;
        } catch (SQLException e) { sqlError(e); return false; }
    }

    /** Sizes each column to its header and contents (first 200 rows), up to 320 pixels. */
    private static void fitColumns(JTable t) {
        for (int c = 0; c < t.getColumnCount(); c++) {
            TableColumn col = t.getColumnModel().getColumn(c);
            int w = t.getTableHeader().getDefaultRenderer()
                     .getTableCellRendererComponent(t, col.getHeaderValue(), false, false, 0, c).getPreferredSize().width;
            for (int r = 0; r < Math.min(t.getRowCount(), 200); r++)
                w = Math.max(w, t.prepareRenderer(t.getCellRenderer(r, c), r, c).getPreferredSize().width);
            col.setPreferredWidth(Math.min(w + 12, 320));
        }
    }

    private void clear(JTable t) { t.setModel(new DefaultTableModel()); }

    private void showTableDialog(String title, TableSource src) {
        JTable t = table();
        if (!show(t, src)) return;
        JScrollPane scroll = new JScrollPane(t);
        scroll.setPreferredSize(new Dimension(800, 400));
        JOptionPane.showMessageDialog(frame, scroll, title + "  (" + t.getModel().getRowCount() + " rows)",
            JOptionPane.PLAIN_MESSAGE);
    }

    private void showToolDetails(String tag) {
        try {
            String text = crib.toolDetails(tag, today);
            if (text == null) { message("No tool has asset tag " + tag + "."); return; }
            JTextArea area = new JTextArea(text, 26, 80);
            area.setEditable(false);
            area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
            area.setCaretPosition(0);
            JOptionPane.showMessageDialog(frame, new JScrollPane(area), "Tool " + tag, JOptionPane.PLAIN_MESSAGE);
        } catch (SQLException e) { sqlError(e); }
    }

    /** Value in the given model column of the selected row, or null if nothing is selected. */
    private static String selected(JTable t, int col) {
        int row = t.getSelectedRow();
        if (row < 0 || col >= t.getModel().getColumnCount()) return null;
        Object v = t.getModel().getValueAt(t.convertRowIndexToModel(row), col);
        return v == null ? null : v.toString();
    }

    private static Integer selectedInt(JTable t, int col) {
        String s = selected(t, col);
        return s == null ? null : Integer.valueOf(s);
    }

    /** Re-selects the row whose column col equals id (after a reload). */
    private static void select(JTable t, int col, int id) {
        for (int r = 0; r < t.getModel().getRowCount(); r++) {
            if (String.valueOf(id).equals(String.valueOf(t.getModel().getValueAt(r, col)))) {
                int v = t.convertRowIndexToView(r);
                t.setRowSelectionInterval(v, v);
                t.scrollRectToVisible(t.getCellRect(v, 0, true));
                return;
            }
        }
    }

    /** Paints a row red when its note column says OVERDUE. */
    private static void highlightOverdue(JTable t, int noteCol) {
        DefaultTableCellRenderer r = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean sel,
                                                                     boolean focus, int row, int col) {
                Component c = super.getTableCellRendererComponent(table, value, sel, focus, row, col);
                boolean late = false;
                if (noteCol < table.getModel().getColumnCount())
                    late = "OVERDUE".equals(table.getModel().getValueAt(table.convertRowIndexToModel(row), noteCol));
                if (!sel) c.setForeground(late ? new Color(170, 0, 0) : table.getForeground());
                setHorizontalAlignment(value instanceof Number ? RIGHT : LEFT);
                return c;
            }
        };
        t.setDefaultRenderer(Object.class, r);
        t.setDefaultRenderer(Number.class, r);
    }

    private LocalDate date(JTextField f, String label) {
        try { return LocalDate.parse(f.getText().trim()); }
        catch (DateTimeParseException e) { message(label + ": enter the date as YYYY-MM-DD."); return null; }
    }

    private static void addRow(JPanel form, GridBagConstraints c, int row, String label, JComponent field, JComponent button) {
        c.gridy = row; c.gridwidth = 1;
        c.gridx = 0; c.fill = GridBagConstraints.NONE; form.add(new JLabel(label), c);
        c.gridx = 1; c.fill = GridBagConstraints.HORIZONTAL; form.add(field, c);
        c.gridx = 2; c.fill = GridBagConstraints.NONE;
        if (button != null) form.add(button, c);
    }

    private static JPanel buttons(JButton... bs) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT));
        for (JButton b : bs) p.add(b);
        return p;
    }

    private static JPanel titled(String title, Component inside) {
        JPanel p = new JPanel(new BorderLayout());
        p.setBorder(BorderFactory.createTitledBorder(title));
        p.add(inside, BorderLayout.CENTER);
        return p;
    }

    private JPanel basePanel() {
        JPanel p = new JPanel(new BorderLayout(8, 8));
        p.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        return p;
    }

    private JPanel searchBar(String label, JTextField field, JButton button) {
        JPanel p = new JPanel(new BorderLayout(8, 0));
        p.add(new JLabel(label), BorderLayout.WEST);
        p.add(field, BorderLayout.CENTER);
        p.add(button, BorderLayout.EAST);
        return p;
    }

    private JTable table() {
        JTable t = new JTable();
        t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        t.setAutoCreateRowSorter(true);
        return t;
    }

    private void message(String text) {
        JOptionPane.showMessageDialog(frame, text);
    }

    private void sqlError(SQLException e) {
        JOptionPane.showMessageDialog(frame, "Query failed:\n" + e.getMessage(), "Database error", JOptionPane.ERROR_MESSAGE);
    }
}
