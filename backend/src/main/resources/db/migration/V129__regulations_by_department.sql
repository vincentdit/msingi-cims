-- b200: examination regulations can belong to a department (e.g. Health and Allied Sciences grades on its own scale). A student is graded
-- by the regulations of their programme's department when it has a set covering their level, otherwise by the college's (no department).
ALTER TABLE regulation_sets ADD COLUMN department_id BIGINT REFERENCES departments (id);
COMMENT ON COLUMN regulation_sets.department_id IS 'b200: the department whose programmes follow these regulations; null for the whole college.';
-- one set per award, levels and year for the college, and one for each department
ALTER TABLE regulation_sets DROP CONSTRAINT uq_regulation_sets;
CREATE UNIQUE INDEX uq_regulation_sets ON regulation_sets (tenant_id, award_family, level_from, level_to, effective_year_id, coalesce(department_id, 0));
