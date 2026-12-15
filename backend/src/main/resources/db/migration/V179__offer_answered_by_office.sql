-- b385: the admissions office records an applicant's answer to the offer (accept or decline) on their behalf, from a phone call, a
-- visit, a letter or an email: who recorded it, how the applicant answered, and the office's note. Empty when the applicant answered
-- in the portal.
ALTER TABLE applications
    ADD COLUMN offer_answered_by_name VARCHAR(150),
    ADD COLUMN offer_answered_how     VARCHAR(20),
    ADD COLUMN offer_answered_note    VARCHAR(500);
