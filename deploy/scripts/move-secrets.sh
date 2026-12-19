#!/bin/bash
# Moves the backend's secrets out of deploy/.env into one file each under deploy/secrets/env (b110, NFR-SEC: secrets
# management). The backend reads that directory (/run/secrets/cims/env in the container) before anything else, so nothing else
# changes. Only settings the backend alone uses are moved: the database, Redis, MinIO and e-mail alert passwords stay in .env
# because their containers and scripts read them there. No value is ever printed.
#   bash deploy/scripts/move-secrets.sh            # lists what would move (changes nothing)
#   bash deploy/scripts/move-secrets.sh --apply    # moves them (keeps a copy of .env as .env.before-secrets-<date>, mode 600)
# Then restart the backend:  cims up -d backend
set -euo pipefail
CIMS_HOME="${CIMS_HOME:-/opt/msingi-cims}"
ENV="$CIMS_HOME/deploy/.env"
DIR="$CIMS_HOME/deploy/secrets/env"
APP_UID=10001     # the backend image's user (backend/Dockerfile)
NAMES=(CIMS_DATA_KEY CIMS_PLATFORM_BOOTSTRAP_PASSWORD CIMS_SMS_CALLBACK_SECRET NECTA_API_KEY NACTE_AUTHORIZATION NACTE_API_CODE
       CIMS_GEPG_KEYSTORE_PASSWORD CIMS_GEPG_CALLBACK_SECRET CIMS_COLLECTION_CALLBACK_SECRET CIMS_HESLB_API_KEY CIMS_NIDA_API_KEY
       CIMS_MUSE_API_KEY CIMS_TAMISEMI_API_KEY)

[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }
[ -f "$ENV" ] || { echo "no $ENV" >&2; exit 1; }
apply=""; [ "${1:-}" = "--apply" ] && apply=1

# the value of NAME in .env as Docker reads it: the last line wins, surrounding quotes are taken off
value_of() { grep -E "^$1=" "$ENV" | tail -1 | cut -d= -f2- | sed -E 's/^"(.*)"$/\1/; s/^'"'"'(.*)'"'"'$/\1/'; }

moved=0; kept=0
for n in "${NAMES[@]}"; do
  grep -qE "^$n=" "$ENV" || continue
  v=$(value_of "$n")
  if [ -z "$v" ]; then echo "   $n: empty in .env, left there"; kept=$((kept + 1)); continue; fi
  if printf '%s' "$v" | grep -q '\$'; then echo "   $n: has a \$ (Docker may expand it), left in .env: move it by hand"; kept=$((kept + 1)); continue; fi
  if [ -z "$apply" ]; then echo "   $n: would move to deploy/secrets/env/$n"; moved=$((moved + 1)); continue; fi
  if [ "$moved" = 0 ]; then
    install -d -m 700 -o "$APP_UID" -g "$APP_UID" "$DIR"
    cp -p "$ENV" "$ENV.before-secrets-$(date +%F)"; chmod 600 "$ENV.before-secrets-$(date +%F)"
  fi
  umask 077
  printf '%s' "$v" > "$DIR/$n"
  chown "$APP_UID:$APP_UID" "$DIR/$n"; chmod 600 "$DIR/$n"
  sed -i -E "s|^$n=.*$|# $n is in deploy/secrets/env/$n (b110)|" "$ENV"
  echo "   $n: moved"; moved=$((moved + 1))
done

# the backend runs as uid 10001: it must be able to reach the files through deploy/secrets
if [ -n "$apply" ] && [ "$moved" -gt 0 ] && command -v setpriv >/dev/null; then
  for f in "$DIR"/*; do
    setpriv --reuid="$APP_UID" --regid="$APP_UID" --clear-groups test -r "$f" 2>/dev/null \
      || echo "   !! the backend (uid $APP_UID) cannot read $(basename "$f"): let it into deploy/secrets (chmod 711 $CIMS_HOME/deploy/secrets)"
  done
fi

if [ -z "$apply" ]; then
  echo "$moved setting(s) would move. Run again with --apply to move them, then: cims up -d backend"
else
  echo "$moved setting(s) moved, $kept left in .env. Now: cims up -d backend   (the backend log lists the names it read from files)"
fi
