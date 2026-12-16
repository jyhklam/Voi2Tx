# Release readiness (phase 10)

This page tracks what is verified for each acceptance case in
[Testing and Acceptance](../Voi2Tx_Testing_and_Acceptance_v1.0.md) §3, and what still blocks a V1.0 release.
"Automated" means a JVM test (Robolectric or plain JUnit) that runs in CI on every push.
None of the cases below has been run on a real phone yet. Nothing here is a measured on-device result.

## Acceptance cases

| Case | Automated now | Still needs a real phone |
|---|---|---|
| T01 build and APK | CI builds lint, tests and the APK; the release workflow rejects APKs with model weights or key files and verifies the signature | Install a signed release and check its version and signer |
| T02 capture from rows | `KnowledgeRepositoryTest`, `TaskRepositoryTest` (a capture made inside a topic or entry is filed there exactly once) | One-tap mic and text from each row type |
| T03 recording survives | `CaptureRepositoryTest` (saved as you speak, interrupted recordings kept) | Screen off, phone calls, killing the app mid-recording |
| T04 languages | `TranscriptionServiceTest` (language kept, corrections are new versions); `WhisperHostTest` (opt-in, real model on a computer) | English, Mandarin, Malay and mixed speech with a real model |
| T05 offline queue and restarts | `TranscriptionServiceTest`, `ExtractionServiceTest` (retry, cancel, no duplicates) | Restarting the phone during each stage |
| T06 AI filing | `ExtractionServiceTest`, `ProviderAndContractTest` | Real model quality on real notes |
| T07 topic changes | `KnowledgeRepositoryTest` (merge, move, links, undo, history) | — |
| T08 dates and reminders | `TaskRepositoryTest`, `RecurrenceRuleTest` | Notifications, Snooze and Done from the notification |
| T09 reboot and time zones | `TaskRepositoryTest` (future reminders rescheduled and missed ones summarised after a reboot) | Real reboot, time-zone change, exact-alarm permission denied |
| T10 search and assistant | `SearchIndexTest`, `AssistantTest`; `RetrievalHostTest` (opt-in) | Search speed on a large set |
| T11 models | `ModelRepositoryTest` (checksums, low space, switch, remove, roll back) | Real downloads over mobile data and Wi-Fi |
| T12 changing the search model | `SearchIndexTest` (no mixed vector spaces, word search always works) | — |
| T13 audio retention | `RetentionTest` | — |
| T14 storage and caps | `StorageExportUpdateTest`, `DiagnosticsTest` (log caps) | — |
| T15 backup and restore | `BackupRestoreTest` | Restore onto a second real phone |
| T16 bad backups | `BackupRestoreTest` (eleven kinds of bad archives, interrupted swap, rollback) | — |
| T17 privacy and secrets | `DiagnosticsTest` (key never in logs, backups, exports or reports); `AssistantTest`, `ExtractionServiceTest` (private topics never sent to a cloud provider) | Denying microphone, camera and location |
| T18 monitoring off | `DiagnosticsTest` (nothing written while off, one folder per category, stops when off) | — |
| T19 benchmark and report | `DiagnosticsTest` (fixed input, sanitised report, clear) | Benchmark numbers for each model on the Honor Magic V3 |
| T20 upgrades | `MigrationTest` (every earlier database version upgrades with records intact) | Upgrading a signed install with models, audio and reminders |
| T21 build caching | Not automated. Native libraries are built by CMake through Gradle and cached by Gradle | Compare a UI-only rebuild with a warm cache |
| T22 photos and places | `CaptureRepositoryTest` | Camera, gallery and location permissions |
| T23 accessibility | `HomeLayoutTest` (every action on Home is labelled and at least 48 dp, at double font size and in dark mode; record button centred on the outer and unfolded screens) | TalkBack walk-through of every screen |
| T24 instructions inside notes | `ExtractionServiceTest`, `ProviderAndContractTest`, `AssistantTest` | — |
| T25 provider offline or over quota | `ProviderAndContractTest`, `ExtractionServiceTest` (errors classified, no automatic switch to another provider) | Real provider over quota |

## Release blockers

V1.0 is not released until each of these is cleared.

1. **Production app ID.** `app/build.gradle.kts` still uses the placeholder `com.jyhklam.voi2tx`. Once signed builds are installed it cannot change. Needs the owner's decision.
2. **Signing key.** The release workflow publishes signed APKs once the `release` environment has the four `VOI2TX_*` secrets (see README, Signed releases). Until then every release is a development pre-release.
3. **On-device checks.** Every "Still needs a real phone" item above. In particular: recording through calls and screen-off (T03), reminders after a reboot (T09), and upgrading a signed install (T20).
4. **Model measurements.** Speed and memory for speech-to-text, the language model and the search model on the target phone (T19). The in-app benchmark records speed; memory and heat need a device profiler.

No known data-loss, permission-bypass or unverified-model-install issue is open.

## Known limitations

- Backups are not encrypted, and there is no automatic backup.
- The app lock hides notes from someone holding the unlocked phone; it adds no encryption.
- Development builds use a new temporary signing key each time, so they cannot update each other in place.
- Asking the assistant by voice is not built yet.
