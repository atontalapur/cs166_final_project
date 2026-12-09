CREATE TABLE employee (
    emp_id      INTEGER,
    first_name  CHAR(30) NOT NULL,
    last_name   CHAR(30) NOT NULL,
    role        CHAR(12) NOT NULL,
    email       CHAR(60) NOT NULL,
    phone       CHAR(12),
    hire_date   DATE     NOT NULL,
    is_active   CHAR(1)  NOT NULL,
    PRIMARY KEY (emp_id),
    UNIQUE (email)
);

CREATE TABLE certification (
    cert_id     INTEGER,
    name        CHAR(60) NOT NULL,
    description CHAR(100),
    valid_days  INTEGER,
    PRIMARY KEY (cert_id),
    UNIQUE (name)
);

CREATE TABLE tool_type (
    type_id                   INTEGER,
    name                      CHAR(40) NOT NULL,
    category                  CHAR(12) NOT NULL,
    description               CHAR(60),
    calibration_interval_days INTEGER,
    PRIMARY KEY (type_id),
    UNIQUE (name)
);

CREATE TABLE location (
    location_id INTEGER,
    area        CHAR(20) NOT NULL,
    shelf       CHAR(4)  NOT NULL,
    bin         CHAR(4)  NOT NULL,
    PRIMARY KEY (location_id),
    UNIQUE (area, shelf, bin)
);

CREATE TABLE supplier (
    supplier_id INTEGER,
    name        CHAR(40) NOT NULL,
    phone       CHAR(12),
    email       CHAR(60),
    PRIMARY KEY (supplier_id),
    UNIQUE (name),
    UNIQUE (email)
);

CREATE TABLE tool_item (
    asset_tag     CHAR(7),
    type_id       INTEGER  NOT NULL,
    location_id   INTEGER  NOT NULL,
    supplier_id   INTEGER,
    serial_no     CHAR(12),
    purchase_date DATE,
    purchase_cost REAL,
    condition     CHAR(8)  NOT NULL,
    status        CHAR(10) NOT NULL,
    PRIMARY KEY (asset_tag),
    UNIQUE (type_id, serial_no),
    FOREIGN KEY (type_id) REFERENCES tool_type,
    FOREIGN KEY (location_id) REFERENCES location,
    FOREIGN KEY (supplier_id) REFERENCES supplier
        ON DELETE SET NULL
);

CREATE TABLE job (
    job_id      INTEGER,
    name        CHAR(40) NOT NULL,
    description CHAR(80),
    start_date  DATE     NOT NULL,
    end_date    DATE,
    status      CHAR(10) NOT NULL,
    PRIMARY KEY (job_id)
);

CREATE TABLE checkout (
    checkout_id      INTEGER,
    asset_tag        CHAR(7) NOT NULL,
    borrower_id      INTEGER NOT NULL,
    issued_by_id     INTEGER NOT NULL,
    job_id           INTEGER,
    out_date         DATE    NOT NULL,
    due_date         DATE    NOT NULL,
    return_date      DATE,
    return_condition CHAR(8),
    PRIMARY KEY (checkout_id),
    FOREIGN KEY (asset_tag) REFERENCES tool_item,
    FOREIGN KEY (borrower_id) REFERENCES employee,
    FOREIGN KEY (issued_by_id) REFERENCES employee,
    FOREIGN KEY (job_id) REFERENCES job
);

CREATE TABLE maintenance_record (
    record_id       INTEGER,
    asset_tag       CHAR(7)  NOT NULL,
    performed_by_id INTEGER  NOT NULL,
    service_date    DATE     NOT NULL,
    kind            CHAR(12) NOT NULL,
    passed          CHAR(1)  NOT NULL,
    cost            REAL     NOT NULL,
    notes           CHAR(60),
    PRIMARY KEY (record_id),
    FOREIGN KEY (asset_tag) REFERENCES tool_item,
    FOREIGN KEY (performed_by_id) REFERENCES employee
);

CREATE TABLE employee_cert (
    emp_id    INTEGER,
    cert_id   INTEGER,
    earned_on DATE NOT NULL,
    PRIMARY KEY (emp_id, cert_id),
    FOREIGN KEY (emp_id) REFERENCES employee
        ON DELETE CASCADE,
    FOREIGN KEY (cert_id) REFERENCES certification
);

CREATE TABLE tooltype_cert (
    type_id INTEGER,
    cert_id INTEGER,
    PRIMARY KEY (type_id, cert_id),
    FOREIGN KEY (type_id) REFERENCES tool_type
        ON DELETE CASCADE,
    FOREIGN KEY (cert_id) REFERENCES certification
);

CREATE TABLE job_tooltype (
    job_id   INTEGER,
    type_id  INTEGER,
    quantity INTEGER NOT NULL,
    PRIMARY KEY (job_id, type_id),
    FOREIGN KEY (job_id) REFERENCES job
        ON DELETE CASCADE,
    FOREIGN KEY (type_id) REFERENCES tool_type
);

CREATE TABLE job_assignment (
    emp_id      INTEGER,
    job_id      INTEGER,
    assigned_on DATE NOT NULL,
    PRIMARY KEY (emp_id, job_id),
    FOREIGN KEY (emp_id) REFERENCES employee,
    FOREIGN KEY (job_id) REFERENCES job
        ON DELETE CASCADE
);
