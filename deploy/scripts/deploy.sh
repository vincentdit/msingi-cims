#!/bin/bash
# Review R-14 (b409): the one deploy script, kept in the repository instead of a new bNNN.sh per batch.
#   On the PC, in C:\dev\msingi-cims, after the commit has been pushed and its CI has passed:
#     .\deploy\scripts\deploy.ps1
#   which packs HEAD with git archive, copies it to /root/cims-update.tar.gz and runs this script on the server.
# This script: checks on GitHub that the packaged commit passed CI and is the newest on main (ci-gate.sh), unpacks it, keeps the
# running backend image as pre-<commit>, backs up, rebuilds backend, frontend and backup, waits for the backend and, if it does
# not start, puts the previous image back; then the checks. CIMS_SKIP_CI_CHECK=1 for an emergency (logged).
# Streamed over ssh, the script itself is this shell's input, and a command that reads its input (docker exec) would swallow
# the rest of it: the script copies itself to a file first and runs from there with no input.
if [ -z "${CIMS_FROM_FILE:-}" ]; then
  f=$(mktemp /root/cims-run.XXXXXX); cat > "$f"
  CIMS_FROM_FILE=1 bash "$f" "$@" </dev/null; rc=$?; rm -f "$f"; exit $rc
fi
set -uo pipefail
# b379: one deployment at a time (on 15 December 2026 five ran at once and waited on each other)
exec 9>/var/lock/cims-deploy.lock
flock -n 9 || { echo "STOP: another deployment is still running (see: ps -eo etime,args | grep -E '[d]ocker compose|cims-run')"; exit 1; }
cd /opt/msingi-cims || exit 1
source deploy/scripts/cims-env.sh
mkdir -p deploy/nginx/local   # b473: mounted into the proxy (console-allow.conf)
[ -f /root/cims-update.tar.gz ] || { echo "STOP: /root/cims-update.tar.gz is missing - send it from the PC first"; exit 1; }
echo "== CI on GitHub (R-8): checked before anything here changes"
tar -xzOf /root/cims-update.tar.gz deploy/scripts/ci-gate.sh > /tmp/ci-gate.sh 2>/dev/null || { echo "STOP: the package has no deploy/scripts/ci-gate.sh"; exit 1; }
bash /tmp/ci-gate.sh /root/cims-update.tar.gz || exit 1
tar -xzf /root/cims-update.tar.gz
SHA=$(gzip -dc /root/cims-update.tar.gz | head -c 4096 | grep -ao 'comment=[0-9a-f]\{40\}' | head -1 | cut -d= -f2 | cut -c1-7)
[ -n "$SHA" ] || { echo "STOP: no commit id in the package"; exit 1; }
# files removed in b204/b213: unpacking does not delete them, so they go here (they would no longer compile)
rm -f backend/src/main/java/tz/co/msingi/cims/exams/AssessmentSchemeService.java frontend/src/pages/staff/AssessmentSchemeDialog.tsx \
      frontend/src/pages/staff/assessmentScheme.ts frontend/src/pages/staff/assessmentScheme.test.ts
echo "package $SHA unpacked"
# b414: git archive from Windows keeps no execute bits, so a script a cron job runs directly (certs.sh) stopped running after b409;
# every script is made executable again, and the HTTPS job is rewritten to run through bash
chmod 755 deploy/scripts/*.sh deploy/backup/*.sh 2>/dev/null
[ -f /etc/cron.d/cims-certs ] && ! grep -q 'bash .*certs.sh' /etc/cron.d/cims-certs && bash deploy/scripts/certs.sh install-sync
# switch the results upload on (the line is replaced, or added when missing); a copy of .env is kept first
ENVBAK="deploy/.env.pre-$SHA.$(date +%Y%m%d%H%M%S)"; cp -p deploy/.env "$ENVBAK"   # b412: the rollback puts this copy back
if grep -q '^CIMS_NACTVET_EXAMS_MODE=' deploy/.env; then sed -i 's/^CIMS_NACTVET_EXAMS_MODE=.*/CIMS_NACTVET_EXAMS_MODE=live/' deploy/.env; else echo 'CIMS_NACTVET_EXAMS_MODE=live' >> deploy/.env; fi
echo "deploy/.env: $(grep '^CIMS_NACTVET_EXAMS_MODE=' deploy/.env)"
echo "== database role for the backend (M-4): cims_app, data rights only"
if ! grep -q '^CIMS_DB_APP_PASSWORD=.' deploy/.env; then
  sed -i '/^CIMS_DB_APP_PASSWORD=/d' deploy/.env
  echo "CIMS_DB_APP_PASSWORD=$(openssl rand -hex 24)" >> deploy/.env && echo "a password for cims_app was made and kept in deploy/.env"
fi
apppw=$(grep '^CIMS_DB_APP_PASSWORD=' deploy/.env | tail -1 | cut -d= -f2-)
# the password goes in on psql's input, not on a command line other users of the server could see
cims exec -T db psql -U postgres -d cims -v ON_ERROR_STOP=1 -q >/dev/null <<SQL || { echo "STOP: could not make the role cims_app"; exit 1; }
\set pw '$apppw'
SELECT format('CREATE ROLE cims_app LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS', :'pw')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'cims_app') \gexec
SELECT format('ALTER ROLE cims_app LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS', :'pw') \gexec
SQL
unset apppw
grep -q '^CIMS_DB_APP_USER=cims_app' deploy/.env || { sed -i '/^CIMS_DB_APP_USER=/d' deploy/.env; echo 'CIMS_DB_APP_USER=cims_app' >> deploy/.env; }
echo "role: $(cims exec -T db psql -U postgres -d cims -At -c "select rolname || ' login=' || rolcanlogin || ' bypassrls=' || rolbypassrls || ' superuser=' || rolsuper from pg_roles where rolname = 'cims_app'" </dev/null)"
docker tag msingi/cims-backend:latest msingi/cims-backend:pre-$SHA && echo "previous backend image kept as msingi/cims-backend:pre-$SHA"
echo "== disk before"; df -h / | tail -1
avail=$(df --output=avail -k / | tail -1); [ "$avail" -lt 3000000 ] && { echo "STOP: less than 3 GB free - run free-space.sh first"; exit 1; }
echo "== backup script (b315: each run removes only its own half-written files)"
cims cp deploy/backup/backup.sh backup:/usr/local/bin/backup.sh && cims exec -T backup chmod +x /usr/local/bin/backup.sh || { echo "STOP: could not update the backup script"; exit 1; }
echo "== backup"; cims exec -T backup backup.sh || { echo "STOP: backup failed"; exit 1; }
# b418 (review R-2): GitHub's CI builds the images of every commit on main; the server downloads them (seconds, and no
# compiling on the machine the colleges use). Only when they cannot be downloaded does it build them itself, as before.
FULLSHA=$(gzip -dc /root/cims-update.tar.gz | head -c 4096 | grep -ao 'comment=[0-9a-f]\{40\}' | head -1 | cut -d= -f2)
REG="${CIMS_REGISTRY:-ghcr.io/vincentdit}"
PREFIX=$(grep -E '^CIMS_IMAGE_PREFIX=' deploy/.env | tail -1 | cut -d= -f2 | sed 's/[[:space:]]*#.*$//'); PREFIX="${PREFIX:-msingi}"
echo "== images from GitHub ($REG, commit $SHA)"
pulled=1
for img in cims-backend cims-frontend cims-backup; do
  if ! timeout 900 docker pull -q "$REG/$img:$FULLSHA" >/dev/null 2>/tmp/cims-pull.err; then
    pulled=0; echo "  $img: not available ($(tail -1 /tmp/cims-pull.err | cut -c1-160))"; break
  fi
  echo "  $img: downloaded"
done
if [ "$pulled" = 1 ]; then
  docker tag "$REG/cims-backend:$FULLSHA" "$PREFIX/cims-backend:latest" && docker tag "$REG/cims-frontend:$FULLSHA" "$PREFIX/cims-frontend:latest" \
    && docker tag "$REG/cims-backup:$FULLSHA" cims-backup:latest || { echo "STOP: could not tag the downloaded images - the running system is unchanged"; exit 1; }
  # the downloaded copies stay under their local names only; their registry names would pile up release after release
  docker rmi "$REG/cims-backend:$FULLSHA" "$REG/cims-frontend:$FULLSHA" "$REG/cims-backup:$FULLSHA" >/dev/null 2>&1
else
  echo "== build on the server (the images could not be downloaded)"
  # cims is a shell function, so timeout runs it in a new bash that loads it first
  timeout 2400 bash -c 'source deploy/scripts/cims-env.sh && cims build --pull backend frontend backup'; rc=$?
  [ $rc -eq 124 ] && { echo "STOP: the build took more than 40 minutes and was stopped - the running system is unchanged; send this output to Claude"; exit 1; }
  [ $rc -ne 0 ] && { echo "STOP: build failed - the running system is unchanged"; exit 1; }
fi
echo "== migration rehearsal (b417, review R-2): new migrations run on a copy of the live database first"
if [ "${CIMS_SKIP_REHEARSAL:-}" = "1" ]; then
  echo "rehearsal skipped (CIMS_SKIP_REHEARSAL=1)"; echo "$(date -Is) rehearsal skipped for $SHA" >> /var/log/cims/ci-gate.log
elif ! bash deploy/scripts/rehearse-migrations.sh; then
  docker tag msingi/cims-backend:pre-$SHA msingi/cims-backend:latest
  echo "STOP: the migrations failed on the copy - the running system and the live database are unchanged. Send this output to Claude."; exit 1
fi
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)   # b412: the backend's start is looked for only after this moment
cims up -d clamav backend frontend backup   # b475: clamav scans uploads (L-4)
# b420: compose may leave a container on its old image when the tag now names an image downloaded from GitHub (seen for backup
# after b419); any service whose container is not on its tagged image is restarted on it
for svc in backend frontend backup; do
  cid=$(cims ps -q "$svc" 2>/dev/null | head -1); [ -n "$cid" ] || continue
  want=$(docker image inspect -f '{{.Id}}' "$(docker inspect -f '{{.Config.Image}}' "$cid")" 2>/dev/null); have=$(docker inspect -f '{{.Image}}' "$cid")
  if [ -n "$want" ] && [ "$want" != "$have" ]; then echo "$svc was still on its previous image: restarting it on the new one"; cims up -d --no-deps --force-recreate "$svc"; fi
done
echo "== waiting for the backend"
ok=""
# b412: a release that leaves the backend image unchanged does not restart it; then the running backend must be healthy.
# Otherwise the new backend must log its start after T0 (the old check read the last 120 lines and could miss it).
cid=$(cims ps -q backend); started=$(docker inspect -f '{{.State.StartedAt}}' "$cid" 2>/dev/null | cut -c1-19)
for i in $(seq 1 30); do sleep 5
  if [ -n "$started" ] && [[ "${started}Z" < "$T0" ]]; then
    [ "$(docker inspect -f '{{.State.Health.Status}}' "$cid" 2>/dev/null)" = healthy ] && { ok=1; echo "backend image unchanged: the running backend (started $started UTC) is healthy and was left running"; break; }
  elif cims logs --since "$T0" backend 2>/dev/null | grep -q "Started CimsApplication"; then ok=1; break; fi
done
cims ps
if [ -z "$ok" ]; then
  echo "BACKEND DID NOT START - last log lines:"; cims logs --tail=80 backend
  echo "== putting the previous backend back"
  # b412: the settings from before this deploy come back as they were (the backend keeps signing in as cims_app, NACTVET
  # stays as it was); the old lines switched to the owner and to simulated NACTVET, left from before cims_app existed
  cp -p "$ENVBAK" deploy/.env && echo "deploy/.env put back as it was before this deploy ($ENVBAK)"
  docker tag msingi/cims-backend:pre-$SHA msingi/cims-backend:latest && cims up -d --force-recreate backend
  echo "Previous backend restored. Send the log above to Claude. (If this release added a migration, the previous backend may refuse the newer database: then fix forward.)"; exit 1
fi
cims logs --tail=400 backend | grep -m1 "Migrating schema" ; cims logs --tail=400 backend | grep -m1 "Spring Boot ::"
echo "BACKEND STARTED"
echo "libraries in the new backend (want commons-compress-1.28.0 commons-io-2.20.0 fontbox-3.0.8 kafka-clients-4.2.2 lz4-java-1.11.4 pdfbox-3.0.8 snappy-java-1.1.10.9 xmpbox-3.0.8): $(cims exec -T backend sh -c "grep -aoE 'BOOT-INF/lib/(commons-compress|commons-io|kafka-clients|lz4-java|snappy-java|pdfbox|fontbox|xmpbox)-[0-9.]+[0-9]' /app/app.jar | sed 's#BOOT-INF/lib/##' | sort -u | tr '\n' ' '" </dev/null)"
# b475 (L-4): the scanner as the backend reaches it (it needs a few minutes after its first start to fetch the signatures)
cv=$(cims exec -T backend bash -c 'exec 3<>/dev/tcp/clamav/3310 && printf "zVERSION\0" >&3 && timeout 5 head -c 120 <&3' </dev/null 2>/dev/null | tr -d '\0')
if [ -n "$cv" ]; then echo "malware scanning of uploads (L-4): $cv"
else echo "malware scanning of uploads (L-4): the scanner does not answer yet (first start: signatures loading for a few minutes); uploads are accepted and logged unscanned meanwhile"; fi
echo "R-9 alerts go to (CIMS_ALERT_EMAIL): $(grep '^CIMS_ALERT_EMAIL=' deploy/.env | cut -d= -f2-)  - outside systems each morning at 07:20 when any failed over 10% of calls"
echo "the backend signs in as: $(cims exec -T db psql -U postgres -d cims -At -c "select string_agg(distinct usename, ', ') from pg_stat_activity where datname = 'cims' and application_name like 'PostgreSQL JDBC%'" </dev/null)  (want cims_app)"
echo "cims_app owns $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) from pg_tables where schemaname = 'public' and tableowner = 'cims_app'" </dev/null) tables (want 0) and may change data in $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) from pg_tables where schemaname = 'public' and has_table_privilege('cims_app', schemaname || '.' || tablename, 'delete')" </dev/null) of $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) from pg_tables where schemaname = 'public'" </dev/null) (want all but flyway_schema_history)"
want=$(ls backend/src/main/resources/db/migration | sed -n 's/^V\([0-9]*\)__.*/\1/p' | sort -n | tail -1)
echo "database migrations: V$(cims exec -T db psql -U postgres -d cims -At -c "select max(version::int) from flyway_schema_history where success and version ~ '^[0-9]+$'" </dev/null) applied (want V$want, the newest in this package)"
# b421: with how many of the college's administrators and key offices have it set up (the list: Security & privacy page)
KEYROLES="'INSTITUTION_ADMIN','PRINCIPAL','GROUP_EXECUTIVE','MANAGEMENT_VIEWER','DEPUTY_PRINCIPAL_ACADEMIC','ADMISSIONS_OFFICER','REGISTRAR','EXAMINATIONS_OFFICER','BURSAR','ACCOUNTANT','AUDITOR'"
echo "two-step sign-in policy per college (key staff set up): $(cims exec -T db psql -U postgres -d cims -At -c "select string_agg(t.code || ' ' || coalesce(s.mfa_policy, 'OPTIONAL') || ' (' || (select count(distinct u.id) filter (where u.mfa_enabled_at is not null and u.mfa_secret is not null) || ' of ' || count(distinct u.id) from user_accounts u join user_roles r on r.user_id = u.id where u.tenant_id = t.id and u.user_type = 'STAFF' and u.status = 'ACTIVE' and r.role in ($KEYROLES)) || ')', ', ' order by t.code) from tenants t left join security_settings s on s.tenant_id = t.id" </dev/null)"
echo "== server alerts (M-3): to ops@msingi.co.tz"
if ! grep -q '^CIMS_ALERT_EMAIL=.' deploy/.env; then
  sed -i '/^CIMS_ALERT_EMAIL=/d' deploy/.env; echo 'CIMS_ALERT_EMAIL=ops@msingi.co.tz' >> deploy/.env
fi
echo "deploy/.env: $(grep '^CIMS_ALERT_EMAIL=' deploy/.env)"
[ -f /etc/cron.d/cims-watch ] || bash deploy/scripts/cims-watch.sh install >/dev/null
# b400: the inside watch checks each college's site and certificate (it watched only the console address before)
if ! grep -qE '^CIMS_WATCH_URL=.*stimat' deploy/.env; then
  sed -i '/^CIMS_WATCH_URL=/d' deploy/.env
  echo 'CIMS_WATCH_URL=https://stimat.cims.ac.tz https://cims.taborapolytechnic.ac.tz https://app.cims.ac.tz' >> deploy/.env
fi
echo "deploy/.env: $(grep '^CIMS_WATCH_URL=' deploy/.env)"
echo "inside watch, checked now:"; bash deploy/scripts/cims-watch.sh report-print 2>/dev/null | sed 's/^/  /' || true
echo "second location for backups: $(grep -q '^BACKUP_OFFSITE_CMD=.' deploy/.env && echo set || echo 'NOT SET YET - run deploy/scripts/offsite-setup.sh once the Storage Box is ordered')"
chmod 750 deploy/scripts/ssh-keys-only.sh
pa=$(sshd -T 2>/dev/null | awk '$1=="passwordauthentication"{print $2}')   # b411: says plainly whether passwords are still accepted
if [ "$pa" = "no" ]; then echo "keys-only SSH (M-2, R-6): passwords refused, keys only (want keys only)"
else echo "keys-only SSH (M-2, R-6): WARNING - passwordauthentication is '${pa:-?}'; run deploy/scripts/ssh-keys-only.sh once your key works"; fi
# b473 (H-2): the console's address list
if [ -s deploy/nginx/local/console-allow.conf ]; then echo "platform console (H-2): only $(grep -c '^allow ' deploy/nginx/local/console-allow.conf) address(es) may open it"
else echo "platform console (H-2): open to every address (password and authenticator code still needed); limit it with deploy/scripts/console-allow.sh set <Msingi's addresses>"; fi
echo "== proxy (b376, again in case b376.sh was not run): forwarding headers and X-Tenant set by the proxy only"
# b428: the proxy image is built here; rebuilt on a fresh base once it is a week old, so Alpine's fixes reach it without waiting for
# someone to notice. b434: the same for Redis (its official image lagged behind busybox fixes). A failed build keeps the old image.
for svc in proxy redis; do
  pimg=$(docker image inspect -f '{{.Created}}' msingi/cims-$svc:latest 2>/dev/null | cut -c1-10)
  if [ -z "$pimg" ] || [ $(( ($(date +%s) - $(date -d "$pimg" +%s)) / 86400 )) -ge 7 ]; then
    if timeout 600 bash -c "source deploy/scripts/cims-env.sh && cims build --pull --no-cache $svc" > /tmp/$svc-build.log 2>&1; then
      echo "$svc image rebuilt on a fresh base (the previous one was from ${pimg:-none})"
      [ "$svc" = redis ] && cims up -d --no-deps redis 2>&1 | tail -1
    else echo "WARNING: $svc rebuild failed - it keeps its image of ${pimg:-unknown}:"; tail -5 /tmp/$svc-build.log; fi
  else echo "$svc image from $pimg (rebuilt once it is 7 days old)"; fi
done
if cims run --rm --no-deps -T proxy nginx -t > /tmp/nginx-t.log 2>&1; then
  cims up -d --no-deps frontend proxy >/dev/null && echo "proxy restarted with the new configuration"
else
  echo "PROXY CONFIGURATION REFUSED - the proxy keeps running as it was:"; cat /tmp/nginx-t.log
fi
sleep 5
echo "proxy sets the caller's address itself: $(cims exec -T proxy grep -c 'X-Forwarded-For $remote_addr' /etc/nginx/conf.d/default.conf </dev/null) blocks (want 5)"
echo "the colleges answer through the new proxy: TEAPCT $(curl -sk -o /dev/null -w '%{http_code}' https://cims.taborapolytechnic.ac.tz/actuator/health/liveness), STIMAT $(curl -sk -o /dev/null -w '%{http_code}' https://stimat.cims.ac.tz/actuator/health/liveness), console $(curl -sk -o /dev/null -w '%{http_code}' https://app.cims.ac.tz/platform/login) (want 200 200 200)"
echo "== monthly security scan (L-3): first of each month at 03:17, report kept in /var/log/cims"
cat > /etc/cron.d/cims-security-scan <<'CRON'
# b376: the security check of CIMS (images, libraries, TLS, headers, ports, SSH and sign-in settings), saved monthly
17 3 1 * * root cd /opt/msingi-cims && bash deploy/scripts/security-scan.sh --save > /var/log/cims/security-scan-last.log 2>&1
CRON
chmod 644 /etc/cron.d/cims-security-scan && mkdir -p /var/log/cims && echo "scheduled: $(cat /etc/cron.d/cims-security-scan | tail -1 | cut -c1-40)..."
echo "== monthly restore test (b419, review R-1): the 2nd of each month at 03:40, result emailed to CIMS_ALERT_EMAIL"
bash deploy/scripts/restore-check.sh install
[ -f /var/lib/cims-watch/restore-ok ] && echo "last restore test passed: $(cat /var/lib/cims-watch/restore-ok)" || echo "no restore test has run yet: the first is on the 2nd, or now: bash deploy/scripts/restore-check.sh"
echo "Assessment group names (V177): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) from information_schema.columns where table_name = 'assessment_components' and column_name = 'group_name'" </dev/null) of 1"
echo "CRDB biller tables (V174): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) from information_schema.tables where table_name in ('crdb_billers', 'crdb_transactions', 'msingi_crdb_biller', 'msingi_crdb_transactions')" </dev/null) of 4"
echo "scan reading (OCR): $(cims exec -T backend tesseract --version 2>&1 </dev/null | head -1 || echo 'TESSERACT MISSING - send this output to Claude')"
sleep 20
echo "STIMAT Ordinary Diploma in Agriculture Production now needs: $(cims exec -T db psql -U postgres -d cims -At -c "select wp.entry_rules -> 'pathways' -> 0 -> 'conditions' -> 0 ->> 'subjects' || ' GPA ' || coalesce(wp.entry_rules -> 'pathways' -> 0 -> 'conditions' -> 0 ->> 'minGrade', '-') from window_programmes wp join programmes p on p.id = wp.programme_id join admission_windows w on w.id = wp.window_id join tenants t on t.id = w.tenant_id where t.code = 'STIMAT' and p.name ilike 'Ordinary Diploma In Agriculture Production' and now() between w.opens_at and w.closes_at limit 1" </dev/null)"
echo "intakes now: $(cims exec -T db psql -U postgres -d cims -At -c "select t.code || ': ' || string_agg(i.name, ', ' order by i.start_month) from intakes i join tenants t on t.id = i.tenant_id group by t.code" </dev/null | tr '\n' ';')"
# b429: grep -m1 stopped reading early, so with pipefail the logs command failed on SIGPIPE and the line said NOT LIVE as well
ru=$(cims logs --tail=2000 backend 2>/dev/null | grep -o 'NACTVET exams (NTA results upload): live at [^ ]*' | tail -1)
echo "results upload: ${ru:-NOT LIVE - send this output to Claude}"
echo "NACTVET boards marked as placeholders: $(cims exec -T db psql -U postgres -d cims -At -c "select t.code || ': ' || string_agg(d.code || case when d.active then '' else ' (off)' end, ', ' order by d.code) from departments d join tenants t on t.id = d.tenant_id where d.placeholder group by t.code" </dev/null | tr '\n' ';')"
echo "migrations up to V162 applied:          $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(max(version::int), 0) >= 162 from flyway_schema_history where success" </dev/null)  (want t)"
echo "NMB API reachable from server:  $(cims exec -T backend sh -c 'if command -v wget >/dev/null; then wget -q -T 10 -O /dev/null https://obp-api-sandbox.nmbbank.co.tz/obp/v4.0.0/root && echo yes || echo no; else echo "unknown (use Test with NMB)"; fi' </dev/null)  (sandbox)"
echo "payer invoices switched on:      $(cims exec -T db psql -U postgres -d cims -At -c "select string_agg(t.code || '=' || f.payer_invoice_required, ', ') from finance_settings f join tenants t on t.id = f.tenant_id" </dev/null)  (want TEAPCT=true)"
echo "modules with examination marks while their coursework is still open (close the coursework to change them): $(cims exec -T db psql -U postgres -d cims -At -c "select count(distinct o.id) from module_offerings o join assessment_components c on c.offering_id = o.id and c.category = 'SE' join assessment_scores s on s.component_id = c.id where o.ca_closed_at is null and o.status = 'DRAFT'" </dev/null)"
echo "opening balances files waiting (for the Bursar / for the Internal Auditor): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) filter (where status = 'VALIDATED' and error_rows = 0) || ' / ' || count(*) filter (where status = 'APPROVED') from import_batches where kind = 'BALANCES'" </dev/null)"
echo "staff with the Internal Auditor (Auditor) role, per college: $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code || ' ' || q.n, ', '), 'none') from (select u.tenant_id, count(distinct u.id) n from user_accounts u join user_roles r on r.user_id = u.id where r.role = 'AUDITOR' and u.status = 'ACTIVE' group by u.tenant_id) q join tenants t on t.id = q.tenant_id" </dev/null)"
echo "module plans (draft / approved): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) filter (where plan_status <> 'APPROVED') || ' / ' || count(*) filter (where plan_status = 'APPROVED') from module_offerings" </dev/null)"
echo "components out of 100 / other scale (with marks): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) filter (where max_score = 100) || ' / ' || count(*) filter (where max_score <> 100) from assessment_components" </dev/null)"
echo "regulation sets per college (whole college / by department): $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code || ' ' || q.c || ' / ' || q.d, ', '), 'none') from (select tenant_id, count(*) filter (where department_id is null) c, count(*) filter (where department_id is not null) d from regulation_sets group by tenant_id) q join tenants t on t.id = q.tenant_id" </dev/null)"
echo "students with credit waiting for their next invoice, per college: $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code || ' ' || q.n, ', '), 'none') from (select p.tenant_id, count(distinct i.payer_id) n from payments p join invoices i on i.id = p.invoice_id where p.unallocated_amount > 0 and i.payer_type = 'STUDENT' group by p.tenant_id) q join tenants t on t.id = q.tenant_id" </dev/null)"
echo "approved year-1 fee structures per college (needed to bill provisional acceptances): $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code || ' ' || q.n, ', '), 'none') from (select tenant_id, count(*) n from fee_structures where status = 'APPROVED' and year_of_study = 1 group by tenant_id) q join tenants t on t.id = q.tenant_id" </dev/null)"
echo "colleges with their own NACTVET upload key (results, registrations and particulars go with it): $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code, ', ' order by t.code), 'none') from nactvet_upload_keys k join tenants t on t.id = k.tenant_id where k.purpose = 'UPLOAD'" </dev/null)"
echo "Sage One, South Africa (b413): $(grep -E '^CIMS_SAGE_ONE_MODE=' deploy/.env | cut -d= -f2 | sed 's/[[:space:]]*#.*$//' | grep . || echo simulated) mode, API key $(grep -qE '^CIMS_SAGE_ONE_API_KEY=.' deploy/.env && echo set || echo 'not set (live needs the key Sage issues to Msingi)'); colleges connected: $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code || ' (' || coalesce(s.company_name, 'no company yet') || ')', ', '), 'none') from sage_one_settings s join tenants t on t.id = s.tenant_id" </dev/null)"
echo "files outside the database (R-15): $(grep -qE '^CIMS_MINIO_ENABLED=true' deploy/.env && echo "S3 store at $(grep -E '^CIMS_MINIO_ENDPOINT=' deploy/.env | cut -d= -f2-)" || echo 'none: kept in the database (want this unless an S3 store is chosen)')$(grep -qE '^COMPOSE_PROFILES=.*minio' deploy/.env && echo ' - WARNING: COMPOSE_PROFILES still names minio, which no longer exists: remove it')"
echo "== checks"
echo "console health:       $(curl -s -o /dev/null -w '%{http_code}' https://app.cims.ac.tz/actuator/health/liveness)  (want 200)"
echo "go-live check (no sign-in):        $(curl -s -o /dev/null -w '%{http_code}' https://app.cims.ac.tz/api/platform/readiness)  (want 401)"
echo "HTTPS from the server (want 200 each):"
for h in app.cims.ac.tz bahari.cims.ac.tz stimat.cims.ac.tz cims.taborapolytechnic.ac.tz; do printf '  %-24s %s\n' "$h" "$(curl -s -o /dev/null -m 10 -w '%{http_code}' https://$h/actuator/health/liveness || echo 'certificate or connection problem')"; done
echo "migration V123 applied:          $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(max(version::int), 0) >= 123 from flyway_schema_history where success" </dev/null)  (want t)"
echo "results from NACTVET kept so far, per college (students / semesters): $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code || ' ' || q.s || ' / ' || q.n, ', '), 'none') from (select tenant_id, count(distinct student_id) s, count(*) n from legacy_semester_results where source = 'NACTVET' group by tenant_id) q join tenants t on t.id = q.tenant_id" </dev/null)"
echo "reading under way (stopped by this deploy, carries on by itself within minutes): $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code || ' ' || r.status || ' ' || r.asked || '/' || r.students, ', '), 'none') from nactvet_result_pulls r join tenants t on t.id = r.tenant_id where r.status in ('QUEUED', 'RUNNING')" </dev/null)"
echo "colleges on their own SMS account (others use Msingi's): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) filter (where active) from institution_sms_accounts" </dev/null)"
echo "unsent messages per college (can now be discarded): $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code || ' ' || n, ', '), 'none') from (select tenant_id, count(*) n from messages where status = 'QUEUED' and kind <> 'SECURITY' group by tenant_id) q join tenants t on t.id = q.tenant_id" </dev/null)"
# b430: briefing recipients are those who keep it on and have an e-mail or phone; roles of the active platform users
echo "platform users receiving the briefing (e-mail / phone): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) filter (where receives_briefing and nullif(btrim(email), '') is not null) || ' / ' || count(*) filter (where receives_briefing and nullif(btrim(phone), '') is not null) from platform_users where status = 'ACTIVE'" </dev/null)"
# b440: the national schools register and the kinds of institution; b441: schools with both the NECTA centre and the Ministry number
echo "schools register (b440): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) || ' schools, ' || count(tenant_id) || ' on CIMS, ' || count(*) filter (where centre_number is not null and registration_no is not null) || ' with both numbers (b441), ' || count(*) filter (where centre_match = 'CONFIRMED') || ' confirmed' from schools" </dev/null); institutions by kind: $(cims exec -T db psql -U postgres -d cims -At -c "select string_agg(institution_type || ' ' || n, ', ' order by institution_type) from (select institution_type, count(*) n from tenants group by 1) x" </dev/null); schools with a NACTVET number (b442, want 0): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) from tenants where institution_type = 'SCHOOL' and nactvet_reg_no is not null" </dev/null)"
echo "requests for places at schools (b447): $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code || ' ' || x.s, '; '), 'none yet') from (select tenant_id, string_agg(status || ' ' || n, ', ' order by status) s from (select tenant_id, status, count(*) n from enrolment_requests group by 1, 2) y group by 1) x join tenants t on t.id = x.tenant_id" </dev/null); taking requests now: $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(t.code, ', '), 'none') from school_enrolment_settings s join tenants t on t.id = s.tenant_id where s.open" </dev/null)"
echo "active platform users by role (b430, b483: a person with two roles counts under each): $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(r || ' ' || n, ', ' order by r), 'none') from (select r, count(*) n from platform_users u cross join lateral unnest(array[u.platform_role] || coalesce(nullif(string_to_array(u.extra_roles, ','), '{}'), '{}'::text[])) r where u.status = 'ACTIVE' group by 1) x" </dev/null 2>/dev/null || echo 'not yet (V198)')"
echo "platform executive (no sign-in):  $(curl -s -o /dev/null -w '%{http_code}' https://app.cims.ac.tz/api/platform/executive)  (want 401)"
echo "log cap on the backend (want max-file:3 max-size:50m): $(docker inspect cims-backend-1 --format '{{.HostConfig.LogConfig.Config}}' 2>/dev/null)"
echo "== tidying"
for t in $(docker images msingi/cims-backend --format '{{.CreatedAt}}|{{.Tag}}' | grep '|pre-' | sort -r | tail -n +3 | cut -d'|' -f2); do docker rmi "msingi/cims-backend:$t" >/dev/null 2>&1 && echo "  removed old rollback image $t"; done
# b379: keep the Maven and npm download caches (used at every build); clear build layers unused for 3 days
docker builder prune -f --filter until=72h >/dev/null 2>&1; docker image prune -f >/dev/null 2>&1
rm -f /root/cims-update.tar.gz
echo "disk after: $(df -h / | tail -1)"
{ [ -f /etc/cron.d/cims-watch ] || crontab -l 2>/dev/null | grep -q cims-watch; } && echo "disk/backup watcher (cims-watch): installed" || echo "disk/backup watcher (cims-watch): NOT installed - set CIMS_ALERT_EMAIL in deploy/.env, then: bash deploy/scripts/cims-watch.sh install"
ip=$(grep '^NACTE_PREFER_IP=' deploy/.env | cut -d= -f2)
echo "NACTVET reachable from the server${ip:+ at $ip}: $(curl ${ip:+--resolve www.nacte.go.tz:443:$ip} -s -o /dev/null -m 15 -w '%{http_code}' https://www.nacte.go.tz/)  (want 200 or 30x; 000 means the server cannot reach NACTVET)"
rt=$(grep -E '^CIMS_EMAIL_REPLY_TO=' deploy/.env | tail -1 | cut -d= -f2- | sed 's/[[:space:]]*#.*$//')   # b411: an empty value is named, not left blank
echo "replies for colleges with no contact email go to: ${rt:-nowhere (CIMS_EMAIL_REPLY_TO is not set in deploy/.env; their mails say please do not reply)}"
echo "registered applicants with the year NACTVET registered them under (filled in by the next Check at NACTVET): $(cims exec -T db psql -U postgres -d cims -At -c "select count(*) filter (where nactvet_reg_year is not null) || ' with the year known' from nactvet_verified_applicants where reg_state = 'REGISTERED'" </dev/null)"
# b423: by college; most of these are students never brought into CIMS (TEAPC's 2022 and 2024 lists), not a matching problem
echo "approved applicants registered at NACTVET but not linked to a CIMS student (Registry > NACTVET numbers for that year: accept the suggestions, bring in the rest): $(cims exec -T db psql -U postgres -d cims -At -c "select coalesce(string_agg(code || ' ' || academic_year || ' ' || intake || ': ' || n, ', ' order by code, academic_year desc, intake), 'none') from (select t.code, v.academic_year, v.intake, count(*) n from nactvet_verified_applicants v join tenants t on t.id = v.tenant_id where v.outcome = 'VERIFIED' and v.nactvet_reg_no is not null and v.student_id is null group by 1, 2, 3) q" </dev/null)"
echo "Done."
