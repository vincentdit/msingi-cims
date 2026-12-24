#!/bin/bash
# b473 (security assessment H-2): limits the Msingi platform console (/platform and /api/platform on the console's address) to
# Msingi's own addresses: the office, the VPN, a fixed home address. Colleges' sites are not affected.
#
#   console-allow.sh                 the current list
#   console-allow.sh set ADDR...     only these addresses (IPv4 or IPv6, single or a network such as 41.59.10.0/24) may open the console
#   console-allow.sh add ADDR        one more address
#   console-allow.sh off             the console is open to every address again (it still needs a password and the authenticator code)
#
# The proxy checks the configuration before reloading, so a wrong address never stops the colleges' sites. Locked out from a new
# address? Sign in to the server with your SSH key and run: bash deploy/scripts/console-allow.sh add <your address>
set -euo pipefail
cd "$(dirname "$0")/../.."
source deploy/scripts/cims-env.sh
F=deploy/nginx/local/console-allow.conf
mkdir -p deploy/nginx/local

valid() { [[ "$1" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}(/[0-9]{1,2})?$ || "$1" =~ ^[0-9a-fA-F:]+(/[0-9]{1,3})?$ ]]; }
current() { [ -s "$F" ] && grep -oE '^allow [^;]+' "$F" | cut -d' ' -f2 || true; }
write() {
  local tmp; tmp=$(mktemp)
  { echo "# written by console-allow.sh on $(date '+%F %H:%M'); the console answers 403 to any other address"
    for a in "$@"; do echo "allow $a;"; done
    echo "deny all;"; } > "$tmp"
  cp "$F" "$F.before" 2>/dev/null || true
  mv "$tmp" "$F"; chmod 644 "$F"
}
reload() {
  if cims exec -T proxy nginx -t >/dev/null 2>&1; then cims exec -T proxy nginx -s reload >/dev/null; echo "proxy reloaded"
  else
    echo "The proxy refused the new list; putting the previous one back."
    if [ -f "$F.before" ]; then mv "$F.before" "$F"; else rm -f "$F"; fi
    cims exec -T proxy nginx -t; exit 1
  fi
}

case "${1:-list}" in
  list)
    if [ -s "$F" ]; then echo "The console answers only to:"; current | sed 's/^/  /'; else echo "The console is open to every address (no list set)."; fi ;;
  set)
    shift; [ $# -gt 0 ] || { echo "Give at least one address"; exit 2; }
    for a in "$@"; do valid "$a" || { echo "Not an address: $a"; exit 2; }; done
    write "$@"; reload; "$0" list ;;
  add)
    [ -n "${2:-}" ] && valid "$2" || { echo "Give one address"; exit 2; }
    mapfile -t now < <(current)
    write "${now[@]}" "$2"; reload; "$0" list ;;
  off)
    rm -f "$F"; reload; echo "The console is open to every address again." ;;
  *) sed -n '2,12p' "$0"; exit 2 ;;
esac
