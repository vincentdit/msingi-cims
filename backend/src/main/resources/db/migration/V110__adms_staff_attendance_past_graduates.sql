-- b136: fingerprint and face devices that push over their own protocol (ADMS, "iclock"), staff attendance on the same devices,
-- and past graduates brought in from a college's old records.

-- ------------------------------------------------------------------ devices that push over ADMS

-- A device that pushes over ADMS names itself only by its serial number, often to the server's IP address rather than the
-- college's name: this registry (serial number and institution, nothing else) finds the institution before row-level security
-- applies, like sms_provider_refs. Kept in step with biometric_devices by the application.
CREATE TABLE biometric_serials (
    serial_no   VARCHAR(60)   PRIMARY KEY,
    tenant_id   BIGINT        NOT NULL REFERENCES tenants (id),
    device_id   BIGINT        NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_biometric_serials_device ON biometric_serials (tenant_id, device_id);

-- ------------------------------------------------------------------ staff on the devices

ALTER TABLE biometric_people ALTER COLUMN student_id DROP NOT NULL;
ALTER TABLE biometric_people ADD COLUMN staff_member_id BIGINT REFERENCES staff_members (id) ON DELETE CASCADE;
ALTER TABLE biometric_people ADD CONSTRAINT ck_biometric_people_one CHECK ((student_id IS NULL) <> (staff_member_id IS NULL));

ALTER TABLE biometric_punches ADD COLUMN staff_member_id BIGINT REFERENCES staff_members (id) ON DELETE SET NULL;
ALTER TABLE biometric_punches DROP CONSTRAINT biometric_punches_outcome_check;
ALTER TABLE biometric_punches ADD CONSTRAINT biometric_punches_outcome_check
    CHECK (outcome IN ('PRESENT', 'LATE', 'KEPT', 'NO_PERSON', 'NO_SESSION', 'STAFF'));

-- a member of staff's day: first punch in, last punch out
CREATE TABLE staff_attendance_days (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    staff_member_id   BIGINT        NOT NULL REFERENCES staff_members (id) ON DELETE CASCADE,
    day               DATE          NOT NULL,
    first_in          TIMESTAMPTZ   NOT NULL,
    last_out          TIMESTAMPTZ,
    punches           INTEGER       NOT NULL DEFAULT 1,
    late              BOOLEAN       NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_staff_attendance_day UNIQUE (tenant_id, staff_member_id, day)
);
CREATE INDEX ix_staff_attendance_days ON staff_attendance_days (tenant_id, day);
ALTER TABLE staff_attendance_days ENABLE ROW LEVEL SECURITY;
ALTER TABLE staff_attendance_days FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON staff_attendance_days USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- the working day: when it starts and ends, the margin before a member of staff is late, and the working days (1 Monday .. 7 Sunday)
CREATE TABLE staff_attendance_settings (
    tenant_id          BIGINT        PRIMARY KEY REFERENCES tenants (id),
    day_starts         TIME          NOT NULL DEFAULT '07:30',
    day_ends           TIME          NOT NULL DEFAULT '15:30',
    late_after_minutes SMALLINT      NOT NULL DEFAULT 15 CHECK (late_after_minutes BETWEEN 0 AND 240),
    work_days          VARCHAR(7)    NOT NULL DEFAULT '12345' CHECK (work_days ~ '^[1-7]{1,7}$'),
    updated_by_name    VARCHAR(150),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CHECK (day_ends > day_starts)
);
ALTER TABLE staff_attendance_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE staff_attendance_settings FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON staff_attendance_settings USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- ------------------------------------------------------------------ past graduates from a college's old records

ALTER TABLE import_batches DROP CONSTRAINT import_batches_kind_check;
ALTER TABLE import_batches ADD CONSTRAINT import_batches_kind_check CHECK (kind IN ('STUDENTS', 'RESULTS', 'BALANCES', 'SELECTIONS', 'DETAILS', 'GRADUATES'));
