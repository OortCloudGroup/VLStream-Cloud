# VLStream Cloud v1.2.15

Based on `origin/main` at `6778cff2`. This release continues the public v1.2.14 Flyway history and applies no new migrations.

## Highlights

- Derive multi-tenant console menus from the shared catalogue so tenant-wide page permissions stay consistent across platform realms.
- Authorize multi-tenant tunnel members by device ownership, tightening IPC remote-session access.
- Gate cloud AI worker ticks on the cloud execution environment so background jobs only advance where they are allowed to run.
- Default compute billing to the fixed vls-compute built-in merchant and report unmapped workflow forms once per run.
- Keep the annotation task detail stable during silent refresh, and stub the current round in paid-run fixtures for reproducible tests.
- Polish the scene assistant panel interactions and compact the algorithm catalog card metadata.
- Smooth video loading spinners under reduced-motion preferences and keep the compute market entry live during platform sessions.
- Fix the login fallback URL rewrite without a trailing slash and log the anonymous meta fill at debug level.
- Record tenant-wide menu permissions and tunnel ownership checks in the business process documentation.

## Compatibility and database upgrades

- Deploy the latest final VLStream WVP Lite release, v1.0.14, separately. Its public image is `ghcr.io/oortcloudgroup/vlstream-cloud-lite:1.0.14`; WVP remains the authoritative device directory and owns ZLMediaKit. See the [WVP v1.0.14 release](https://github.com/OortCloudGroup/VLStream-Cloud-Lite/releases/tag/v1.0.14).
- WVP v1.0.14 is a maintenance release that introduces no new Flyway migration (its schema lineage remains through `V1_2_18`); the deployment contract used by this package is unchanged.
- Backend and frontend images: `ghcr.io/oortcloudgroup/vlstream-backend:1.2.15` and `ghcr.io/oortcloudgroup/vlstream-frontend:1.2.15`.
- Upgrades from v1.2.14 apply no new release migrations; Flyway keeps the existing v1.2.14 history, and the release directory is carried forward unchanged.
- Fresh installations use the sanitized VLS and reviewed WVP bootstrap schemas; Flyway applies subsequent migrations. Production uses the release migration history, while development keeps its separate mainline history. The package supports bundled or externally managed MySQL and Redis.

Public GitHub Actions artifacts omit private compute-billing configuration and supplier credentials. Paid supplier integrations require approved private runtime configuration; see `docs/COMPUTE_BILLING.md` in the release archive. Provider operation, automatic power control, model quality, and device behavior also depend on tenant permissions, operator configuration, external services, network reachability, and target hardware.
