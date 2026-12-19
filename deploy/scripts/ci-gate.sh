#!/bin/bash
# Review R-8 (b404): deploy only a commit whose CI passed on GitHub.
#
#   bash deploy/scripts/ci-gate.sh /root/cims-update.tar.gz
#
# Reads the commit id that `git archive` writes into the package, then asks GitHub's public API how that commit's
# workflows ended:
#   CI               (backend tests as cims_app, web app, scripts, images)  must have passed - else STOP (exit 1)
#   E2E and security (browsers, accessibility, ZAP, Trivy)                  reported only: it ends about 8 minutes later
# For an emergency fix that cannot wait for CI, run the deploy with CIMS_SKIP_CI_CHECK=1; the skip is written to
# /var/log/cims/ci-gate.log with the commit id, so it can be checked afterwards.
set -uo pipefail

PKG="${1:-/root/cims-update.tar.gz}"
REPO="${CIMS_GITHUB_REPO:-vincentdit/msingi-cims}"
LOG=/var/log/cims/ci-gate.log
mkdir -p /var/log/cims

sha=$(gzip -dc "$PKG" 2>/dev/null | head -c 4096 | grep -ao 'comment=[0-9a-f]\{40\}' | head -1 | cut -d= -f2)
if [ -z "$sha" ]; then
  echo "STOP: no commit id in $PKG - make the package with: git archive --format=tar.gz -o ... HEAD backend frontend deploy"
  exit 1
fi
short=${sha:0:7}

if [ "${CIMS_SKIP_CI_CHECK:-}" = 1 ]; then
  echo "$(date -u +%FT%TZ) SKIPPED for $sha" >> "$LOG"
  echo "CI check SKIPPED for $short (CIMS_SKIP_CI_CHECK=1) - noted in $LOG"
  exit 0
fi

json=$(curl -fsS --max-time 20 -H 'Accept: application/vnd.github+json' \
  "https://api.github.com/repos/$REPO/actions/runs?head_sha=$sha&per_page=20" 2>/dev/null) || {
  echo "STOP: could not ask GitHub about commit $short (network or rate limit). Try again in a minute,"
  echo "      or deploy without the check: CIMS_SKIP_CI_CHECK=1"
  exit 1
}

# one line per workflow: name|status|conclusion|url (the newest run of each name first)
runs=$(echo "$json" | python3 -c '
import json, sys
seen = set()
for r in json.load(sys.stdin).get("workflow_runs", []):
    if r["name"] in seen: continue
    seen.add(r["name"])
    print("%s|%s|%s|%s" % (r["name"], r["status"], r.get("conclusion") or "", r["html_url"]))
')

state() { echo "$runs" | awk -F'|' -v n="$1" '$1 == n { print $2 "|" $3 "|" $4; exit }'; }
ci=$(state "CI"); e2e=$(state "E2E and security")

IFS='|' read -r st concl url <<< "$ci"
if [ -z "$ci" ]; then
  echo "STOP: GitHub has no CI run for $short - was it pushed? (git push origin main)"; exit 1
elif [ "$st" != completed ]; then
  echo "STOP: CI for $short is still running ($st) - wait for it to finish, then run this again: $url"; exit 1
elif [ "$concl" != success ]; then
  echo "STOP: CI for $short ended '$concl' - fix it first: $url"; exit 1
fi
echo "CI for $short: passed"

# b409 (R-14): the package must be the newest commit on main, so an older package left on the PC is not deployed by mistake;
# CIMS_ALLOW_OLDER=1 deploys an older commit on purpose (going back to a known good release)
head=$(curl -fsS --max-time 20 -H 'Accept: application/vnd.github+json' "https://api.github.com/repos/$REPO/commits/main" 2>/dev/null \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["sha"])' 2>/dev/null)
if [ -n "$head" ] && [ "$head" != "$sha" ]; then
  if [ "${CIMS_ALLOW_OLDER:-}" = 1 ]; then
    echo "older than main (${head:0:7}): deployed on purpose (CIMS_ALLOW_OLDER=1)"; echo "$(date -u +%FT%TZ) OLDER $sha (main ${head:0:7})" >> "$LOG"
  else
    echo "STOP: the package is $short but main is at ${head:0:7} - make the package again from the newest commit (git pull, then deploy.ps1)"; exit 1
  fi
fi

IFS='|' read -r st concl url <<< "$e2e"
if [ -z "$e2e" ]; then echo "E2E and security for $short: no run found (deploying anyway)"
elif [ "$st" != completed ]; then echo "E2E and security for $short: still running (deploying anyway; check it later: $url)"
elif [ "$concl" != success ]; then echo "WARNING: E2E and security for $short ended '$concl' - look at it after the deploy: $url"
else echo "E2E and security for $short: passed"; fi

echo "$(date -u +%FT%TZ) passed for $sha" >> "$LOG"
exit 0
