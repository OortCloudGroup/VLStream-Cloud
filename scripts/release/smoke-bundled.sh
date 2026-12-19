#!/usr/bin/env bash
set -euo pipefail

# Cold-starts a bundled Compose package in an isolated project and checks that
# its services work together. Usage:
#   smoke-bundled.sh <directory that holds compose.yaml and .env.example>
# SMOKE_BACKEND_IMAGE and SMOKE_FRONTEND_IMAGE replace the application images of
# the package; SMOKE_BACKEND_TIMEOUT limits the wait for the backend in seconds.
# Generated secrets, high host ports and a unique project name keep the test away
# from real deployments, and DOCKER_CONFIG points to an empty directory so every
# image is pulled anonymously.

PACKAGE="${1:?usage: smoke-bundled.sh <package directory>}"
PACKAGE="$(cd "$PACKAGE" && pwd)"
test -f "$PACKAGE/compose.yaml"
test -f "$PACKAGE/.env.example"
WORK_DIR="$(mktemp -d)"
PROJECT="vlstream-smoke-$(od -An -N6 -tx1 /dev/urandom | tr -d ' \n')"
export DOCKER_CONFIG="$WORK_DIR/docker-config"
mkdir -p "$DOCKER_CONFIG"
ENV_FILE="$WORK_DIR/smoke.env"
BACKEND_TIMEOUT="${SMOKE_BACKEND_TIMEOUT:-600}"
started=""

secret() {
  od -An -N24 -tx1 /dev/urandom | tr -d ' \n'
}

compose() {
  docker compose --project-name "$PROJECT" --env-file "$ENV_FILE" -f "$PACKAGE/compose.yaml" "$@"
}

state_of() {
  docker inspect --format '{{.State.Status}} {{.RestartCount}} {{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$PROJECT-$1-1" 2>/dev/null || echo "missing 0 none"
}

fail() {
  echo "FAIL: $*" >&2
  if [[ -n "$started" ]]; then
    compose ps -a >&2 || true
    for service in mysql redis minio backend frontend webrtc-streamer; do
      echo "--- $service logs (tail) ---" >&2
      compose logs --tail 60 "$service" >&2 || true
    done
  fi
  exit 1
}

cleanup() {
  if [[ -n "$started" ]]; then
    compose down --volumes --remove-orphans >/dev/null 2>&1 || true
  fi
  rm -rf "$WORK_DIR"
}
trap cleanup EXIT

# ---- generated environment: keep the package defaults, replace secrets and host ports ----
declare -A overrides=(
  [HTTP_PORT]=18080
  [BACKEND_PORT]=18081
  [MYSQL_PORT]=13306
  [REDIS_PORT]=16379
  [MINIO_API_PORT]=19000
  [MINIO_CONSOLE_PORT]=19001
  [WEBRTC_PORT]=18000
  [MYSQL_PASSWORD]="$(secret)"
  [MYSQL_ROOT_PASSWORD]="$(secret)"
  [REDIS_PASSWORD]="$(secret)"
  [MINIO_ROOT_PASSWORD]="$(secret)"
)
if [[ -n "${SMOKE_BACKEND_IMAGE:-}" ]]; then overrides[BACKEND_IMAGE]="$SMOKE_BACKEND_IMAGE"; fi
if [[ -n "${SMOKE_FRONTEND_IMAGE:-}" ]]; then overrides[FRONTEND_IMAGE]="$SMOKE_FRONTEND_IMAGE"; fi
: > "$ENV_FILE"
while IFS= read -r line || [[ -n "$line" ]]; do
  if [[ "$line" =~ ^([A-Za-z_][A-Za-z0-9_]*)= ]] && [[ -n "${overrides[${BASH_REMATCH[1]}]:-}" ]]; then
    continue
  fi
  printf '%s\n' "$line" >> "$ENV_FILE"
done < "$PACKAGE/.env.example"
for key in "${!overrides[@]}"; do
  printf '%s=%s\n' "$key" "${overrides[$key]}" >> "$ENV_FILE"
done

echo "==> Default images of the bundled package"
compose config --images
echo "==> Default images of the external-infrastructure package"
docker compose --project-name "$PROJECT" --env-file "$ENV_FILE" -f "$PACKAGE/compose.external.yaml" config --images

echo "==> Pulling every image anonymously"
compose pull --quiet
started=yes

echo "==> Starting project $PROJECT"
compose up -d

echo "==> Waiting for MySQL and Redis"
ready=""
for _ in $(seq 1 90); do
  mysql_state="$(state_of mysql)"
  redis_state="$(state_of redis)"
  if [[ "$mysql_state" == "running 0 healthy" && "$redis_state" == "running 0 healthy" ]]; then
    ready=yes
    break
  fi
  sleep 5
done
[[ -n "$ready" ]] || fail "MySQL ('$mysql_state') or Redis ('$redis_state') did not become healthy"
echo "MySQL and Redis are healthy"

echo "==> Waiting for the storage service"
storage_image="$(sed -n 's/^MINIO_IMAGE=//p' "$ENV_FILE")"
storage_release="${storage_image##*:}"
ready=""
for _ in $(seq 1 30); do
  if curl --fail --silent "http://127.0.0.1:19000/minio/health/live" >/dev/null 2>&1; then
    ready=yes
    break
  fi
  sleep 2
done
[[ -n "$ready" ]] || fail "the storage service did not answer /minio/health/live"
storage_version="$(compose exec -T minio minio --version)"
printf '%s\n' "$storage_version"
grep -F -- "minio version ${storage_release}" <<< "$storage_version" >/dev/null || fail "the storage service reports a different release than ${storage_release}"

echo "==> Waiting up to ${BACKEND_TIMEOUT}s for the backend"
ready=""
for ((elapsed = 0; elapsed < BACKEND_TIMEOUT; elapsed += 10)); do
  read -r backend_state _ < <(state_of backend)
  if [[ "$backend_state" != "running" ]]; then
    fail "the backend container is ${backend_state}"
  fi
  if health="$(curl --silent --max-time 8 "http://127.0.0.1:18081/actuator/health" 2>/dev/null)" && grep -q '"status":"UP"' <<< "$health"; then
    ready=yes
    break
  fi
  sleep 10
done
[[ -n "$ready" ]] || fail "the backend did not report UP within ${BACKEND_TIMEOUT} seconds (last answer: ${health:-none})"
printf 'Backend health: %s\n' "$health"

echo "==> Checking Flyway history"
history="$(compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -N -B -e "SELECT COUNT(*), COALESCE(SUM(success = 0), 0), MAX(version) FROM flyway_schema_history"')"
echo "Flyway history (applied, failed, highest version): $history"
read -r applied failed _ <<< "$history"
[[ "$applied" =~ ^[1-9][0-9]*$ ]] || fail "Flyway history is empty"
[[ "$failed" = "0" ]] || fail "Flyway history contains ${failed} failed migrations"

echo "==> Checking the seeded storage configuration"
oss_rows="$(compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -N -B -e "SELECT config_key, status, endpoint, bucket_name, LENGTH(access_key) FROM sys_oss_config"')"
printf '%s\n' "$oss_rows"
grep -q '^minio-device-media[[:space:]]0[[:space:]]http://minio:9000[[:space:]]vlstream[[:space:]]0$' <<< "$oss_rows" || fail "the enabled minio-device-media storage configuration is missing or not credential-free"

echo "==> Checking the frontend and its proxy to the backend"
frontend_code="$(curl --silent --output /dev/null --write-out '%{http_code}' "http://127.0.0.1:18080/bus/vls-ui/")"
[[ "$frontend_code" = "200" ]] || fail "the frontend answered ${frontend_code} for /bus/vls-ui/"
proxied="$(curl --silent --max-time 15 "http://127.0.0.1:18080/bus/vls-server/actuator/health" || true)"
grep -q '"status":"UP"' <<< "$proxied" || fail "the frontend proxy did not return the backend health (answer: ${proxied:-none})"

echo "==> Checking that every service keeps running"
sleep 15
for service in mysql redis minio webrtc-streamer backend frontend; do
  read -r status restarts _ < <(state_of "$service")
  echo "$service: $status, restarts $restarts"
  [[ "$status" = "running" ]] || fail "the $service container is $status"
  [[ "$restarts" = "0" ]] || fail "the $service container restarted $restarts time(s)"
done

echo "==> Images used"
compose images
echo "Cold start of $PACKAGE passed"
