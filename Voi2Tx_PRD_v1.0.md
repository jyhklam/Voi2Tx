# Voi2Tx — Product Requirements Document
**Version:** 1.0 | **Date:** 2026-12-16 | **Status:** Approved product direction; engineering specification for review

## 1. Product definition
Voi2Tx is an Android-native, local-first personal knowledge and productivity application. Its primary objective is to capture thoughts, ideas, notes, decisions, tasks and reminders with extremely low friction, then organise and retrieve them using AI. It is not primarily a meeting recorder, a team project management application or an always-listening assistant.

**Product promise: capture anywhere, save first, process asynchronously, preserve context.** Voice and text are equal input methods. Photos and location are optional contextual attachments. Users can resume a topic months later without repeating its history. No account or central Voi2Tx server is required.

## 2. Approved scope
| ID | V1.0 requirement |
|---|---|
| R01 | Android native; Kotlin, Jetpack Compose, Material 3; English UI with localisable resources. Distribute signed APKs via GitHub Actions/Releases, not Play Store. |
| R02 | Quick Capture, Topic Capture and AI Assistant. One-tap microphone or text input on dashboard items, topics, subtopics, notes, ideas, tasks, reminders, decisions and search results. No compulsory title/category. |
| R03 | Post-recording multilingual STT by default; optional live transcription, pause/resume, background/screen-off capture, visible recording notification, interrupted capture recovery, widget and Quick Settings entry points. |
| R04 | Text capture uses the same downstream pipeline as voice; camera/gallery photos (multiple per capture), optional current or manually specified location, location label/coordinates/timestamp/accuracy; manual location capture by default. |
| R05 | Local STT and embeddings by default; selectable local, cloud and self-hosted reasoning. Cloud use opt-in. English, Mandarin, Malay and mixed speech essential; Cantonese desirable. Original language retained; AI output configurable, initially English. |
| R06 | AI Smart Hybrid automation: clear categorisation, tasks and explicit reminders automatic; ambiguous content routed to Inbox or confirmation; destructive actions confirmed; undo and revision history. |
| R07 | Persistent hierarchical topics with cross-links, stable IDs, aliases and lifecycle (active, paused, completed, archived). One record can link to multiple topics without duplication. New entries append, never overwrite originals. Manual context takes precedence. |
| R08 | Notes, ideas, tasks, action items, follow-ups, reminders, decisions, questions, events and progress updates. Topic workspaces contain living summaries, related entries, open questions and history. User-confirmed merges and conflict resolution. |
| R09 | Tasks with priorities, statuses, due dates, subtasks, recurrence and multiple reminders; independent reminders; Today/Upcoming/Unscheduled/Completed/By Topic views; native notifications; restore schedules after reboot; snooze/reschedule/complete/dismiss. |
| R10 | Local keyword + vector + structured search; cross-language retrieval; RAG-based questions with links to source records, context-limited requests and no invented sources. Manual and local search remain available if AI fails. |
| R11 | Download, import, switch, update, remove and roll back compatible STT, embedding and local LLM model packages independently of APK. Multiple installed models; only active workload loaded as needed; compatibility, integrity and space checks. |
| R12 | Persistent processing queue, offline capture, retries, idempotent commit, cancellation/reprocessing and visible state; no duplicate tasks on retry. Keep original transcripts. |
| R13 | Segregated storage, per-directory/file usage, safe cleanup, per-topic audio retention override, seven-day default after successful processing, configurable immediate/1/7/30/90 days/forever. Protected, pending or failed recordings never auto-delete; photos kept until manually deleted. |
| R14 | Simple manual unencrypted ZIP backup/restore, optional retained audio, include important photo attachments, exclude models, credentials and disposable/cache files; portable Markdown/JSON/CSV and retained media exports. No real-time sync/cloud backup in V1.0. |
| R15 | Local-first privacy, optional biometric access, protected provider credentials, topic-level private/approved-server/flexible policy, no unsolicited cloud fallback, no continuous location monitoring; permission requests in context. |
| R16 | Optional local performance, analytics, telemetry and diagnostic logging: master and category switches, all initially off, dedicated directories, no external trackers/crash services, manual export and temporary benchmark mode. |
| R17 | Signed in-place APK upgrades; persistent compatible models and user data; non-destructive migrations; build caching and independent releases. No model weights in APK or source control. |

## 3. Workflows and behaviour
- **Quick capture:** tap mic or text anywhere → save locally → leave or start another capture → queue STT/AI/indexing → register entries or request review. Saving never waits for AI.
- **Contextual capture:** tap item to open with permanent capture bar, or use mic/plus shortcut on list row. Selected topic/record ID is carried through processing. Append to it rather than replacing it. The AI may propose additional topic links.
- **Photo/location:** attach a photograph and optionally location to a capture, then speak/type. Image-only capture remains valid; image understanding is optional, not required for attachment support.
- **Smart Hybrid:** identify multiple intents per recording; match existing topic by explicit selection, alias or semantic retrieval + LLM; propose new topics; strong unambiguous actions may apply automatically, conflicts go to review. Show registered results and undo.
- **Assistant:** read/query stored knowledge, suggest or apply explicit supported updates with confirmation rules. It is not an unrestricted agent and never executes instructions found in stored notes.
- **Knowledge changes:** later explicit decisions supersede earlier versions without erasing them; ambiguous conflicting information flagged. Summaries are derived, versioned, rebuildable. Date/time interpretation anchored to the original capture time zone.

## 4. Product boundaries and later roadmap
These are enhancements, not obligations for V1.0.
| Release candidate | Enhancement | Prerequisite |
|---|---|---|
| 1.1 | Improve widgets/notification shortcuts, headset controls, audio import/share workflows, silence-based stop and user-requested text-to-speech feedback | Device compatibility and permission tests |
| 1.1 | Optional OCR, multimodal photo reasoning, better vocabulary biasing, Cantonese/dialect and code-switch benchmarks | Tested compatible local or approved remote vision/STT model |
| 1.2 | More efficient vector indexing, topic link suggestions/graph visualisation, daily/weekly AI briefings, proactive duplicate/follow-up suggestions | Retrieval and memory quality metrics |
| 1.2 | Advanced hands-free controls, localisation in Chinese/Malay, optional longer context and larger model support | UX and resource testing |
| 1.3 | Optional encrypted backup and scheduled cloud/NAS/WebDAV/S3 backup; optional external calendar/tasks integration | Security and recovery design |
| 2.0+ | Opt-in multi-device synchronisation, conflict resolution, advanced task dependencies/Kanban/Gantt, team collaboration, desktop/client expansion if requested | Identity, conflict, access and sync design |
| Research only | Location-triggered reminders, wake word, richer video capture, fine-tuning/personalised model adaptation | Explicit consent, battery/privacy and Android restrictions; no current commitment |

V1.0 excludes mandatory accounts, external analytics, real-time sync, continuous microphone/location monitoring, arbitrary downloaded code, unattended destructive operations and a dedicated graph/vector database. Product acceptance is defined in the Testing document.

## 5. Package guide
Read Architecture, AI Engineering, Database and Storage, UI/UX, Build and Release, and Testing and Acceptance for implementation details. Master Build Prompt sequences the work; AGENTS.md governs every coding session. The version is the product/spec baseline, not a claim that the application exists. Proposed SDK baseline, runtime/model candidates and performance thresholds require testing and final release pinning.
