#!/bin/bash
# CIMS database backup (NFR-AVL-02/03).
#   backup.sh        daily: logical dump (pg_dump -Fc) and physical base backup (pg_basebackup), both encrypted; prune; ship
#   backup.sh wal    move archived WAL segments into the encrypted WAL store; ship
#   backup.sh compact  once, after b141: compress the WAL segments stored before it and prune by the new retention
#   backup.sh prune    b399: only the tidying (thin to one backup a day past 2 days, then the retention), and ship
#
# Files (all AES-256-CBC with PBKDF2, passphrase from BACKUP_PASSPHRASE_FILE):
#   $BACKUP_DIR/daily/cims-YYYYMMDD-HHMM.dump.enc        kept BACKUP_DAILY_KEEP_DAYS (35)
#   $BACKUP_DIR/daily/base-YYYYMMDD-HHMM.tar.gz.enc      kept BACKUP_PITR_KEEP_DAYS (7): point-in-time recovery reaches back that far
#   $BACKUP_DIR/monthly/cims-YYYYMM01-*.dump.enc         the first backup of each month, kept BACKUP_MONTHLY_KEEP_MONTHS (12)
#   $BACKUP_DIR/wal/<segment>.gz.enc                     gzipped, then encrypted (b141); kept as long as the oldest base backup needs them
# b141: a WAL segment is 16 MB however little it holds, and archive_timeout (15 minutes) closes 96 a day, so the store grew by
# about 1.5 GB a day for a database of a few hundred MB and filled the disk. Compressed, a quiet segment takes a few kB.
set -euo pipefail

DIR="${BACKUP_DIR:-/backups}"
PASS="${BACKUP_PASSPHRASE_FILE:?BACKUP_PASSPHRASE_FILE is required}"
DAYS="${BACKUP_DAILY_KEEP_DAYS:-35}"
PITR_DAYS="${BACKUP_PITR_KEEP_DAYS:-7}"
MONTHS="${BACKUP_MONTHLY_KEEP_MONTHS:-12}"
WAL_IN="${WAL_ARCHIVE_DIR:-/wal}"
[ -s "$PASS" ] || { echo "backup: passphrase file $PASS is missing or empty" >&2; exit 2; }
mkdir -p "$DIR/daily" "$DIR/monthly" "$DIR/wal"
# never leave a half-written file that looks like a backup; each run removes only its own (b314: the WAL run every 5 minutes used to
# remove every .part file, including the base backup a daily run was still writing, so "backup failed" when they overlapped)
OWN_PARTS=()
trap 'rm -f -- "${OWN_PARTS[@]+"${OWN_PARTS[@]}"}"' EXIT

encrypt() { openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass "file:$PASS"; }
log() { echo "$(date '+%Y-%m-%d %H:%M:%S') backup: $*"; }

ship() {
  if [ -n "${BACKUP_OFFSITE_CMD:-}" ]; then
    log "copying to the second location"
    bash -c "$BACKUP_OFFSITE_CMD" || { log "OFFSITE COPY FAILED"; exit 3; }
  fi
}

wal() {
  shopt -s nullglob
  local n=0
  for f in "$WAL_IN"/*; do
    local name; name=$(basename "$f")
    if [ ! -f "$DIR/wal/$name.gz.enc" ] && [ ! -f "$DIR/wal/$name.enc" ]; then
      OWN_PARTS=("$DIR/wal/$name.gz.enc.part")
      gzip -c < "$f" | encrypt > "$DIR/wal/$name.gz.enc.part"
      mv "$DIR/wal/$name.gz.enc.part" "$DIR/wal/$name.gz.enc"
    fi
    rm -f "$f"; n=$((n + 1))
  done
  [ "$n" -gt 0 ] && log "$n WAL segment(s) archived"
  [ "$n" -gt 0 ] && ship
  return 0
}

# b399: every deploy and test takes a backup too (up to 30 a day while releasing), and each kept for the full retention filled the
# disk (10 GB). Past THIN_DAYS only the last dump and the last base backup of each day are kept; the days themselves keep their full
# retention, and point-in-time recovery still reaches back PITR_DAYS from the last base backup of each day.
THIN_DAYS="${BACKUP_THIN_AFTER_DAYS:-2}"
thin() {
  local n
  n=$(find "$DIR/daily" -name "$1-*.enc" -mtime +"$THIN_DAYS" | sort | awk -F/ '{ f = $NF; d = substr(f, index(f, "-") + 1, 8); if (d == day) print prev; day = d; prev = $0 }' \
      | while read -r f; do rm -f -- "$f" && echo x; done | wc -l)
  [ "$n" -gt 0 ] && log "thinned: $n extra $1 backup(s) of days before the last $THIN_DAYS (the last of each day kept)"
  return 0
}

prune() {
  thin cims
  thin base
  log "pruning: dumps older than $DAYS days, base backups older than $PITR_DAYS days, monthly older than $MONTHS months"
  find "$DIR/daily" -name 'cims-*.enc' -mtime +"$DAYS" -print -delete
  # keep at least the newest base backup whatever its age
  local newest; newest=$(ls -1t "$DIR"/daily/base-*.enc 2>/dev/null | head -1 || true)
  find "$DIR/daily" -name 'base-*.enc' -mtime +"$PITR_DAYS" ! -path "$newest" -print -delete
  find "$DIR/monthly" -name '*.enc' -mtime +"$((MONTHS * 31))" -print -delete
  # WAL older than the oldest base backup kept is no longer needed
  local oldest; oldest=$(ls -1tr "$DIR"/daily/base-*.enc 2>/dev/null | head -1 || true)
  [ -n "$oldest" ] && find "$DIR/wal" -name '*.enc' ! -newer "$oldest" -delete
  return 0
}

# once (b141): the WAL segments stored before compression are compressed, keeping their time, then the store is pruned
compact() {
  shopt -s nullglob
  local n=0 before; before=$(du -sh "$DIR" | cut -f1)
  prune
  for f in "$DIR"/wal/*.enc; do
    case "$f" in *.gz.enc) continue ;; esac
    local out="${f%.enc}.gz.enc"
    OWN_PARTS=("$out.part")
    openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:$PASS" < "$f" | gzip -c | encrypt > "$out.part"
    touch -r "$f" "$out.part"
    mv "$out.part" "$out" && rm -f "$f"
    n=$((n + 1))
  done
  log "compact: $n WAL segment(s) compressed; backups $before -> $(du -sh "$DIR" | cut -f1)"
}

if [ "${1:-}" = "wal" ]; then wal; exit 0; fi
if [ "${1:-}" = "compact" ]; then compact; exit 0; fi
if [ "${1:-}" = "prune" ]; then prune; ship; exit 0; fi   # b399: tidy without taking a backup

STAMP=$(date +%Y%m%d-%H%M)
DUMP="$DIR/daily/cims-$STAMP.dump.enc"
BASE="$DIR/daily/base-$STAMP.tar.gz.enc"
OWN_PARTS=("$DUMP.part" "$BASE.part" "$DIR/daily/.verify-$STAMP.part")

log "logical dump of ${PGDATABASE:-cims}"
pg_dump -Fc --no-owner "${PGDATABASE:-cims}" | encrypt > "$DUMP.part"
mv "$DUMP.part" "$DUMP"

log "base backup (for point-in-time recovery)"
pg_basebackup -D - -Ft -X fetch -z | encrypt > "$BASE.part"
mv "$BASE.part" "$BASE"

# the first backup of the month is also kept as a monthly one
MONTH=$(date +%Y%m)
if ! ls "$DIR/monthly/cims-${MONTH}"* >/dev/null 2>&1; then
  cp "$DUMP" "$DIR/monthly/cims-${MONTH}01-${STAMP#*-}.dump.enc"
  log "monthly copy kept"
fi

# integrity: each file must decrypt, and the dump must list its contents
CHECK="$DIR/daily/.verify-$STAMP.part"
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:$PASS" < "$DUMP" > "$CHECK"
pg_restore --list "$CHECK" >/dev/null
rm -f "$CHECK"
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:$PASS" < "$BASE" | gzip -t
log "dump verified ($(du -h "$DUMP" | cut -f1)), base backup $(du -h "$BASE" | cut -f1)"

prune

wal
ship
log "done"
