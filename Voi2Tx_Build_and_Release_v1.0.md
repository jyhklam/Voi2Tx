# Voi2Tx — GitHub Build and Release Strategy
**Version:** 1.0 | **Date:** 2026-12-16

## 1. Distribution
GitHub web repository + GitHub Actions builds + GitHub Releases for signed Android APK. No Play Store dependency. User has not provided repository name/URL, visibility, final application ID or signing key. Confirm before first real release; use clearly labelled placeholder in bootstrap and replace before distribution. Choose stable app identifier, retain signing certificate/approved rotation, strictly increasing versionCode and semantic versionName. Build Android arm64 first; confirm target devices/ABI and minimum SDK at bootstrap. Development APK uses separate app identifier/signature if needed to protect production data.

Suggested repositories: app source Voi2Tx; optional Voi2Tx-Models or trusted official downloads with registry. Model binaries not committed, uploaded as APK assets or repeatedly fetched during build. Separate release tracks app-vX.Y.Z, runtime versioned artifacts, model package versions. License and provenance checks for redistribution. GitHub release assets must be below 2 GiB each per current documentation; use trusted external model hosting or verified multipart packages if needed. Never expose private repository token/password in APK; private downloads need user-authorised access method, or import files.

## 2. Build structure
Gradle wrapper committed and verified, Kotlin/AGP/JDK/NDK/CMake versions pinned in version catalog/build docs after checking runtime compatibility, no floating latest versions. Lock/review dependencies and native upstream revision. Separate stable native AAR artifacts per runtime/ABI; build only when source, toolchain, flags, ABI or dependency changes. Reuse verified artifacts/Gradle caching; do not cache signing credentials. Avoid giant model fixtures; small synthetic fixtures/mock adapters in CI, real models in explicit device benchmark job. Configuration cache enabled only if compatible; incremental Kotlin/Gradle and dependency cache; deterministic input keys and exact artifact version/hash. No normal clean build; clean/reproducibility verification deliberate. Gradle up-to-date and cache hits reduce repeated work but may be invalidated on new runner, toolchain or dependency change.

Workflow examples (create real YAML only during phase 1):
| Workflow | Trigger | Work |
|---|---|---|
| pr-ci | PR/push paths affecting source/config | Lint, unit tests, debug APK, migration tests; no signing secrets on untrusted PRs |
| native-runtime | Explicit dispatch or runtime/NDK dependency change | Build/test ABI-specific library; publish immutable version/hash, no model weights |
| app-release | Protected version tag / approved manual dispatch | Verify clean approved source, test, reuse runtime and Gradle cache, build signed APK, verify signature, generate release notes/checksum, publish GitHub Release |
| model-catalog | Registry change/release | Validate schema, licence, sizes, URLs, hashes, compatibility, sign manifest; distribute data independent of app |
| migration/device | Explicit approved jobs and release gate | Test previous installed version migration, emulator/instrumentation plus actual Android device |
| benchmarks | Manual, real device | Model accuracy/latency/memory, with consent and local report; no private content in CI |

Use least-privilege GitHub Actions permissions, pinned action revisions, protected release environment, secret-protected signing key/password only in trusted workflow; never print secrets, upload key artifacts or commit keystore. Secure offline signing key backup; record public cert fingerprint. Local reproduction instructions in README during bootstrap. Temporary signing files cleaned after job.

## 3. Release artifacts and updates
APK, checksum manifest, changelog, versionCode, required Android level/ABI, runtime compatibility manifest, dependency/licence notices, test results. Optionally separate debug symbols for internal diagnosis. App update manager checks approved GitHub release metadata (manual/default user settings), compares versionCode and compatible ABI, shows size/changelog. Download APK over trusted HTTPS, verify expected digest from trusted release and package identifier/signing certificate/version before handing to system installer. User approves install, never silently installs; system install permissions requested only when appropriate. If download/install canceled, current APK/data untouched. No executable hot-load and no claim of patch delivery: regular GitHub APK updates normally download entire APK. Large weights remain private persistent model files and unchanged; model downloads managed separately. Runtime upgrade can require new APK, compatible model weights reused.

## 4. Migration and upgrade gates
Snapshot previous schema, maintain explicit version chain, test each supported upgrade path using representative DB, media, active models and pending reminders/jobs. Never fallbackToDestructiveMigration. Avoid routine re-embedding of all entries when no embedding version changed. Persist model compatibility status, leave files present for rollback/reuse, do not delete based on an APK version number. If incompatible runtime/model, show optional compatible update/manual export; existing data remains browsable. Job/source revision migration and notification reconciliation on startup. Downgrade APK/db not assumed safe; restore compatible backup or forward fix. Rollback local model only when previous compatible package is present. Test fresh install, in-place signed V1→V1.x, failed upgrade and interrupted model download.

## 5. Build-time acceptance
APK asset audit prevents large weights and secrets from bundling; verify manifest only needed permissions; model registry tests; signing check; inspect build logs for reuse after UI-only change; record native artifact hash and model file hash/bytes before and after upgrade. CI fake adapters labelled, no fake feature acceptance. Do not claim production-ready until real-device model, recording, alarm and update tests completed.

Primary docs: https://docs.github.com/en/actions/tutorials/build-and-test-code/java-with-gradle ; https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases ; https://docs.gradle.org/current/userguide/gradle_optimizations.html ; https://developer.android.com/google/play/app-updates . Check release rules and pinned versions at implementation.
