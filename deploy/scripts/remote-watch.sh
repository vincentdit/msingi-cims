#!/bin/bash
# b397: watches the CIMS server FROM ANOTHER SERVER (the backup server), so an alert still goes out when the CIMS server itself is
# down, which cims-watch.sh (running on the CIMS server) cannot do. Every 5 minutes (cron) it checks:
#   - each college site answers its readiness check (two failures in a row, 10 minutes, before an alert: no alarm for one hiccup)
#   - the site's certificate has more than 14 days left (once a day)
#   - backups keep arriving here: a dump in the last 26 hours, a WAL segment in the last 2 hours (when this server holds the copy)
# It e-mails when a check fails, every 6 hours while it stays failed, and once when it is fine again.
#
#   remote-watch.sh install   asks for the sites, the mailbox and who gets the alerts; installs the cron job (run once, as root)
#   remote-watch.sh status    every check now, fine or not
#   remote-watch.sh test      sends a test e-mail
#   remote-watch.sh           one round of checks (what cron runs)
set -uo pipefail
export TZ=Africa/Dar_es_Salaam
CONF=/etc/cims-remote-watch.conf
STATE=/var/lib/cims-remote-watch
LOG=/var/log/cims-remote-watch.log
mkdir -p "$STATE"

install_it() {
  [ "$(id -u)" = 0 ] || { echo "Run as root."; exit 1; }
  command -v curl >/dev/null && command -v openssl >/dev/null || { echo "Needs curl and openssl: apt-get install -y curl openssl"; exit 1; }
  read -p "Sites to watch, space-separated [https://stimat.cims.ac.tz https://cims.taborapolytechnic.ac.tz]: " SITES
  SITES=${SITES:-https://stimat.cims.ac.tz https://cims.taborapolytechnic.ac.tz}
  read -p "Folder of the backup copy on this server [/home/cimsbackup/cims-backups] (type none if it holds no copy): " COPY
  COPY=${COPY:-/home/cimsbackup/cims-backups}
  read -p "Mail server [msingi.co.tz]: " H; H=${H:-msingi.co.tz}
  read -p "Mailbox (login and sender) [ops@msingi.co.tz]: " U; U=${U:-ops@msingi.co.tz}
  read -s -p "Mailbox password: " P; echo
  read -p "Send alerts to (comma-separated) [ops@msingi.co.tz]: " TO; TO=${TO:-ops@msingi.co.tz}
  [ -n "$P" ] || { echo "A password is needed. Nothing changed."; exit 1; }
  local url="smtp://$H:587"
  if ! curl -sS --max-time 20 --url "$url" --ssl-reqd --user "$U:$P" -X NOOP >/dev/null 2>/tmp/rw.err; then
    url="smtps://$H:465"
    curl -sS --max-time 20 --url "$url" --ssl-reqd --user "$U:$P" -X NOOP >/dev/null 2>/tmp/rw.err \
      || { echo "The mail server refused: $(cat /tmp/rw.err). Nothing changed."; rm -f /tmp/rw.err; exit 1; }
  fi
  rm -f /tmp/rw.err
  umask 077
  { printf 'SITES=%q\n' "$SITES"; printf 'COPY=%q\n' "$COPY"; printf 'SMTP_URL=%q\n' "$url"; printf 'SMTP_USER=%q\n' "$U"
    printf 'SMTP_PASS=%q\n' "$P"; printf 'ALERT_TO=%q\n' "$TO"; } > "$CONF"
  chmod 600 "$CONF"
  cp "$0" /usr/local/bin/cims-remote-watch && chmod 755 /usr/local/bin/cims-remote-watch
  echo "*/5 * * * * root /usr/local/bin/cims-remote-watch >/dev/null 2>&1" > /etc/cron.d/cims-remote-watch
  chmod 644 /etc/cron.d/cims-remote-watch
  echo "Installed: checks every 5 minutes, alerts to $TO. Sending a test e-mail..."
  /usr/local/bin/cims-remote-watch test
  /usr/local/bin/cims-remote-watch status
}

[ "${1:-}" = install ] && { install_it; exit $?; }
[ -r "$CONF" ] || { echo "Not set up: run remote-watch.sh install"; exit 1; }
# shellcheck disable=SC1090
source "$CONF"

send() {   # subject, body
  local msg; msg=$(mktemp)
  { echo "From: CIMS watch <$SMTP_USER>"; echo "To: $ALERT_TO"; echo "Subject: [CIMS] $1"; echo "Date: $(date -R)"
    echo "Content-Type: text/plain; charset=UTF-8"; echo; echo "$2"; echo; echo "-- remote-watch on $(hostname), watching from outside the CIMS server"; } > "$msg"
  local rcpts=(); IFS=',' read -ra list <<< "$ALERT_TO"; for r in "${list[@]}"; do rcpts+=(--mail-rcpt "$(echo "$r" | xargs)"); done
  if curl -sS --max-time 30 --url "$SMTP_URL" --ssl-reqd --user "$SMTP_USER:$SMTP_PASS" --mail-from "$SMTP_USER" "${rcpts[@]}" -T "$msg" >> "$LOG" 2>&1; then
    echo "$(date '+%F %T') sent: $1" >> "$LOG"
  else
    echo "$(date '+%F %T') EMAIL FAILED: $1" >> "$LOG"
  fi
  rm -f "$msg"
}

# one check's result: name, ok|fail, what it found[, after: failures before an alert, 2 by default]. Alerts on the second failure in a
# row (a check made once a day, on the first), every 6 hours while failed, and on recovery.
record() {
  local name="$1" result="$2" detail="$3" after="${4:-2}" file="$STATE/$(echo "$1" | tr -c 'A-Za-z0-9' '_')"
  local fails=0 alerted=0
  [ -f "$file" ] && read -r fails alerted < "$file"
  local now; now=$(date +%s)
  if [ "$result" = ok ]; then
    [ "$alerted" != 0 ] && send "OK again: $name" "$name is fine again: $detail"
    echo "0 0" > "$file"
  else
    fails=$((fails + 1))
    if [ "$fails" -ge "$after" ] && { [ "$alerted" = 0 ] || [ $((now - alerted)) -ge 21600 ]; }; then
      send "PROBLEM: $name" "$name: $detail (failed $fails checks in a row, 5 minutes apart)."
      alerted=$now
    fi
    echo "$fails $alerted" > "$file"
  fi
  echo "$(date '+%F %T') $result $name: $detail" >> "$LOG.status"
  [ "${SHOW:-}" = 1 ] && printf '%-5s %s: %s\n' "$result" "$name" "$detail"
}

checks() {
  local site
  for site in $SITES; do
    # b397: the backend's readiness AND the page people open (the web app is served by its own service)
    local code page
    code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 20 "$site/actuator/health/readiness" || true)
    page=$(curl -s -o /dev/null -w '%{http_code}' --max-time 20 "$site/" || true)
    if [ "$code" = 200 ] && [ "$page" = 200 ]; then record "site $site" ok "answers (backend and web page, HTTP 200)"
    elif [ "$code" != 200 ]; then record "site $site" fail "the backend does not answer its readiness check (HTTP ${code:-none})"
    else record "site $site" fail "the web page does not open (HTTP ${page:-none}) though the backend answers"; fi
    # the certificate, once a day (or whenever status is asked)
    [[ "$site" == https://* ]] || continue
    local stamp="$STATE/cert_$(echo "$site" | tr -c 'A-Za-z0-9' '_')"
    if [ "${SHOW:-}" = 1 ] || [ ! -f "$stamp" ] || [ -n "$(find "$stamp" -mmin +1440 2>/dev/null)" ]; then
      touch "$stamp"
      local hostp=${site#https://}; hostp=${hostp%%/*}
      local end; end=$(echo | timeout 15 openssl s_client -connect "$hostp:443" -servername "$hostp" 2>/dev/null | openssl x509 -noout -enddate 2>/dev/null | cut -d= -f2)
      if [ -n "$end" ]; then
        local days=$(( ($(date -d "$end" +%s) - $(date +%s)) / 86400 ))
        if [ "$days" -gt 14 ]; then record "certificate $hostp" ok "$days days left"
        else record "certificate $hostp" fail "only $days days left (expires $end)" 1; fi
      else
        record "certificate $hostp" fail "could not be read" 1
      fi
    fi
  done
  if [ "$COPY" != none ]; then
    local dump wal
    dump=$(find "$COPY/daily" -name 'cims-*.dump.enc' -mmin -1560 2>/dev/null | sort | tail -1)
    wal=$(find "$COPY/wal" -name '*.enc' -mmin -120 2>/dev/null | head -1)
    if [ -n "$dump" ]; then record "backup copy" ok "newest dump $(basename "$dump")"
    else record "backup copy" fail "no dump has arrived in $COPY/daily in the last 26 hours"; fi
    if [ -n "$wal" ]; then record "WAL copy" ok "a WAL segment arrived in the last 2 hours"
    else record "WAL copy" fail "no WAL segment has arrived in $COPY/wal in the last 2 hours"; fi
  fi
}

case "${1:-}" in
  test) send "Test from the outside watch" "If you can read this, alerts from the watch on $(hostname) reach you."; tail -2 "$LOG" ;;
  status) SHOW=1 checks ;;
  "") checks ;;
  *) echo "Use: remote-watch.sh [install | status | test]"; exit 1 ;;
esac
# keep the logs small
for f in "$LOG" "$LOG.status"; do [ -f "$f" ] && [ "$(wc -l < "$f")" -gt 5000 ] && tail -2000 "$f" > "$f.tmp" && mv "$f.tmp" "$f"; done
exit 0
