-- b467 (security assessment of 23 December, N-1): a device that pushes over ADMS names itself by its serial number only, which is
-- printed on it. CIMS now also remembers the address each device connects from (the first one it uses) and holds logs from any
-- other address until the college accepts the new one.
ALTER TABLE biometric_devices ADD COLUMN adms_address         VARCHAR(64);
ALTER TABLE biometric_devices ADD COLUMN adms_address_at      TIMESTAMPTZ;
ALTER TABLE biometric_devices ADD COLUMN adms_pending_address VARCHAR(64);
ALTER TABLE biometric_devices ADD COLUMN adms_pending_at      TIMESTAMPTZ;
ALTER TABLE biometric_devices ADD COLUMN adms_refused         INTEGER NOT NULL DEFAULT 0;

-- b467 (N-2): the documents of requests for places that came to nothing (declined, withdrawn, or never decided once the year ended)
-- are removed after 90 days; the request itself stays for the school's records
ALTER TABLE enrolment_requests ADD COLUMN documents_removed_at TIMESTAMPTZ;
