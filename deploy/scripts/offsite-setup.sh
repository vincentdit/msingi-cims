#!/bin/bash
# Sends the encrypted backups to a second location (NFR-AVL-03): a Hetzner Storage Box (or any SFTP account) in another data
# centre. The backups are already encrypted with the backup passphrase before they leave the server.
#
#   offsite-setup.sh              set up (or change) the second location: signs in with an SSH key made for it (b393; the
#                                 account's password is typed once, into ssh, to install the key, and is not kept), or with a
#                                 password where the account takes no keys
#   offsite-setup.sh check        what is at the second location, and its newest files
#   offsite-setup.sh restore-test fetches the newest dump BACK from the second location, restores it into a scratch database
#                                 (cims_restore_test; the live database is not touched) and compares row counts (b393)
#   offsite-setup.sh passphrase   a fingerprint of the backup passphrase, to check the copy kept away from this server (b393)
#
# b393: the copy keeps what this server deletes for 7 days (30 until b471) (cims-backups-removed) and stops at 500 deletions in one run, so a
# server that loses or wipes its backups cannot empty the second location with them.
set -euo pipefail
cd "$(dirname "$0")/../.."
source deploy/scripts/cims-env.sh
REMOTE=offsite
DIR=cims-backups
REMOVED=cims-backups-removed
SECRETS=deploy/secrets
KEY=$SECRETS/offsite_ed25519
KNOWN=$SECRETS/offsite_known_hosts

case "${1:-}" in
  check)
    cims exec -T backup sh -c "rclone size $REMOTE:$DIR && echo 'newest dumps:' && rclone lsl $REMOTE:$DIR/daily | sort -k2,3 | tail -3 \
      && echo 'kept after removal here (7 days):' && (rclone size $REMOTE:$REMOVED 2>/dev/null || echo '  none yet')"
    exit 0 ;;
  passphrase)
    f=$SECRETS/backup-passphrase
    [ -s "$f" ] || { echo "No backup passphrase at $f"; exit 1; }
    echo "Backup passphrase fingerprint: $(tr -d '\r\n' < "$f" | sha256sum | cut -c1-16)"
    echo "Keep the passphrase itself in the password manager, away from this server: without it no backup can be opened."
    echo "Check the kept copy: the first 16 characters of the sha256 of the passphrase text must be the same."
    exit 0 ;;
  restore-test)
    echo "== the newest dump at the second location"
    newest=$(cims exec -T backup sh -c "rclone lsf $REMOTE:$DIR/daily --include 'cims-*.dump.enc' | sort | tail -1" | tr -d '\r')
    [ -n "$newest" ] || { echo "No dump at the second location yet."; exit 2; }
    echo "   $newest"
    echo "== fetching it back (into the backup service's /tmp)"
    start=$(date +%s)
    cims exec -T backup sh -c "mkdir -p /tmp/offsite-test && rclone copyto $REMOTE:$DIR/daily/$newest /tmp/offsite-test/$newest && ls -lh /tmp/offsite-test/$newest"
    echo "   took $(( $(date +%s) - start )) s"
    echo "== restoring it into cims_restore_test (the live database is not touched)"
    start=$(date +%s)
    cims exec -T backup restore.sh "/tmp/offsite-test/$newest"
    echo "   took $(( $(date +%s) - start )) s"
    cims exec -T backup rm -rf /tmp/offsite-test
    q="select 'institutions', count(*) from tenants union all select 'applications', count(*) from applications
       union all select 'students', count(*) from students union all select 'payments', count(*) from payments"
    echo "== row counts, live and restored from the second location"
    for db in cims cims_restore_test; do
      echo "-- $db"; cims exec -T db psql -U postgres -d "$db" -Atc "$q" 2>&1 | sed 's/|/: /' || true
    done
    echo "Restore test from the second location done on $(TZ=Africa/Dar_es_Salaam date '+%d %b %Y %H:%M') EAT. Record it (quarterly restore test, deploy/README.md)."
    exit 0 ;;
  "") ;;
  *) echo "Use: offsite-setup.sh [check | restore-test | passphrase]"; exit 1 ;;
esac

read -p "SFTP host (Storage Box: uNNNNNN.your-storagebox.de): " HOST
read -p "User (Storage Box: uNNNNNN, or a sub-account uNNNNNN-sub1; on a server, a user made for the backups, not root): " USER_
read -p "Port [23 for a Storage Box, 22 otherwise]: " PORT; PORT=${PORT:-23}
[ -n "$HOST" ] && [ -n "$USER_" ] || { echo "Host and user are both needed. Nothing changed."; exit 1; }
if [ "$USER_" = "root" ]; then
  echo "Warning: with root, anyone who takes over this server can also delete everything on the second one."
  read -p "Better: a user made only for the backups (see deploy/README.md). Go on with root anyway? [y/N]: " ROOTOK
  [[ "${ROOTOK:-N}" =~ ^[Yy] ]] || { echo "Nothing changed."; exit 1; }
fi
read -p "Sign in with an SSH key (recommended; the password is then typed once and not kept) [Y/n]: " USEKEY; USEKEY=${USEKEY:-Y}

mkdir -p "$SECRETS"
umask 077
echo "Reading the account's host key..."
ssh-keyscan -p "$PORT" -T 15 "$HOST" 2>/dev/null > "$KNOWN.new" || true
[ -s "$KNOWN.new" ] || { rm -f "$KNOWN.new"; echo "Could not reach $HOST on port $PORT: check the host, the port, and that SSH support is on for the Storage Box. Nothing changed."; exit 1; }
mv "$KNOWN.new" "$KNOWN"; chmod 600 "$KNOWN"

if [[ "$USEKEY" =~ ^[Yy] ]]; then
  [ -s "$KEY" ] || ssh-keygen -q -t ed25519 -N '' -C "cims-backup@$(hostname)" -f "$KEY"
  chmod 600 "$KEY"
  echo "Installing the key on the account: type the account's password when ssh asks for it (it is not kept)."
  # b395: a Storage Box takes the key with its install-ssh-key command; an ordinary server, in the account's authorized_keys
  if [[ "$HOST" == *your-storagebox.de ]]; then
    INSTALL="install-ssh-key"
  else
    INSTALL="umask 077; mkdir -p ~/.ssh; grep -qxF '$(cat "$KEY.pub")' ~/.ssh/authorized_keys 2>/dev/null || cat >> ~/.ssh/authorized_keys"
  fi
  if ! ssh -p "$PORT" -o UserKnownHostsFile="$KNOWN" -o StrictHostKeyChecking=yes -o PubkeyAuthentication=no "$USER_@$HOST" "$INSTALL" < "$KEY.pub"; then
    echo "The key could not be installed (wrong password, or the account does not allow it)."
    echo "Run this script again and answer n to sign in with the password instead. Nothing changed."
    exit 1
  fi
  AUTH="key_file = /run/secrets/cims/offsite_ed25519"
else
  read -s -p "Password: " PW; echo
  [ -n "$PW" ] || { echo "A password is needed. Nothing changed."; exit 1; }
  AUTH="pass = $(cims run --rm --no-deps -T --entrypoint rclone backup obscure "$PW")"
fi

cat > "$SECRETS/rclone.conf" <<CONF
[$REMOTE]
type = sftp
host = $HOST
user = $USER_
port = $PORT
$AUTH
known_hosts_file = /run/secrets/cims/offsite_known_hosts
shell_type = unix
md5sum_command = none
sha1sum_command = none
CONF
chmod 600 "$SECRETS/rclone.conf"

echo "Checking the account..."
if ! cims run --rm --no-deps -T --entrypoint sh backup -c "rclone mkdir $REMOTE:$DIR && rclone mkdir $REMOTE:$REMOVED"; then
  echo "The account refused the connection: check the host, user, port and that SSH support is on for the Storage Box."
  exit 1
fi

# what this server deletes is kept 30 days at the second location, and one run deletes at most 500 files there
# b395: clearing old removed copies is housekeeping: if it fails the copy itself still counts as made (and the next run tries again)
# b471: copies removed here are cleared BEFORE each sync (7 days), not only after a successful one: on 24 December 2026 the second
# location filled up (13 GB of removed copies kept 30 days after a day of many deploys), the sync failed, and so the clearing that
# followed it never ran again
CMD="rclone delete $REMOTE:$REMOVED --min-age 7d --rmdirs 2>/dev/null; rclone sync /backups $REMOTE:$DIR --backup-dir $REMOTE:$REMOVED --max-delete 500 --transfers 2 --retries 3"
cp deploy/.env deploy/.env.bak
grep -v -E '^BACKUP_OFFSITE_CMD=' deploy/.env > /tmp/env.new || true
echo "BACKUP_OFFSITE_CMD=$CMD" >> /tmp/env.new
cat /tmp/env.new > deploy/.env && rm -f /tmp/env.new
cims up -d backup
echo "Taking a backup now and copying it to the second location (a few minutes)..."
cims exec -T backup backup.sh
cims exec -T backup sh -c "rclone size $REMOTE:$DIR"
echo
echo "Done: every backup and the WAL archive (every 5 minutes) are now copied to $HOST:$DIR."
echo "Next:"
echo "  1. In the Hetzner Console, turn on automatic snapshots for the Storage Box (they cannot be deleted from this server)."
echo "  2. Keep the backup passphrase in the password manager: bash deploy/scripts/offsite-setup.sh passphrase"
echo "  3. Prove a restore from there: bash deploy/scripts/offsite-setup.sh restore-test"
