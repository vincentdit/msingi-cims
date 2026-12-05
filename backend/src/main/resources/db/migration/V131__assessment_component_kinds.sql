-- b207 (Examination Guidelines for Health Training Institutions, 2020): each assessment component has a type — theory test or paper,
-- oral, practical (OSPE), clinical (OSCE), assignment, project work / operational research, field work. Theory tests, assignments
-- and projects make up a module's THEORY component; oral, practical, clinical and field work its PRACTICAL component.
ALTER TABLE assessment_components ADD COLUMN kind VARCHAR(20)
    CHECK (kind IN ('THEORY', 'ORAL', 'PRACTICAL', 'CLINICAL', 'ASSIGNMENT', 'PROJECT', 'FIELD_WORK'));

-- A department may ask for an aggregate CA average (e.g. 50%) in the theory component, and in the practical component where the
-- module has one, before a student sits the semester examination (Guidelines 4.3.2 e and f).
ALTER TABLE exam_eligibility_rules ADD COLUMN ca_min_percent NUMERIC(5,2) CHECK (ca_min_percent BETWEEN 0 AND 100);
