-- b165: the key NACTVET gives a college for checking the balance of its verification fee (api/payment/{reference}/{key}), kept
-- like the upload key: encrypted with the data key, never sent back to a screen, only its last four shown. Without it, the balance
-- is asked with the upload key.
ALTER TABLE nactvet_upload_keys ADD COLUMN purpose VARCHAR(7) NOT NULL DEFAULT 'UPLOAD' CHECK (purpose IN ('UPLOAD', 'PAYMENT'));
ALTER TABLE nactvet_upload_keys DROP CONSTRAINT nactvet_upload_keys_pkey;
ALTER TABLE nactvet_upload_keys ADD PRIMARY KEY (tenant_id, purpose);
