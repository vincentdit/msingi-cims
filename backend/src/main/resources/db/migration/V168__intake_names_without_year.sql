-- b326: an intake (September, March) comes back every year; its year is the academic year the student joined in.
-- An intake added as "September 2026" showed every student of that intake as "2022/2023 · September 2026".
-- The year is taken out of intake names, unless the college already has another intake with the plain name.
WITH cleaned AS (
    SELECT id, tenant_id,
           btrim(regexp_replace(regexp_replace(name, '\(?\m(19|20)[0-9]{2}(\s*[/-]\s*[0-9]{2,4})?\M\)?', ' ', 'g'), '\s+', ' ', 'g'), ' ,-/·') AS clean
    FROM intakes
)
UPDATE intakes i SET name = c.clean
FROM cleaned c
WHERE i.id = c.id AND c.clean <> '' AND c.clean <> i.name
  AND NOT EXISTS (SELECT 1 FROM intakes o WHERE o.tenant_id = i.tenant_id AND o.id <> i.id AND lower(o.name) = lower(c.clean));
