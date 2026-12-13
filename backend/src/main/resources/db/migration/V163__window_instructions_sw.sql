-- b319: the admission window's instructions to applicants in Kiswahili too (the portal shows the language the applicant chose)
ALTER TABLE admission_windows ADD COLUMN instructions_sw TEXT;
