#!/usr/bin/env bash
# Read-only: are TEAPCT's 347 selected applicants (still SELECTED in CIMS) already verified by NACTVET or already CIMS students?
# Counts only. Changes nothing.
# From the PC:  Get-Content tools\teapct-selected-check.sh -Raw | ssh root@178.104.240.146 "tr -d '\r' | bash -s"
cd /opt/msingi-cims && source deploy/scripts/cims-env.sh >/dev/null 2>&1
q() { echo; echo "## $1"; cims exec -T db psql -U postgres -d cims -At -F ' | ' -c "$2" </dev/null 2>&1 | tr -d '\r' || true; }
T="(select id from tenants where code = 'TEAPCT')"
SEL="select a.id, a.eligibility_check, p.id as applicant_id, upper(regexp_replace(coalesce(p.necta_index_number,''), '[^A-Za-z0-9]', '', 'g')) as ix, p.necta_exam_year as yr,
       upper(btrim(p.first_name)) fn, upper(btrim(p.surname)) sn, p.date_of_birth dob, wp.programme_id
     from applications a join applicants p on p.id = a.applicant_id left join window_programmes wp on wp.id = a.selected_window_programme_id
     where a.tenant_id = $T and a.status = 'SELECTED'"
echo "# TEAPCT selected applicants against NACTVET and CIMS students, $(date '+%Y-%m-%d %H:%M %Z')"
q "Selected (total, not eligible, ready)" "with s as ($SEL) select count(*), count(*) filter (where eligibility_check = 'NOT_ELIGIBLE'), count(*) filter (where coalesce(eligibility_check,'') <> 'NOT_ELIGIBLE') from s"
q "Linked to a NACTVET verification result (any year): by outcome and status" "with s as ($SEL) select v.academic_year, v.intake, v.outcome, coalesce(v.verification_status,'-'), count(distinct s.id) from s join nactvet_verified_applicants v on v.application_id = s.id or v.applicant_id = s.applicant_id group by 1,2,3,4 order by 1,2,3,4"
q "Matched to a NACTVET 2026 result by Form Four index (letters and digits), whatever the link" "with s as ($SEL) select v.outcome, coalesce(v.verification_status,'-'), count(distinct s.id) from s join nactvet_verified_applicants v on v.academic_year like '2026%' and v.index_key <> '' and (v.index_key = s.ix or v.index_key = s.ix || s.yr::text) group by 1,2 order by 1,2"
q "Matched to a CIMS student by first name, surname and date of birth (same programme / any programme)" "with s as ($SEL) select count(distinct s.id) filter (where st.programme_id = s.programme_id), count(distinct s.id) from s join students st on st.tenant_id = $T and upper(btrim(st.first_name)) = s.fn and upper(btrim(st.surname)) = s.sn and st.date_of_birth = s.dob"
q "Matched to a CIMS student by first name and surname only (dates of birth differ or missing)" "with s as ($SEL) select count(distinct s.id) from s join students st on st.tenant_id = $T and upper(btrim(st.first_name)) = s.fn and upper(btrim(st.surname)) = s.sn where st.date_of_birth is distinct from s.dob"
q "Not matched to any CIMS student by name" "with s as ($SEL) select count(*) from s where not exists (select 1 from students st where st.tenant_id = $T and upper(btrim(st.first_name)) = s.fn and upper(btrim(st.surname)) = s.sn)"
q "CIMS students in year 1 of 2026/2027 (from NACTVET's list)" "select count(*) from students s join academic_years y on y.id = s.entry_academic_year_id where s.tenant_id = $T and y.code = '2026/2027' and s.year_of_study = 1"
echo; echo "# end"
