#!/bin/bash
# b378 (security assessment M-2): the server is signed in to with SSH keys only - no passwords, and root only with a key.
# Run it only after signing in with your key has worked (the PowerShell steps in docs 10, batch b378):
#   ssh -o PasswordAuthentication=no -o PreferredAuthentications=publickey root@<server> echo key-works
# It refuses to go on when root has no key, checks the new settings with sshd -t before reloading, and keeps the session you are
# in open. To undo (from the hosting provider's web console if need be):  rm /etc/ssh/sshd_config.d/10-cims-keys-only.conf; systemctl reload ssh
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }
KEYS=/root/.ssh/authorized_keys
n=$(grep -cE '^(ssh-ed25519|ssh-rsa|ecdsa-sha2-|sk-ssh-ed25519|sk-ecdsa-sha2-)' "$KEYS" 2>/dev/null || true)
[ "${n:-0}" -gt 0 ] || { echo "STOP: root has no SSH key in $KEYS - add yours first (nothing changed)"; exit 1; }
echo "root has $n key(s):"; awk '{print "  " $1 " ... " $NF}' "$KEYS"
chmod 700 /root/.ssh && chmod 600 "$KEYS"

CONF=/etc/ssh/sshd_config.d/10-cims-keys-only.conf
mkdir -p /etc/ssh/sshd_config.d
grep -qE '^\s*Include\s+/etc/ssh/sshd_config.d/\*\.conf' /etc/ssh/sshd_config \
  || { echo "STOP: /etc/ssh/sshd_config does not read sshd_config.d (nothing changed)"; exit 1; }
cat > "$CONF" <<'SSHD'
# b378 (security assessment M-2): keys only. The first value sshd reads wins, and this file is read before 50-cloud-init.conf.
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin prohibit-password
PubkeyAuthentication yes
MaxAuthTries 3
SSHD
chmod 644 "$CONF"
if ! sshd -t; then rm -f "$CONF"; echo "STOP: sshd refused the settings; they were taken back"; exit 1; fi
systemctl reload ssh 2>/dev/null || systemctl reload sshd
echo "sshd now:"; sshd -T 2>/dev/null | grep -E '^(passwordauthentication|kbdinteractiveauthentication|permitrootlogin|pubkeyauthentication|maxauthtries) '
echo "Done. Keep this window open and sign in again from a new PowerShell window with your key before closing it."
