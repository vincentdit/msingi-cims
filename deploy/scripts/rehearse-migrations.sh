#!/usr/bin/env bash
# b417 (review R-2): before a release migrates the live database, its new migrations run on a copy of it.
#
#   deploy/scripts/rehearse-migrations.sh            rehearse the migrations in this package (deploy.sh runs it before the backend
#                                                    restarts); exit 0 = they went through on the copy, 1 = they did not
#   deploy/scripts/rehearse-migrations.sh check      the same even with no new migrations: proves the copy, Flyway and the
#                                                    check of migrations already applied work on this server
#
# The copy is a temporary database (cims_rehearsal) on the same PostgreSQL, filled from the live one with pg_dump | pg_restore,
# owners and row-level security as they are. Flyway (the same major version as the backend's) migrates it as the owner, exactly
# as the backend would at start-up, also checking that no migration already applied has been edited. Nothing else runs on the
# copy: no backend, no jobs, no SMS or e-mail. The copy is dropped at the end, whatever happens.
set -uo pipefail
CIMS_HOME="${CIMS_HOME:-/opt/msingi-cims}"
cd "$CIMS_HOME" || exit 1
source deploy/scripts/cims-env.sh
COPY=cims_rehearsal
FLYWAY_IMAGE="${CIMS_FLYWAY_IMAGE:-flyway/flyway:11}"
MIG="$CIMS_HOME/backend/src/main/resources/db/migration"

psqlq() { cims exec -T db psql -U postgres -d "${2:-cims}" -At -v ON_ERROR_STOP=1 -c "$1" </dev/null; }
drop() { psqlq "DROP DATABASE IF EXISTS $COPY WITH (FORCE)" postgres >/dev/null 2>&1; }

applied=$(psqlq "select coalesce(max(version::int), 0) from flyway_schema_history where success and version ~ '^[0-9]+\$'")
want=$(ls "$MIG" | sed -n 's/^V\([0-9]*\)__.*/\1/p' | sort -n | tail -1)
if [ -z "$applied" ] || [ -z "$want" ]; then echo "rehearsal: could not read the migrations (applied '$applied', in package '$want')"; exit 1; fi
if [ "$want" -le "$applied" ] && [ "${1:-}" != "check" ]; then
  echo "rehearsal: no new migrations (V$applied applied, V$want in the package): nothing to rehearse"
  exit 0
fi
if [ "$want" -le "$applied" ]; then echo "rehearsal (check): no new migrations; copying, then Flyway checks the V$applied applied"
else echo "rehearsal: V$((applied + 1)) to V$want on a copy of the live database"; fi

size=$(psqlq "select pg_database_size('cims')")
free=$(( $(df --output=avail -k / | tail -1) * 1024 ))
if [ -n "$size" ] && [ "$free" -lt $(( size * 3 )) ]; then
  echo "rehearsal: STOP - the copy needs about $(( size * 2 / 1048576 )) MB and only $(( free / 1048576 )) MB is free"; exit 1
fi

trap drop EXIT
drop
t0=$(date +%s)
psqlq "CREATE DATABASE $COPY OWNER cims" postgres >/dev/null || { echo "rehearsal: could not create the copy"; exit 1; }
if ! cims exec -T db sh -c "pg_dump -U postgres -Fc cims | pg_restore -U postgres -d $COPY --exit-on-error --disable-triggers" </dev/null > /tmp/cims-rehearsal-restore.log 2>&1; then
  echo "rehearsal: could not copy the live database:"; tail -5 /tmp/cims-rehearsal-restore.log; exit 1
fi
t1=$(date +%s)
echo "rehearsal: copy made in $((t1 - t0)) s ($(( size / 1048576 )) MB)"

net=$(docker inspect "$(cims ps -q db)" -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' | awk '{print $1}')
docker image inspect "$FLYWAY_IMAGE" >/dev/null 2>&1 || docker pull -q "$FLYWAY_IMAGE" >/dev/null || { echo "rehearsal: could not get $FLYWAY_IMAGE"; exit 1; }
# the owner's password goes in through the environment, never on a command line other users of the server could see
export FLYWAY_PASSWORD="$(grep '^CIMS_DB_PASSWORD=' deploy/.env | tail -1 | cut -d= -f2-)"
docker run --rm --network "$net" -e FLYWAY_PASSWORD -v "$MIG:/flyway/sql:ro" "$FLYWAY_IMAGE" \
  -url="jdbc:postgresql://db:5432/$COPY" -user=cims -locations=filesystem:/flyway/sql -connectRetries=3 -outputType=json migrate \
  > /tmp/cims-rehearsal.json 2>/tmp/cims-rehearsal.err
rc=$?
unset FLYWAY_PASSWORD
t2=$(date +%s)
if [ $rc -ne 0 ]; then
  echo "rehearsal: FAILED after $((t2 - t1)) s - the live database is untouched. Flyway said:"
  python3 - <<'PY' 2>/dev/null || tail -20 /tmp/cims-rehearsal.err
import json
d = json.load(open('/tmp/cims-rehearsal.json'))
e = d.get('error') or {}
print('  ' + (e.get('message') or json.dumps(d)[:2000]).replace('\n', '\n  '))
PY
  exit 1
fi
now=$(psqlq "select max(version::int) from flyway_schema_history where success and version ~ '^[0-9]+\$'" "$COPY")
echo "rehearsal: ok - the copy is now at V$now (want V$want); the migrations took $((t2 - t1)) s"
[ "$now" = "$want" ] || { echo "rehearsal: the copy did not reach V$want"; exit 1; }
exit 0
