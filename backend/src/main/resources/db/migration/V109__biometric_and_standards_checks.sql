-- b135: biometric attendance (NACTVET Std 3 asks for attendance on biometric registers) and the last figures of the standards the
-- self-assessment measures: digitised delivery, trainers' timetabled hours, mentors' daily load and library seats.

-- ------------------------------------------------------------------ biometric attendance

-- a fingerprint or face device that posts its punches to CIMS (or whose exports are imported); the key is shown once
CREATE TABLE biometric_devices (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    name              VARCHAR(100)  NOT NULL,
    serial_no         VARCHAR(60),
    venue_id          BIGINT        REFERENCES teaching_venues (id) ON DELETE SET NULL,
    key_hash          VARCHAR(64)   NOT NULL,
    key_hint          VARCHAR(8)    NOT NULL,
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    last_seen_at      TIMESTAMPTZ,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_biometric_device_key ON biometric_devices (key_hash);
ALTER TABLE biometric_devices ENABLE ROW LEVEL SECURITY;
ALTER TABLE biometric_devices FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON biometric_devices USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- the number a student is enrolled under on the devices, when it is not the registration number
CREATE TABLE biometric_people (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    person_ref        VARCHAR(40)   NOT NULL,
    student_id        BIGINT        NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_biometric_people UNIQUE (tenant_id, person_ref)
);
CREATE INDEX ix_biometric_people_student ON biometric_people (tenant_id, student_id);
ALTER TABLE biometric_people ENABLE ROW LEVEL SECURITY;
ALTER TABLE biometric_people FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON biometric_people USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- every punch received, and what became of it
CREATE TABLE biometric_punches (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    device_id         BIGINT        REFERENCES biometric_devices (id) ON DELETE SET NULL,
    person_ref        VARCHAR(40)   NOT NULL,
    punched_at        TIMESTAMPTZ   NOT NULL,
    source            VARCHAR(6)    NOT NULL CHECK (source IN ('DEVICE', 'IMPORT')),
    student_id        BIGINT        REFERENCES students (id) ON DELETE SET NULL,
    session_id        BIGINT        REFERENCES class_sessions (id) ON DELETE SET NULL,
    outcome           VARCHAR(10)   NOT NULL CHECK (outcome IN ('PRESENT', 'LATE', 'KEPT', 'NO_PERSON', 'NO_SESSION')),
    received_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    received_by_name  VARCHAR(150),
    CONSTRAINT uq_biometric_punch UNIQUE (tenant_id, person_ref, punched_at)
);
CREATE INDEX ix_biometric_punches ON biometric_punches (tenant_id, punched_at);
CREATE INDEX ix_biometric_punches_open ON biometric_punches (tenant_id, outcome) WHERE outcome IN ('NO_PERSON', 'NO_SESSION');
ALTER TABLE biometric_punches ENABLE ROW LEVEL SECURITY;
ALTER TABLE biometric_punches FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON biometric_punches USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- attendance a device recorded
ALTER TABLE attendance_records ALTER COLUMN source TYPE VARCHAR(9);
ALTER TABLE attendance_records DROP CONSTRAINT IF EXISTS attendance_records_source_check;
ALTER TABLE attendance_records ADD CONSTRAINT attendance_records_source_check CHECK (source IN ('REGISTER', 'SELF', 'BIOMETRIC'));

-- ------------------------------------------------------------------ the last figures the self-assessment measures

ALTER TABLE standards_settings ADD COLUMN digital_delivery_pct SMALLINT NOT NULL DEFAULT 5 CHECK (digital_delivery_pct BETWEEN 0 AND 100);
ALTER TABLE standards_settings ADD COLUMN trainer_max_hours SMALLINT NOT NULL DEFAULT 40 CHECK (trainer_max_hours BETWEEN 1 AND 80);
ALTER TABLE standards_settings ADD COLUMN mentor_max_per_day SMALLINT NOT NULL DEFAULT 5 CHECK (mentor_max_per_day BETWEEN 1 AND 50);
ALTER TABLE standards_settings ADD COLUMN library_seats_pct SMALLINT NOT NULL DEFAULT 10 CHECK (library_seats_pct BETWEEN 0 AND 100);
ALTER TABLE standards_settings ADD COLUMN library_seats INTEGER CHECK (library_seats IS NULL OR library_seats >= 0);
