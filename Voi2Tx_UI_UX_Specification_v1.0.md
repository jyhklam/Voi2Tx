# Voi2Tx — UI/UX Specification
**Version:** 1.0 | **Date:** 2026-12-16

## 1. Design principles
Android native, Jetpack Compose + Material 3, English default, string resources, light/dark/system theme. Simple professional interface, deep blue/indigo initial accent (not locked design); native type, accessible contrast, large tap targets, screen reader labels, dynamic text, keyboard and insets, minimise animations. Fast capture outranks decorative content. No compulsory title/topic/tag selection, no mandatory sign-in, no blocking model download before manual capture.

## 2. Navigation and screens
| Screen | Required features |
|---|---|
| Home | Today/overdue, upcoming reminders, active topics, recent captures, Inbox badge only when actionable, global search/settings; row mic and text add buttons |
| Topics | Hierarchy, expand/collapse, create/rename/move/archive, related links; direct capture per row; avoid deep mandatory navigation |
| Capture | Centre primary action; quick mic or text, selected context, attachment tray, pause/resume/cancel/stop, visible elapsed time and processing status |
| Topic detail | Current summary, notes/ideas/tasks/reminders/decisions/questions/timeline/related links, source refs; pinned contextual capture bar |
| Entry detail | Source transcript/recording state, media/location, related topics, revisions, append capture; separate edit vs append; review/undo |
| Tasks | Today/overdue, upcoming, unscheduled, completed, by topic; priority/status/due/reminders/subtasks/recurrence; row capture shortcuts |
| Assistant | Ask by voice/text, local/provider state, answers with tappable source refs, explicit action confirmation, conversation history |
| Inbox | Failed/review/ambiguous captures and proposals; choose candidate or create new, edit transcript/task, retry/cancel; pending queue and error reasons |
| Search | Query, filters by date/topic/type/status/location when present; lexical/semantic results merged, source context, add note directly to result |
| Settings | General, AI/models/providers, recording, language/vocabulary, storage, backup, privacy/permissions, notifications, monitoring/diagnostics, update, about |

Bottom nav Home / Topics / Capture / Tasks / Assistant; search, Inbox, settings from top-level. Keep capture accessible even when detail scrolls; keyboard safe area. Long press optional record actions, never required for primary use.

## 3. Capture Anywhere — normative
A direct mic button on each relevant row starts recording in that row's context (permission may interrupt first use). Text plus opens lightweight composer focused on input. Tap body opens detail and its pinned composer. Item types: topic/subtopic, note, idea, task/action/follow-up, reminder, decision, question, event, archived/topic search result. Context chip always visible/editable, explicit add vs edit. Selected item ID and topic IDs stored at capture start; never lose association after navigation or background processing. Global composer uses no selected context. AI may suggest extra links, not override explicit selection. Explicitly show permission state, local save error, queued state, optional reactivation of archived topic. User can immediately initiate another capture while prior jobs run.

```text
TOPIC: ESP32 QR Code Scanner  [more]
Overview | Notes | Tasks | History
Current summary (with sources)
Task: Test camera at 20 cm [mic] [text +]
...
[Adding to: ESP32 QR Code Scanner  x]
[Camera] [Gallery] [Location]
[Type anything…         ] [Mic] [Send]
```

Voice capture starts on mic, shows recording indicator, elapsed, pause/stop/cancel. User can close screen or lock device while foreground recording is visible. Stop saves before AI begins; text saves before interpretation; image/location-only Save valid. Optional partial transcript marked provisional until final pass. Import photo via system picker; attach multiple, preview/remove; camera capture use permission-aware native flow, retain chosen file privately. Manual location default; explicit location attach/accuracy/label, no continuous tracking; if no fix, offer label-only, retry or continue. Never require attachment/location to save. For private topics, cloud analysis blocked per policy. Persist draft text/context on process death where practical; no unexpected audio capture.

## 4. Smart Hybrid review
Capture result (optional sheet): Original transcript, created entries, topic links, reminders including date/time/zone, review reasons, Done/Review/Undo. Unambiguous capture quick-save without forced review. Corrections can propose reprocessing, preserve source/revision, never duplicate. Inbox displays suggested alternatives and supporting evidence; exact reminders require sufficient date/time; explicitly distinguish unscheduled task vs reminder. Conflict display shows older and new statements with keep/supersede/mark uncertain. Topic merge preview shows counts/links and confirms; undo preserves provenance. Assistant changes existing records only through supported typed operations; confirm destructive/ambiguous actions. Clear any stale or failed summary indicator, retain prior verified summary if available.

## 5. Settings detail
- AI Model Manager: split STT/LLM/embeddings, installed/available versions, size/RAM estimate/format/runtime compatibility, download progress/pause/resume/cancel, verify/activate/remove/rollback/import, active indicator, Wi-Fi-only option. Active model removal requires alternate/unload; no destructive default.
- Provider: local/cloud/self-hosted selection, credential field masked, connection test, model/config/limits, label what data will leave device. Cloud explicit opt-in; privacy by topic includes stricter linked sources.
- Storage Explorer: per-root bytes, subdirectory/file drill-down including DB size, APK separate, media protected badge, configurable retention, manual purge with preview, cache clear, no unsafe DB delete. Backup/export directory picker.
- Backup/Restore: file size/options (photos default, optional audio), readable-data warning, preview manifest/restore impact, confirmed replace, progress/error/recovery.
- Diagnostics & Performance: independent master & category switches OFF, logging levels, retention/caps, manual report/export, clear, standard benchmark, visible warning monitoring overhead. No analytics/telemetry external sends.
- Updates: signed release info, current and available version, changelog, user-approved installer; model updates separate from app.
- Languages: auto/manual STT, original preservation, AI output English/Chinese/Malay/original, custom vocabulary/aliases. Do not conflate output language with interface locale.
- Reminders: notification/exact permission status, fallback/delivery warning, upcoming schedule and reschedule.

## 6. Empty/error states
No models: still save text/media, offer optional model download or queue audio. Offline: preserve pending changes, show clear retry. Permission denied: explain feature unavailable, allow alternatives. Low storage: suggest safe category cleanup. No result: show FTS/filters and option to broaden. Restricted cloud: explain local/private mode and use authorised local processing or queue; never send silently. Expired audio: transcript remains, label removed; photo absence indicated. All screen transitions preserve context; screen reader announces recording status and review count.
