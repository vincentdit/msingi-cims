-- b214: the plan by groups and the paper structure (NTA assessment plans; NACTVET's CA upload template).
--  * A group is a module's components of one type in CA or SE (Written, Assignment, Clinical ...). Its weight is a share of the module
--    (Written 10%, Clinical 25% ...) and its items share it equally (WR I, WR II); group_min is the least number of items the
--    curriculum's assessment plan asks for ("a minimum of two theory tests").
--  * A component may carry its paper's structure: duration, OSPE/OSCE stations and minutes per station, and sections
--    (e.g. A: 20 multiple choice x 1 mark ... totalling 100).
ALTER TABLE assessment_components ADD COLUMN group_min SMALLINT CHECK (group_min BETWEEN 1 AND 10);
ALTER TABLE assessment_components ADD COLUMN paper_minutes SMALLINT CHECK (paper_minutes BETWEEN 1 AND 600);
ALTER TABLE assessment_components ADD COLUMN paper_stations SMALLINT CHECK (paper_stations BETWEEN 1 AND 60);
ALTER TABLE assessment_components ADD COLUMN paper_station_minutes NUMERIC(4,1) CHECK (paper_station_minutes > 0 AND paper_station_minutes <= 60);
ALTER TABLE assessment_components ADD COLUMN paper_sections JSONB;   -- [{label, type, questions, marks}] (marks per question)
