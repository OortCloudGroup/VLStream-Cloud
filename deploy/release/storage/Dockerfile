# syntax=docker/dockerfile:1
# MinIO server for the VLStream Cloud bundled storage service, built from the
# upstream source tree at a pinned commit. MinIO no longer publishes prebuilt
# community images, so this recipe keeps the bundled default installable with
# the release the previous packages already used. The build context is the
# upstream repository checkout; scripts/release/build-storage-image.sh prepares
# it and passes the pinned release values from deploy/release/storage/image.env.

ARG GOLANG_IMAGE=golang:1.24-alpine@sha256:8bee1901f1e530bfb4a7850aa7a479d17ae3a18beb6e09064ed54cfd245b7191
ARG RUNTIME_IMAGE=registry.access.redhat.com/ubi9/ubi-micro:9.5@sha256:839f16991579b023d4452eadd0efa925e438f8b73063afe4f75bdc6cf7a09b12

FROM ${GOLANG_IMAGE} AS build
ARG MINIO_RELEASE_TAG
ARG MINIO_COMMIT
ARG MINIO_VERSION
ARG MINIO_COPYRIGHT_YEAR
ENV CGO_ENABLED=0 \
    GOTOOLCHAIN=local
WORKDIR /src
RUN apk add --no-cache ca-certificates
# The upstream .dockerignore of the build context drops .git, so the release
# values are passed as build arguments instead of being read with git.
COPY . .
RUN set -eu; \
    short_commit="$(printf '%s' "${MINIO_COMMIT}" | cut -c1-12)"; \
    ldflags="-s -w"; \
    for item in "Version=${MINIO_VERSION}" "CopyrightYear=${MINIO_COPYRIGHT_YEAR}" "ReleaseTag=${MINIO_RELEASE_TAG}" "CommitID=${MINIO_COMMIT}" "ShortCommitID=${short_commit}" "GOPATH=$(go env GOPATH)" "GOROOT=$(go env GOROOT)"; do \
      ldflags="${ldflags} -X github.com/minio/minio/cmd.${item}"; \
    done; \
    go build -tags kqueue -trimpath -ldflags "${ldflags}" -o /go/bin/minio; \
    /go/bin/minio --version

FROM ${RUNTIME_IMAGE}
ARG MINIO_RELEASE_TAG
ARG MINIO_COMMIT
LABEL org.opencontainers.image.title="MinIO" \
      org.opencontainers.image.description="MinIO object storage server built from the upstream source at a pinned commit for the VLStream Cloud bundled storage service" \
      org.opencontainers.image.source="https://github.com/OortCloudGroup/VLStream-Cloud" \
      org.opencontainers.image.licenses="AGPL-3.0-or-later" \
      io.oortcloud.vlstream.storage.upstream="https://github.com/minio/minio" \
      io.oortcloud.vlstream.storage.release="${MINIO_RELEASE_TAG}" \
      io.oortcloud.vlstream.storage.commit="${MINIO_COMMIT}" \
      io.oortcloud.vlstream.storage.recipe="deploy/release/storage/Dockerfile"
# Same runtime environment and entrypoint as the upstream Dockerfile.release.
ENV MINIO_ACCESS_KEY_FILE=access_key \
    MINIO_SECRET_KEY_FILE=secret_key \
    MINIO_ROOT_USER_FILE=access_key \
    MINIO_ROOT_PASSWORD_FILE=secret_key \
    MINIO_KMS_SECRET_KEY_FILE=kms_master_key \
    MINIO_UPDATE_MINISIGN_PUBKEY="RWTx5Zr1tiHQLwG9keckT0c45M3AGeHD6IvimQHpyRywVWGbP1aVSGav" \
    MINIO_CONFIG_ENV_FILE=config.env \
    MC_CONFIG_DIR=/tmp/.mc
COPY --from=build /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/
COPY --from=build /go/bin/minio /usr/bin/minio
COPY LICENSE /licenses/LICENSE
COPY CREDITS /licenses/CREDITS
COPY dockerscripts/docker-entrypoint.sh /usr/bin/docker-entrypoint.sh
RUN chmod 0755 /usr/bin/minio /usr/bin/docker-entrypoint.sh
EXPOSE 9000
VOLUME ["/data"]
ENTRYPOINT ["/usr/bin/docker-entrypoint.sh"]
CMD ["minio"]
