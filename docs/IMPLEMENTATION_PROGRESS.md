# Implementation progress

Living record of what has been built against the V1.0 specs, so work can resume safely.
Update it at the end of every phase. Requirement IDs refer to the PRD (R01–R17) and tests to Testing and Acceptance (T01–T25).

## Build order

The master build prompt lists phases 1–10. They are built in this order instead:
1 → 2 → 5 → 6 → 3 → 4 → 7 → 8 → 9 → 10.
Reason: the app must be fully usable without AI models (AGENTS.md), and AI extraction (phase 4)
needs the topic/entry/task tables from phases 5 and 6 to file results into.

## Status

| Phase | Scope | Status | Release |
|---|---|---|---|
| 1 Foundation | Gradle, app shell, Room v1, storage roots, CI, release workflow | Done | v0.1.0 |
| 2 Capture | Centred record button, photos, location, widget, Quick Settings tile, shortcuts, Settings, processing queue, schema v2 | Done (device test pending) | v0.2.0 |
| 5 Knowledge | Topics, entries, links, Inbox, decisions, revisions, merge, undo, schema v3 | Done (device test pending) | v0.3.0 |
| 6 Tasks/reminders | Tasks, subtasks, due dates, recurrence, reminders with exact alarms, snooze, notification actions, reboot/time-zone reconcile, missed-reminder summary, schema v4 | Done (device test pending) | v0.4.0 |
| 3 Models/STT | Trusted catalog, resumable verified downloads, import, activate after smoke test, rollback, remove, start-up reconcile, whisper.cpp JNI, AAC decode + 16 kHz resampling, durable transcription queue, transcript versions, schema v5 | Done (device test pending; live partial transcription deferred) | v0.5.0 |
| 4 LLM/orchestration | llama.cpp JNI module, Qwen3 catalog, Anthropic/Gemini/OpenAI-compatible providers, Keystore-encrypted keys, grammar + JSON-schema extraction, strict validator, auto-apply rules, Inbox review, privacy filtering, schema v6 | Done (device test pending) | v0.6.0 |
| 7 Search/RAG | FTS4 with CJK splitting, Multilingual E5 Small embeddings on llama.cpp, model namespaces and safe re-index, hybrid ranking (RRF), filters, assistant with verified citations, privacy filtering and history, schema v7 | Done (device test pending; voice questions and assistant actions deferred) | v0.7.0 |
| 8 Maintenance | Audio retention (default, per topic, per recording), storage explorer with drill-down and cache clear, manual purge with preview, backup ZIP with manifest and checksums, staged restore with journalled swap and rollback, Markdown/JSON/CSV export, update check with checksum, package and signer checks | Done (device test pending) | v0.8.0 |
| 9 Controls | Biometric or screen-lock app lock (with record and stop while locked), local diagnostics with master and per-category switches (all off), redaction, caps, clear and a sanitised report, speed benchmark on fixed input | Done (device test pending) | v0.9.0 |
| 10 Release | Accessibility checks (labels, 48 dp targets, large text, dark mode), dark window theme, radio semantics, pinned CI actions, Gradle checksum, test downloads moved to Gradle, release readiness review (docs/RELEASE_READINESS.md). Signed V1.0 waits on the owner's app ID, signing key and on-device checks | Done for this cloud session; V1.0 blocked (see readiness) | v0.10.0 |

## Environment notes (for whoever continues)

- Local builds: Android SDK at `/root/android-sdk` and `local.properties` (not committed). Maven Central
  rate-limits the cloud session, so a local-only Gradle init script mirrors it to Google's Maven Central mirror.
- The cloud session cannot push tags. Releases are created by `release.yml` when `main` has a new `versionName`.
- No emulator (no KVM). Device behaviour must be checked on the user's Honor Magic V3.
