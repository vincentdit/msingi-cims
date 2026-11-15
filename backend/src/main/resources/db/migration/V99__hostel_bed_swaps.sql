-- b109: two students swapping hostel beds. One current allocation per bed is now an exclusion constraint that can be checked when
-- the transaction ends (a swap moves both students before the check); everywhere else it is still checked at once.
-- (Roles limited to a campus need no change: user_roles already holds scope_type CAMPUS with the campus as scope_id.)

DROP INDEX uq_hostel_allocations_bed;
ALTER TABLE hostel_allocations ADD CONSTRAINT uq_hostel_allocations_bed
    EXCLUDE USING btree (bed_id WITH =) WHERE (status IN ('ALLOCATED', 'CHECKED_IN')) DEFERRABLE INITIALLY IMMEDIATE;
