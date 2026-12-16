# Voi2Tx — Architecture Blueprint
**Version:** 1.0 | **Date:** 2026-12-16

## 1. Architecture
Android-only, Kotlin + Compose, layered feature modules, unidirectional UI state. Local database is authoritative; model outputs are proposals. One process is sufficient initially; isolate expensive native calls behind adapters, not inside UI. No central server.

```text
Compose screens / widget / Quick Settings / notification actions
                |
         Capture & Assistant use cases
                |
 Durable captures/attachments -> Room DB + private files
                |
     Persistent job queue (WorkManager coordination)
                |
 Recording -> STT adapter -> immutable transcript
                |
 Context resolver -> FTS/vector retrieval -> LLM adapter
                |
 Schema + policy + semantic validation -> proposal / Inbox
                |
 Transactional apply -> entries, links, tasks, reminders, revisions
                |
 Derived indexes/summaries; alert reconciliation; UI observation
```

Cloud requests are explicit provider calls; do not build hidden fallback. Capture and task browsing function without an AI model. On-device downloads are model data; runtime binaries are versioned code packaged with APK or built libraries.

## 2. Logical modules and responsibility
Names below are proposed Gradle boundaries, not an instruction to create an excessive number of empty modules. Start with cohesive units and split with need.
| Boundary | Responsibilities |
|---|---|
| :app | App shell, navigation, dependency wiring, Android entry points |
| :core:domain | Entities, repository/use-case interfaces, clock, policy, validation, error types; no Android UI dependency |
| :core:data | Room, migrations, file registry, repositories, transactional outbox, settings |
| :core:ai-api | STT, LLM, embedding, optional vision/provider interfaces, capability descriptors, cancellation |
| :core:ai-runtime | Native inference adapters and resource manager; prebuilt/pinned artifact interfaces |
| :core:ai-orchestrator | Job DAG, intent extraction, retrieval, RAG, schema validation, privacy, review and retry |
| :core:platform | Audio/camera/location, WorkManager, alarms, notifications, permissions, resource status |
| :core:models | Registry, checksums, download/staging, compatibility, activation, rollback, deletion |
| :core:maintenance | Storage explorer, retention, backup, restore, update check, diagnostics, performance and sanitisation |
| :feature:capture | Immediate durable capture, status, media attachment, context bar, recovery |
| :feature:knowledge | Topic hierarchy, Inbox, entry timeline, summaries, decisions, merge, source views |
| :feature:tasks | Task/action/follow-up, recurrence, reminder views |
| :feature:search | FTS/vector/filter UI, assistant/source references |
| :feature:settings | Models/providers, language, privacy, storage, backup, release and monitor controls |

Kotlin coroutines/Flow for async state; dependency injection through explicit interfaces (DI framework optional); native work on controlled dispatchers. UI observes DB, no provider access directly from composables. Use java.time for temporal calculations. Proposed baseline Android 8/API 26+ and arm64-v8a; validate runtime requirements on real hardware before freezing minimum/target SDK. Target/compile SDK verified and pinned during bootstrap, not assumed.

## 3. Independent update layers
| Layer | Lifecycle |
|---|---|
| APK application | VersionName/monotonic versionCode, same app ID and signing key across updates |
| Runtime code | Pinned versioned native/AAR artifacts; reused from cache; update APK only when necessary |
| Models | Downloaded outside APK, registry + per-model version, compatible package updates without APK |
| Prompt/schema/settings | Versioned data with trusted validation; bundled defaults; safe independent config import/update if compatible; no executable remote code |
| Database/files | Stable persistent paths and migration chain; never recreate on upgrade; derived indexes rebuilt independently |

In-place Android updates preserve app data; uninstall/clear-data does not. GitHub sideload ordinarily downloads a complete small APK; no claim of binary patching. Build reuse depends on cache hits and input compatibility.

## 4. Queue state, failure and lifecycle
Capture states: RECORDING → SAVED → QUEUED → PROCESSING → READY or REVIEW_REQUIRED; FAILED_RETRYABLE / FAILED_PERMANENT / CANCELED with recoverable source. Text/photo-only skips STT where not needed; review requests may persist for ambiguity. Durable job stages STT, EMBED/RETRIEVE, EXTRACT, VALIDATE, APPLY, INDEX/SUMMARY, NOTIFY. Job IDs and stage inputs frozen (source revision, model/provider/prompt versions); new explicit reprocess uses new revision. Store attempt count, last error category, lease expiry/checkpoint and next retry. Reconcile claimed jobs after process death; cancellation stops worker safely and never removes source. Exponential backoff for temporary problems; no silent switching to cloud or endless retries. Commit extracted records and outbox atomically; unique idempotency keys prevent duplicate effects. Notification scheduling and indexing are idempotent post-commit effects reconciled on restart.

Recording uses user-started foreground microphone service with notification as required by Android; recording segments written to durable storage, close/validate supported containers before queuing. Partial recording recoverable where codec/container permits; flag truncated audio honestly. Do not promise recovery of bytes not yet written. WorkManager schedules resumable work; foreground long-running execution only if appropriate and permitted. No always-on listeners. Limit concurrent resource-intensive workloads, pause or defer when resource constraints demand. Active recording takes priority over batch inference.

## 5. Temporal and reminder integrity
Capture timestamps UTC + IANA zone + locale; preserve original relative phrase. Resolve dates against capture time (not later completion time). Ask if insufficient precision; no arbitrary invented hour. Recurrence stores local time + zone + rule, distinguishes all-day and timed due dates. Native alarms/notifications are independent of internet and AI. Exact scheduling only when permitted and appropriate; clearly label fallback or disabled delivery, request permissions contextually (including notifications/exact alarm if needed). Reconcile on reboot, app upgrade, permission/time/zone changes; stable IDs, cancel old schedule on edits; avoid duplicate recurring instances. Snooze is an explicit occurrence override. On restore, overdue items remain in app; avoid flooding old notifications. Android power policies may delay alerts or deny operations; validate on device.

## 6. Resource and failure policy
One heavy inference stage at a time initially; configurable bounded context/token limits, timeouts, cancellation, temperature, model device/backend. Keep model loaded only for bounded reuse; unload on idle/memory pressure where runtime permits. Do not equate disk model size with peak RAM. Estimate staging disk and swap overhead; do not start oversized downloads. Low-resource mode/effective hardware capabilities visible. Defined failure types: model missing/incompatible, corrupt data, offline, provider error/quota, permission denied, storage full, OOM/thermal pressure, ambiguous input. Report action/retry option, preserve data. Use record-content-free diagnostics only if enabled.

## 7. Privacy and permissions
No mandatory account/server, advertising SDK, external analytics or auto-crash upload. Per-topic policy: inherit default, private local only, approved self-hosted, flexible opted-in. Determine strictest policy over every selected source and attachment; exclude restricted information from remote requests. Do not infer consent from API credentials. Remote provider selection and any recurring cloud budget/user caps explicit. No raw audio sent when STT local; no photos/location included in cloud prompts unless needed and permitted. Voice/camera/location are requested in context; manual location default, no background tracking; notifications/exact alarms/Bluetooth access only as needed; no contacts, SMS, broad storage, accessibility or call log access. Support optional biometric app lock with safe lockout/dismissal; use existing Android sandbox/storage protections; custom database/backup encryption deferred. API secrets stored encrypted with Android Keystore-backed key, no backups/logs.

## 8. References / implementation checks
Official Android guidance: https://developer.android.com/training/data-storage/app-specific ; https://developer.android.com/google/play/app-updates ; https://developer.android.com/training/data-storage/room/migrating-db-versions ; https://developer.android.com/develop/background-work/services/alarms . Validate current Android release requirements at dependency pinning, particularly foreground services, permissions and notifications.
