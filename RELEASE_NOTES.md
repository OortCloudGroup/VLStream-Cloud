# VLStream Cloud v1.2.14

Based on `origin/main` at `2dd15c3f`. This release continues the public v1.2.13 Flyway history.

## Highlights

- Add the business assistant: backend services with menu-scoped workflow guards, guided operations workflows, assistant tool routing, and a console scene entry, all scoped to tenant-bound platform authorization.
- Expand the console to 71 interface languages with a searchable locale picker and full translation coverage.
- Verify safety events against their reported type under the system default configuration, and add incident feedback with delivery progress tracking.
- Add self-service account deletion for app-store compliance and return a standard success status after self-deletion.
- Redesign the flat algorithm library navigation, generate drafts with OortCloud illustrations, and improve dataset and model workflows including verified external model import.
- Restore personal video-square scene layouts and improve scene playback plus low-performance handling.
- Improve compute resource status, paid-run recovery, billing account configuration errors, and merchant authorization failure explanations.
- Paginate system management views, reduce loading and account popover overhead, and guard dataset deletion, imports, and training readiness.

## Compatibility and database upgrades

- Deploy the latest final VLStream WVP Lite release, v1.0.14, separately. Its public image is `ghcr.io/oortcloudgroup/vlstream-cloud-lite:1.0.14`; WVP remains the authoritative device directory and owns ZLMediaKit. See the [WVP v1.0.14 release](https://github.com/OortCloudGroup/VLStream-Cloud-Lite/releases/tag/v1.0.14).
- WVP v1.0.14 is a maintenance release on top of v1.0.13 claim codes, tenant-mode configuration, and shared RTSP preview pulls. It adds user-scoped device filtering (`mine=true`) and pins claim ownership to the signed-in identity, introduces no new Flyway migration (its schema lineage remains through `V1_2_18`), and keeps the deployment contract used by this package unchanged.
- Backend and frontend images: `ghcr.io/oortcloudgroup/vlstream-backend:1.2.14` and `ghcr.io/oortcloudgroup/vlstream-frontend:1.2.14`.
- Upgrades from v1.2.13 apply release migrations `V1_2_0_088` and `V1_2_0_089` in order: V088 records cloud-device passage events on the shared GPU outbox sequence; V089 revises dataset import retry state as part of the guarded dataset lifecycle.
- Fresh installations use the sanitized VLS and reviewed WVP bootstrap schemas; Flyway applies subsequent migrations. Production uses the release migration history, while development keeps its separate mainline history. The package supports bundled or externally managed MySQL and Redis.

Public GitHub Actions artifacts omit private compute-billing configuration and supplier credentials. Paid supplier integrations require approved private runtime configuration; see `docs/COMPUTE_BILLING.md` in the release archive. Provider operation, automatic power control, model quality, and device behavior also depend on tenant permissions, operator configuration, external services, network reachability, and target hardware.
