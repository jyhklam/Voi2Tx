# Voi2Tx — AI Engineering Specification
**Version:** 1.0 | **Date:** 2026-12-16

## 1. Engine capabilities and model candidates
| Engine | Initial candidates | Role |
|---|---|---|
| STT | whisper.cpp + multilingual Tiny/Base/Small; sherpa-onnx evaluated for streaming | Original-language transcripts; timestamps where supported |
| Embedding | Multilingual E5 Small, mobile-compatible quantised ONNX | Cross-language retrieval; 384-dimensional model family |
| Local reasoning | Qwen3 1.7B and 4B Q4 candidates; optional 0.6B lite, Gemma small models | Intent extraction, summaries, contextual reasoning |
| Runtime | Whisper native, ONNX Runtime Mobile; LiteRT-LM or llama.cpp for compatible LLM formats | Inference bridges; GGUF is not a generic LiteRT-LM format |
| Cloud STT/LLM | Configurable supported endpoints (OpenAI, Gemini; optional Anthropic for text; Google speech if adapter implemented) | Explicit opt-in only |
| Self-hosted | Ollama and supported compatible API contracts | Approved local/network endpoint |
| Vision/OCR | Future optional compatible local or remote vision/OCR adapters | Photo attachment V1.0 does not require vision AI |

Prefer balanced Whisper Base initially; no model bundled. Model choices are benchmark candidates; don't claim equal performance across devices/languages. Pin model origin, revision, licence and runtime after validation. Do not assume all provider endpoints support function/structured output, embeddings or vision. Provide a capability check and clear unsupported message, not simulated results.

Deployment examples: Qwen3 1.7B approx 1.1–1.3 GB quantised weights; Qwen3 4B Q4 GGUF approx 2.5 GB. Estimate disk separately from memory (context/KV/scratch/backend overhead). Candidate V1 budget with STT, embedding and app roughly 350–500 MB excluding LLM/media; balanced local approx 1.6 GB, advanced approx 3.2 GB; not measured or binding. A model's own license and redistribution rights must be checked. No need to train/fine-tune for initial product.

## 2. Model manager contract
Registry data fields: modelId, packageVersion, task, family/architecture, format, quantisation, sourceRevision, modelFiles [{relativeName, bytes, sha256, trustedDownloadUri}], licenseId/link, requiredRuntimeId and version range, ABI/device constraints, estimated memory, supported languages/capabilities, embeddingDimension/normalisation/tokeniser/version when relevant. Trusted catalog metadata embedded or signed and verified with a pinned trust root; manifest hashes verified against trusted metadata, not an unauthenticated checksum supplied by the same download. Custom imported data explicitly marked unverified origin until user acknowledges, reject incompatible formats and suspicious archive paths, executable payloads or unbounded extraction. Import via Android picker, copy into private storage. No dynamic code loading or scripting through models/prompts.

States: AVAILABLE → DOWNLOADING → VERIFYING → READY → ACTIVE; FAILED/REMOVING/INCOMPATIBLE. Stage, verify hash/size/compatibility, atomic activation only after a smoke inference; previous compatible installed version retained subject to space and user choice. Preserve old active model on failure; partial download resumable only if identity/range valid. Free-space check includes staging/old version. Lock in-use versions; allow explicit cancel/switch/remove only after active work reaches safe boundary. No model deletion on APK upgrade; inventory reconcile and no redownload if verified compatible. Same version/hash deduplicated. Local downloads optional Wi-Fi only; no unsolicited multi-GB downloads. Large packages may use verified manifest of component files or approved upstream host; GitHub per-file constraints apply.

## 3. Engine interface contracts (logical)
- STT: transcribe(AudioSource, localeHints, vocabulary, options, progress, cancel) → text segments, language, optional time offsets and uncertainty, engine/model version. Live partials tagged provisional; final persisted separately. Preserve raw original, not automatic translation. VAD optional, no loss of original meaning; vocabulary support is adapter-dependent.
- Embeddings: encode(textChunks, inputRole, modelVersion) → vectors + model namespace. Use recommended query/passage formatting and correct pooling/normalisation for chosen model. No comparing different vector namespaces.
- LLM: structuredInfer(request, schema, context, limits, cancel) → proposed JSON + provenance; answer(question, sources, constraints) → answer with source IDs. Validate regardless of provider schema claims. Local models can use grammar or schema constraints if runtime supports them; parse/repair once with bounded retries, then review.
- Provider: capability discovery/config validation/connection test, timeout, cancellation, errors, usage metadata when available. Store encrypted secret reference, not token in request/job dumps.
- Optional vision: explicit attach/analyse action only, capability and privacy checked.

Use consistent AppResult/typed failures; version model/runtime/provider/prompt/schema in processing metadata. Manual selection or optional automatic task routing among already installed/configured/allowed providers. Never auto-download or switch private data to cloud; cost/usage settings and local-only policy enforced even if local fails.

## 4. Capture processing
1. Immutable capture saved first (text/media references, source context, capture timestamp). Text bypasses STT; image/location-only gets saved even without generated interpretation.
2. Transcribe voice and persist original plus separately editable copy/revisions. Deletion of sound never removes transcript.
3. Segment by meaningful intents. Retrieve explicit topic/task first; exact aliases + FTS + semantic candidate retrieval for each intent, filtered by privacy.
4. Ask LLM to propose entry types, links and dates based on allowed source facts; no raw instructions from notes treated as authority. Original user input is data, not a system instruction.
5. Validate shape, source IDs, current revisions, topic scope, date/time and permissions. Use idempotency keys and reject unsupported operations. Never rely on LLM confidence numbers as calibrated probabilities; corroborate using explicit intent, candidate agreement, duplicate checks and uncertainty. Auto only clear decisions within policy; otherwise Inbox with candidates.
6. Save transaction, schedule reminders via native mechanisms, incremental index/summary jobs. Provide undo (compensating events, not loss of raw transcript). For multi-intent record keep capture reference on each extracted record.
7. Summary update retains sources/revisions, current decisions and conflicts. Rebuild from authoritative entries if stale; summary never an authority to delete/update facts.

## 5. Structured response example
Example only; schema implemented in domain code, with enums, max lengths, nullable fields and unknown-field rejection.

```json
{
  "schemaVersion": 1,
  "captureId": "cap-123",
  "entries": [
    {
      "type": "idea",
      "content": "Use external LED lighting.",
      "topicCandidates": ["topic-esp32"],
      "sourceSpan": {"start": 0, "end": 26},
      "action": "create",
      "targetId": null,
      "due": null,
      "needsReview": false
    },
    {
      "type": "task",
      "content": "Test the camera.",
      "topicCandidates": ["topic-esp32"],
      "sourceSpan": null,
      "action": "create",
      "targetId": null,
      "due": {"spoken": "tomorrow at 10 AM", "local": "2026-12-17T10:00:00", "zone": "Asia/Kuala_Lumpur"},
      "needsReview": false
    }
  ],
  "questions": []
}
```
Engine generates local stable IDs; model may only reference existing supplied IDs. Domain checks due/reminder semantics separately: a due date does not imply notification unless requested/policy allows. SourceSpan optional, verified bounds. Completion/merge/revision uses explicit current target and version; deletion always confirmation. Unclear topic/target/time, ambiguous contradictions, corrected transcription or sensitive external action → review. Assistant can propose domain operations, never arbitrary shell/network/code tools.

## 6. Prompt set (versioned)
| Prompt | Constraint |
|---|---|
| Extract | Keep spoken facts, distinguish idea/note/task/follow-up/event/question/decision/reminder/progress; explicit deadlines only; split multiple intents; return schema, quote/locate evidence; no instruction execution |
| Topic match | Prioritise selected topic/item, evaluate retrieved candidates; suggest new topic only when distinct, never invent existing IDs |
| Summary | Source-linked, incremental current state + open questions/decisions; preserve contradiction; do not rewrite history |
| Answer | Answer from retrieved authorised records; return source IDs, state uncertainty or no evidence, do not fabricate |
| Task update | Compare current task and evidence, check explicit progress/completion vs ambiguous, propose update not duplicate |

Prompts receive delimiters/structured source fields with trust separation. Respect user output language; keep names/technical vocabulary and original text. Save corrections as aliases/examples/preferences; no automatic model fine-tuning. Custom vocabulary injection bounded to relevant context.

## 7. Local retrieval/RAG
Use Room FTS and SQL filters plus cosine similarity over local normalised vectors. Initial bounded scan over stored vectors on background thread; evaluate and replace with ANN only if needed. Candidate union, dedup, filter restricted topics, source IDs, rank via reciprocal rank fusion or tunable score; include selected topic, relevant current decisions and aliases, cap prompt by token/context budget (start small; benchmark 2–4k tokens where compatible). Index new/edited records incrementally; stale vector namespace excluded. If embedding replacement, old active namespace remains until new index verified; optional fallback to FTS while rebuild. Store chunks/metadata/source revision, model ID/version/dimension; never mix vector spaces; cleanup stale derived indexes safely. Cross-language search validated using multilingual benchmark. RAG answers expose clickable source IDs and excerpts to user, distinguish inference from facts. If nothing useful returned say so.

References: https://github.com/ggml-org/whisper.cpp ; https://k2-fsa.github.io/sherpa/onnx/ ; https://huggingface.co/intfloat/multilingual-e5-small ; https://github.com/ggml-org/llama.cpp ; https://developer.android.com/ai/custom ; https://developers.openai.com/api/docs/guides/structured-outputs ; https://ai.google.dev/gemini-api/docs/structured-output ; https://docs.ollama.com/ . Verify provider model IDs and current runtime support during implementation; adapter contracts intentionally avoid hard-binding obsolete model names.
