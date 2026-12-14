-- b371: a group of an assessment plan the college names itself (Seminar presentation, Quiz, Portfolio), beside the types' own groups
--    (Written, Oral ...). Its type still says how it counts (theory or practical); the name is what it is called on the plan.
ALTER TABLE assessment_components ADD COLUMN group_name VARCHAR(80);
