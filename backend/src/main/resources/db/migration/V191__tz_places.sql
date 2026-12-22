-- b453: reference points for Tanzania's regions, districts and wards (GeoNames, CC BY 4.0), loaded at start-up from geo/tz-places.csv.
-- Platform-wide, like the schools register: no tenant and no row security. Used to put the register's schools on a map at the place
-- named in the Ministry's list: a ward's point where the ward is known, else the district's or the region's. The point is the place's,
-- never a surveyed position of the school.
CREATE TABLE tz_places (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind         VARCHAR(8)    NOT NULL CHECK (kind IN ('REGION', 'DISTRICT', 'WARD')),
    region       VARCHAR(60)   NOT NULL,
    district     VARCHAR(80),
    ward         VARCHAR(80),
    latitude     NUMERIC(8, 5) NOT NULL,
    longitude    NUMERIC(8, 5) NOT NULL,
    geonames_id  BIGINT
);
CREATE INDEX ix_tz_places_region ON tz_places (lower(region));

ALTER TABLE schools ADD COLUMN latitude NUMERIC(8, 5);
ALTER TABLE schools ADD COLUMN longitude NUMERIC(8, 5);
-- how close the point is: WARD, DISTRICT or REGION; NONE when the school's place could not be found; null = not looked up yet
ALTER TABLE schools ADD COLUMN place_match VARCHAR(8) CHECK (place_match IN ('WARD', 'DISTRICT', 'REGION', 'NONE'));

-- the parent's ward on a request for a place, chosen with the same region → district → ward → street picker as applicants use
ALTER TABLE enrolment_requests ADD COLUMN ward VARCHAR(80);
