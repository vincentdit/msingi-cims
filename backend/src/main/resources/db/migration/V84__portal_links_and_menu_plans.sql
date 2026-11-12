-- b83: students sent a personal link by SMS to set their portal password; menu plans (groups of CIMS parts) in a Msingi subscription.

-- ---------------------------------------------------------------------------------------------------------------- portal links
ALTER TABLE students ADD COLUMN portal_link_sent_at TIMESTAMPTZ;

-- A personal link to set the student portal password: sent by SMS, used once, valid 30 days
CREATE TABLE portal_access_links (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    student_id       BIGINT        NOT NULL REFERENCES students (id),
    user_id          BIGINT        NOT NULL REFERENCES user_accounts (id),
    token_hash       CHAR(64)      NOT NULL UNIQUE,
    sent_to_phone    VARCHAR(20)   NOT NULL,
    expires_at       TIMESTAMPTZ   NOT NULL,
    used_at          TIMESTAMPTZ,
    revoked_at       TIMESTAMPTZ,
    created_by_name  VARCHAR(150)  NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_portal_access_links_student ON portal_access_links (tenant_id, student_id);

-- A sending of links to a group of students, run in the background
CREATE TABLE portal_access_sends (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    scope            VARCHAR(300)  NOT NULL,               -- e.g. "ODIT, year 2, not sent before"
    status           VARCHAR(8)    NOT NULL CHECK (status IN ('RUNNING', 'DONE', 'FAILED', 'STOPPED')),
    students         INT           NOT NULL DEFAULT 0,
    done             INT           NOT NULL DEFAULT 0,
    sent             INT           NOT NULL DEFAULT 0,
    not_sent         INT           NOT NULL DEFAULT 0,
    message          VARCHAR(1000),
    started_by_name  VARCHAR(150)  NOT NULL,
    started_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    finished_at      TIMESTAMPTZ
);

-- The students a sending could not reach, and why
CREATE TABLE portal_access_lines (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT        NOT NULL REFERENCES tenants (id),
    send_id     BIGINT        NOT NULL REFERENCES portal_access_sends (id),
    student_id  BIGINT        NOT NULL REFERENCES students (id),
    reason      VARCHAR(300)  NOT NULL
);
CREATE INDEX ix_portal_access_lines ON portal_access_lines (send_id);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['portal_access_links', 'portal_access_sends', 'portal_access_lines']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;

-- ---------------------------------------------------------------------------------------------------------------- menu plans
-- Groups of CIMS parts (staff menu items) Msingi sells: a subscription's plan turns the parts outside it off for the institution.
-- Platform data: no tenant. all_pages includes every part, also parts added to CIMS later.
CREATE TABLE menu_plans (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code             VARCHAR(30)    NOT NULL UNIQUE,
    name             VARCHAR(80)    NOT NULL,
    description      VARCHAR(500),
    all_pages        BOOLEAN        NOT NULL DEFAULT FALSE,
    pages            VARCHAR(40)[]  NOT NULL DEFAULT '{}',
    active           BOOLEAN        NOT NULL DEFAULT TRUE,
    sort_order       SMALLINT       NOT NULL DEFAULT 0,
    updated_by_name  VARCHAR(150),
    updated_at       TIMESTAMPTZ    NOT NULL DEFAULT now()
);

INSERT INTO menu_plans (code, name, description, pages, sort_order, updated_by_name) VALUES
('BASIC', 'Basic', 'Admissions, registry, teaching, examinations, fees and communication.',
 ARRAY['approvals', 'reports', 'almanac', 'organisation', 'windows', 'applications', 'programmes', 'students', 'statusChanges', 'transfers',
       'semesterRegistrations', 'graduations', 'nactvetReturns', 'verifications', 'myTeaching', 'timetable', 'calendar', 'curricula', 'teaching',
       'marks', 'examsOffice', 'examTimetable', 'eligibility', 'results', 'appeals', 'amendments', 'regulations', 'financeOverview', 'finance',
       'sponsors', 'waivers', 'notices', 'messages', 'audit', 'imports', 'letters', 'integrations'], 1, 'Msingi (b83)'),
('STANDARD', 'Standard', 'Basic, with student services, health insurance, competence, quality assurance, alumni and the helpdesk.',
 ARRAY['approvals', 'reports', 'almanac', 'organisation', 'windows', 'applications', 'programmes', 'students', 'statusChanges', 'transfers',
       'semesterRegistrations', 'graduations', 'nactvetReturns', 'verifications', 'myTeaching', 'timetable', 'calendar', 'curricula', 'teaching',
       'marks', 'examsOffice', 'examTimetable', 'eligibility', 'results', 'appeals', 'amendments', 'regulations', 'financeOverview', 'finance',
       'sponsors', 'waivers', 'notices', 'messages', 'audit', 'imports', 'letters', 'integrations',
       'healthInsurance', 'alumni', 'competence', 'quality', 'clearance', 'hostels', 'ipt', 'library', 'welfare', 'helpdesk'], 2, 'Msingi (b83)');
INSERT INTO menu_plans (code, name, description, all_pages, sort_order, updated_by_name) VALUES
('FULL', 'Full', 'Every part of CIMS, with staff, payroll, procurement and assets.', TRUE, 3, 'Msingi (b83)');

ALTER TABLE billing_contracts ADD COLUMN menu_plan_id BIGINT REFERENCES menu_plans (id);

-- A part turned off because the subscription's plan leaves it out (null when Msingi turned it off by hand)
ALTER TABLE institution_pages_off ADD COLUMN plan_code VARCHAR(30);
