-- b442: a school is registered by the Ministry of Education and examined by NECTA, not NACTVET. A school kept a NACTVET registration
-- number from when it was set up as a college (Cavendish); from now on a school has none (the console clears it when an institution is
-- made a school, and refuses one for a school). Its Ministry registration number and NECTA centre number are in the schools register.
UPDATE tenants SET nactvet_reg_no = NULL WHERE institution_type = 'SCHOOL' AND nactvet_reg_no IS NOT NULL;
