#!/usr/bin/env bash
set -euo pipefail

# Builds the bundled storage image from the pinned upstream MinIO source and runs
# standalone checks against the built image. Registry login, pushing and the
# anonymous verification happen in .github/workflows/storage-image.yml, so the
# image can be validated without any credential.

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
STORAGE_DIR="$ROOT/deploy/release/storage"
# shellcheck source=../../deploy/release/storage/image.env
source "$STORAGE_DIR/image.env"
IMAGE="${STORAGE_IMAGE:-${STORAGE_IMAGE_REPOSITORY}:${MINIO_RELEASE_TAG}}"
S3_CHECK_IMAGE="${S3_CHECK_IMAGE:-python:3.12-alpine}"
WORK_DIR="$(mktemp -d)"
container_id=""

cleanup() {
  if [[ -n "$container_id" ]]; then
    docker rm --force "$container_id" >/dev/null 2>&1 || true
  fi
  rm -rf "$WORK_DIR"
}
trap cleanup EXIT

for tool in git docker curl python3; do
  command -v "$tool" >/dev/null 2>&1 || { echo "Missing required tool: $tool" >&2; exit 1; }
done

echo "==> Fetching upstream MinIO ${MINIO_RELEASE_TAG}"
git clone --quiet --depth 1 --branch "$MINIO_RELEASE_TAG" "$MINIO_SOURCE_URL" "$WORK_DIR/minio"
source_dir="$WORK_DIR/minio"
head_commit="$(git -C "$source_dir" rev-parse HEAD)"
if [[ "$head_commit" != "$MINIO_COMMIT" ]]; then
  echo "Upstream tag ${MINIO_RELEASE_TAG} now resolves to ${head_commit}, expected ${MINIO_COMMIT}" >&2
  exit 1
fi
# Upstream derives a release tag from the committer time of its commit.
committed_at="$(git -C "$source_dir" show -s --format=%ct HEAD)"
commit_time="$(date -u -d "@${committed_at}" +%Y-%m-%dT%H-%M-%SZ)"
commit_version="$(date -u -d "@${committed_at}" +%Y-%m-%dT%H:%M:%SZ)"
if [[ "${MINIO_RELEASE_TAG}" != "RELEASE.${commit_time}" ]]; then
  echo "Tag ${MINIO_RELEASE_TAG} does not match the committer time ${commit_time} of ${MINIO_COMMIT}" >&2
  exit 1
fi
copyright_year="${commit_time%%-*}"
if ! grep -Eq '^go 1\.24' "$source_dir/go.mod"; then
  echo "The pinned source no longer targets the Go 1.24 line used by the builder image" >&2
  exit 1
fi
printf 'Upstream commit: %s\nUpstream committer time: %s\n' "$head_commit" "$commit_time"

echo "==> Building ${IMAGE}"
docker buildx build \
  --file "$STORAGE_DIR/Dockerfile" \
  --build-arg "MINIO_RELEASE_TAG=${MINIO_RELEASE_TAG}" \
  --build-arg "MINIO_COMMIT=${MINIO_COMMIT}" \
  --build-arg "MINIO_VERSION=${commit_version}" \
  --build-arg "MINIO_COPYRIGHT_YEAR=${copyright_year}" \
  --tag "$IMAGE" \
  --load \
  "$source_dir"

echo "==> Checking the reported version"
version_output="$(docker run --rm "$IMAGE" minio --version)"
printf '%s\n' "$version_output"
grep -F -- "minio version ${MINIO_RELEASE_TAG}" <<< "$version_output" >/dev/null
grep -F -- "commit-id=${MINIO_COMMIT}" <<< "$version_output" >/dev/null

echo "==> Starting the server the way the release Compose file does"
container_id="$(docker run -d \
  -p 127.0.0.1::9000 \
  -e MINIO_ROOT_USER=vlstream-storage-check \
  -e MINIO_ROOT_PASSWORD=storage-check-only-not-a-secret \
  "$IMAGE" server /data --console-address ":9001")"
api_address="$(docker port "$container_id" 9000/tcp | head -n 1)"
if [[ "$api_address" != 127.0.0.1:* ]]; then
  echo "The storage API port was not published on 127.0.0.1 (docker port answered: '${api_address}')" >&2
  exit 1
fi
healthy=""
for _ in $(seq 1 30); do
  if curl --fail --silent http://"${api_address}"/minio/health/cluster >/dev/null 2>&1; then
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

echo "==> Writing and reading one object through the S3 API"
# The check joins the server's own network namespace, so it reaches the API on
# loopback without host networking or a published port, and the check script is
# piped in so no host path has to be mounted into the container.
docker run --rm -i --network "container:${container_id}" \
  "$S3_CHECK_IMAGE" sh -c 'python -m pip install --quiet --disable-pip-version-check boto3 && exec python - "$@"' sh \
  http://127.0.0.1:9000 vlstream-storage-check storage-check-only-not-a-secret vlstream-storage-check \
  < "$ROOT/scripts/release/storage-s3-check.py"

echo "Storage image ${IMAGE} passed the standalone checks"
