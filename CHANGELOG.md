# Changelog

## v0.8.1.0: Your Phone's Tiny Overachiever

- Add an ordered cold-start flow that waits for persisted lock state and initial UI frames before loading the saved local model, then lets the UI stabilize before removing the boot surface.
- Add shared capsule-border, sheen, and motion helpers and refresh chat, session-list, workspace, voice, settings, onboarding, and Image Studio surfaces around them.
- Add a debug-only runtime bridge with structured events, lock-order spans, prompt-budget and retrieval diagnostics, an in-app HUD, and authenticated local RPC. Release builds use an inert bridge.
- Add the Kotlin/JVM Renai DevTools companion with ADB forwarding, a loopback web workbench, CLI RPC/event streaming, device-side verification suites, and synthetic WAV staging.
- Add startup-policy, debug-bridge, and local image-generator compatibility coverage.
- Set the Android app label to `Renai`; the application ID and Kotlin namespace are `com.birkneo.Renai`.
- Add a per-session continuity digest checked after each successful main-chat assistant response. Once at least 8 eligible messages remain outside the newest 24, up to 12 are compacted and a persisted timestamp/message-ID cursor tracks progress. The digest is stored separately from long-term memory and retrieval; Room migration 9→10 adds its text and cursor fields.
- Scale the number of retrieved memory facts, prior exchanges, workspace chunks, and workspace context size with the active engine context window.
- Seed cold sessions from the newest contiguous transcript suffix that fits the engine's estimated input budget, preserving a bounded head-and-tail excerpt and attachment markers when the newest message alone is too large.
- Discard the warm conversation cache under the inference locks after a chat turn fails or is cancelled before its assistant response is persisted, so later inputs rebuild from saved history.
- Show the Send action for audio-only and image-only pending attachments, so recorded voice notes can be submitted without adding placeholder text.
- Transcribe recorded voice notes with Android's on-device recognizer when available, use a nonempty partial if the recognizer's final result is empty, retain the audio for playback, and show progress while transcription and response preparation run. Failed or empty captures are not presented as sendable recordings.
- Use LiteRT's native conversation token count to track warm KV occupancy and make reseed decisions, falling back to the existing estimate when the runtime count is unavailable.
- Keep incognito message edits and recorded-audio transcript updates in the RAM-only conversation, and invalidate continuity digests only when an edited or deleted message is already covered by the digest cursor.
- Read the last incognito message from volatile history for undo/regenerate, and clear volatile messages, facts, and digests when an incognito session is deleted or startup purges old sessions.
- Remove unreferenced attachment files after message/chat deletion and reclaim orphaned media at startup while retaining files shared by regular chat messages.
- Migrate existing messages, LTM facts, and continuity digests when changing a session between regular and incognito modes, with the mode flag and Room changes committed together.
- Purge stale Room message rows from legacy incognito sessions along with their facts and session records at startup.

## v0.8.0.2: Cognitive Memory, Extended RAG, Agentic Workspace & Web Intelligence
A massive architectural and UX milestone bringing state-of-the-art on-device cognitive memory consolidation, Small-to-Big Extended RAG, an autonomous ReAct coding workspace, opt-in web browsing, and a refined borderless chat hierarchy.

Cognitive Long-Term Memory (LTM) Consolidation:
- **Structured Atomic Memory Extraction (`LtmConsolidator`)**: Upgraded LTM summarization and recursive distillation from unstructured prose paragraphs to atomic, one-fact-per-line entries tagged with `[PREF]`, `[PROJECT]`, `[GOAL]`, and `[FACT]`. Filenames (`MainActivity.kt`), version numbers (`v0.8.0.2`), and inline identifiers are never shattered by sentence splitting.
- **Deterministic Deduplication & Fact Supersession**: Added a deterministic post-processor (`normalizeAndDeduplicateLtm`) that strips conversational filler/meta-talk, resolves duplicate or contradicted memories via Jaccard + containment similarity (newer facts automatically supersede older ones), and caps the memory anchor at 28 atomic entries to protect mobile context budgets.
- **Background Consolidation Race-Condition Fix**: Fixed a critical lifecycle race where post-turn background LTM distillation was aborted while `_isGenerating` was settling, and preserved warm LiteRT KV caches across memory edits (`updateSessionMemory`).
- **Tagged Memory Manager UI (`ChatSettingsScreen`)**: Memory pills now display semantic category badges (`PREF`, `PROJECT`, `GOAL`, `FACT`), alongside a new **+ Add Fact** dialog for manually pinning durable rules and preferences.

Extended Context & Hybrid RAG System:
- **Small-to-Big (Parent-Child) Code Context Expansion (`WorkspaceRagPipeline`)**: Searches granular 25-line child chunks for high retrieval precision, then expands top matches outward to their enclosing function/class declaration header + surrounding margin lines (`expandAndMergeParentContexts`) and automatically merges overlapping or adjacent chunks from the same file (`mergeOverlappingChunks`).
- **Hybrid RRF + Enhanced Stem/Sub-Token BM25 + MMR Diversity (`EmbeddingInference`)**: Combines MediaPipe `TextEmbedder` dense vectors (when verified) and enhanced lexical BM25 (`camelCase`/`snake_case` sub-tokenization, suffix stemming, character 3-gram Jaccard fuzzy matching, temporal recency weighting, and `[PREF]` salience boost) via Reciprocal Rank Fusion (RRF) and Maximal Marginal Relevance (MMR, $\lambda = 0.75$) so retrieved chunks are never redundant.
- **Episodic Past Chat Recall & Cross-Workspace Extended RAG**: Main Chat now performs a 3-tier Extended RAG pre-pass on every turn—retrieving relevant Semantic LTM facts (`[RELEVANT HISTORICAL CONTEXT & FACTS]`), older `User -> Assistant` turn pairs outside the sliding window (`[EPISODIC PAST CHAT RECALL]`), and active project code chunks (`EXTENDED WORKSPACE CONTEXT`)—injected dynamically into the active user turn so the static system prompt and LiteRT KV cache stay warm with zero re-prefill.

Autonomous ReAct Agentic Workspace:
- **Multi-Step ReAct Coding Loop (`AgentLoopOrchestrator` & `AgentPromptArchitect`)**: Autonomous `<thought>` + `<action>` coding agent supporting `list_files`, `read_file`, `stage_edit`, `create_file`, `delete_file`, `semantic_search`, and `final_answer`, tuned specifically to fit within LiteRT's 3,072-token hardware KV cache limit with loop-repetition guards.
- **Review-First Diff Staging (`WorkspaceOperations`)**: Agent file edits, new file drafts, and file deletions are staged as reviewable proposals with a dedicated **Review Pending Agent Proposal** banner (`Accept` / `Discard`) before touching disk storage.
- **SmoothPillyPilly Workspace UI (`WorkspaceScreen`)**: Redesigned the mobile IDE around a unified floating capsule header, collapsible file drawer with language badges, line-numbered syntax-highlighted `CodeViewer`, quick-action prompt chips, and live expandable ReAct execution trace pills.

Opt-In Web Browsing & Integrated Mini-Browser:
- **Autonomous Web Tool-Calling (`WebBrowsingManager`)**: Opt-in web search (`web_search`), Jsoup HTML-to-Markdown page reader (`fetch_web_page`), and in-app browser launcher (`open_browser`), off by default in Settings and scoped strictly to Main Chat.
- **Floating Capsule `MiniBrowserSheet`**: Redesigned the in-app WebView modal with a unified dark translucent capsule toolbar, SSL lock badge, smooth loading bar, and a primary **Send Page to Chat** pill that extracts and injects the current webpage into the chat context.

Borderless Chat Hierarchy, Wallpaper Legibility & Native Markdown Tables:
- **Borderless Assistant Layout (`MessageBubble`)**: Removed heavy card borders from assistant responses to give output full-width breathing room directly on the chat canvas, while preserving rounded lavender bubbles for user messages, dark syntax-highlighted containers for code blocks, and compact pills for citations.
- **Wallpaper Blur & Scrim Shield (`ChatScreen`)**: Added a `16.dp` hardware blur + `40%` dark scrim overlay to custom chat wallpapers so intricate background artwork never competes with crisp white chat text.
- **Native GFM Table Rendering (`MarkdownTableBlock`)**: Added a dedicated Markdown pipe-table parser and horizontally scrollable Material 3 table renderer in `MessageBubble.kt`.

## v0.8.0.1: Engine Refresh
- **LiteRT-LM 0.18.0 Update**: Upgraded the core inference engine to the latest stable release (v0.18.0). This brings significant performance optimizations, better KV cache management, and enhanced stability for on-device Gemma models.
- **MediaPipe Tasks Text 1.1.0**: Upgraded to MediaPipe Tasks Text 1.1.0, ensuring a robust foundation for tokenization and NLP features.

## v0.8.0.0: The Semantic Brain Update
Massive overhaul of the Long-Term Memory (LTM) and Retrieval-Augmented Generation (RAG) systems. Semantic retrieval is now faster, smarter, and deadlock-free.

LTM & RAG Optimization:
- **Deadlock Resolution**: Refactored the AI engine's locking architecture. Background memory summarization and active chat inference now coexist perfectly without recursive mutex hangs.
- **Semantic Embedding Cache**: Implemented a thread-safe LRU cache for memory fragments. Semantic retrieval is now nearly instantaneous for existing memories, saving massive CPU cycles on every turn.
- **Word-Hash Tokenization**: Replaced the placeholder character-based tokenization with a robust Word-Hash heuristic. Semantic similarity scores are now significantly more accurate for the Gemma embedding model.
- **Non-Blocking Retrieval**: Shifted RAG ranking logic outside of the engine's critical lock. The UI stays liquid and the AI can "think" about history while the main engine remains free for other tasks.
- **Lazy Embedding Initialization**: The 300M embedding model now loads asynchronously on-demand, eliminating app startup lag and reducing initial RAM pressure.

Core Engine & Performance:
- **SentencePiece Infrastructure**: Added `MediaPipe Tasks Text` to the dependency stack. This lays the groundwork for 100% accurate SentencePiece tokenization in future updates.
- **Refined Context Budgeting**: Tuned the sliding window logic to use a conservative 3.0 char-to-token ratio. This prevents "context walls" and ensures the model has enough headroom to finish complex responses.
- **Developer Inspection Upgrade**: The inspection panel now displays real-time RAG duration, total estimated tokens, and history message counts for deeper debugging.

## v0.7.0.7: Core Engine Refresh
Performance and stability bump for the local AI runtime.

Core Engine Upgrades:
- **LiteRT-LM 0.13.1 Update**: Jumped to the latest runtime release. This ensures compatibility with the newest Gemma 2B architecture optimizations and provides under-the-hood stability improvements.
- **Dependency Hardening**: Updated version catalogs to ensure all AI-related libraries are synced with the 0.13.1 baseline.

## v0.7.0.6: Hardware & Security Hardening
We’re pushing into "Vault" territory. Faster inference, tighter security, and zero-friction entry.

Hardware & Performance:
- **NPU Acceleration**: Added native NPU (Neural Processing Unit) support. The app now scans for `liblitert_dispatch` and `libQnn` libraries. If your hardware is packing an NPU, you’ll see the toggle in settings for high-efficiency, low-thermal inference.
- **Accelerator Fallbacks**: Smart logic ensures that if your preferred backend (NPU/GPU) fails, the engine automatically settles on the best available fallback without crashing the session.
- **LTM Inference Starvation Fix**: Resolved a concurrency bug where background memory distillation could interrupt active user inference sessions.
- **Token Estimation Optimization**: Refactored the context window loop to use a character-budget strategy, eliminating redundant tokenization passes and saving ~300ms of latency.
- **Deep Reasoning UI Migration**: Moved the reasoning toggle from deep settings to a tactical "Thinking" pill inside the chat bar for zero-friction access.

Security & Access Control Overhaul:
- **Integrated Lock Setup**: Nuked the App Password Lock pop-up window. Creating a password is now an inline, "pill-inside-pill" expansion within the Security card. It’s smooth, contextually grounded, and matches the app’s fluid aesthetic.
- **Custom Keypad Vault**: Redesigned the Lock Screen from scratch. No more clunky system keyboards—just a custom, tactile 3x4 numerical grid built directly into the UI.
- **Auto-Enter Logic**: The manual "Unlock App" button is dead. The app now listens to your input in real-time and grants access the instant the correct password is recognized.
- **Haptic Pulse Engine**: Every tap on the numerical keypad and the new action keys provides a crisp physical vibration response, making the unlock experience feel mechanical and premium.
- **Temporary Chat Quick-Entry**: Added a dedicated 'Chat' action key to the Lock Screen. One tap jumps you straight into a temporary session for quick questions.
Developer Utilities & Inspection:
- **Engine Vitals Overlay**: Implemented real-time performance tracking. Developers can now monitor TTFT (Time To First Token) and generation speed (tokens/sec) directly in the UI.
- **Prompt Inspection Engine**: Added the ability to peek behind the curtain. The app now exposes the raw distilled context and final prompt payloads being dispatched to LiteRT.
- **Developer Mode Access**: Integrated a long-press gesture on the settings icon to jump into the internal hardware and inference configuration suite.
- **Memory Distillation Engine**: Upgraded the Long-Term Memory (LTM) system from a simple "append" model to a recursive distillation model. The AI now merges new conversation segments into a single, high-density "Core Memory" pill, eliminating factual redundancy and maximizing context window efficiency.
Core Engine Upgrades:
- **LiteRT-LM 0.12.0 Migration**: Jumped to the latest runtime release. This brings under-the-hood stability improvements and better coordination with the Gemma 2B architecture.
- **Dependency Hardening**: Updated version catalogs to ensure all AI-related libraries are synced with the 0.12 baseline.

## v0.7.0.5: Deep-Tissue Performance Audit
We went under the hood with a scalpel. If it wasn't contributing to a fluid scroll, it was refactored or buried.

Scroll Fluidity & List Optimization:
- **Lazy Menu Injection**: Dropped the memory footprint of the session list. Dropdown menus are now lazily composed only upon interaction, saving massive composition overhead during rapid scrolls.
- **Background Filtering Engine**: Shifted all search and sort logic off the UI thread. The ViewModel now computes the filtered list on a background dispatcher, ensuring the main thread only handles rendering.
- **Animation Softening**: Retuned the stiffness of item selection animations. It’s still snappy, but uses fewer GPU cycles to get there.

State Management & Threading:
- **Root-Level Recomposition Shield**: Isolated the `modelStatus` observation. The entire app no longer redraws when the AI engine is loading; only the overlay gets the update. 
- **Main Thread Hardening**: Guaranteed zero-block startup. Database cleanup and session pruning moved to dedicated IO threads, keeping the home screen liquid from the first frame.
- **Flow-Based Search**: Transitioned search queries to persistent StateFlows. One-way data flow, zero side effects.

## v0.7.0.4: SmoothPillyPilly
We went full "Control Island" on this one. If it isn't a rounded pill, it doesn't belong in the UI.

Appearance & Personalization (The Layout Shift):

Home Screen Wallpapers: You can now set a custom background for the Home screen. We added a 24dp aesthetic blur and a tonal overlay so your chats stay legible while your home screen looks fire.

The Dynamic Layout Toggle: Hate the top bar? Move it. Added a "Bottom Search Bar" toggle that relocates the entire search/settings pill to the bottom.

Dynamic FAB Logic: The Floating Action Button is now reactive. If the bar is at the bottom, the FAB stacks center-stage above it. If the bar is at the top, it anchors back to the bottom-right corner. It’s smart, balanced, and one-hand friendly.

Extended FAB Refactor: Nuked the old label-icon separation. Expanded chat options are now unified Material 3 pills that stack with perfect coordinate stability. No jumps, no skips, just smooth expansion.

The Control Island (Header Redesign):

Single-Row Power: Nuked the stacked dual-row header. Everything you need—Home, Search, Filter, and Settings—is now wrapped in a single, elevated master capsule.

Bubble-on-Bubble: Nested the search bar inside the master island. It looks like a premium hardware-software hybrid and gives you back massive vertical space for your chats.

Spinning Gear: Added a 360-degree tactile rotation to the settings gear. Because clicking things should feel good.

Expandable Capsule Settings (The Accordion Pass):

Localized Expansion: Settings are now collapsible capsules. No more scrolling through a mile of toggles. Open what you need, collapse what you don't.

Fluid Dimension Animations: Integrated animateContentSize everywhere. The capsules glide open and shut instead of snapping like a cheap web app.

Chevron Rotation: The expansion arrows now rotate 180 degrees in real-time, providing clear visual feedback on state.

120FPS Performance & Fluidity Optimization:

GPU Offloading: Shifted complex layout masks and message bubble clipping to the hardware-accelerated graphics layer. We're taxing the GPU so the CPU can focus on the AI.

Recomposition Caching: Implemented aggressive caching for date formatting and list filtering. The UI thread stays idle and liquid even when you have hundreds of sessions.

Zero-Flicker FAB: Fixed a shadow pop glitch in the FAB menu. It now settles perfectly with zero terminal-frame artifacts.

Navigation Stability (Backstack Hardening):

Router Guards: Implemented a universal destination guard in the navigation core. No more duplicate screens pushing onto the backstack.

Rigid Click Throttling: Once you tap a transition icon, input freezes until you're there. One tap, one result.

Fixed Back-Tap: Resolved the "double back-tap" bug. A single swipe now reliably takes you home.

Favorites Redesign:

Mini-Pill List: Overhauled the clunky circular avatars. Favorites are now sleek horizontal mini-capsules with integrated star icons and centered labels. It's high-density, high-class, and fits perfectly under the header island.

## v0.7.0.2: The Monster Session
This update is massive. We ripped out the engine’s guts, standardized the feel, and finally made the internals as clean as the UI.

Haptic Engine Synchronization: Every button, toggle, and slider now gives a crisp "VIRTUAL_KEY" haptic impact.

Engine Stabilization: Enforced a one-media-type rule (Image OR Audio) and reverted context buffer to 4,096 tokens to prevent GPU/RAM meltdowns.

Structural Modularization: Any file over 500 lines was decomposed into logical modules.
