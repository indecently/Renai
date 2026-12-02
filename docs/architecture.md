# Architecture

Renai is the Android app label; its Kotlin namespace and application ID are intentionally `com.birkneo.Renai`. It uses Compose screens, a shared `ChatViewModel`, Room and DataStore persistence, local inference engines, and optional connected tools. Dependencies are assembled manually in `GemmaContainer`.

`GemmaContainer` stores each application-scoped dependency in a `SingletonSlot`. The slot safely publishes one instance during concurrent cold access, including calls from Activity, service, and background inference entry points.

## UI and orchestration

`MainActivity` owns Navigation3 navigation and shares one `ChatViewModel` across chat, voice, workspace, session, and settings screens. ViewModel operations are grouped by responsibility:

| File | Responsibility |
| --- | --- |
| `ChatViewModel.kt` | Shared state, configuration, model lifecycle, diagnostics |
| `InferenceOperations.kt` | Prompt preparation, chat inference, web tool handling |
| `MessageOperations.kt` | Message operations and memory consolidation |
| `SessionOperations.kt` | Session lifecycle, persona, and memory edits |
| `MediaOperations.kt` | Recording and pending attachments |
| `VoiceCallOperations.kt` | Voice turns, streaming speech, interruption |
| `WorkspaceOperations.kt` | Project selection, file operations, agent staging |
| `ui/images/ImageGenerationOperations.kt` | Local model lifecycle, image generation, and private image history |

Database messages and the active streaming response have separate flows. This keeps token updates independent from database-backed message collection updates.

Cold start is coordinated by `ChatViewModel` through `AppStartupState`. `MainActivity` keeps the boot loading surface visible while preferences, runtime assets, and the root UI settle, then loads the saved model and gives the UI a short stabilization window. A saved model is not loaded behind an unresolved app lock; when the lock is enabled, the startup flow waits for the lock screen to unlock and the main UI to render before beginning heavy inference initialization. `AppStartupPolicy` owns the phase and progress mapping, and `AppBootLoadingScreen` renders it.

The home search filters session titles and searches persisted message text, text-document names/content, and RAM-only incognito messages. Database search returns a bounded match excerpt so large attached documents are not loaded into the session-list UI; opening a content result scrolls to the matching message.

When App Screen Lock is enabled, the root waits for its persisted setting before rendering app content, avoiding a brief unlocked frame during cold start. The activity suppresses task snapshots while paused and relocks after a 30-second background grace period. The passcode protects access to the UI; it does not encrypt Room database contents.

Message actions can branch a conversation at any persisted message. The branch contains only the chronological prefix through that point, copies attachments by reference, retains persona and reasoning settings, and starts without long-term memory or a continuity digest that could contain later-turn facts. Regular branches insert the session and transcript in one Room transaction; incognito branches keep transcript content in volatile state.

Conversation menus can export a linked Markdown transcript or a ZIP archive. Archives include managed private image/audio attachments and stored text-document context under generated relative names, omit absolute device paths, and cap uncompressed content at 512 MiB. The home FAB can restore both structured archives and older Markdown-only RenAI archives as new regular chats. Import validates ZIP paths, entry counts, and expanded size, stages files in cache, and copies media into managed private storage before inserting a new transcript.

`ChatInput` shows Send when the composer has text or a pending image, audio, or text-document attachment. The add menu keeps photo selection and document context as separate actions.

Android's share sheet can send plain text, links, one image, WAV audio, or locally supported documents to Renai. Shared PDF, DOCX, text, JSON, and XML content is read through the bounded local document reader, then appears in the fresh chat composer for review. Shares are never sent automatically. Entry intents remain behind the app lock and are deferred while first-run setup is incomplete.

The system assistant stores captured screenshots as managed private media. Files already referenced by conversation messages are retained; clearing or replacing an unused capture removes it, startup prunes unreferenced screenshots written by older versions, and starting a fresh assistant conversation clears the prior screen's text/URL/screenshot context. Screen text extraction honors Android's assist-blocked nodes, skips password and payment autofill fields, and removes URL query/fragment values before the captured context is offered to inference.

Assistant inference jobs carry a monotonically increasing request ticket. Only the active ticket can publish completion or stop the foreground-service status, so cancellation of a previous prompt cannot overwrite a newer response's state.

TTS playback uses a separate generation gate across neural audio, Android system TTS utterances, and streaming voice-call turns. Cancelling or replacing playback invalidates that generation; stale jobs and delayed platform callbacks cannot reset the active turn's speaking and amplitude state or complete its voice-call callback. Streaming synthesis failures are contained, reported in the existing voice-call status text, and defer microphone rearming until model output has finished.

Chat sends set an in-flight state before asynchronous media copying begins. The composer shows a sending indicator and rejects duplicate send requests until the user message is committed. If persistence fails, the draft and its attachments are restored with a retryable error.

Text, Markdown, source-code, JSON, CSV, YAML, XML, and HTML documents are read locally through the Android document picker, capped at 128 KB, and stored as part of the user message. HTML attachments are converted to readable text after removing script and style blocks. DOCX files are parsed on-device with secure XML settings, an 8 MB archive limit, and 128 KB extracted-text limit. Text-based PDFs are parsed locally with PDFBox Android, capped at 16 MB and 200 pages, limited to 128 KB of extracted text, and bounded to 8 MB of parser memory and 64 MB of total parser buffering in the app cache; scanned PDFs without selectable text are reported as unsupported. The active turn labels document content as untrusted reference data and fits an excerpt to the remaining input-token budget while preserving both the beginning and end. Incognito documents remain in the repository's volatile message state.

`ImageGenerationScreen` is a separate destination opened from the home FAB menu. It owns the prompt, model setup, progress, and a private on-device history of generated images; image outputs are not added to chat transcripts. History stores each generation seed so a selected image can be recreated with the same prompt and seed. Model install/removal share a lifecycle mutex, removal coordinates with in-flight generation, generation requests are serialized at the local model boundary, and history index writes are serialized with image deletion. Sharing an image uses a scoped `FileProvider` URI and grants read access only through the Android share intent.

The visual system keeps shared capsule borders, sheen effects, and draw-phase motion helpers in `ui/theme/RenaiPillDesign.kt` and `ui/theme/Motion.kt`. Root-provided animation state is shared by components so animated pill lists do not each create an independent orbital clock.

Branching from a user message creates an independent session and regenerates a response to that copied prompt. Branching from an assistant message creates the prefix without automatically sending another turn.

Message rendering is divided into focused components under `ui/chat/components/`: `MessageBubble` provides the message shell and actions; `RichMessageContent` coordinates the content; separate files parse Markdown and render prose, code, tables, and audio.

## Inference and memory

Developer Options includes a local model assessment that runs arithmetic, exact-JSON, and sorting checks through a stateless inference conversation. It reports first-response latency and failed output without writing the prompts or results to chat history. Runs require a loaded model, serialize through the standard load and engine mutexes, and cap each response by duration and output length.

`GemmaInference` owns LiteRT model/conversation resources and routes GGUF models to `GgufInference` through the common `LlmInferenceEngine` interface. Native GGUF compilation uses a local `.local/llama.cpp` checkout; if absent from the workspace, CMake builds a stub JNI bridge and GGUF inference is unavailable. The app targets `arm64-v8a`. User inference and background memory work use separate executor dispatchers. `ChatViewModel` serializes chat inference, voice calls, workspace-agent use, model load/unload, session/configuration resets, and temporary image-generation suspension. The lock order is `modelOperationMutex` → `loadMutex` → `engineMutex`; model loads use a generation guard so superseded requests cannot publish stale state. `VoiceSttEngine` stops the active `AudioRecord` and waits for its capture thread to exit before rearming the microphone, preventing two turn loops from reopening capture concurrently.

`PromptArchitect` preserves static system instructions across warm conversation turns. Dynamic facts, episodic recall, workspace snippets, and web observations are inserted into the active user turn. After each successful main-chat assistant response, `ConversationContextOperations` checks whether at least 8 unsummarized messages exist outside the newest 24. When eligible, it folds up to 12 messages into a per-session continuity digest and persists a timestamp/message-ID cursor, so process restarts do not reset the check cadence. Long messages are excerpted to 500 characters while preserving both their beginning and ending. The digest is included in the static system seed and is independent of retrieval. Edits or deletions invalidate it only when they affect a message at or before its cursor; incognito transcript edits remain in RAM and follow the same cursor rule. Explicit memory clearing also invalidates the digest. Incognito undo/regenerate reads from the volatile transcript, and deleting or purging those sessions clears their volatile messages, facts, and digest. ViewModel teardown schedules the incognito purge on an application-lifetime I/O scope; startup purge remains an idempotent fallback for process death. Startup purge also removes stale Room messages left by older builds. Toggling a session between regular and incognito migrates messages, LTM facts, and digest atomically with the persisted mode flag. Context construction must respect the runtime token capacity selected for the active engine and device.

If a chat turn fails or is cancelled after entering the engine lock but before its response is persisted, `InferenceOperations` invalidates the warm conversation state before releasing the lock. The next turn rebuilds the engine conversation from the persisted transcript instead of reusing a partial user or assistant turn.

Message edits, response regeneration, and background LTM consolidation rethrow coroutine cancellation before handling ordinary failures. This keeps ViewModel-scoped work from continuing its recovery path after its owner is cleared.

`ModelPersistenceService` holds a timed partial wake lock during background inference and renews it every eight minutes while generation remains active. The ten-minute acquisition timeout remains a safety bound; completion, explicit stop, and service teardown cancel renewal and release the lock.

On a cold session, `ConversationHistoryWindow` seeds the newest contiguous transcript suffix under the engine's estimated input-token budget. If the newest message alone exceeds the remaining budget, it includes a bounded head-and-tail excerpt instead of dropping all history; older messages still stop at the first entry that does not fit. While a LiteRT conversation is warm, KV occupancy uses the runtime's native conversation token count (prefill plus decode) when available; GGUF continues to use its engine token estimate, with the existing estimate retained as a fallback.

`LtmConsolidator` extracts tagged atomic facts, deduplicates or supersedes related facts, and constructs episodic exchanges. `EmbeddingInference` combines verified MediaPipe embeddings with lexical retrieval and diversity selection. The tokenizer fallback explicitly reports itself as unverified (`isSemanticVerified = false`), and dense retrieval is gated on verified embeddings, falling back to enhanced lexical matching when unverified.

`ExtendedContextBudget` scales LTM, episodic, and workspace retrieval allowances with the active engine context capacity. Low-memory devices retain the conservative baseline; larger windows can attach more retrieved evidence to chat and voice turns.

## Voice and media

`VoiceSttEngine` combines microphone capture, Silero voice activity detection, Android on-device speech recognition, and raw-audio fallback. It never falls back to the standard recognizer; if on-device transcription is unavailable or fails, captured audio stays on-device and can be passed to a local model with audio input support.

`RecordedAudioTranscriber` handles submitted voice notes separately: when Android provides an on-device recognizer, it streams the saved 16 kHz mono PCM payload to that service and sends the resulting transcript to text-only models while keeping the original attachment available for playback. It uses the latest nonempty partial result if Android returns an empty final result. The chat shows a progress message during transcription and response preparation, with a bounded recognizer timeout. The manifest declares speech-recognition service visibility. Recording setup failures and empty WAV files do not become pending attachments.

`TtsManager` coordinates speech output and streaming clauses. The `ai/tts/` package handles downloadable neural voices, tokenization, pronunciation, and ONNX synthesis. ONNX session close and voice-model deletion share the inference mutex so a model file cannot be removed while native inference still uses it. Android system TTS is another available path. Speech interruption must stop generation and flush queued playback promptly.

`LocalTextDocumentReader` validates UTF-8 text selections and securely extracts bounded text from DOCX archives before adding them to the local conversation. `AudioRecorder` writes at most ten minutes of 16 kHz mono PCM per note, finalizes a partial WAV when the microphone stops unexpectedly, and reports capture failure through chat's existing error surface. Leaving Chat discards an unfinished voice note, and teardown waits for that file without stopping a newer recording. `MediaPersistenceManager` copies image and audio attachments into internal storage on `Dispatchers.IO`, keeping large media copies off the main thread. Message, exchange, chat, and session deletion remove media files only after the message reference is gone, preserving attachments shared by duplicated chats. Startup cleanup removes orphaned manager-owned media while retaining paths referenced by regular chat rows; this also reclaims files left by incognito sessions lost on process death.

## Workspace and web tools

The workspace is an app-contained project editor backed by JSON metadata and Room retrieval indexes. `AgentLoopOrchestrator` runs a bounded ReAct loop; `WorkspaceToolExecutor` reads/searches project files and proposes mutations. All agent mutations (edits, creations, and deletions) are staged for review before persistence. Each proposal stores a SHA-256 fingerprint of its reviewed file contents; Accept rejects stale proposals if the file changed during review. Project IDs are constrained and canonicalized before storage access. Project switching cancels pending loads and invalidates the active agent run; synchronized generation checks prevent late output, proposals, and metrics from an older run from appearing in the selected project or clearing a newer run's busy state.

The ReAct loop accumulates streamed output in a mutable buffer and incrementally detects thought tags, publishing live thought snapshots in bounded batches. It rethrows coroutine cancellation, reports ordinary inference failures distinctly from context or action errors, and does not consume fatal JVM errors as recoverable agent output. Existing staged proposals remain available for review when inference fails.

`WorkspaceStorageManager` writes workspace JSON atomically via temporary files and fsync replacement, constrains canonical project directories to the workspace root, and reports failed recursive deletion. Project create/delete/import requests are serialized; the visible project list changes only after its index is saved successfully. Editor saves capture a project-matched file snapshot before asynchronous persistence, and switching projects clears stale editor state while the next project's files load. Workspace projects can be exported from the project menu as a versioned JSON archive and imported through Android's document picker. Archives include source files and staged review proposals, omit local IDs, cap input at 32 MB, reject traversal paths and duplicate file names, and receive fresh project/file IDs on import.

`WorkspaceRagPipeline` combines available SQLite full-text search, lexical and dense retrieval, rank fusion, diversity selection, and expanded parent context. FTS5 is detected at runtime; fallback paths remain necessary.

Web browsing is optional. `WebBrowsingManager` fetches public HTTP/HTTPS pages, validates each redirect and resolved address, rejects HTTPS downgrade redirects, and bounds page bodies to 2 MB and 25 seconds. DuckDuckGo search responses are capped at 1 MB. Search and page caches expire by TTL and retain at most 64 least-recently-used entries each; search cache keys include the requested result count. `HtmlToMarkdownConverter` extracts budgeted text, and `MiniBrowserSheet` displays pages and can send page context to chat. Download and web features are connected paths even when model inference runs locally.

## Debug runtime and desktop tools

The main source set defines `DebugRuntimeBridge` and its host-inspector contract. The debug source set supplies the event store, HUD, fault hooks, command dispatcher, and dual-transport RPC server; the release source set supplies an inert implementation. Debug telemetry can include prompt previews and conversation-derived diagnostics, so treat bridge output as private development data.

The app-side server binds only to `127.0.0.1` and Android's abstract socket `renai_debug_v1`. It supports authenticated HTTP RPC, WebSocket events, and newline-delimited JSON RPC; a random per-install token is stored in the app's private files and is retrieved by the companion through ADB `run-as`. `tooling/renai-devtools/` is a separate Kotlin/JVM CLI and loopback web workbench. It handles device discovery and ADB forwarding, runtime snapshots, subsystem inspection, event streaming, and verification suites. Some RPC methods intentionally mutate debug app state, so use a disposable debug profile for those workflows. Setup and commands are in the [DevTools guide](../tooling/renai-devtools/README.md).

## Persistence and compatibility

- Room schema version 11 stores sessions, messages (including attached text-document context), workspace retrieval chunks, discrete LTM facts, and conversation continuity digests. Explicit migrations cover versions 1 through 11; migration 8→9 backfills legacy session-memory text into fact rows, 9→10 adds the digest and cursor fields, and 10→11 adds text-document fields to messages. Stored chat data in Room SQLite is not encrypted. The version and migration list in `ChatDatabase.kt` are authoritative.
- DataStore stores settings, including salted PBKDF2 app-lock credentials. The app lock does not encrypt stored conversation data.
- The passcode screen verifies only after an explicit Unlock action; PBKDF2 hashing and verification run on `Dispatchers.Default` so they do not block Compose input. Failed guesses are counted in DataStore; the fifth failure starts a 30-second delay that doubles to a five-minute cap. The active delay survives process restarts, and a successful unlock or passcode change clears the counter.
- `WorkspaceStorageManager` stores project/file JSON with a mutex, temporary files, replacement writes, and error reporting.
- Android backup is disabled and the backup/extraction rules exclude internal data.
- The Android app label is Renai and the application ID is `com.birkneo.Renai`. The build targets Android 15+ and `arm64-v8a`; version and SDK settings in `app/build.gradle.kts` are authoritative.
