# Voi2Tx — Database and Storage Specification
**Version:** 1.0 | **Date:** 2026-12-16

## 1. Data principles
Room/SQLite canonical source of truth. Store UUIDs (stable through migration/restore), foreign keys, transactions, timestamps UTC plus capture IANA time zone, revision counters where mutable. File references use logical root + safe relative path (not absolute device paths). No physical folder per topic. Many-to-many associations prevent record/media duplication. Original transcript immutable; user-edited transcription is a revision. Derived summaries and embeddings regenerable, not authoritative. Soft-delete/tombstone with explicit permanent purge; no implicit cascades deleting recordings or shared knowledge. Use indexes on FKs, status/due, topic parent, job state/nextAttempt, asset expiry. All writes via repositories; foreign key constraints and uniqueness enforced in schema and tested.

## 2. Logical entity schema
This is a build specification, not literal SQL; migration/Room annotations must match actual implementation.
| Table | Principal columns / constraints |
|---|---|
| Capture | id, kind, capturedAt, zone, locale, state, selectedTopicId?, selectedEntryId?, sourceText?, createdAt, revision, deletedAt? |
| MediaAsset | id, captureId FK, kind(AUDIO/PHOTO/THUMBNAIL/etc), root, path unique, MIME, bytes, checksum?, duration?, status, protected, processedAt?, expiresAt?, removedAt?, deletionReason? |
| Location | id, captureId FK, lat/lon optional paired, accuracy?, timestamp, label?, provenance(manual/device); nullable label-only |
| Transcript | id, captureId FK, originalText, language, segments?, STT provenance, revision; original immutable; additional versions supersede as needed |
| Topic | id, parentId?, title, normalisedTitle, description, status, privacyPolicy, retainedAudioPolicy?, revision, timestamps; no cycle |
| TopicRelation | fromTopicId, toTopicId, relationType; unique pair/type, no self-link |
| Vocabulary/Alias/Feedback | id, scope(topic/global), term, alias/correction/preference, sourceId?, createdAt; provider-safe context |
| Entry | id, captureId FK?, parentEntryId?, type, title, body, state, revision, createdAt, updatedAt, deletedAt?, sourceSpan?, extractionKey unique where generated |
| EntryTopic | entryId FK, topicId FK, associationOrigin; composite key |
| Task | entryId PK/FK, status, priority, startAt?, dueAt?, dueLocalDate?, zone?, completedAt?, parentTaskId?, recurrenceId?; validate dates/no cycles |
| Reminder | id, entryId FK?, standalone label, scheduledAt, localTime/zone, recurrenceId?, state, nextOccurrence, version; stable schedule identity |
| Recurrence | id, rule, anchorLocal, zone, nextOccurrence?, end/count?; validate supported rules; occurrenceKey unique |
| Decision | entryId PK/FK, status(current/superseded/rejected/conflict), supersedesEntryId?; source and revision preserved |
| Revision | id, entityType/id, priorVersion/newVersion, changes, reason, actor, sourceCaptureId?, timestamp; history/undo |
| TopicSummary | id, topicId FK, version, summary, sourceRevisionDigest, generatedAt, provenance, stale flag |
| SummarySource | summaryId, sourceEntryId/revision; validated provenance |
| SearchChunk/Embedding | chunkId, entryId/revision, textRange, namespace(model/version/dimension/format), vector, sourceHash; unique chunk/namespace; derived |
| Job | id, captureId?, kind, idempotencyKey UNIQUE, stage/state, attempt, lease, nextAttemptAt?, errorCategory?, inputRevision, modelConfigRef, createdAt |
| Outbox | id, operationKey UNIQUE, effectType, targetId/version, state, retryAt?; reminders/index updates |
| AIProposal/Inbox | id, captureId, payload, status, targetVersions, reasons, createdAt, acceptedAt?, expires?; schema validation |
| Activity | id, operationId, affectedIds, action, actor, timestamp, undoInverse?, state; required knowledge history, not diagnostic log |
| ModelInventory | modelId/version PK, runtimeId/range, manifestDigest, root/path, status, bytes, active flag, verifiedAt |
| ProviderConfig | id, kind, endpoint, selectedModel, capabilities, limits, secretRef; no raw credentials |
| Settings | versioned preferences, retention, privacy, logging controls, language, vocabulary settings |

FTS virtual tables/tokenisation over current text/title/topic/aliases; programme FTS consistency via transaction hooks/rebuild and tests. Actual FTS engine supported by chosen Room/SQLite version; do not promise a specific FTS variant before integration. Vectors may live as DB blobs or managed index files; size measured honestly as DB-resident vs file. Ensure indexes can be reconstructed.

## 3. Physical storage (logical roots, portable resolver)
```text
Internal app-private persistent files/
  models/{stt,llm,embeddings,vision(optional)}/{id}/{version}/
  recordings/{pending,processed,protected}/
  attachments/photos/{camera,imported}/
  attachments/documents/                      # reserved; document import later
  indexes/{vectors,semantic-cache}/
  configuration/{providers,models,prompts,preferences}/
  backups/{manual,automatic-reserved}/
  exports/{markdown,json,csv,media}/
  logs/{application,audio,stt,llm,embeddings,database,reminders,model-manager,update-manager,errors}/
  diagnostics/{system,crash-reports,benchmarks-exports,exports}/
  performance/{audio,stt,llm,embeddings,topic-matching,database,application,memory,cpu,thermal,battery,storage,background-jobs,network}/
  benchmarks/{stt,llm,embeddings}/
  analytics/local-usage/
  telemetry/local-technical/
  downloads/{pending,staging}/

Android-managed database directory/
  voi2tx.db + SQLite related files (WAL/SHM if present)
Android-managed cache directory/
  transcription/, inference/, thumbnails/, temporary/
User-selected document location (Storage Access Framework)/
  backup ZIPs, exports, optional manual diagnostics
```
No broad filesystem permission. Use actual Android managed directories (not necessarily a contiguous tree or visible to normal file managers); storage explorer displays real path category and bytes, includes subfolders, DB/WAL, staging and caches without double counting. Report APK/runtime space separately where available, not a fake file directory. Make category cleanup safe via DB refs; never direct-delete live DB files. Never store models in cache, Git repository or APK. Internal model files excluded from Android backup where appropriate; large staging files removed only after verified save/explicit cancellation. Use safe relative paths, bound archive extraction, atomic file renames/journal/reconciliation. A protected or processed recording transition must update asset metadata and filesystem recoverably.

## 4. Retention and deletion
Default 7 days from accepted successful processing (or clear user manual registration), per-record protected flag and per-topic override; with multiple topics choose longest applicable protection. Options immediate/1/7/30/90 days/forever. Do not delete pending transcription/AI, unresolved review, failed jobs, or in-use audio. Audio removal only after durable transcript and registered entries, no unresolved error/review; explicit manual deletion with consequence confirmation when necessary. Keep deletion timestamp/status and original reference. Photos retained until explicit delete; thumbnails cache. Source deletion must warn if shared, remove dependent links consistently and rebuild derived indexes. Auto-clean only expired eligible audio, disposable caches and inactive temp files, never knowledge or models. Logs/monitoring rotate by category, off by default; performance retention 7 days/50 MB and logs 20 MB proposed configurable caps. Delete diagnostics independently of required task/revision/job records.

## 5. Backup/restore/export V1.0
Manual unencrypted ZIP chosen destination; warn readable sensitive data. Manifest: formatVersion, appVersion, schemaVersion, createdAt, counts, per-file size+hash, included options. Use SQLite consistent snapshot (not copy open DB+ignore WAL); copy durable user media (default photos, optional audio), registry/preferences without secrets or transient queues/leases. Include transcripts, topics, entries, history, reminders, source links. Exclude weights, APK/runtime, caches, logs/monitoring, generated vectors (rebuild), provider credentials. On export missing media explicitly flagged. Backup contains no assumed protected key portability; if any protected config needs reset, prompt.
Restore to staging with archive path/size checks, read manifest, verify hashes and compatibility, migrate/validate staged database then confirm replacement; keep previous snapshot until verified switch, close connections and stop writers, journal/atomic-or-recoverable switch, no partial destructive restore. Remap relative file roots, reconcile available models (no auto-download), queue derived index rebuild, reschedule future reminders, preserve overdue state, request provider credentials again. Older backup migrates along tested paths; newer unsupported format refused with clear explanation. No merge/sync in V1.0. Test fresh install and upgrade restore including media.
Export Markdown topics/notes/history, JSON structured relations, CSV tasks/reminders, media copies with user choice. Exports include timestamps and source IDs, never API keys by default.

## 6. Monitoring policy
Master and per-category toggles for performance, diagnostic logging, analytics and telemetry (all OFF). When disabled, stop future optional file writes, sampling, background monitor and collectors; existing files can be cleared explicitly. One owner per metric to prevent duplicate storage. No external reporting. Logging levels error/warn/info/debug/verbose; redaction always applies. Metrics are durations/counts/model IDs/device capabilities/resource estimates, not transcripts, exact location, photos, credentials or prompt text. Benchmark runs opt-in standard samples, persist only by settings or explicit export. Required application history is not optional logging. Optional biometric app lock and encrypted credential storage; custom database/backup encryption deferred. OS/third-party system logs outside app's full control.
