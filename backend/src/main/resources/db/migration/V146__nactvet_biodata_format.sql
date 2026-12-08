-- b250: the layout of NACTVET's updatebiodata request that NACTVET accepted for this college (found with "Try with NACTVET" on one
-- applicant); empty until found, and then every Register job uses it.
ALTER TABLE integration_settings ADD COLUMN nactvet_biodata_format VARCHAR(20);
