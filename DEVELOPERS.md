# Developing Renai

Start with the [architecture guide](docs/architecture.md) and [repository map](docs/repository-layout.md). The app label is `Renai`; its intentionally selected application ID is `com.birkneo.Renai`. Dependency versions live in `gradle/libs.versions.toml`; app version, SDK levels, ABI filters, packaging, and release optimization live in `app/build.gradle.kts`.

## Build workflow

Use JDK 21 and the checked-in Gradle wrapper. Android Studio's bundled runtime is a convenient choice when it is JDK 21. A Windows shell may resolve an older Java installation, so check `java -version` or set `JAVA_HOME` for the shell before invoking Gradle.

```powershell
.\gradlew.bat compileDebugKotlin
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
.\gradlew.bat installDebug
```

The 170 MiB `EmbeddingGemma` asset is excluded by default because the checked-in model lacks the SentencePiece metadata required to verify dense embeddings; lexical BM25/FTS retrieval remains active. Opt in to packaging it for experimentation with `-PincludeExperimentalEmbeddingModel=true`.

Device tests use `connectedAndroidTest`. `RecordedAudioTranscriberInstrumentedTest` feeds a synthetic WAV to Android's on-device recognizer and skips when that service is unavailable; it does not capture microphone audio. JVM tests and successful packaging do not establish device inference, accelerator support, audio behavior, migrations, or UI quality.

## State and concurrency

- Keep shared UI state in `ChatViewModel` and its operation files. Observe persistent state through `StateFlow` in Compose.
- Keep database messages separate from streaming response state so token arrival does not repeatedly rebuild the message list.
- Acquire `gemmaInference.loadMutex` before `engineMutex`. Preserve this order in inference, model changes, and memory consolidation.
- Use `viewModelScope` for ViewModel work and explicit IO or inference dispatchers for blocking operations.
- Cancel active chat or workspace generation before changing the model.
- Native GGUF compilation links against a local `.local/llama.cpp` checkout. If absent, CMake builds a stub JNI bridge so the app can build, but GGUF inference is unavailable in that build. The target ABI is `arm64-v8a`.

## Prompts and retrieval

Keep static system instructions stable while a conversation's KV cache is warm. Put changing memories, recalled exchanges, workspace snippets, and web observations into the user-turn context.

For warm LiteRT conversations, use the runtime conversation token count for KV occupancy and reseed admission when available. Retain the estimate as a fallback and for GGUF; `ConversationBudgetPolicyTest` covers the fallback and headroom boundary.

Retrieval allowances scale with the active engine context capacity: the 2K baseline stays at 5 LTM facts, 2 episodic exchanges, 2 workspace chunks, and 1,100 workspace characters; 3K and 4K engines receive larger budgets. Keep this policy in `ExtendedContextBudget` so chat, voice, and workspace retrieval stay aligned.

Dense retrieval is enabled only when the embedding path reports `isSemanticVerified`. The tokenizer fallback is explicitly unverified; lexical retrieval remains available. Do not describe that fallback as verified SentencePiece tokenization.
Web page fetching permits public HTTP/HTTPS addresses, validates redirects and resolved destinations, rejects HTTPS downgrade redirects, and caps each page at 2 MB and 25 seconds. DuckDuckGo search responses are capped at 1 MB. Converted content remains subject to the active token budget.

## Persistence and agent operations

Room schema version 11 has explicit migrations from versions 1 through 11. Migration 8→9 creates `session_ltm_facts` and backfills existing session memory into discrete fact records; migration 9→10 adds a per-session conversation continuity digest and cursor; migration 10→11 adds attached text-document name and content fields to messages. The digest summarizes older transcript turns outside the retrieval system and is seeded into the static prompt. Incognito messages and digests stay in memory; mode changes migrate messages, LTM facts, and the digest together with the flag in a Room transaction. Text edits update the volatile transcript, undo/regenerate reads its last message, and edits/deletions invalidate the digest only when the affected message is at or before its cursor. Session deletion and startup purge clear incognito volatile state; startup purge also removes stale Room messages left by older builds. Update migrations whenever entities change. App-lock credentials are salted PBKDF2-hashed and backup is disabled via manifest and extraction rules; chat data stored in Room SQLite is not encrypted.

Workspace project/file metadata is stored separately as JSON with serialized atomic writes (temp file + fsync + atomic replacement) and surfaced errors; load failures return an empty list. `MediaPersistenceManager` owns files under `files/media`; delete references before removing those files, and preserve any path still referenced by another chat. Startup orphan cleanup is guarded by the set of paths referenced from Room.

All model-proposed file changes must stay staged until the user accepts them. Project switching cancels pending loads and guards against stale results via generational tracking. Preserve project identity across asynchronous work, and handle persistence failures before reporting a save as successful.

## UI changes

Use the existing Material 3 theme, rounded controls, and adaptive layouts. Keep message parsing, prose rendering, code blocks, tables, and audio playback in their respective component files. Use haptics for interactive controls where appropriate.

The developer screen exposes prompt inspection, retrieval diagnostics, and engine metrics. Diagnostic prompts and logs may contain conversation content; treat them accordingly.

## Debug runtime and desktop tools

`DebugRuntimeBridge` is created by variant-specific factories. The debug variant records structured events, lock spans, prompt-budget waterfalls, and retrieval candidate scores; it also exposes an in-app HUD and an authenticated local RPC server. The release variant uses an inert bridge and does not start the server. Keep debug-only implementation code under `app/src/debug/` and release substitutes under `app/src/release/`.

The desktop Kotlin/JVM companion in `tooling/renai-devtools/` serves a web workbench on loopback, discovers devices with ADB, forwards the app's abstract socket (or loopback TCP fallback), and supports RPC, event streaming, WAV staging, and verification suites. Build/install the debug app, connect an authorized ADB device, then start the workbench with:

```powershell
.\gradlew.bat -p tooling/renai-devtools run --args="ui"
```

The companion defaults to `127.0.0.1:19877`; the device bridge binds to loopback and an Android abstract socket and requires its per-install token. Use a debug app profile for RPC actions that modify chat, workspace, or settings state. See the [DevTools guide](tooling/renai-devtools/README.md) for CLI options and transport details.

## Validation

Choose checks that match the change. Source organization changes should compile; parser, memory, and retrieval changes should run the relevant JVM tests. Inference, audio, UI, and lifecycle changes also need device checks on supported ARM64 hardware.

Record build, unit-test, and device results separately. Keep generated outputs and local investigation artifacts out of source control; see the [repository map](docs/repository-layout.md).
