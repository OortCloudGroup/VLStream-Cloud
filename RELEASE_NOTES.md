# VLStream Cloud v1.2.16

Based on `origin/main` at `5750effe`. This release continues the public v1.2.15 Flyway history.

## Highlights

- Add dataset sample iteration with returns, augmentation, and synthetic review, keeping provenance separate from editable display names and tags while frozen versions retain it.
- Record validation metrics for each cloud training execution so results follow the run even when the same task is retrained.
- Count passages in named counting zones, and edit passage rules with a counting line and zones in the console.
- Base role assignment on edit permission and tenant, and add dedicated menu entries for the sample tools.
- Fall back to the local compute scope, show anonymous occupancy, enable the self-service wallet and market without local merchant secrets, and default to the WorkUp merchant with stage-specific grant failure reporting.
- Redesign the login page with a camera mascot, soften the brand color, and restyle the application shell, device, cloud AI, and model pages.
- Add the WorkUp offer links to the compute market and restyle the custom protocol device page.
- Extend the device model protocol documentation to full report revision 1.12 and record passage zones plus the WorkUp compute market in the business process documentation.

## Compatibility and database upgrades

- Deploy the latest final VLStream WVP Lite release, v1.0.15, separately. Its public image is `ghcr.io/oortcloudgroup/vlstream-cloud-lite:1.0.15`; WVP remains the authoritative device directory and owns ZLMediaKit. See the [WVP v1.0.15 release](https://github.com/OortCloudGroup/VLStream-Cloud-Lite/releases/tag/v1.0.15).
- WVP v1.0.15 is a maintenance release that adds device unclaiming and optional factory claim-secret provisioning, introduces no new Flyway migration (its schema lineage remains through `V1_2_18`), and keeps the deployment contract used by this package unchanged.
- Backend and frontend images: `ghcr.io/oortcloudgroup/vlstream-backend:1.2.16` and `ghcr.io/oortcloudgroup/vlstream-frontend:1.2.16`.
- Upgrades from v1.2.15 apply release migrations `V1_2_0_090` through `V1_2_0_092` in order: V090 adds dataset sample iteration with provenance separation; V091 records validation metrics per cloud training execution; V092 moves cloud-device passage observations under named counting zones.
- Fresh installations use the sanitized VLS and reviewed WVP bootstrap schemas; Flyway applies subsequent migrations. Production uses the release migration history, while development keeps its separate mainline history. The package supports bundled or externally managed MySQL and Redis.

Public GitHub Actions artifacts omit private compute-billing configuration and supplier credentials. Paid supplier integrations require approved private runtime configuration; see `docs/COMPUTE_BILLING.md` in the release archive. Provider operation, automatic power control, model quality, and device behavior also depend on tenant permissions, operator configuration, external services, network reachability, and target hardware.
