-- b294: staff onboarding.
-- 1. A staff record can be made from an existing CIMS account before HR knows the person's gender, category or terms of employment;
--    those details are filled in later (Human resources › Fill missing details). The checks still hold for every value given.
ALTER TABLE staff_members ALTER COLUMN gender DROP NOT NULL;
ALTER TABLE staff_members ALTER COLUMN category DROP NOT NULL;
ALTER TABLE staff_members ALTER COLUMN employment DROP NOT NULL;
-- 2. A temporary password sent by SMS or email (not handed over in person) works only for a short time; after it the person asks for
--    new sign-in details. Null for passwords handed over in person, and once the person has chosen their own.
ALTER TABLE user_accounts ADD COLUMN temporary_password_expires_at TIMESTAMPTZ;
