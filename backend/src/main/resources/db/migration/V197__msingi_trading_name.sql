-- b482: Msingi Technologies is a registered business name (BRELA No. 723845), not a limited company. Invoices, receipts and statements
-- from Msingi carry the name Msingi Technologies and its TIN (118-847-016). A name or TIN Msingi has already changed is left alone.
ALTER TABLE platform_billing_settings ALTER COLUMN company_name SET DEFAULT 'Msingi Technologies';
UPDATE platform_billing_settings
   SET company_name = 'Msingi Technologies'
 WHERE company_name IN ('Msingi Technologies Ltd', 'Msingi Technologies Limited');
UPDATE platform_billing_settings SET tin = '118-847-016' WHERE tin IS NULL OR btrim(tin) = '';
UPDATE platform_billing_settings
   SET channels = replace(replace(channels::text, 'Msingi Technologies Ltd', 'Msingi Technologies'), 'Msingi Technologies Limited', 'Msingi Technologies')::jsonb
 WHERE channels::text ~ 'Msingi Technologies (Ltd|Limited)';
