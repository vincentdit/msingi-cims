-- b457: a school's subject is taught in every term of the year, so the same module sits in one curriculum once per term. A college's
-- curriculum still lists a module once: its editor refuses a repeated module (DUPLICATE_MODULE) before anything is saved.
ALTER TABLE curriculum_modules DROP CONSTRAINT uq_curriculum_modules;
ALTER TABLE curriculum_modules ADD CONSTRAINT uq_curriculum_modules UNIQUE (curriculum_id, module_id, year_of_study, semester_no);
