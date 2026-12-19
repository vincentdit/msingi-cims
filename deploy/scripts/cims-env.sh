# CIMS on the server: load with   source /opt/msingi-cims/deploy/scripts/cims-env.sh
# Defines "cims", which runs docker compose with the production files, the small-server limits (when present) and .env:
#   cims ps · cims logs --tail=80 backend · cims up -d --no-deps --force-recreate backend · cims exec -T proxy nginx -s reload
CIMS_HOME="${CIMS_HOME:-/opt/msingi-cims}"
cims() {
  local files=(-f "$CIMS_HOME/deploy/docker-compose.prod.yml")
  [ -f "$CIMS_HOME/deploy/docker-compose.memory.yml" ] && [ "${CIMS_FULL_SIZE:-}" != "1" ] && files+=(-f "$CIMS_HOME/deploy/docker-compose.memory.yml")
  # the supporting services the server runs (b104): COMPOSE_PROFILES in .env, e.g. redis,kafka (b415: no MinIO)
  local p profiles=()
  for p in $(sed -n 's/^COMPOSE_PROFILES=//p' "$CIMS_HOME/deploy/.env" 2>/dev/null | tail -1 | tr ',' ' ' | tr -d '"'"'"); do profiles+=(--profile "$p"); done
  docker compose "${files[@]}" "${profiles[@]}" --env-file "$CIMS_HOME/deploy/.env" "$@"
}
