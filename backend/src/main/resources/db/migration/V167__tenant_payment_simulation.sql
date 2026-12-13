-- b323: payment simulation for one institution during its testing (set by Msingi in the platform console, never by the college),
-- until a date at most 30 days ahead; NULL or past = real payments only. CIMS_ALLOW_PAYMENT_SIMULATION still opens it everywhere.
ALTER TABLE tenants ADD COLUMN payment_simulation_until TIMESTAMPTZ;
