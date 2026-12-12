-- b295: departments are the college's own (Community Development, ICT, Agriculture ...), not NACTVET's boards.
-- Programmes taken from NACTVET's catalogue used to be put in a department named after NACTVET's board (SAT, BTP, HAS ...).
-- Those departments are now marked as placeholders: the college creates its own departments and moves the programmes into them;
-- a placeholder that no longer holds a programme is switched off. New programmes from NACTVET go to one placeholder,
-- "Not yet in a department", until the college puts them in one of its departments.
ALTER TABLE departments ADD COLUMN placeholder BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE departments d SET placeholder = TRUE
WHERE upper(d.code) IN (SELECT DISTINCT upper(regexp_replace(board_code, '[^A-Za-z0-9]', '', 'g')) FROM nactvet_programmes WHERE board_code IS NOT NULL)
   OR (upper(d.code) = 'GEN' AND d.name = 'General Studies');
