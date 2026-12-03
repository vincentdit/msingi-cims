#!/usr/bin/env bash
# Read-only status of TEAPCT on the pilot server, for Documents 11.1-14.1 and the session decks.
# Prints counts only: no names, phones, emails, keys or other personal data. Changes nothing.
# From the PC:  Get-Content tools\teapct-status.sh -Raw | ssh root@178.104.240.146 "tr -d '\r' | bash -s"
cd /opt/msingi-cims && source deploy/scripts/cims-env.sh >/dev/null 2>&1
T=TEAPCT
q() { echo; echo "## $1"; cims exec -T db psql -U postgres -d cims -At -F ' | ' -c "$2" </dev/null 2>&1 | tr -d '\r' || true; }
tid="(select id from tenants where code = '$T')"

echo "# TEAPCT status at $(date '+%Y-%m-%d %H:%M %Z')"
echo; echo "## Server"
df -h / | tail -1
echo "containers: $(cims ps --format '{{.Service}}={{.Status}}' 2>/dev/null | tr '\n' ' ')"
q "Latest migration" "select max(version::int) from flyway_schema_history where success"
q "Institution" "select code, name, coalesce(short_name,'-'), status, coalesce(nactvet_reg_no,'-') from tenants where code = '$T'"
q "Web addresses (host, purpose, HTTPS state)" "select d.host, d.purpose, coalesce(h.state,'not checked') from tenant_domains d left join https_hosts h on lower(h.host) = lower(d.host) where d.tenant_id = $tid order by d.host"
q "Staff accounts (active / with two-step / signed in last 7 days)" "select count(*) filter (where status = 'ACTIVE'), count(*) filter (where mfa_enabled_at is not null), count(*) filter (where last_login_at > now() - interval '7 days') from user_accounts where tenant_id = $tid and user_type = 'STAFF'"
q "Staff by role" "select r.role, count(distinct u.id) from user_accounts u join user_roles r on r.user_id = u.id where u.tenant_id = $tid and u.status = 'ACTIVE' group by r.role order by r.role"
q "Programmes (active / with NACTVET programme ID)" "select count(*) filter (where active), count(*) filter (where active and nactvet_programme_id is not null) from programmes where tenant_id = $tid"
q "Academic years" "select code, start_date, end_date from academic_years where tenant_id = $tid order by code"
q "Admission windows (name, status, opens, closes, programmes, applications)" "select w.name, w.status, w.opens_at::date, w.closes_at::date, (select count(*) from window_programmes p where p.window_id = w.id), (select count(*) from applications a where a.window_id = w.id) from admission_windows w where w.tenant_id = $tid order by w.opens_at"
q "Applications by source, body and status" "select coalesce(source,'-'), coalesce(external_body,'-'), status, count(*) from applications where tenant_id = $tid group by 1,2,3 order by 1,2,3"
q "Selected applicants missing what NACTVET needs" "select count(*), count(*) filter (where coalesce(trim(p.email),'') = ''), count(*) filter (where coalesce(trim(p.postal_address),'') = ''), count(*) filter (where coalesce(trim(p.district),'') = ''), count(*) filter (where coalesce(trim(p.next_of_kin_relation),'') = ''), count(*) filter (where coalesce(trim(p.next_of_kin_address),'') = '') from applications a join applicants p on p.id = a.applicant_id where a.tenant_id = $tid and a.status = 'SELECTED'"
q "NACTVET submissions by channel and status (batches, first, last)" "select channel, status, count(*), min(submitted_at)::date, max(submitted_at)::date from nactvet_submissions where tenant_id = $tid group by 1,2 order by 1,2"
q "Applicants submitted to NACTVET by outcome" "select coalesce(outcome,'PENDING'), count(*) from nactvet_submission_items where tenant_id = $tid group by 1 order by 1"
q "NACTVET verification results read (year, intake, status, count, linked to student)" "select academic_year, intake, coalesce(verification_status,'-'), count(*), count(student_id) from nactvet_verified_applicants where tenant_id = $tid group by 1,2,3 order by 1,2,3"
q "NACTVET keys set (purpose, set on)" "select coalesce(purpose,'UPLOAD'), set_at::date from nactvet_upload_keys where tenant_id = $tid"
q "Import files (kind, status, rows, rows with errors, uploaded, decided)" "select kind, status, total_rows, error_rows, uploaded_at::date, coalesce(decided_at::date::text,'-') from import_batches where tenant_id = $tid order by uploaded_at desc limit 15"
q "Students by status and year of study" "select status, year_of_study, count(*) from students where tenant_id = $tid group by 1,2 order by 1,2"
q "Students (total / no phone / NACTVET number confirmed / portal link sent / signed in)" "select count(*), count(*) filter (where coalesce(trim(s.phone),'') = ''), count(*) filter (where s.nactvet_reg_no_confirmed_at is not null), count(*) filter (where s.portal_link_sent_at is not null), count(*) filter (where u.last_login_at is not null) from students s left join user_accounts u on u.id = s.user_id where s.tenant_id = $tid"
q "Semester registrations by status" "select status, count(*) from semester_registrations where tenant_id = $tid group by 1 order by 1"
q "Fee structures by status" "select status, count(*) from fee_structures where tenant_id = $tid group by 1 order by 1"
q "Invoices by purpose and status (count, total, paid)" "select purpose, status, count(*), sum(total_amount), sum(paid_amount) from invoices where tenant_id = $tid group by 1,2 order by 1,2"
q "Payments (count, amount, first, last)" "select count(*), coalesce(sum(amount),0), min(paid_at)::date, max(paid_at)::date from payments where tenant_id = $tid"
q "Result sheets by status / module results" "select status, count(*) from result_sheets where tenant_id = $tid group by 1 union all select 'module results', count(*) from module_results where tenant_id = $tid"
q "SMS last 30 days by status (messages, SMS parts)" "select status, count(*), sum(coalesce(charged_parts, parts)) from messages where tenant_id = $tid and channel = 'SMS' and created_at > now() - interval '30 days' group by 1 order by 1"
q "SMS bundles bought (units) and SMS charged since the start" "select (select coalesce(sum(units),0) from sms_topups where tenant_id = $tid), (select coalesce(sum(charged_parts),0) from messages where tenant_id = $tid and channel = 'SMS')"
q "Messaging (sender name, email on)" "select coalesce(sender_id,'-'), email_enabled from messaging_settings where tenant_id = $tid"
q "Sender names" "select sender_id, status from sms_sender_names where tenant_id = $tid"
q "Suggestions by status" "select status, count(*) from suggestions where tenant_id = $tid group by 1"
q "Executive (targets set / weekly briefing on)" "select (select count(*) from executive_targets where tenant_id = $tid), coalesce((select enabled::text from executive_briefing_settings where tenant_id = $tid),'not set')"
q "Helpdesk tickets by status" "select status, count(*) from helpdesk_tickets where tenant_id = $tid group by 1"
echo; echo "## Backups"
cims logs --tail=4 backup 2>&1 | tail -4
echo; echo "# end"
