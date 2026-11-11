-- NACTVET's enrolled students (api-out-service/enrolledall), read to find students' NACTVET registration numbers.
ALTER TABLE integration_calls DROP CONSTRAINT integration_calls_system_check;
ALTER TABLE integration_calls ADD CONSTRAINT integration_calls_system_check
    CHECK (system IN ('NECTA', 'NACTVET', 'NACTVET_AWARDS', 'NACTVET_CATALOGUE', 'NACTVET_CURRICULUM', 'NACTVET_MARKS', 'NACTVET_ENROLMENT',
                      'NACTVET_SUBMISSION', 'GEPG', 'COLLECTION', 'SMS', 'HESLB', 'NIDA', 'MUSE', 'TAMISEMI', 'NHIF'));
