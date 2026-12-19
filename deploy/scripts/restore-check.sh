#!/bin/bash
# b419 (review R-1, "repeat the restore test"): proves every month, with nobody having to remember, that the backups can be
# restored. On the 2nd of each month at 03:40 (cron, put in place by deploy.sh) it:
#   1. fetches the newest dump BACK from the second location (or, when none is set up, takes the newest one on this server);
#   2. decrypts and restores it into a scratch database, cims_restore_test (the live database is not touched);
#   3. compares the number of colleges, applications, students and payments with the live database;
#   4. drops the scratch database and emails the result, passed or failed, to CIMS_ALERT_EMAIL (through cims-watch.sh).
# A pass is written to /var/lib/cims-watch/restore-ok; cims-watch reports a problem when no restore has passed for 40 days.
#
#   restore-check.sh           the whole check, with the email (what cron runs)
#   restore-check.sh --print   the same, printed here and not emailed
#   restore-check.sh install   the monthly cron job only
set -uo pipefail
HOME_DIR="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$HOME_DIR"
source deploy/scripts/cims-env.sh
export TZ=Africa/Dar_es_Salaam
STATE=/var/lib/cims-watch; mkdir -p "$STATE" /var/log/cims
SCRATCH=cims_restore_test
REMOTE=offsite; DIR=cims-backups

if [ "${1:-}" = install ]; then
  cat > /etc/cron.d/cims-restore-check <<CRON
# CIMS monthly restore test (deploy/scripts/restore-check.sh)
40 3 2 * * root bash $HOME_DIR/deploy/scripts/restore-check.sh > /var/log/cims/restore-check-last.log 2>&1
CRON
  chmod 644 /etc/cron.d/cims-restore-check
  echo "scheduled: the 2nd of each month at 03:40"
  exit 0
fi

out=$(mktemp); fail=""
say() { echo "$*" | tee -a "$out"; }
bad() { fail="${fail:+$fail; }$1"; say "FAIL $1"; }
started=$(date +%s)
say "Monthly restore test, $(date '+%d %b %Y %H:%M') EAT, on $(hostname)"

# 1. the dump
src=""; file=""
if [ -s deploy/secrets/rclone.conf ] && [ -n "$(grep -E '^BACKUP_OFFSITE_CMD=.' deploy/.env)" ]; then
  newest=$(cims exec -T backup sh -c "rclone lsf $REMOTE:$DIR/daily --include 'cims-*.dump.enc' | sort | tail -1" </dev/null 2>/dev/null | tr -d '\r')
  if [ -n "$newest" ] && cims exec -T backup sh -c "mkdir -p /tmp/restore-check && rclone copyto $REMOTE:$DIR/daily/$newest /tmp/restore-check/$newest" </dev/null >/dev/null 2>&1; then
    src="the second location"; file="/tmp/restore-check/$newest"
  else
    bad "could not fetch the newest dump back from the second location"
  fi
fi
if [ -z "$file" ]; then
  file=$(cims exec -T backup sh -c 'ls -1t /backups/daily/cims-*.dump.enc 2>/dev/null | head -1' </dev/null | tr -d '\r')
  src="this server"
fi
if [ -z "$file" ]; then
  bad "no dump found"
else
  say "dump: $(basename "$file") from $src"
  # its age, from the name (cims-YYYYMMDD-HHMM.dump.enc)
  stamp=$(basename "$file" | sed -E 's/^cims-([0-9]{8})-([0-9]{2})([0-9]{2}).*/\1 \2:\3/')
  if age=$(( ($(date +%s) - $(date -d "$stamp" +%s 2>/dev/null || echo 0)) / 3600 )) && [ "$age" -le 26 ]; then say "age: $age hours"
  else bad "the newest dump is older than 26 hours ($stamp)"; fi

  # 2. restore
  if cims exec -T backup restore.sh "$file" "$SCRATCH" </dev/null >/tmp/restore-check.log 2>&1; then
    say "restored into $SCRATCH in $(( $(date +%s) - started )) s"
  else
    bad "the restore failed: $(tail -3 /tmp/restore-check.log | tr '\n' ' ' | cut -c1-300)"
  fi
  cims exec -T backup rm -rf /tmp/restore-check </dev/null >/dev/null 2>&1

  # 3. compare: the copy is up to a day old, so it may hold a little less than live, never more, and never nothing
  if [ -z "$fail" ]; then
    say "                 live   restored"
    for t in tenants applications students payments; do
      live=$(cims exec -T db psql -U postgres -d cims -Atc "select count(*) from $t" </dev/null 2>/dev/null | tr -d '\r')
      rest=$(cims exec -T db psql -U postgres -d "$SCRATCH" -Atc "select count(*) from $t" </dev/null 2>/dev/null | tr -d '\r')
      name=$t; [ "$t" = tenants ] && name=colleges
      say "$(printf '  %-12s %8s %10s' "$name" "${live:-?}" "${rest:-?}")"
      if ! [[ "$live" =~ ^[0-9]+$ && "$rest" =~ ^[0-9]+$ ]]; then bad "$name could not be counted"
      elif [ "$live" -gt 0 ] && [ "$rest" -eq 0 ]; then bad "$name: none in the restored copy"
      elif [ "$rest" -gt "$live" ]; then bad "$name: more in the copy ($rest) than live ($live)"
      elif [ $(( rest * 100 )) -lt $(( live * 90 )) ]; then bad "$name: the copy holds under 90 % of live ($rest of $live)"
      fi
    done
  fi
fi

# 4. tidy and report
cims exec -T db psql -U postgres -d postgres -qc "DROP DATABASE IF EXISTS $SCRATCH WITH (FORCE)" </dev/null >/dev/null 2>&1 && say "scratch database dropped"
say "took $(( $(date +%s) - started )) s"
if [ -z "$fail" ]; then
  date '+%F' > "$STATE/restore-ok"
  subject="Monthly restore test passed"
else
  subject="Monthly restore test FAILED"
fi
say "$subject"
[ "${1:-}" = --print ] || bash deploy/scripts/cims-watch.sh mail "$subject" < "$out"
rm -f "$out" /tmp/restore-check.log
[ -z "$fail" ]
