#!/usr/bin/env bash
# Read-only status of the whole CIMS platform, for the status sections of Documents 01-14.
# Prints settings modes (never secret values), counts per institution and server checks. Changes nothing.
# From the PC:  Get-Content tools\platform-status.sh -Raw | ssh root@178.104.240.146 "tr -d '\r' | bash -s"
cd /opt/msingi-cims && source deploy/scripts/cims-env.sh >/dev/null 2>&1
q() { echo; echo "## $1"; cims exec -T db psql -U postgres -d cims -At -F ' | ' -c "$2" </dev/null 2>&1 | tr -d '\r' || true; }
echo "# CIMS platform status at $(date '+%Y-%m-%d %H:%M %Z')"
echo; echo "## Server"
echo "os: $(. /etc/os-release; echo $PRETTY_NAME); cpus: $(nproc); memory: $(free -h | awk '/Mem:/{print $2" total, "$7" available"}')"
df -h / | tail -1
echo "containers: $(cims ps --format '{{.Service}}={{.Status}}' 2>/dev/null | tr '\n' ' ')"
echo "ufw: $(ufw status 2>/dev/null | head -1)"; echo "fail2ban: $(systemctl is-active fail2ban 2>/dev/null)"; echo "unattended-upgrades: $(systemctl is-active unattended-upgrades 2>/dev/null)"
echo "server watch cron: $(ls /etc/cron.d 2>/dev/null | tr '\n' ' ')"
echo; echo "## Settings (modes only; secrets shown as set / not set)"
for k in CIMS_COLLECTION_MODE CIMS_NECTA_MODE CIMS_NACTVET_MODE CIMS_NACTVET_CATALOGUE_MODE CIMS_NACTVET_AWARDS_MODE CIMS_NACTVET_TAMISEMI_MODE CIMS_GEPG_MODE CIMS_SMS_MODE CIMS_EMAIL_MODE CIMS_NHIF_MODE CIMS_HESLB_MODE CIMS_NIDA_MODE CIMS_MUSE_MODE CIMS_OTP_SHOW_ON_SCREEN CIMS_ALLOW_PAYMENT_SIMULATION CIMS_SMS_CREDIT_LIMIT CIMS_CONSOLE_HOST SPRING_PROFILES_ACTIVE; do
  v=$(grep -E "^$k=" deploy/.env 2>/dev/null | tail -1 | cut -d= -f2-); echo "$k=${v:-(default)}"; done
for k in BACKUP_OFFSITE_CMD CIMS_ALERT_EMAIL CIMS_SMTP_HOST NACTE_AUTHORIZATION NECTA_API_KEY; do
  if grep -qE "^$k=." deploy/.env 2>/dev/null || [ -s "deploy/secrets/env/$k" ]; then echo "$k: set"; else echo "$k: not set"; fi; done
q "Latest migration" "select max(version::int) from flyway_schema_history where success"
q "Institutions (code, status, addresses)" "select t.code, t.status, coalesce(string_agg(d.host, ', ' order by d.host), '-') from tenants t left join tenant_domains d on d.tenant_id = t.id group by t.code, t.status order by t.code"
q "HTTPS addresses" "select host, state, coalesce(covered_at::date::text,'-') from https_hosts order by host"
q "Per institution: staff, applicants, applications, students, programmes" "select t.code, (select count(*) from user_accounts u where u.tenant_id = t.id and u.user_type = 'STAFF' and u.status = 'ACTIVE'), (select count(*) from applicants a where a.tenant_id = t.id), (select count(*) from applications a where a.tenant_id = t.id), (select count(*) from students s where s.tenant_id = t.id), (select count(*) from programmes p where p.tenant_id = t.id and p.active) from tenants t order by t.code"
q "Per institution: invoices, payments, results, SMS sent (30 days)" "select t.code, (select count(*) from invoices i where i.tenant_id = t.id), (select count(*) from payments p where p.tenant_id = t.id), (select count(*) from module_results m where m.tenant_id = t.id), (select count(*) from messages m where m.tenant_id = t.id and m.channel = 'SMS' and m.status in ('SENT','DELIVERED') and m.created_at > now() - interval '30 days') from tenants t order by t.code"
q "Email last 30 days by status" "select status, count(*) from email_messages where created_at > now() - interval '30 days' group by 1"
q "Integration calls last 30 days (system, mode, outcome, calls)" "select system, mode, outcome, count(*) from integration_calls where occurred_at > now() - interval '30 days' group by 1,2,3 order by 1,2,3"
q "Msingi billing (contracts, invoices, paid)" "select (select count(*) from billing_contracts), (select count(*) from billing_invoices), (select count(*) from billing_invoices where status = 'PAID')"
echo; echo "## Certificates"; bash deploy/scripts/certs.sh check 2>&1 | tail -6
echo; echo "## Backups"; cims logs --tail=3 backup 2>&1 | tail -3; ls -1t /var/log/cims 2>/dev/null | head -5
echo; echo "# end"
