# VLStream Cloud v1.2.19

Based on `origin/main` at `710dab30`, 21 commits after the base of v1.2.17. v1.2.17 was tagged without a release archive and v1.2.18 was tagged but never released; this release carries everything that was prepared for both, so there is no v1.2.17 or v1.2.18 archive to install.

## Highlights

- Audio algorithms. The Algorithm Warehouse gains an audio algorithm taxonomy, audio datasets with annotation, and online testing. Audio monitoring rules are isolated per tenant, operator and execution environment, and a camera must hold a valid authorization.
- Video plaza AI hosting. Rented video-plaza sources are reviewed with the tenant's models; each hit is stored once with the frame it matched and, for a scene change, the preceding frame, and enters the tenant's event flow.
- Smart campus. The algorithm library offers a smart campus catalogue with 27 object-detection items and one voice wake-up item, campus zone rules and alarm rule templates, catalogue guides, and model import from a ZIP into the tenant's algorithm warehouse. The scenarios, their boundaries and the verification procedure are described in `docs/SMART_CAMPUS.md` in the repository.
- Assistant conversations keep their history.
- Frontend. Dataset and training pages are grouped under Algorithm Warehouse submenus, the remaining interface text is translated in every locale, Element Plus locale packs cover 18 more languages, the legacy DOM translation no longer overwrites Vue text, and passage calibration retries with a live frame.
- Documentation. The VLS protocol document and the business process guide were updated; business rules now cover audio algorithms, video plaza hosting and smart campus zones.

## Compatibility and database upgrades

- Deploy the latest final VLStream WVP Lite release, v1.0.16, separately. Its public image is `ghcr.io/oortcloudgroup/vlstream-cloud-lite:1.0.16`; WVP remains the authoritative device directory and owns ZLMediaKit. See the [WVP v1.0.16 release](https://github.com/OortCloudGroup/VLStream-Cloud-Lite/releases/tag/v1.0.16).
- Backend and frontend images: `ghcr.io/oortcloudgroup/vlstream-backend:1.2.19` and `ghcr.io/oortcloudgroup/vlstream-frontend:1.2.19`.
- Upgrades from v1.2.17 apply four new release migrations, V093 through V096, in order when the backend first starts; installations on earlier releases apply every migration they are missing. Back up the database before upgrading.
- The deployment package keeps the repairs of v1.2.17: the bundled `minio` service defaults to `ghcr.io/oortcloudgroup/vlstream-minio:RELEASE.2025-09-07T16-13-09Z`, a fresh installation no longer restarts MySQL during its first initialization and seeds the default administrator before the first migration, and the Compose files pass the properties the public backend image requires. `UNIFIEDMESSAGINGSEND_URL` in `.env` stays empty unless the platform's unified messaging service is deployed.
- Fresh installations load the sanitized VLS schema and the application's user-system seed, and the reviewed WVP bootstrap schema; Flyway then applies the migrations. Production uses the release migration history, while development keeps its separate mainline history. The package supports bundled or externally managed MySQL and Redis.
- Before publication, CI pulls every default third-party image anonymously, cold-starts the exact release archive from an empty volume, and then upgrades a database installed by the v1.2.17 backend image with this release's image, requiring Flyway to reach migration V096.

Public GitHub Actions artifacts omit private compute-billing configuration and supplier credentials. Paid supplier integrations require approved private runtime configuration; see `docs/COMPUTE_BILLING.md` in the release archive. Provider operation, automatic power control, model quality, and device behavior also depend on tenant permissions, operator configuration, external services, network reachability, and target hardware. Audio transcription and wake-word results additionally depend on the authorized speech service and the models a tenant selects; a matched catalogue item proves that a rule can be configured, not its detection accuracy.
