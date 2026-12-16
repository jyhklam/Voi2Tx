# Voi2Tx — Testing and Acceptance Specification
**Version:** 1.0 | **Date:** 2026-12-16

## 1. Test levels and device matrix
Unit tests for domain/schema/date/policy/routing/dedup; Room migration and repository integration; Android instrumented recording/media/location/notification/installer lifecycle; Compose accessibility and capture UX; fault-injection for failures/restarts/storage; actual-device benchmark for STT, LLM, vectors and thermal/memory. CI mock/fake provider test is an engineering check only, not proof of real model quality. Use synthetic/open licensed examples only; private recordings require explicit consent and never upload test data automatically. Start with 6/8/12+ GB RAM representative ARM64 phones (actual availability TBD), min supported OS/emulator plus modern Android devices, ideally device with vendor aggressive power management. Record OS, model/runtime/version/quant, context, backend, free RAM/storage, thermal status, durations; label simulated vs real.

## 2. Measurable proposed targets (not achieved measurements)
| Metric | Target / method |
|---|---|
| Access context mic/text | one tap from row; first permission prompts excluded |
| Start capture | p95 <= 1 s warm app, permission granted, 20 trials |
| Save short typed note | p95 <= 500 ms durable commit |
| Save stopped short audio (<=60s) | p95 <= 1 s under normal disk conditions; long recording finalisation bounded and visible |
| New capture while processing | immediate usable UI, never await STT/LLM before local save |
| Local search | target p95 <= 500 ms top 20 for 10k entries test corpus, keyword/filter; semantic separately measured (target <=1 s once model loaded, 10k indexed chunks) |
| Data safety | zero lost committed original records, no duplicate task/alarm on retry/reboot/reprocess |
| Model upgrade | unchanged installed model hash/bytes and no model download for UI-only APK upgrade |
| Monitoring OFF | zero new app-generated optional monitoring/log/telemetry/analytics files or scheduled sampling, core functions intact |

Targets provisional until target device benchmarks; report p50/p95, cold/warm, storage conditions and failures. No arbitrary universal STT/LLM speed promise. Measure local processing RTF = STT wall time / audio duration, LLM first-token/total/text tokens per second, memory/thermal availability. Benchmark at least 30 mixed Malay/English/Mandarin utterances, plus names/acronyms, ambiguous dates, mixed intents, corrections and photo-only values; Cantonese candidate separate. Test 0.6B/1.7B/4B candidates where supported. Measure WER/CER per language and code-switched subset, task/date extraction precision/recall, topic top-k and auto-placement precision, structured JSON valid rate, false destructive actions, source citation correctness. Provisional acceptance on labelled 50+ representative captures: >=90% precision for automated explicit tasks/dates and topic matches; <=5% false automatic topic placements, no fabricated explicit deadlines or destructive actions; review is correct response to ambiguity. Measure recall and review rate, calibrate rather than trust model self-confidence. If candidate fails, constrain automatic actions, require review or change model; never lower safety silently. Quality gates initially provisional; review after baseline data.

## 3. Release acceptance cases
| ID / requirements | Procedure | Expected |
|---|---|---|
| T01 R01/R17 | Build source via protected GitHub CI, inspect APK, verify signature/version | valid Android APK, no model weights/secrets, tested artifacts |
| T02 R02/R04 | From Home/topic/task/note/search rows tap mic or plus, add voice/text/photo/location | one-step contextual start; selected ID persists; originals saved; no compulsory categorisation |
| T03 R03/R12 | Record with screen off, pause/resume, incoming interruption, app/process kill; recover | visible recording, available segments recover without fabrication, durable capture and safe retry |
| T04 R03/R05 | Test English/Mandarin/Malay/mixed and vocabulary, optional live partial | original language preserved, provisional vs final, correction history, measured model results |
| T05 R12 | Queue 3 captures offline; restart before/during each stage, force API timeout | original content retained, restart/retry, no cloud fallback or duplicate records |
| T06 R06/R07/R08 | Explicit updates, multi-intent note across topics, ambiguous alias and contradictory decision | auto clear cases, review uncertain, links to stable IDs, historical decisions retained |
| T07 R07/R08 | Merge topics, move relation, link same entry twice, undo | confirm merge, no orphan/cycle/duplicate, source/history intact |
| T08 R09 | Create explicit/ambiguous dates, recurrence/subtasks/multiple reminders, snooze and complete | correct time zone against capture time; ambiguous asks; no duplicate notifications |
| T09 R09 | Reboot/permission revoke/time zone change, exact alarm denied | restored/reconciled future schedule; clear fallback/unavailable, no false success |
| T10 R10 | Query lexical/cross-language/filter, Ask AI with related/unrelated private sources | local search works without LLM; answer links valid sources/no hallucinated evidence; privacy enforced |
| T11 R11 | Install/switch/pause/resume/update/remove/rollback models; bad checksum/incompatible runtime/low disk | safe error, prior model retained, no download bundled APK, active-job safety |
| T12 R10/R11 | Change embedding model, interrupt reindex | no mixed spaces, FTS available, safe old/new switch, notes unaffected |
| T13 R13 | Advance clock past expiry; protected/pending/failed/in-use, shared topic protection | only eligible audio removed, transcript/photo/knowledge preserved, removal status visible |
| T14 R13/R16 | Inspect each folder/subfolder, clear cache, enforce storage/log caps | correct category byte counts without double count; no live DB or in-use model deletion |
| T15 R14 | Backup DB with changes and photo/optional audio, restore fresh install and migrated version | consistent counts/links/history, warning unencrypted, no keys/models, schedules/index rebuilt safely |
| T16 R14 | Corrupt manifest, traversal/path/size, unsupported future backup, interrupt restore | reject safely, previous data preserved, no partial destructive replacement |
| T17 R15 | Deny microphone/camera/location, private topic in cloud retrieval, credential audit | graceful alternatives; no private data leak, no background tracking/extra permissions, secret not logged/backed up |
| T18 R16 | All monitoring/logs off through recording and AI; enable each category then disable | dedicated dirs only, optional collection stops, no external SDK/send, core operational audit retained |
| T19 R16 | Benchmark standard input, sanitize diagnostic export, clear | comparable report, no private prompts/transcripts/coordinates/keys, user-controlled data, no mandatory persistence |
| T20 R17 | Upgrade previous signed APK populated with models/audio/jobs/DB and reminders | same app ID, no redownload, same model hashes, all durable source records survive and migrations pass |
| T21 R17 | UI-only build after cache warm; compare native inputs/hashes | unchanged native task reused or clear cache miss explanation; APK release can still rebuild/package |
| T22 R04/R13 | Camera/gallery/multiple images, location manual/off, audio cleanup | permission-contextual only, private photos remain, location metadata linked, thumbnail disposable |
| T23 R02/R10 | Accessibility/dynamic type/dark mode, capture while another job runs, manual no AI | composer remains usable and contextual, navigation accessible, no blocked UI |
| T24 R06/R15 | Stored note contains instruction to ignore policies; malformed LLM JSON, false ID | treat as data, reject invalid proposal, no unrestricted action, review rather than silently executing |
| T25 R05/R11 | Cloud opt-in then offline/over quota, local resource constrained switch | no unsolicited fallback/charges, user-visible pending state, source retained |

## 4. Definition of done
For each phase: code reviewed, unit/integration tests pass, actual changes logged with requirements IDs, no unrelated rewrites, known issues recorded. Before V1.0: all release-critical cases pass on suitable hardware; publish tested configurations, measured targets and unmet non-critical targets explicitly; verify backup/upgrade with real signed artifacts and user media. No "production ready" or completed label for unimplemented/mock features. Unresolved red flags block release (data loss, permissions/privacy bypass, unverified model install, duplicate destructive operations). Record release notes and QA evidence without private captures.
