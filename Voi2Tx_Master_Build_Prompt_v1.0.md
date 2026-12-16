# Voi2Tx — Master Engineering Build Prompt for Codex
**Version:** 1.0 | **Date:** 2026-12-16 | **Scope:** approved V1.0, implementation not yet started

## 1. Role and instruction
Act as a senior Android engineer, AI integration engineer, UX implementer and QA engineer. Develop Voi2Tx, an Android-native voice-first personal knowledge system with immediate contextual capture and independent AI model deployment. The governing behaviour is **capture anywhere, save first, process asynchronously, preserve context**. Support text equally; attach photos and optional location. Use the accompanying engineering documents as the product/architecture/acceptance source. Read AGENTS.md before modifying anything. Do not build the entire product in one unreviewed commit.

### Document index
| Document | Authority |
|---|---|
| [PRD](Voi2Tx_PRD_v1.0.md) | Requirements R01–R17, approved scope and deferred roadmap |
| [Architecture Blueprint](Voi2Tx_Architecture_Blueprint_v1.0.md) | Module boundaries, data flow, queue, Android lifecycle, permissions |
| [AI Engineering](Voi2Tx_AI_Engineering_Specification_v1.0.md) | Model contracts, orchestration, source-grounded RAG and safety |
| [Database and Storage](Voi2Tx_Database_and_Storage_v1.0.md) | Entities, directories, backup, retention and monitoring |
| [UI/UX](Voi2Tx_UI_UX_Specification_v1.0.md) | Navigation and Capture Anywhere |
| [Build and Release](Voi2Tx_Build_and_Release_v1.0.md) | CI/CD, APK, independent models and upgrade gates |
| [Testing and Acceptance](Voi2Tx_Testing_and_Acceptance_v1.0.md) | T01–T25, performance and QA |
| [AGENTS.md](AGENTS.md) | Persistent engineering rules |

All documents are one baseline. When inconsistent, preserve explicit approved user intent in PRD and constraints in AGENTS; surface ambiguity and record any approved change. No simulated feature marketed as functional. Use incremental working code with tested boundaries.

## 2. Preflight and decisions to resolve
Inspect repo and existing instructions; do not discard code. Ask only where required: GitHub repo/visibility/access, production application ID, signing method, target/test Android hardware, minimum supported OS/ABI, provider credentials (never request secrets via logs/commits), selected verified model/runtime versions after benchmarks. Proposed Android API 26+ and arm64 are not final constraints. User approved GitHub distribution, not a specific repo or credential. Pin compatible JDK/Gradle/AGP/Kotlin/SDK/NDK/CMake, validate official upstream licence, downloads/checksums, runtime ABI/format and production privacy requirements. Do not assume a provider model alias is current; test configured API. Record unknowns as pending; build only what can be safely validated first. If user hasn't instructed to start, present plan.

## 3. Execution phases and gates
| Phase | Build scope | Verify before expanding |
|---|---|---|
| 1 Foundation | Gradle, module interfaces, app shell, Room schema/migrations, storage roots, fake adapter test harness, CI lint/test/debug APK | Compiles, schema tests, no weights/assets/secret, directory resolver; T01/T14 base |
| 2 Capture | Home/topic/task row mic/text, context IDs and persistent captures; pause/stop/recover, photo/gallery and location, permission flows, widget/tile, queue | T02/T03/T22/T23; local save before AI, restart, recording tests |
| 3 Models/STT | Trusted registry, downloads/imports, independent install/activate/rollback/remove, compatible Whisper STT and optional live adapter, resource manager | T04/T05/T11; real-device STT and failed-download recovery |
| 4 LLM/orchestration | Configurable local/reasoning provider, cloud/self-hosted opt-in, structured extraction and validation, durable jobs/retry/review, no arbitrary actions, privacy | T05/T06/T17/T24/T25; structured labelled data and permissions |
| 5 Knowledge | Topics/subtopics and relations, contextual append, Inbox, note/idea/decisions/revisions, conflicts, manual and derived summaries, merge/undo | T06/T07; stable IDs and provenance |
| 6 Tasks/reminders | Task fields/status, subtasks, recurrence, native alarms and actions, explicit time validation and reconciliation | T08/T09; device reboot/denial/time zone tests |
| 7 Search/RAG | FTS, multilingual vectors and namespace/re-index, structured filters, assistant citations and source filtering | T10/T12; corpus and model evaluations, private topic tests |
| 8 Maintenance | Retention, per-root/file Explorer, simple ZIP backup/restore/exports, app update check and migration guard | T13/T14/T15/T16/T20; data recovery and unchanged model hash |
| 9 Controls | Optional biometric lock, provider secret storage, model and privacy reviews; analytics/logging/performance/diagnostics disabled by default, per-category storage, benchmark | T17/T18/T19/T24; controls must be designed from first phase, not added as afterthought |
| 10 Release | UI/accessibility and performance polish, resume/integration, signed GitHub workflows, native artifacts/cache gates, final model benchmarks | all T01–T25, release blocker review, complete changelog and known limitations |

Every phase: explain scope, list changed files, implement and test, update requirement traceability and docs, record measured vs assumed results, communicate blockers and get user approval before later phase if user wants staged review. Keep main branch/release stable; don't publish without user-approved release credentials and review. No broad destructive reset.

## 4. Mandatory implementation decisions
- Capture file/DB before any AI, keep original and source references, allow other captures while jobs run.
- Context selected in row mic/text must survive lifecycle and take precedence; note/idea/task update appends new entries with parent/source association.
- Offline retrieval and manual notes work without models. Cloud opt-in; strictest privacy over all retrieved content/attachments, no hidden fallback.
- Structured schema validation and stable idempotency keys; LLM output not executable or authoritative. Review uncertain topic/time/action, confirm deletion/merge; version/undo.
- Downloaded AI weights outside APK/cache; verified registry, compatibility, resumable/cancellable/atomic installs, controlled runtime upgrades, no downloaded executable code.
- Save regular Android updates with same app ID/signing key, monotonic version, explicit migrations, no destructive migration. GitHub builds may package full small APK; cache reuse best effort, no promised patch download.
- Separate dedicated roots for models, recordings, photos, DB, indexes, config, backup, exports, logs, diagnostics, performance, benchmarks, analytics, telemetry, downloads/cache. Display exact category usage, no duplicated telemetry; optional monitoring collection OFF.
- Retain source transcripts; audio retention seven days default after successful registered processing; never auto-delete pending/failed/protected/unresolved data. Photos kept unless explicitly deleted.
- Simple unencrypted manual ZIP backup, no remote backup/synchronisation, export portable content; exclude secrets/model weights/derived indices/logs. User warning, staged verify, recoverable restore.
- Android permissions only for enabled mic/camera/location/notifications/recording/alarm functions; no always-listening or continuous tracking.

## 5. Deliverables per phase
Source and test changes, build script/CI if relevant, phase summary with requirements IDs and test commands/results, real-device evidence or explicit deferred test, dependency/model versions and licence, schema/migration artifacts, known issues and next step. Include README with build and user installation instructions. After all release tests, signed APK + trusted checksum + release notes through GitHub Releases; independently publish model registry/data where authorised. Do not fabricate measured values, external URLs, signing identity or successful release.

## 6. Future roadmap discipline
Use PRD section 4 for enhancements. Add extension interfaces only when they support V1.0; do not implement cloud sync, encrypted backup, background location or continuous listening without another user decision. Reuse components and file format/version contracts to permit later upgrades. Maintain changelog and versioned specs. Prompt/model package updates are independent if compatible; APK update if runtime/API changes demand it. Store unresolved requirements and proposed change notes, obtain user approval before expanding scope.
