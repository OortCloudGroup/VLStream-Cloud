#!/usr/bin/env bash
set -euo pipefail

# Cold-starts a bundled Compose package in an isolated project and checks that
# its services work together. Usage:
#   smoke-bundled.sh <directory that holds compose.yaml and .env.example>
# SMOKE_BACKEND_IMAGE and SMOKE_FRONTEND_IMAGE replace the application images of
# the package; SMOKE_BACKEND_TIMEOUT limits the wait for the backend in seconds.
# SMOKE_UPGRADE_FROM, when set to a backend image of the previous release, first
# completes a fresh installation with that image and then replaces the backend
# with the package's image, so Flyway upgrades the previous release's database.
# SMOKE_EXPECT_FLYWAY_VERSION is the version the history must end with.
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

services=(mysql redis minio backend frontend webrtc-streamer)

# Evidence for a failed run: container states, recent logs, and the backend's
# first boot. A backend that crash-loops only repeats a validation error on
# later starts, while Docker keeps the original failure in the same log.
report() {
  compose ps -a >&2 || true
  for service in "${services[@]}"; do
    docker inspect --format '{{.Name}}: {{.State.Status}}, restarts {{.RestartCount}}, exit code {{.State.ExitCode}}, health {{if .State.Health}}{{.State.Health.Status}} (failing streak {{.State.Health.FailingStreak}}){{else}}not declared{{end}}{{if .State.Error}}, error {{.State.Error}}{{end}}' \
      "$PROJECT-$service-1" >&2 2>/dev/null || echo "$PROJECT-$service-1 was not created" >&2
  done
  for service in "${services[@]}"; do
    echo "--- $service logs (tail) ---" >&2
    compose logs --tail 40 "$service" >&2 || true
  done
  local backend_log="$WORK_DIR/backend.log"
  compose logs --no-log-prefix backend > "$backend_log" 2>/dev/null || true
  echo "--- backend: migration and startup failures since the first boot ---" >&2
  grep -n -A 14 -E 'Migration V[0-9_A-Za-z]+[.]sql failed|APPLICATION FAILED TO START|Caused by: org[.]flywaydb[.]' "$backend_log" \
    | head -n 200 >&2 || true
  echo "--- backend: errors since the first boot ---" >&2
  grep -n -E ' ERROR |Exception|Caused by|APPLICATION FAILED|[Ss]hutting down|[Ss]hutdown complete' "$backend_log" \
    | head -n 80 >&2 || true
  # Every start prints the application banner; the lines before the second one end the first boot.
  local second_start
  second_start="$({ grep -n -m 2 'Application Version:' "$backend_log" || true; } | sed -n '2s/:.*//p')"
  if [[ -n "$second_start" ]]; then
    echo "--- backend: last lines of the first boot ---" >&2
    sed -n "$((second_start > 40 ? second_start - 40 : 1)),$((second_start - 1))p" "$backend_log" >&2
  fi
}

fail() {
  echo "FAIL: $*" >&2
  if [[ -n "$started" ]]; then
    report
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

wait_for_backend() {
  local label="$1" ready="" health="" elapsed status restarts
  for ((elapsed = 0; elapsed < BACKEND_TIMEOUT; elapsed += 10)); do
    read -r status restarts _ < <(state_of backend)
    [[ "$status" == "running" ]] || fail "the $label container is $status"
    # A backend that keeps exiting does not recover without a change; report its first boot now.
    [[ "$restarts" -lt 3 ]] || fail "the $label container restarted ${restarts} times without reporting UP"
    if health="$(curl --silent --max-time 8 "http://127.0.0.1:18081/actuator/health" 2>/dev/null)" && grep -q '"status":"UP"' <<< "$health"; then
      ready=yes
      break
    fi
    sleep 10
  done
  [[ -n "$ready" ]] || fail "the $label did not report UP within ${BACKEND_TIMEOUT} seconds (last answer: ${health:-none})"
  printf '%s health: %s\n' "$label" "$health"
}

# Applied, failed and the version of the last applied migration (by rank, so a
# later 100 does not sort below 099).
flyway_history() {
  compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -N -B -e "SELECT (SELECT COUNT(*) FROM flyway_schema_history), (SELECT COALESCE(SUM(success = 0), 0) FROM flyway_schema_history), (SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1)"'
}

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
# The image the package is tested with; an upgrade starts from another one first.
target_backend="${SMOKE_BACKEND_IMAGE:-}"
UPGRADE_FROM="${SMOKE_UPGRADE_FROM:-}"
EXPECT_FLYWAY="${SMOKE_EXPECT_FLYWAY_VERSION:-}"
if [[ -n "${SMOKE_FRONTEND_IMAGE:-}" ]]; then overrides[FRONTEND_IMAGE]="$SMOKE_FRONTEND_IMAGE"; fi

# $1 is the backend image to start with; empty selects the package default.
write_environment() {
  local image="${1:-}" key line
  if [[ -n "$image" ]]; then overrides[BACKEND_IMAGE]="$image"; else unset 'overrides[BACKEND_IMAGE]'; fi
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
}
write_environment "${UPGRADE_FROM:-$target_backend}"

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
# Restart counts are checked at the end: a service can be healthy after a restart.
ready=""
for _ in $(seq 1 90); do
  read -r mysql_status _ mysql_health < <(state_of mysql)
  read -r redis_status _ redis_health < <(state_of redis)
  if [[ "$mysql_status" == "running" && "$mysql_health" == "healthy" && "$redis_status" == "running" && "$redis_health" == "healthy" ]]; then
    ready=yes
    break
  fi
  sleep 5
done
[[ -n "$ready" ]] || fail "MySQL ('$(state_of mysql)') or Redis ('$(state_of redis)') did not become healthy"
echo "MySQL ('$(state_of mysql)') and Redis ('$(state_of redis)') are healthy"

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

# An upgrade first completes the installation with the previous release's image.
applied_before=""
if [[ -n "$UPGRADE_FROM" ]]; then
  echo "==> Waiting up to ${BACKEND_TIMEOUT}s for the previous-release backend"
  wait_for_backend "previous-release backend"
  history_before="$(flyway_history)"
  echo "Flyway history before the upgrade (applied, failed, last version): $history_before"
  read -r applied_before failed_before _ <<< "$history_before"
  [[ "$applied_before" =~ ^[1-9][0-9]*$ ]] || fail "the previous release left no Flyway history"
  [[ "$failed_before" = "0" ]] || fail "the previous release left ${failed_before} failed migration(s)"
  write_environment "$target_backend"
  echo "==> Replacing the backend with the package's image: $(compose config --images | grep vlstream-backend | head -n 1)"
  compose pull --quiet backend
  compose up -d --no-deps backend
fi

echo "==> Waiting up to ${BACKEND_TIMEOUT}s for the backend"
wait_for_backend backend

echo "==> Checking Flyway history"
history="$(flyway_history)"
echo "Flyway history (applied, failed, last version): $history"
read -r applied failed highest <<< "$history"
[[ "$applied" =~ ^[1-9][0-9]*$ ]] || fail "Flyway history is empty"
[[ "$failed" = "0" ]] || fail "Flyway history contains ${failed} failed migration(s)"
if [[ -n "$EXPECT_FLYWAY" ]]; then
  [[ "$highest" = "$EXPECT_FLYWAY" ]] || fail "Flyway history ends with ${highest:-no migration}, expected $EXPECT_FLYWAY"
fi
if [[ -n "$applied_before" ]]; then
  echo "The upgrade applied $((applied - applied_before)) migration(s)"
fi

echo "==> Checking the seeded storage configuration"
oss_rows="$(compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -N -B -e "SELECT config_key, status, endpoint, bucket_name, LENGTH(access_key) FROM sys_oss_config"')"
printf '%s\n' "$oss_rows"
grep -q '^minio-device-media[[:space:]]0[[:space:]]http://minio:9000[[:space:]]vlstream[[:space:]]0$' <<< "$oss_rows" || fail "the enabled minio-device-media storage configuration is missing or not credential-free"

echo "==> Checking the default administrator"
# The administrator is seeded while the application starts, after its web port opens.
admin_row=""
for _ in $(seq 1 30); do
  admin_row="$(compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -N -B -e "SELECT u.user_name, u.status, u.del_flag, r.role_key FROM sys_user u JOIN sys_user_role ur ON ur.user_id = u.user_id JOIN sys_role r ON r.role_id = ur.role_id WHERE u.user_id = 1 ORDER BY r.role_id"')" || admin_row=""
  grep -q -E '^admin[[:space:]]0[[:space:]]0[[:space:]]admin$' <<< "$admin_row" && break
  sleep 5
done
printf 'Administrator (name, status, del_flag, role): %s\n' "$admin_row"
grep -q -E '^admin[[:space:]]0[[:space:]]0[[:space:]]admin$' <<< "$admin_row" || fail "the default administrator and its admin role were not seeded"

echo "==> Checking the frontend and its proxy to the backend"
frontend_code="$(curl --silent --output /dev/null --write-out '%{http_code}' "http://127.0.0.1:18080/bus/vls-ui/")"
[[ "$frontend_code" = "200" ]] || fail "the frontend answered ${frontend_code} for /bus/vls-ui/"
proxied="$(curl --silent --max-time 15 "http://127.0.0.1:18080/bus/vls-server/actuator/health" || true)"
grep -q '"status":"UP"' <<< "$proxied" || fail "the frontend proxy did not return the backend health (answer: ${proxied:-none})"

echo "==> Checking that every service keeps running"
sleep 15
for service in "${services[@]}"; do
  read -r status restarts _ < <(state_of "$service")
  echo "$service: $status, restarts $restarts"
  [[ "$status" = "running" ]] || fail "the $service container is $status"
  [[ "$restarts" = "0" ]] || fail "the $service container restarted $restarts time(s)"
done

echo "==> Images used"
compose images
echo "Cold start of $PACKAGE passed"
