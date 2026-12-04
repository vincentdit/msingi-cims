-- b188: students upload their own photo on the student portal; Registry checks it against the student in person and verifies it.
-- A verified photo is locked: neither the student nor staff can replace it (the Registrar can unlock it with a recorded reason).
-- ID cards are issued only with a verified photo. A photo Registry does not accept is returned with the reason, for a new one.
ALTER TABLE student_photos
    ADD COLUMN status            VARCHAR(10)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'VERIFIED', 'REJECTED')),
    ADD COLUMN uploaded_by       VARCHAR(10)  NOT NULL DEFAULT 'STAFF' CHECK (uploaded_by IN ('STAFF', 'STUDENT')),
    ADD COLUMN verified_by_name  VARCHAR(150),
    ADD COLUMN verified_at       TIMESTAMPTZ,
    ADD COLUMN review_note       VARCHAR(300);

-- photos already on an ID card were accepted by Registry when the card was issued
UPDATE student_photos p SET status = 'VERIFIED', verified_at = now(), verified_by_name = 'Registry (card issued before b188)'
 WHERE EXISTS (SELECT 1 FROM student_id_cards c WHERE c.student_id = p.student_id);
