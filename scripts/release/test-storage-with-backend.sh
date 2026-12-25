#!/usr/bin/env bash
set -euo pipefail

# Runs the backend's opt-in MinIO integration test against the bundled storage
# image. The test drives the application's own OSS client and device-media
# service: bucket creation with ACL and policy, a presigned upload, verification,
# a presigned download and an attachment download. The storage server is
# disposable and reachable on loopback only.

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
BACKEND="$ROOT/VLStream-Cloud-Backend-Server/vls-stream"
STORAGE_DIR="$ROOT/deploy/release/storage"
# shellcheck source=../../deploy/release/storage/image.env
source "$STORAGE_DIR/image.env"
IMAGE="${STORAGE_IMAGE:-${STORAGE_IMAGE_REPOSITORY}:${MINIO_RELEASE_TAG}}"
# Credentials hard-coded by DeviceMediaMinioIntegrationTest for its isolated bucket.
ACCESS_KEY="vlsmp4test"
SECRET_KEY="isolated-mp4-test-only"
WORK_DIR="$(mktemp -d)"
container_id=""

cleanup() {
  if [[ -n "$container_id" ]]; then
    docker rm --force "$container_id" >/dev/null 2>&1 || true
  fi
  rm -rf "$WORK_DIR"
}
trap cleanup EXIT

echo "==> Starting ${IMAGE} with the test credentials"
container_id="$(docker run -d \
  -p 127.0.0.1::9000 \
  -e "MINIO_ROOT_USER=${ACCESS_KEY}" \
  -e "MINIO_ROOT_PASSWORD=${SECRET_KEY}" \
  "$IMAGE" server /data --console-address ":9001")"
api_address="$(docker port "$container_id" 9000/tcp | head -n 1)"
if [[ "$api_address" != 127.0.0.1:* ]]; then
  echo "The storage API port was not published on 127.0.0.1 (docker port answered: '${api_address}')" >&2
  exit 1
fi
healthy=""
for _ in $(seq 1 30); do
  if curl --fail --silent "http://${api_address}/minio/health/cluster" >/dev/null 2>&1; then
    healthy=yes
    break
  fi
  sleep 2
done
if [[ -z "$healthy" ]]; then
  echo "The storage server did not become healthy within 60 seconds" >&2
  docker logs "$container_id" >&2 || true
  exit 1
fi

echo "==> Running DeviceMediaMinioIntegrationTest against http://${api_address}"
cd "$BACKEND"
mvn -ntp -Pdev -pl ruoyi-vlstream -am test \
  -Dtest=DeviceMediaMinioIntegrationTest \
  -Dsurefire.failIfNoSpecifiedTests=false \
  "-Dvls.test.minio.endpoint=http://${api_address}"
grep -q 'Tests run: 1, Failures: 0, Errors: 0, Skipped: 0' ruoyi-vlstream/target/surefire-reports/com.ruoyi.vlstream.test.vlstream.service.DeviceMediaMinioIntegrationTest.txt
echo "The backend storage path passed against ${IMAGE}"
