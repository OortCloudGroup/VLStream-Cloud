# VLStream Cloud v1.2.17

Based on `origin/main` at `5750effe`, the same base as v1.2.16. This release keeps the public v1.2.16 Flyway history.

## Highlights

- Restore fresh installations of the bundled Compose package. MinIO no longer publishes community images, so its image could not be pulled and `docker compose up -d` failed on a new host. The bundled `minio` service now defaults to `ghcr.io/oortcloudgroup/vlstream-minio:RELEASE.2025-09-07T16-13-09Z`.
- VLStream builds that image from the archived upstream MinIO source at commit `07c3a429bfed433e49018cb0f78a52145d4bedeb` of github.com/minio/minio (AGPL-3.0), using the recipe in `deploy/release/storage/`. It is the MinIO release that earlier packages already used, so existing `minio-data` volumes keep working. Set `MINIO_IMAGE` only to keep an image that is already cached locally.
- The rebuilt image contains the server, its entrypoint and the CA bundle. It does not carry the `mc` client and `curl` that the upstream image shipped; nothing in this package used them.
- Before publication, CI starts the rebuilt image, writes and reads an object through it, runs the backend's storage integration test against it, verifies it is anonymously pullable, and cold-starts the bundled stack. The Release workflow pulls every default third-party image anonymously and cold-starts the exact release archive before publishing. The storage image was also built and tested locally before the tags were pushed.
- No application code and no database migration changed: `origin/main` has not moved since v1.2.16.

## Compatibility and database upgrades

- Deploy the latest final VLStream WVP Lite release, v1.0.15, separately. Its public image is `ghcr.io/oortcloudgroup/vlstream-cloud-lite:1.0.15`; WVP remains the authoritative device directory and owns ZLMediaKit. See the [WVP v1.0.15 release](https://github.com/OortCloudGroup/VLStream-Cloud-Lite/releases/tag/v1.0.15).
- Backend and frontend images: `ghcr.io/oortcloudgroup/vlstream-backend:1.2.17` and `ghcr.io/oortcloudgroup/vlstream-frontend:1.2.17`.
- Upgrades from v1.2.16 apply no new release migrations; Flyway keeps the existing history. `docker compose pull` now also fetches the bundled storage image from GHCR, and `docker compose up -d` recreates the `minio` container with the rebuilt image on the existing `minio-data` volume.
- The rebuilt image is a fresh compile of the same MinIO release, not the retired upstream image. A local test on 2026-12-26 started the rebuilt image on a volume written by the upstream image: every object, ACL and bucket policy was read back unchanged, and the backend's storage integration test passed against both images. Back up the `minio-data` volume before upgrading.
- Fresh installations use the sanitized VLS and reviewed WVP bootstrap schemas; Flyway applies subsequent migrations. Production uses the release migration history, while development keeps its separate mainline history. The package supports bundled or externally managed MySQL and Redis.

Public GitHub Actions artifacts omit private compute-billing configuration and supplier credentials. Paid supplier integrations require approved private runtime configuration; see `docs/COMPUTE_BILLING.md` in the release archive. Provider operation, automatic power control, model quality, and device behavior also depend on tenant permissions, operator configuration, external services, network reachability, and target hardware.
