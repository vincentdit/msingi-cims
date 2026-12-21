-- b441: the schools register keeps the Ministry's record beside NECTA's.
--
-- The Ministry of Education's School Accreditation System (SaS) and NECTA often spell a school differently (Cavendish is KAVENDISHI,
-- EM.19566, at the Ministry and CAVENDISH PRIMARY SCHOOL, PS1604098, at NECTA). So a school keeps both names and both numbers, plus other
-- names it is known by, and how sure the tie between its NECTA centre number and its Ministry registration number is:
--   CONFIRMED  checked against a document or by the school itself
--   LIKELY     same name (or a known alias), region and council
--   NAME_ONLY  same name only, unique in both lists (NECTA's secondary lists give no place)
-- Only places and registration facts are kept, never candidates or results.
ALTER TABLE schools
    ADD COLUMN registered_name  VARCHAR(200),
    ADD COLUMN other_names      VARCHAR(400),
    ADD COLUMN category         VARCHAR(60),
    ADD COLUMN street           VARCHAR(80),
    ADD COLUMN owner_type       VARCHAR(60),
    ADD COLUMN accommodation    VARCHAR(16) CHECK (accommodation IN ('DAY', 'BOARDING', 'DAY_AND_BOARDING')),
    ADD COLUMN registered_on    DATE,
    ADD COLUMN sas_id           VARCHAR(20),
    ADD COLUMN centre_match     VARCHAR(12) CHECK (centre_match IN ('CONFIRMED', 'LIKELY', 'NAME_ONLY'));

CREATE UNIQUE INDEX ux_schools_registration ON schools (upper(registration_no)) WHERE registration_no IS NOT NULL;
CREATE INDEX ix_schools_registered_name ON schools (lower(registered_name));
