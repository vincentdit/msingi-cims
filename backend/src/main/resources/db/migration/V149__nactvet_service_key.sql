-- b265: the college's own NACTVET pair for its student services (changestatus, nextlevel): the authorization key and api_code NACTVET
-- issues to the institution. Kept like the upload and payment keys: encrypted with the data key, never sent back to a screen, only the
-- last four shown. Without them status changes and next levels go with the server's shared pair (NACTVET answered 604 "Currently
-- enrolled in another institution" with it for a student it lists at the college).
DO $$
DECLARE c text;
BEGIN
  FOR c IN SELECT conname FROM pg_constraint WHERE conrelid = 'nactvet_upload_keys'::regclass AND contype = 'c'
           AND pg_get_constraintdef(oid) LIKE '%purpose%' LOOP
    EXECUTE format('ALTER TABLE nactvet_upload_keys DROP CONSTRAINT %I', c);
  END LOOP;
END $$;
ALTER TABLE nactvet_upload_keys ADD CONSTRAINT nactvet_upload_keys_purpose_check CHECK (purpose IN ('UPLOAD', 'PAYMENT', 'SERVICE', 'APICODE'));
