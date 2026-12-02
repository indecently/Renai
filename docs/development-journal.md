# Experimental Renai Development Journal

## 2026-12-02 — Add authenticated debug tooling

- **Finding:** Runtime prompt, retrieval, lock, and subsystem state needed a structured path from a connected debug app to a workstation, while release builds must remain free of debug sockets and overlays.
- **Decision:** Keep a shared bridge contract in the main source set, provide debug and release implementations in variant source sets, and connect a separate desktop companion through loopback and ADB forwarding with a per-install token.
- **Implementation:** Added structured events, lock spans, prompt and RAG diagnostics, an in-app HUD, authenticated RPC/event transports, a Kotlin/JVM CLI and local web workbench, and device-side verification and WAV-staging commands. Documented setup and the private-data/state-mutation boundaries in the [DevTools guide](../tooling/renai-devtools/README.md).
- **Validation:** Not run during this documentation and commit review. The branch includes JVM tests for bridge core behavior and the desktop client.

## 2026-12-02 — Coordinate startup with UI readiness

- **Finding:** Loading native model resources while the cold-start UI was still laying out could make the first visible screen feel stalled, and a saved model must not load before the app-lock state is known.
- **Decision:** Make startup an observable sequence that waits for the lock surface or main UI to render before model initialization and briefly stabilizes after loading.
- **Implementation:** Added `AppStartupPolicy`, startup state in `ChatViewModel`, the `AppBootLoadingScreen`, and shared capsule/motion helpers used by refreshed app surfaces. Documented the sequence in the architecture and developer guides.
- **Validation:** Not run during this documentation and commit review. The branch includes JVM tests for startup policy decisions.

## 2026-11-09 — Add a local model assessment suite

- **Finding:** Developer Options exposed live inference vitals but offered no repeatable way to check whether the loaded on-device model could follow exact instructions.
- **Decision:** Add three short, deterministic checks for arithmetic, exact JSON output, and sorting. Run them through a stateless local inference session so assessment prompts and results do not enter a chat transcript.
- **Implementation:** Added a Developer Options assessment card with per-check pass/fail state, first-response latency, and failed output. The assessment requires a loaded model, avoids starting during an active chat generation, follows the existing inference mutex order, and bounds each response by time and output length.
- **Validation:** Added pure JVM tests for strict answer matching and formatting normalization. `testDebugUnitTest assembleDebug` passed. No device model was available for live assessment quality or latency measurements.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Safely publish manual DI singletons

- **Finding:** `GemmaContainer` used double-checked lazy initialization on ordinary nullable fields. Activity, Android service, and background entry points can request the same dependency concurrently; without volatile publication, duplicate heavyweight engines or repositories could be constructed during cold startup.
- **Decision:** Keep the manual container and its existing application-scoped lifetimes, but centralize construction in a volatile-backed, synchronized singleton slot.
- **Implementation:** Replaced the container's ad hoc nullable fields with `SingletonSlot<T>` instances for inference, repository, media, voice, image, and workspace services. Added a concurrent cold-access test that asserts the factory runs once and every caller receives the same object.
- **Validation:** The concurrent construction test passed with `testDebugUnitTest`; `assembleDebug` and minified `assembleRelease` both passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Guard TTS playback ownership

- **Finding:** Cancelling a neural speech job could run its catch/finalization after a newer utterance began and set shared speaking/amplitude state to idle. Android system TTS callbacks also used reusable utterance IDs, so delayed callbacks could finish a later utterance or voice-call turn.
- **Decision:** Assign each playback a generation and require it to remain current before publishing state or handling a platform callback. Serialize start/stop transitions and use unique IDs for queued system TTS utterances.
- **Implementation:** Added `SpeechPlaybackGate`, generation-aware state updates in neural and streaming playback, unique per-playback system TTS utterance prefixes, stale callback filtering, and lazy job publication before start. Neural producer failures now reach the playback supervisor instead of escaping their coroutine; voice-call completion waits for both synthesis input and playback to finish, and an error is shown in the existing status text.
- **Validation:** Added gate ownership, invalidation, and both-ordering completion tests. `testDebugUnitTest`, `assembleDebug`, and `assembleRelease` passed. Rapid start/stop behavior on Android hardware still needs device validation.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Guard assistant generation ownership

- **Finding:** `submitPrompt` cancelled the previous assistant job, but its unconditional `finally` block could run after a newer request started, set `isGenerating` to false, and stop the foreground persistence service for that newer request.
- **Decision:** Give every request a generation ticket and serialize submission/stop transitions. A cancelled or superseded request may no longer publish terminal UI/service state.
- **Implementation:** Added `AssistantGenerationGate`, lazy job publication under the manager monitor, and a ticket check in generation finalization. `stopGeneration` invalidates the current ticket before cancellation.
- **Validation:** Added tests for current-ticket ownership and invalidation. `testDebugUnitTest` and `assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Redact sensitive assistant screen context

- **Finding:** The assistant traversed visible `AssistStructure` text without checking Android's `isAssistBlocked` marker or password input/autofill metadata, and it retained complete web URLs including query and fragment values.
- **Decision:** Treat app-declared blocked nodes, password fields, and payment-card credential fields as private. Keep the URL origin/path for context while discarding query strings and fragments that can carry search content or tokens.
- **Implementation:** Added a reusable screen privacy policy and applied it before collecting node text. Blocked/sensitive nodes exclude their entire subtree. Captured web URLs are stripped before state or inference receives them.
- **Validation:** Added tests for text/number password input types, password and credit-card autofill hints, normal text inputs, and URL query/fragment removal. `testDebugUnitTest` and `assembleDebug` passed. Android assist-structure behavior still needs device validation.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Manage system-assistant screenshot storage

- **Finding:** System-assistant screenshots used a filename outside the managed-media naming policy. Deleting a chat could not remove those files, and replacing/clearing an unused capture could leave more private screenshots in app storage. Starting a new assistant conversation also retained the prior foreground screen context.
- **Decision:** Put new screenshots through the existing managed-media persistence path and retain them only while a chat message references them. Remove unreferenced legacy screenshot files during assistant initialization, and clear captured screen context when starting a fresh assistant conversation.
- **Implementation:** Screenshot capture now encodes to a temporary cache file, atomically copies into managed media, handles overlapping captures with a generation counter, and cleans a previous capture only after checking persisted and incognito message references. Capture failures are surfaced in the assistant state. Fresh overlay sessions clear app/text/URL/screenshot context while preserving screenshots still referenced by prior messages.
- **Validation:** Added filesystem tests proving cleanup keeps referenced screenshots and unrelated files. `testDebugUnitTest` and `assembleDebug` passed. No Android device was available to exercise the system screenshot callback.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Accept shared documents in chat

- **Finding:** Users could share text, images, and WAV audio into a fresh chat, while the document picker supported local PDF, DOCX, and text extraction. Files shared from another app did not use that existing document path.
- **Decision:** Route supported document shares through the same bounded on-device reader and composer review flow as picker-selected documents.
- **Implementation:** Added share targets for PDF, DOCX, text, JSON, and XML MIME types. `prepareExternalShare` parses incoming documents on an IO dispatcher with `LocalTextDocumentReader`; successful reads become a pending document attachment, while read failures remain visible and the share is not sent automatically.
- **Validation:** Added parser tests for PDF shares, text files with stream URIs, plain text shares, and rejection of unknown binary MIME types. `testDebugUnitTest` and `assembleDebug` passed. No Android device was connected for share-sheet validation.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Restore exported conversations

- **Finding:** Conversation archives could be exported with attachments but had no restore path, leaving the archive feature one-way.
- **Decision:** Make the home FAB a discoverable entry for restoring a conversation archive. Restore each archive into a new regular chat with fresh IDs; source incognito exports stay temporary only until the user explicitly imports them, and imported chats are persistent.
- **Implementation:** Added a versioned structured transcript manifest while keeping the Markdown transcript, plus a backwards-compatible importer for earlier Markdown-only RenAI ZIP archives. ZIP extraction rejects unsafe paths, duplicate/unknown entries, missing references, oversized messages, too many entries, and more than 512 MiB expanded content. Attachments and transcripts stream to cache instead of being held as archive-sized byte arrays; attachments are copied into managed app-private media, inserted with the transcript in one Room transaction, and cleaned on failures or cancellation. Legacy transcripts have a separate 32 MiB in-memory parse limit.
- **Validation:** Added round-trip tests for messages and image/audio/document attachments, legacy archive import, path traversal rejection, missing media rejection, oversized message rejection, and a 40 MiB Markdown sidecar streamed alongside a compact structured manifest. `testDebugUnitTest` and `assembleDebug` passed. No Android device was available for end-to-end SAF and Room testing.
- **Experiments / unsuccessful attempts:** The first compile exposed JSON builder scalar type mismatches and missing primitive imports; both were corrected before tests passed.

## 2026-11-09 — Accept shared WAV audio in chat

- **Finding:** Android share targets accepted text and images, while chat already supports app-private audio attachments and local audio-capable model input. WAV recordings shared from another app had no path into that composer flow.
- **Decision:** Add narrowly supported WAV share targets and route incoming audio through the same bounded media persistence and explicit review-before-send path as images.
- **Implementation:** Recognized `audio/wav` and `audio/x-wav` shares, preserved optional captions, copied the stream into managed private media, cleaned stale-generation copies, and attached it as the composer’s pending audio. Unsupported audio MIME types remain rejected.
- **Validation:** Parser tests cover WAV aliases, captions, and rejection of MP3. `testDebugUnitTest assembleDebug` passed. No connected device was available for cross-app share-sheet testing.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Stream Workspace thoughts without rescanning output

- **Finding:** The ReAct loop rebuilt the whole response string for each token and rescanned it for thought tags, making long streamed turns perform repeated work proportional to the accumulated output.
- **Decision:** Keep one mutable response buffer and detect thought blocks incrementally, while batching trace updates so the UI still receives live thoughts without publishing every token.
- **Implementation:** Replaced repeated string concatenation with `StringBuilder` and added a streaming extractor that handles `<thought>`/`<think>` tags split across token boundaries, including incomplete closing-tag fragments.
- **Validation:** Added tests for split tags, batched updates, alternate tags, and outputs without thought blocks. `testDebugUnitTest assembleDebug` passed. No on-device latency profile was available.
- **Experiments / unsuccessful attempts:** The first partial-tag check could expose an incomplete closing tag in a live thought snapshot; the extractor now withholds trailing possible tag prefixes until the next token resolves them.

## 2026-11-09 — Report Workspace inference failures accurately

- **Finding:** The Workspace ReAct loop caught every `Throwable` and reported it as a context-budget overflow, which hid ordinary engine failures and also swallowed fatal JVM errors. Engine calls made before flow collection were outside that handler, and null/empty output could fall through to malformed-action recovery.
- **Decision:** Handle expected `Exception` failures around both engine startup and collection, rethrow coroutine cancellation, and let fatal errors propagate. Distinguish unavailable or empty inference from malformed model output.
- **Implementation:** Workspace failures now name the engine exception detail and state that already staged proposals remain reviewable. Missing and empty response flows produce explicit trace errors. Added focused message-format tests.
- **Validation:** `testDebugUnitTest assembleDebug assembleRelease` passed on the updated source. No connected device was available for an on-device engine failure check.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Throttle repeated app-lock guesses

- **Finding:** Unlock attempts had no delay, and process restarts left no record of repeated failed guesses.
- **Decision:** Persist consecutive failures and an absolute retry deadline in DataStore. Begin a delay after five failures, double it for later failures, and cap it at five minutes; reset the state after a successful unlock, password update, or disabling the lock.
- **Implementation:** Added the throttle policy and unlock result, short-circuited verification during an active delay, and exposed the remaining countdown in the existing lock-screen guidance. The keypad layout stays the same; the app-lock failure counter is not added to backups or conversation data.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No device was attached for process-restart countdown and keypad interaction checks.
- **Experiments / unsuccessful attempts:** The first compile found that public `SettingsManager` methods exposed the internal throttle policy type; narrowed those methods to module scope and reran successfully.

## 2026-11-09 — Renew the inference wake lock during long generations

- **Finding:** `ModelPersistenceService` used a ten-minute timed partial wake lock but only acquired it when generation started. A long local response could outlive that timeout while the foreground notification still reported generation in progress.
- **Decision:** Keep the acquisition bounded and renew it every eight minutes only while the service's generation status is active; continue releasing it immediately when generation ends or the service stops.
- **Implementation:** Added a main-thread renewal callback that releases and reacquires the timed lock, resets its schedule on each status update, and is removed during completion, explicit stop, and service destruction. Added a small policy test for the two-minute safety margin.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Actual Doze behavior across a long on-device generation still needs device validation.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Export portable conversation archives

- **Finding:** Individual conversations could be copied, shared as text, or saved as Markdown, but a text export left private image/audio files and attached document context out of the archive.
- **Decision:** Add an explicit ZIP export alongside the existing Markdown action. Preserve the existing chat/session screens and include only attachment files owned by Renai's private media directory.
- **Implementation:** Added `Export with Attachments` to the conversation menu. Archives contain a linked Markdown transcript, managed image/audio files, stored text-document context, and a short README. Archive paths are generated from message order, never from private absolute paths or message IDs; unowned/missing media remains labeled in the transcript. Enforced a 512 MiB uncompressed archive cap and delete a partial SAF destination if export fails.
- **Validation:** Added archive tests for valid image/audio/document inclusion, incognito labeling, path non-disclosure, rejection of external file paths, and safe filenames. `testDebugUnitTest` passed. Android document-picker and large-file behavior still need device validation.
- **Experiments / unsuccessful attempts:** The first archive test run retained the prior README phrase after the copy was tightened to describe exporter-added paths; updated the assertion and reran successfully.

## 2026-11-09 — Import and export Workspace projects

- **Finding:** Workspace projects and staged agent review proposals were stored locally with no portable backup path, so users could not move a project between RenAI installs without copying internal app data.
- **Decision:** Add a versioned JSON archive that uses Android's document picker for import/export and preserves both accepted files and unaccepted review proposals.
- **Implementation:** Added a 32 MB bounded archive codec with UTF-8 parsing, project/file limits, relative-path validation, duplicate-path rejection, and a stable format/version marker. Imported projects and files receive new IDs. Storage writes project files and pending proposals under one mutex and only adds the project to the index after both are saved; failed imports clean up the new directory. Added Import Project and Export Current Project actions to the existing project menu without changing the Workspace navigation layout.
- **Validation:** Added codec round-trip, traversal/duplicate-path, proposal-preservation, and storage import/re-key tests. `testDebugUnitTest assembleDebug` passed. No connected device was available for Android document-picker interaction checks.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Keep workspace editor saves tied to their project

- **Finding:** An editor save looked up the current file list after dispatching to I/O. A quick project switch could replace that list before the save ran, causing the saved file to be missed or associated with stale editor state.
- **Decision:** Capture a file snapshot synchronously and only update files whose project ID matches the active project. Clear the prior project's file selection immediately when switching so its editor cannot be mistaken for the new project.
- **Implementation:** Added a project-aware immutable snapshot update helper, moved editor-state publication before asynchronous persistence, and suppresses stale save errors after a later project switch.
- **Validation:** Added a unit test that verifies file updates stay scoped to the matching project. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Serialize voice microphone restarts

- **Finding:** Ending a voice turn set a shared `micRunning` flag to false, then a following turn could set it true before the old `AudioRecord.read` returned. Both the old and new audio threads could then continue capture.
- **Decision:** Stop the active recorder to unblock its read and wait for the previous capture thread to terminate before opening another microphone loop. If shutdown does not finish within one second, surface the existing microphone retry state instead of overlapping capture.
- **Implementation:** `VoiceSttEngine` now retains the active `AudioRecord`, interrupts it during stop, joins the previous capture thread off the main dispatcher, and checks the stop flag again after recorder construction to close the start/stop race.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No connected device was available to exercise Android `AudioRecord.stop()` behavior under repeated turn restarts.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Confirm bulk chat deletion

- **Finding:** Deleting one chat required confirmation, but the selection toolbar permanently deleted every selected conversation immediately.
- **Decision:** Require an explicit confirmation before the bulk action, consistent with the existing single-chat delete dialog.
- **Implementation:** Added a Material 3 confirmation dialog that shows the number of selected chats and warns that their attachments will also be removed. Cancel keeps the selection intact; confirm removes the selected chats and exits selection mode.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No device was attached for visual dialog validation.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Copy chat transcripts atomically

- **Finding:** Chat duplication inserted the new session and then each message separately. Deleting the source during that window could make media cleanup see a partial duplicate and remove attachment files that later copied messages still referenced.
- **Decision:** Use the repository's existing transaction-backed session-plus-messages insert for regular duplicates and publish incognito message references before the suspending session-row insert.
- **Implementation:** Replaced the per-message duplicate inserts with `insertSessionWithMessages`, preserving the existing copied IDs, timestamps, persona, attachments, and digest rebase flow. Incognito insertion now rolls back its volatile message entry if the session-row insert fails, while ensuring shared attachment paths are visible to concurrent media cleanup.
- **Validation:** `testDebugUnitTest assembleDebug` passed. The transaction path uses the existing Room `@Transaction` DAO method; no connected device was available for concurrent delete/duplicate stress testing.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Recover from denied voice microphone permission

- **Finding:** The voice-call screen explained that microphone permission was required, but after denial the user had no in-screen action to retry or open Android app settings.
- **Decision:** Keep the call layout and add a small action beside the existing permission guidance. Retry the system prompt when rationale is available; otherwise open this app's permission settings.
- **Implementation:** Added a permission recovery text action with the existing screen's haptic feedback and color treatment. Granting permission still triggers the existing call-start lifecycle.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Permission denial, permanent denial, and returning from Settings need device validation.
- **Experiments / unsuccessful attempts:** The first compile missed the Accompanist `shouldShowRationale` extension import; added the import and reran the full build successfully.

## 2026-11-09 — Bound voice-note recording and recover microphone read errors

- **Finding:** Audio recording had no duration or byte cap. Negative `AudioRecord.read` results were ignored, which could spin in a tight loop while the UI continued to show an active recording.
- **Decision:** Limit a voice note to ten minutes of 16 kHz mono PCM, truncate the final read exactly at the cap, and stop/finalize on capture errors while preserving any usable partial audio.
- **Implementation:** Added a shared recording-limit policy, error handling for negative capture reads, and a callback into ChatViewModel to stop the UI recording state and expose a retry/send message. The WAV header is finalized before the partial note becomes available. The microphone action now exposes its start/stop behavior and ten-minute limit to accessibility services.
- **Validation:** Added boundary tests for the ten-minute byte limit and partial buffer truncation. Full `testDebugUnitTest assembleDebug` passed. Microphone and driver error handling needs device testing; no Android device is connected.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Hide protected task previews while away

- **Finding:** Background relock protects the next app frame, but Android may capture a task preview as the activity pauses, before the 30-second timeout expires.
- **Decision:** Suppress screenshots only while the lock-enabled activity is paused, preserving ordinary screenshots while the user is in the app.
- **Implementation:** MainActivity applies `FLAG_SECURE` on pause when App Screen Lock is enabled and clears it on resume. The existing Security helper now explains that task previews are hidden.
- **Validation:** Full `testDebugUnitTest assembleDebug` passed. No device was available to inspect the Recents thumbnail behavior.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Wait for persisted app-lock state on cold start

- **Finding:** The root activity collected `appLockEnabled` with an initial value of `false`. If the persisted value was `true`, Compose could briefly render chats before DataStore delivered the real setting.
- **Decision:** Fail closed while the lock preference is unresolved, then use the existing locked/unlocked screen transition as soon as the persisted value arrives.
- **Implementation:** Changed the root collection to nullable and withheld app navigation/content until the setting resolves. The existing theme background remains visible during the short read.
- **Validation:** `testDebugUnitTest assembleDebug` passed. The cold-start timing requires on-device validation; no Android device is connected.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Relock after background inactivity

- **Finding:** App Screen Lock started locked for a new activity process but did not relock when the user left the app and returned to the still-running activity.
- **Decision:** Add a 30-second background grace period. Brief app switches remain uninterrupted; longer background periods require the existing passcode again. Transient assistant sessions are closed on relock so they cannot bypass the lock state.
- **Implementation:** MainActivity tracks background time with monotonic elapsed realtime, schedules relock while stopped, and checks the timeout again on resume. The Security setting explains the timeout and reiterates that the passcode does not encrypt database files.
- **Validation:** Added deterministic policy tests for the grace-period boundary and invalid elapsed-time ordering. Full `testDebugUnitTest assembleDebug` passed. No device was available to verify task-switching behavior.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Bound web browsing caches

- **Finding:** Web search and page Markdown caches had TTL checks but retained expired entries indefinitely, and the search cache key ignored `maxResults`, allowing a cached short result list to answer a later request for more results.
- **Decision:** Keep the existing five- and ten-minute freshness windows, cap each cache at 64 entries with LRU eviction, and distinguish searches by both normalized query and result count.
- **Implementation:** Added a small synchronized TTL/LRU cache and applied it to page and search results. Page cache keys retain both URL and token budget.
- **Validation:** Added deterministic tests for capacity eviction, TTL expiration, replacement behavior, and an intercepted HTTP search proving different result limits get separate results while identical requests still hit cache. Full `testDebugUnitTest assembleDebug` passed without network access.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Share text, links, and images into a fresh chat

- **Finding:** Android content sharing previously had no incoming path, so text snippets, URLs, and images from other apps could not be handed to Renai for local review and analysis.
- **Decision:** Add Android `ACTION_SEND` support for plain text and one image. Open a fresh regular chat, prefill the composer and attachment tray, and require the user to review and send. Preserve existing lock-screen and onboarding behavior.
- **Implementation:** Registered text and image share targets, bounded shared text to 16,000 characters, and added a targeted ViewModel handoff so session initialization cannot clear an incoming image. Shared images are copied immediately into the existing app-private media store, which enforces the 256 MiB stream limit. If image copying fails, text remains available and the existing chat error surface explains the problem.
- **Validation:** Added parser tests for subject/body handling, image captions, unsupported or empty payloads, and truncation boundaries. `testDebugUnitTest assembleDebug` passed. No connected Android device was available for an end-to-end share-sheet test.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Serialize local image generation history updates

- **Finding:** Image generation and history deletion could concurrently rewrite the same JSON index. A generation finishing after a deletion could restore a deleted entry, while overlapping native generation calls could compete for model resources.
- **Decision:** Serialize history index mutations and reject overlapping generation requests at the local generator boundary, while retaining the existing UI busy-state checks.
- **Implementation:** Added a generation mutex and a history mutex around generated-image index writes, in-memory history updates, retention cleanup, and deletion. A second in-flight generation now fails with a clear busy error rather than opening another MediaPipe generator.
- **Validation:** Full `testDebugUnitTest assembleDebug` passed. No device with the 2.1 GB local model was available to run concurrent generation on-device.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Protect local image model lifecycle

- **Finding:** Model installation and removal could race over the same files. Removal could also begin after a generation request acquired the native model but before its StateFlow busy flag was visible.
- **Decision:** Serialize install and removal, then make removal acquire the generation lock after the model lifecycle lock. Generation continues to use a non-blocking lock so duplicate requests fail clearly.
- **Implementation:** Added a model-operation mutex around install and removal. Removal follows the documented lock order, waits for an active generation to release the model, and rechecks task state before deleting installed or partial model files.
- **Validation:** Full `testDebugUnitTest assembleDebug` passed. There was no installed 2.1 GB model or connected device available for lifecycle stress testing.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Attach text-based PDFs to local chat

- **Finding:** The existing local document path handled text, HTML, and DOCX, but users could not attach text-based PDF manuals or reports for on-device analysis.
- **Decision:** Add PDF parsing to the current attachment flow and keep the original chat UI intact. Bound PDF file size, page count, parser memory/scratch storage, and extracted output so parsing cannot introduce unbounded memory or prompt growth. Report scanned PDFs clearly instead of attaching empty content.
- **Implementation:** Added PDFBox Android and initialized its resources once from the application context. The reader extracts PDF text locally into the existing untrusted-document prompt path, caps the output at 128 KB, and limits parser buffering to 8 MB in memory and 64 MB total in the app cache. The document picker now includes `application/pdf`.
- **Validation:** Added tests for PDF dispatch, input-size rejection, empty-text feedback, and bounded extraction output, plus an Android instrumentation test that creates and extracts a small PDF. Unit tests and debug/release builds passed. No Android device was attached to run the instrumentation test.
- **Experiments / unsuccessful attempts:** The first release minification failed because PDFBox Android references its optional JPX decoder. Confirmed the library documents JPX decoding as optional and added the generated R8 warning rule; text extraction does not depend on JPX image decoding.

## 2026-11-09 — Bound imported chat attachment storage

- **Finding:** Image and audio attachments from content providers were streamed into permanent app storage without a byte limit. A very large or unbounded provider stream could consume excessive device storage before the send failed.
- **Decision:** Cap each imported media attachment at 256 MiB while copying. Enforce the limit on streamed bytes so providers without a reliable size estimate are covered too.
- **Implementation:** The media copier now stops before writing bytes beyond the limit, removes the incomplete temporary file, and returns a specific size-limit error through the existing chat send-error path. Successfully copied files remain atomically promoted as before.
- **Validation:** Added a test for an over-limit stream and cleanup; `testDebugUnitTest assembleDebug` passed. No device/provider runtime test was available.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Cancel neural voice model downloads

- **Finding:** Neural voice downloads exposed progress in Settings but offered no cancel control. The synchronous OkHttp call had no explicit cancellation path, so the user could not stop an in-progress transfer from the UI.
- **Decision:** Add a cancel action to the existing progress row. Cancel the active OkHttp call, propagate cancellation through the download job, and retain validator-backed partial files so a later retry can resume safely.
- **Implementation:** The TTS model manager tracks and cancels its active bundle call, checks cancellation between assets and range requests, restores the installed/not-installed status on cancellation, and rethrows coroutine cancellation instead of reporting a download error. A shared mutex serializes bundle transfers with on-demand voice embedding downloads so they cannot race over the same partial files. The ViewModel prevents duplicate bundle downloads.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No live network interruption or Android device test was available.
- **Experiments / unsuccessful attempts:** Review found that the first implementation shared the cancellation flag with on-demand voice embedding downloads. Scoped the cancel signal to bundle transfers and serialized both download paths before checkpointing.

## 2026-11-09 — Retrieval context scaling

- **Finding:** `ExtendedContextBudget.forTokenCapacity` stopped increasing allowances at 4,096 tokens. Engines with larger context windows therefore received the same LTM, episodic, and workspace retrieval limits as 4K engines.
- **Decision:** Keep the existing 2K–4K budgets intact and scale LTM facts, episodic exchanges, workspace result count, and formatted workspace characters above 4K. Cap all allowances so large windows do not create unbounded retrieval work or prompt growth. Voice workspace context scales more conservatively than text chat.
- **Implementation:** Added capacity tiers above 4K in `ExtendedContextBudget` and tests for 8K scaling and 16K caps.
- **Validation:** Targeted context-budget tests and the full `testDebugUnitTest` suite passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Trustworthy truncated workspace excerpts

- **Finding:** When formatted workspace context exceeded its character cap, the formatter cut the serialized section at an arbitrary character. This could split a source line and retain a header that claimed the original full line range.
- **Decision:** Preserve whole code lines and update the displayed end line to match the excerpt. Include an explicit omitted-line marker and never exceed the requested character cap.
- **Implementation:** Added a line-aware excerpt formatter and a regression test covering line boundaries, line-range metadata, and the output cap.
- **Validation:** Targeted `WorkspaceRagPipelineTest`, full `testDebugUnitTest`, and `assembleDebug` passed. Gradle emitted an Android SDK package-location warning for the local `android-37` directory, but it did not block the build.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Voice calls use reconciled long-term facts

- **Finding:** Voice turns ranked only the session's legacy memory text, while text chat ranked active, reconciled `LtmFactEntity` rows and recorded fact access for memory lifecycle tracking.
- **Decision:** Bring voice retrieval onto the same active-fact path, preserving legacy text retrieval as a fallback for sessions without fact rows.
- **Implementation:** Voice turns now load active facts, rank them against the utterance using the current context allowance, record the selected fact accesses, and format them through the existing tagged-line representation.
- **Validation:** Full `testDebugUnitTest` and `assembleDebug` passed. `adb devices -l` found no connected device, so voice behavior was not device-tested.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Capacity-aware transcript scans

- **Finding:** Text-history seeding and episodic recall searched fixed windows of 60 and 80 messages. Larger engines could retrieve more context but could not consider older turns beyond those fixed candidate windows.
- **Decision:** Increase transcript scan depth by one candidate message per 64 additional context tokens above 4K, preserving the existing lower-capacity windows and limiting scans to 512 messages.
- **Implementation:** Added a bounded scan-limit policy and applied it to cold history seeding plus episodic recall in both text and voice turns.
- **Validation:** Full `testDebugUnitTest` and `assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Larger episodic excerpts on larger engines

- **Finding:** Episodic recall candidate depth now grows with model capacity, but each user/assistant excerpt still used a fixed 360-character combined limit, clipping long prior exchanges before ranking.
- **Decision:** Scale the excerpt limit above 4K while preserving the 360-character baseline and capping excerpts at 1,024 characters per exchange.
- **Implementation:** Added `episodicMaxSnippetChars` to the shared context budget and applied it to main-chat and voice recall. Added budget and long-exchange regression tests.
- **Validation:** Full `testDebugUnitTest` and `assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Broader workspace query intent

- **Finding:** Main chat and voice used different keyword lists to decide whether to attach workspace context. Both could miss relevant engineering questions unless the user said `code`, `file`, `project`, or named a source file.
- **Decision:** Centralize the decision and recognize common engineering topics, project references, and active file names, while skipping short turns and unrelated everyday questions.
- **Implementation:** Added `WorkspaceContextQueryPolicy`, wired both chat paths through it, and added positive/negative intent tests.
- **Validation:** `testDebugUnitTest assembleDebug` passed for the full JVM test suite and debug APK.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Android assistant context alignment

- **Finding:** The system assistant overlay used fixed LTM/episodic counts, scanned only 40 messages, seeded at most eight 280-character history lines, and omitted the session continuity digest.
- **Decision:** Reuse the same capacity-aware retrieval and transcript policies as chat/voice, and include the digest in the assistant's static prompt so digest changes invalidate its warm seed consistently.
- **Implementation:** Assistant retrieval now scales fact count, episodic count/snippet size, and transcript scan depth with model capacity. Cold seeding uses the token-estimated history window instead of fixed line truncation and incorporates the conversation digest.
- **Validation:** `testDebugUnitTest assembleDebug` passed for the full JVM test suite and debug APK.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Coding-agent context scaling and prompt cap enforcement

- **Finding:** Coding-agent prompts capped at 6,600 characters and two 900-character RAG chunks regardless of model capacity. The turn-history builder could exceed its configured cap when a single observation did not fit. Review also showed that scaling characters alone did not guarantee the actual engine-token budget.
- **Decision:** Scale overall prompt and retrieved chunk allowances above 4K, then enforce the runtime token estimate within the 82% context ceiling and reserve generation capacity according to the active engine. Retain the 3,200-character active-file cap and 1,800-character tool-observation cap.
- **Implementation:** Added `AgentContextBudget`; retrieval and prompt construction use it. Prompt assembly now fits the engine token estimator, drops older observations first, and preserves the user task when trimming oversized context. GGUF reserves the output limit used by stateless generation; LiteRT uses the shared 35% generation reserve. Shared `CodeChunk.toPromptSection(maxChars)` preserves whole source lines and accurate line ranges for agent RAG excerpts. List-file, read-file, and semantic-search observations are capped at 1,800 characters.
- **Validation:** Targeted `AgentContextBudgetTest` and `WorkspaceRagPipelineTest` passed; full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** Character-only prompt scaling was insufficient as a context guarantee; replaced it with runtime token-estimate enforcement.

## 2026-11-09 — Capacity-scaled workspace parent context

- **Finding:** Workspace RAG increased result count for larger engines, but every selected code match still expanded to at most 55 source lines. Larger retrieval allowances could therefore omit the rest of a useful declaration or nearby implementation context before formatting.
- **Decision:** Scale the RAG parent expansion span from 55 lines at or below 4K up to 180 lines, based on available engine capacity, across chat, voice, and coding-agent retrieval. Keep existing formatted-character and prompt-token caps to bound actual injected context.
- **Implementation:** Added parent-span allowances to the shared chat/voice and coding-agent context budgets and pass them into workspace retrieval. Parent-expanded overlaps use the configured span when merging.
- **Validation:** Added a regression test showing 4K retrieval stays within 55 lines while a 16K allowance expands to 103 lines. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Match-centered workspace excerpts

- **Finding:** The global workspace character cap could truncate an expanded result from the top. When the original lexical/semantic hit was near the end of the chunk, the model could receive surrounding code but lose the matched lines.
- **Decision:** Carry the original matched line range through parent expansion and overlapping-chunk merging. When a result must be clipped, preserve that range first, then spend remaining characters on nearby source lines; report both omitted sides and the actual displayed line range.
- **Implementation:** Added optional match-line metadata to `CodeChunk`, propagate it through expansion/merge, and make bounded code excerpts center on the match. Existing non-expanded excerpts keep their prior leading-line behavior.
- **Validation:** Added regression coverage for retaining a tail-positioned seven-line match, accurate excerpt headers, and match-range preservation after merging. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** A 260-character fixture could not contain the full seven-line match plus both omission markers and header. Increased the fixture allowance to 330 characters so the regression exercises the intended case where the match range fits.

## 2026-11-09 — Unified turn-level context budgeting

- **Finding:** LTM, episodic, workspace, and web retrieval each had independent limits. Their combined user-turn prompt could exceed the remaining input space after the static prompt and generation reserve. Cold seeding would then drop transcript history to zero without making the current turn fit; the Android assistant also reused warm KV state without checking projected headroom.
- **Decision:** Budget the assembled turn with the active engine's token estimator. Preserve the user message, then include web and workspace evidence, ranked LTM facts, and episodic recall in that order while each whole context item fits. For cold starts, share remaining input space between the active turn and transcript history; for warm turns, cap against remaining KV headroom and reseed when needed.
- **Implementation:** Added token-aware context selection to `PromptArchitect`, shared input/generation budget calculations to `ConversationBudgetPolicy`, and reused the exact fitted prompt for generation in chat and voice. The Android assistant now applies the same fit and checks warm-context headroom before deciding whether to reseed. GGUF reserves the output allowance used by the conversation reset path; LiteRT retains its 35% reserve.
- **Validation:** Added context-priority and budget-policy tests. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Exact lexical hit lines in workspace RAG

- **Finding:** Match-centered clipping still used the whole 25-line child chunk as its relevance range. A query hit near a chunk edge could therefore be excluded by later excerpt clipping.
- **Decision:** Track the highest-overlap query-token line in each retrieved chunk and carry that line through parent expansion and chunk merging. Dense-only matches retain their broader child range when no lexical line is available.
- **Implementation:** Workspace retrieval now marks the source line with the strongest overlap against the query's identifier-aware tokens before sparse/dense ranking and expansion. Also simplified verified-embedder access to remove an always-true-condition compiler warning.
- **Validation:** Added an end-to-end lexical retrieval regression proving the exact `validateRequestPayload` declaration line survives bounded excerpting. Full `testDebugUnitTest assembleDebug` passed without Kotlin compiler warnings.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Partial workspace RAG packing under turn budgets

- **Finding:** The shared turn budget treated the serialized workspace context as one block. If its full text exceeded the remaining token allowance, it discarded every code result even when a smaller line-safe excerpt would fit.
- **Decision:** Pack ranked `CodeChunk` results individually under the same engine token estimator. Include complete chunks first, then use remaining space for a match-centered, line-safe excerpt with an accurate header; preserve retrieval order.
- **Implementation:** `PromptArchitect` now accepts workspace chunks and incrementally adds complete or clipped sections while checking the entire turn prompt. Chat and voice pass retrieved chunks alongside their existing formatted context; assistant screen context remains a text block.
- **Validation:** Added a regression showing a matched source line is retained in a partial workspace excerpt while the full chunk exceeds the token budget. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Capacity-scaled Android assistant screen context

- **Finding:** AssistStructure extraction stopped at 1,800 characters and prompt assembly clipped the summary again to 1,600, independent of the active model's context capacity.
- **Decision:** Retain at most 6,000 characters at capture time so screen data captured before model readiness can still be used later. Scale the assistant's prompt allowance from 1,600 characters through 6,000 based on engine capacity; the unified turn token budget remains the final limit.
- **Implementation:** Added `assistantScreenContextMaxChars` to the shared context budget, increased the extraction hard cap to 6,000, and apply the capacity-derived allowance when constructing the assistant's foreground-screen context block.
- **Validation:** Added budget assertions at low, 8K, 16K, and capped capacities. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Capacity-aware long-term memory pool

- **Finding:** Per-turn RAG could retrieve up to 20 semantic facts on large-context models, but each session retained at most 28 active facts. Background consolidation also sent the entire memory pool and recent transcript to a temporary inference prompt without a runtime token cap.
- **Decision:** Keep a bounded pool of 64 active facts, use hybrid ranking against the recent conversation to select consolidation candidates, and pack recent transcript text plus whole ranked facts under the current engine's input budget. Preserve memory operations as deltas so unchanged facts remain active without being echoed back by the model.
- **Implementation:** Raised the active fact cap to 64; selected up to twice the active RAG fact allowance for consolidation; added runtime-token-budgeted initial extraction and reconciliation prompts; changed prompt instructions to avoid replaying unchanged facts.
- **Validation:** Added coverage for the 64-fact active cap with overflow archival and for prompt fitting with a retained recent suffix and ranked memory facts. `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Relevance filtering for small workspace RAG sets

- **Finding:** `retrieveExtendedContext` returned every workspace chunk directly whenever the candidate count was less than or equal to `topK`. Small projects therefore injected unrelated code for arbitrary queries and bypassed sparse/dense indexing on that path.
- **Decision:** Run small candidate sets through the same retrieval and relevance filtering as larger projects so only query-supported chunks are returned and cache/index synchronization remains consistent.
- **Implementation:** Removed the small-set early return; the standard sparse/dense ranking, fusion, and optional parent expansion now handle all candidate counts.
- **Validation:** Added a regression test showing an unrelated query returns no chunks from a one-file workspace. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Large-project workspace index cleanup

- **Finding:** Workspace RAG removed stale persisted chunks with one `NOT IN` query containing every active chunk key. Large projects can exceed SQLite's bound-variable limit; the exception was swallowed, leaving old FTS/vector rows behind.
- **Decision:** Compute stale chunk keys from the project's loaded index and delete them in small bounded batches.
- **Implementation:** Replaced the unbounded `NOT IN` DAO query with key-based deletion and 400-key batches. The normal upsert and stale-row cleanup path now scales beyond SQLite's per-statement parameter limit.
- **Validation:** Added a 1,500-key regression covering active-key exclusion and the 400-key maximum. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Lightweight workspace vector-cache reads

- **Finding:** Every RAG retrieval read full cached chunk entities from Room, including source text that was already present in the workspace snapshot. Large projects therefore duplicated code text in memory just to access keys and embeddings.
- **Decision:** Query only the chunk key and embedding BLOB required by cache validation, dense ranking, and stale-key cleanup.
- **Implementation:** Added a Room projection for workspace vector-cache rows and switched the retrieval synchronization path to use it. The projection decodes vectors with the same little-endian format as stored chunks.
- **Validation:** Added a vector round-trip assertion for the projection. KSP/Room compilation, full `testDebugUnitTest`, and `assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Source-stable workspace embedding identities

- **Finding:** Workspace chunk cache keys included start/end line numbers even though the embedding input is file path, header hint, and chunk text. Adding lines before unchanged code invalidated its cached vector and forced redundant embedding work.
- **Decision:** Key vectors by the actual embedding content and keep repeated identical chunks distinct with a per-fingerprint occurrence index. Keep line numbers as mutable index metadata.
- **Implementation:** Added deterministic content-based chunk keys and update persisted line ranges when a chunk shifts. Line-range refreshes preserve existing vectors even when semantic embedding is unavailable.
- **Validation:** Added regression coverage for line-shift stability and duplicate-chunk identity. Full `testDebugUnitTest assembleDebug` passed after fixing vector preservation in the metadata-only path.
- **Experiments / unsuccessful attempts:** The first metadata-refresh draft would have replaced a cached vector with an empty BLOB when dense retrieval was unavailable; changed it to carry forward the stored vector.

## 2026-11-09 — Reuse preexisting vectors during cache-key transition

- **Finding:** Switching to content-stable keys would otherwise rebuild every old vector once, even for chunks whose source and line range had not changed.
- **Decision:** During the key transition, look up each chunk by its previous line-based key as a fallback and promote a matching cached vector to the new stable key.
- **Implementation:** `WorkspaceChunkIndex` now retains a legacy-key alias for each stable key. Cache sync reuses the old vector, upserts the new identity, then removes the old row through the bounded stale-key cleanup. Changed line ranges still receive current metadata.
- **Validation:** Extended the identity test to verify stable keys survive shifts while legacy keys change. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Conversationally grounded retrieval queries

- **Finding:** LTM and episodic retrieval ranked only the current user text. Short follow-ups such as "What about that?" lost their referent and could not retrieve facts or past exchanges connected to the immediately preceding turn.
- **Decision:** Build a retrieval-only query from the current text plus the two most recent non-current messages, with each history snippet capped at 180 characters. Keep the actual user prompt and workspace intent gate unchanged.
- **Implementation:** Added `ContextualRetrievalQuery` and applied it to LTM and episodic ranking in main chat, voice calls, and the Android assistant. The same recent-message scan is reused for episodic construction.
- **Validation:** Added a regression confirming a short follow-up includes its immediate Room/FTS5 exchange, excludes older unrelated history, and retains the current query first. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** The first full compile found a missing import in `AssistantInferenceManager`; added it and reran the complete build successfully.

## 2026-11-09 — Workspace retrieval for contextual follow-ups

- **Finding:** Recent-exchange context now improves LTM and episodic ranking, but workspace retrieval still checked only the current utterance. A follow-up like "What about that?" could resolve for memory search yet miss the active project's source context.
- **Decision:** Reuse workspace intent from the retrieval query only when the current message has a short anaphoric or continuation form. Keep unrelated turns from inheriting workspace intent.
- **Implementation:** Added `shouldRetrieveForTurn` to the workspace query policy and pass contextual retrieval text into workspace search in chat and voice paths when the gate allows it.
- **Validation:** Added positive follow-up and negative unrelated-weather cases. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Balanced coding-agent semantic-search observations

- **Finding:** Workspace semantic search concatenated whole retrieved chunks, after which the ReAct loop truncated the observation at 1,800 characters. A long first result could consume the whole observation and hide other retrieved matches.
- **Decision:** Allocate the existing observation budget across ranked results and use each chunk's match-centered excerpt formatter to clip oversized results around their strongest match.
- **Implementation:** `WorkspaceToolExecutor` now packs excerpts per result within the observation limit. `AgentLoopOrchestrator` passes the context budget's observation cap into the executor so the existing prompt invariant remains the source of truth.
- **Validation:** Added a regression with one oversized and two smaller matching files; it verifies the observation stays within 1,800 characters and carries multiple file results. Full `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Optional packaging for the unverified embedding model

- **Finding:** The release APK was 277.4 MiB. Its 170.83 MiB EmbeddingGemma asset was not usable for verified dense retrieval because the checked-in TFLite lacks the SentencePiece tokenizer metadata; retrieval already falls back to lexical BM25/FTS.
- **Decision:** Exclude the unverified model from default APKs and retain a Gradle property to include it for experiments. When the asset is absent, initialize retrieval directly in lexical mode without trying NPU/GPU/CPU delegates or mapping the model.
- **Implementation:** Moved the model into an opt-in asset source set enabled by `-PincludeExperimentalEmbeddingModel=true`; updated `EmbeddingInference` availability detection and retrieval-mode description; documented the build option.
- **Validation:** `testDebugUnitTest assembleDebug` passed. The opt-in debug APK contains the model; the default release APK does not. `assembleRelease` passed and produced a 106.57 MiB unsigned APK, 170.83 MiB smaller than the earlier release. No Android device was connected for runtime validation.
- **Experiments / unsuccessful attempts:** The Android asset source-set API did not support the attempted `exclude` DSL; moved the model into a conditional source directory instead. A previous test still expected the model under `src/main/assets`; updated it to verify the opt-in location and default omission.

## 2026-11-09 — Deeper declaration recovery in workspace RAG

- **Finding:** Parent expansion searched at most 15 lines above a retrieved code window. When a query matched the middle of a long function, the expanded context omitted the declaration even when the active engine span could include it.
- **Decision:** Search backward only within the configured context span, and clamp the start so the complete matched child remains inside that span.
- **Implementation:** `expandAndMergeParentContexts` now uses `maxSpanLines` for declaration lookup and preserves the child window when applying the maximum span. Added regression coverage for a declaration 45 lines before the matched window.
- **Validation:** `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Preserve oversized retrieved child windows

- **Finding:** A caller can request a parent span smaller than a retrieved child window. Clamping the parent to that smaller value can create an invalid slice or drop the match itself.
- **Decision:** Treat the child window as the minimum span; apply the configured maximum to parent context around it.
- **Implementation:** Parent expansion now normalizes negative margins, clamps source ranges, and never shrinks a child window to satisfy the parent-span cap. Added regression coverage with a 26-line child and a 10-line requested span.
- **Validation:** `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Typo-tolerant workspace code search

- **Finding:** Workspace lexical BM25 required exact token matches, so a small typo in a symbol name could produce no in-memory sparse candidate when dense embeddings were unavailable.
- **Decision:** Add a conservative character-trigram fallback for longer query terms while keeping exact/stem matches dominant and limiting fuzzy influence.
- **Implementation:** Workspace BM25 now uses camel/snake tokens with light suffix stemming and awards a low-weight fuzzy match only for query terms of at least five characters with trigram Jaccard similarity of 0.34 or higher. Added a typo regression for `authentcate` against `authenticateRequest`.
- **Validation:** `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Resumable Hugging Face model downloads

- **Finding:** Model download attempts deleted their `.download` file before every request, so an interrupted large model transfer restarted from byte zero. The client also removed partial data after network errors and replaced an existing model with a delete-then-copy sequence.
- **Decision:** Resume only when an ETag validator is available; use HTTP Range with If-Range, validate the server's Content-Range, retain incomplete data, and promote completed downloads with an atomic move when supported.
- **Implementation:** Added persistent partial-file and ETag handling, exact final-size checks, coroutine cancellation propagation, progress accounting across resumed bytes, and safe replacement. Invalid or inconsistent range responses are rejected. Added unit coverage for full-response restart, valid/invalid ranges, and unknown totals.
- **Validation:** `testDebugUnitTest assembleDebug` passed. The protocol planner has unit coverage; live Hugging Face transfer behavior was not exercised in this environment.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Recover voice UI from microphone capture failures

- **Finding:** AudioRecord initialization failures left the assistant UI in a listening state. Negative `AudioRecord.read` results were treated like empty frames, allowing the urgent-priority capture thread to spin while the call remained stuck.
- **Decision:** Distinguish data, transient zero reads, and fatal read errors. Stop and clean up capture/recognition on failure, report a user-facing error, and let the existing voice orb retry.
- **Implementation:** Added bounded retry delay for zero-length reads; fatal initialization/read failures now stop capture and close the recognizer pipe. Voice calls show a retryable microphone error state, and the assistant overlay reports the same failure instead of appearing to listen forever.
- **Validation:** Added unit coverage for read-result classification. `testDebugUnitTest assembleDebug` passed. No device was connected for microphone runtime validation.
- **Experiments / unsuccessful attempts:** The first test draft referenced a companion-nested enum in a way Kotlin's test source could not resolve; moved the classification enum to package scope and reran the full validation successfully.

## 2026-11-09 — Full conversation export and sharing

- **Finding:** Session management offered clipboard copying but silently limited it to the newest 1,000 messages, and there was no share/export path for conversations.
- **Decision:** Add an explicit Markdown-style share action to the existing session menu, load the full session history (including volatile incognito messages), and omit private media URIs from shared text.
- **Implementation:** Added an all-messages repository read, corrected Copy All Text to include the whole conversation, and added a Share Conversation action through Android's Sharesheet. Exports include role/timestamp headings, attachment placeholders, and a clear incognito-session label.
- **Validation:** Added formatter tests for chronology, attachment path redaction, and incognito labeling. `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Transactional chat media persistence and complete duplication

- **Finding:** When a content provider returned no stream, `persistMedia` still saved a path for a file that was never created. Failed copies could also leave partial files. Chat duplication silently omitted messages older than the latest 1,000.
- **Decision:** Publish app-owned media only after a complete, nonempty copy; constrain per-message deletion to direct children of the app media directory; use one all-messages repository path for user-requested copy, export, and duplication.
- **Implementation:** Media persistence now detects MIME-based extensions, copies through a synced temporary file, atomically promotes it, and cleans partials. Orphan cleanup also removes interrupted-copy temp files. `deleteMedia` verifies ownership against the application media root. Session duplication now includes all persisted or volatile messages.
- **Validation:** Added tests for successful atomic copy, missing streams, simulated mid-copy failure, and extension traversal. `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** The first test draft used a Kotlin `createTempDirectory` helper unavailable in this test source and relied on `assertNotNull` for smart-casting; switched to `java.nio.file.Files.createTempDirectory` and explicit `requireNotNull`, then reran validation.

## 2026-11-09 — Durable review-first coding-agent proposals

- **Finding:** Workspace agent edits, new files, and proposed deletions existed only in `ChatViewModel` state. Closing the app or process death discarded pending review work, even though the workspace requires users to approve each change.
- **Decision:** Persist staged proposals separately from project files and reconstruct the existing review state when a project is reopened. Keep file writes and proposal clearing ordered so interruption during acceptance safely restores remaining review work without reapplying an already accepted change.
- **Implementation:** Added atomic per-project `agent-proposals.json` persistence, restoration for edits/new files/deletes, stale-proposal cleanup, persistence error reporting, and file-first acceptance/deletion ordering. The workspace UI and accept/discard flow remain unchanged.
- **Validation:** Added storage round-trip, clearing, malformed-file reporting, and restoration regressions for pending edits, new files, deletes, stale deletes, and already-applied edits. `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Quiet cancellation for workspace inference

- **Finding:** The ReAct loop caught `CancellationException` as a generic inference failure, reported a misleading context-budget error, and could emit output after the user pressed Stop.
- **Decision:** Let coroutine cancellation propagate through the inference collector so the existing workspace job cleanup handles it as a normal stop.
- **Implementation:** Added an explicit cancellation catch before the generic throwable handler.
- **Validation:** `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Preserve continuity digest boundaries in chat copies

- **Finding:** Duplicating a chat copied its continuity digest cursor unchanged even though every copied message received a new ID. The old watermark could point to no copied message and cause future compaction to repeat or skip turns.
- **Decision:** Rebind the digest watermark to the copied message at the same chronological boundary. Preserve ordering for messages that shared a millisecond timestamp by making copied timestamps strictly increasing in transcript order.
- **Implementation:** Added a digest rebasing helper, reset inherited digest metadata before creating the copied session, and save the digest against its corresponding copied message. This preserves the same context through both regular and incognito repository paths.
- **Validation:** Added a regression with same-timestamp source messages and verified the next compaction batch begins after the copied boundary. `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — On-device text-to-image generation

- **Finding:** RenAI had image attachment support but no way to create images locally. A cloud generation service would conflict with the app's local-inference model.
- **Decision:** Add an opt-in, on-device Stable Diffusion 1.5 path using MediaPipe ImageGenerator. Network access is limited to downloading model weights; prompts and generated images are processed and stored on the device.
- **Implementation:** Added resumable model download and guarded archive extraction, model installation/removal controls in Settings, a Generate Image action in the existing chat attachment menu, prompt entry, progress and cancellation, assistant-message persistence with the generated image, and chat-model unload/reload around generation to free memory. Added archive traversal and model-integrity tests. Verified the archive is about 2.1 GB and its unpacked model about 3.95 GB, so the installer requires 6.5 GB free before download. Generated bitmap memory is released after persistence, and dismissed errors are cleared.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No Android device was attached, so full native model generation and runtime memory behavior have not been exercised here.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Move image creation into Image Studio

- **Finding:** Placing image prompts in the chat attachment menu made image creation look like a chat action and persisted generated images as assistant messages, mixing two workflows.
- **Decision:** Make image creation a dedicated home-level destination, separate its outputs from transcripts, and retain generated work in a private local gallery.
- **Implementation:** Added the Image Studio destination and cascaded Create Image option to the home FAB, restored the chat attachment button to photo picking only, and moved prompt, model setup, generation progress, error handling, preview, recent history, and deletion into the new screen. Generated PNGs and their bounded 24-item index are stored under the app's private image-generation directory and survive process restarts. A Share action now grants a scoped read-only FileProvider URI to the Android share chooser after validating that the selected file is one of RenAI's generated PNGs. Chat-model unload/reload still runs around image generation when needed.
- **Validation:** `testDebugUnitTest assembleDebug` passed after both the screen split and Share action. No Android device was attached for visual navigation, share-target, or native generation checks.
- **Experiments / unsuccessful attempts:** The first screen compile used the wrong `rememberSaveable` package; corrected it and confirmed the full build and unit suite pass.

## 2026-11-09 — Keep app-lock verification responsive

- **Finding:** The keypad triggered PBKDF2 verification on every digit change. Verification ran in the caller context, which can be the main thread, so typing could repeatedly block input; an incorrect complete passcode had no visible retry feedback.
- **Decision:** Verify only when the user taps Unlock, move passcode hashing and verification to `Dispatchers.Default`, and retain the existing keypad and incognito-chat shortcut.
- **Implementation:** Added an explicit Unlock action with progress state, incorrect-passcode feedback, and error reset on the next edit. Passcode creation and verification now run PBKDF2 away from the UI thread.
- **Validation:** `testDebugUnitTest assembleDebug` passed (162 tests). No Android device was connected for keypad or layout runtime validation.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Preserve cancellation in chat operations

- **Finding:** Message editing, response regeneration, and background LTM consolidation caught generic `Exception`. Kotlin coroutine cancellation is an exception too, so lifecycle cancellation could be swallowed and the operation could execute its normal failure path after its owner was gone.
- **Decision:** Rethrow `CancellationException` before ordinary error handling in these ViewModel-scoped operations.
- **Implementation:** Message edits now log actual storage failures without swallowing cancellation. Regeneration and LTM consolidation preserve cancellation while retaining their cleanup and normal failure handling.
- **Validation:** `testDebugUnitTest assembleDebug` passed (162 tests). This is coroutine control-flow behavior; no Android device was needed for validation.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Keep attachment persistence off the UI thread

- **Finding:** Sending a chat message copied selected image or audio content into app storage directly inside `viewModelScope.launch`, which uses the main dispatcher by default. Large files and the final `fsync` could stall chat interaction.
- **Decision:** Perform both attachment persistence operations in one `Dispatchers.IO` block before saving the message and starting inference.
- **Implementation:** Image and audio copies now run off the main thread; message insertion still occurs only after persistence resolves each URI.
- **Validation:** `testDebugUnitTest assembleDebug` passed (162 tests). Existing media persistence tests cover atomic copy and failure cleanup; no device was connected for UI responsiveness measurement.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Add local text-document context to chat turns

- **Finding:** Users could provide images and audio but had no direct way to give a local model a text reference such as notes, source files, or Markdown without manually pasting it into the composer.
- **Decision:** Add an optional text-file path that remains on-device, stays attached to its message for regeneration, and consumes only the active turn's token budget. Keep the existing composer and show file selection as an additional attachment-menu action.
- **Implementation:** Added a document picker and a UTF-8 reader capped at 128 KB for text, Markdown, code, JSON, CSV, YAML, and XML. Message records now preserve the filename and text; Room migration 10→11 adds nullable fields without altering existing rows. Prompt construction labels the file as untrusted reference material and keeps a beginning/end excerpt that fits the remaining active-turn budget. The message shows the filename, exports include only a filename placeholder, and incognito attachments remain in memory.
- **Validation:** `testDebugUnitTest assembleDebug` passed (168 tests), covering text decoding/validation, prompt clipping and labeling, migration columns, and export redaction. No device was connected for document-picker and composer visual checks.
- **Experiments / unsuccessful attempts:** The first budget draft counted the full file as the minimum turn size before deriving the cold-turn budget, which could starve history and prevent the document from being clipped correctly. The minimum is now based on the user's typed request; the document is fitted afterward into the computed turn budget.

## 2026-11-09 — Guard chat sends during attachment persistence

- **Finding:** `sendMessage` waited for media copies and Room insertion before `retriggerInference` set the generating flag. Rapid taps during that interval could enqueue duplicate user messages. The method also cleared attachments before confirming the message was durable, so a persistence failure discarded the draft.
- **Decision:** Mark a send in flight synchronously before launching I/O, keep the composer from issuing another send, and retain the draft until Room insertion succeeds.
- **Implementation:** Added a sending state with a Material progress indicator, a duplicate-request guard, send-error feedback, restoration of pending attachments when insertion fails, and best-effort cleanup for newly copied media. The normal composer, suggestions, and browser-to-chat path now clear their text only after the user message is committed.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Added action-mode coverage for the sending state and Stop precedence. No device was connected for rapid-tap or interaction testing.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Isolate workspace agent runs

- **Finding:** Starting a new workspace task cancels the previous coroutine, but its completion handler could still clear the new task's generating state. Late token, proposal, or telemetry callbacks could also publish after the user switched projects.
- **Decision:** Give every workspace run a monotonically increasing generation and serialize agent publications with project selection. Only the active generation for the selected project may update the UI or stage changes.
- **Implementation:** Agent output, review proposals, deletion proposals, and inference metrics now pass a generation/project guard under a shared publication lock. Cancelling or switching projects invalidates old runs. A stale run's `finally` block no longer clears a newer run's busy state.
- **Validation:** `testDebugUnitTest assembleDebug` passed. The existing suite covers parser, context-budget, and proposal-persistence behavior; there is no direct Android ViewModel scheduling test. No device was connected for rapid-switch interaction testing.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Guard voice-call turns when no model is ready

- **Finding:** Voice Call began recording and persisting recognized user turns before checking model readiness. Without a loaded local model, those turns could be stored without any answer; prompt preparation also ran before the old readiness check.
- **Decision:** Keep the call's listening loop responsive, but do not persist a recognized turn when no local model is ready. Recheck readiness under the inference locks before preparing the prompt.
- **Implementation:** Added a readiness gate before user-turn persistence and moved the locked engine check ahead of `prepareInferenceForSession`. If the model becomes unavailable during retrieval, the saved user turn now receives an explicit assistant explanation; the call then returns to listening or remains muted.
- **Validation:** `testDebugUnitTest assembleDebug` passed; no direct Voice Call state-machine unit test exists.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Serialize model selection and unload operations

- **Finding:** Engine calls had an internal mutex, but `ChatViewModel` could still publish progress and settings from older overlapping load requests after a newer request began. Image generation also closed and restored the chat engine outside the ViewModel's model-operation queue.
- **Decision:** Serialize chat-model load, unload, and temporary suspension at the ViewModel boundary. Use an operation generation so obsolete requests do not publish status or settings; hold the same queue while the image generator temporarily uses the device.
- **Implementation:** Added a model-operation mutex and generation guard, extracted the locked load routine, and routed chat, voice, workspace-agent, and background-memory inference plus local image generation through the same operation queue. Image Studio holds a `try/finally` model-suspension lease that restores the previous chat model unless a newer load or unload request supersedes it.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No device was connected for overlapping-load or memory-pressure testing.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Serialize session and workspace engine resets

- **Finding:** Session selection, session close, Workspace close, and inference-parameter updates could call `resetConversation` outside the shared model-operation and engine locks. A delayed session-preparation coroutine could also seed the engine after a newer session was selected.
- **Decision:** Route ViewModel-owned engine resets through the established lock order and invalidate stale session preparation by selection generation. Skip conversation seeding/reset when no chat model is ready.
- **Implementation:** Session selection now seeds only if its generation and session remain current while it holds the model, load, and engine locks. Session close clears selection synchronously, then resets only if no newer session has been selected. Workspace close and inference-config updates now serialize their resets too.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No device was connected for rapid navigation testing.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Search saved conversation content from Home

- **Finding:** Home search only matched session titles, so renamed or long-running chats were not discoverable by terms in their messages or attached text references.
- **Decision:** Extend the existing search field without changing navigation or the list layout. Search persisted message text and document references through Room, search incognito messages from their RAM-only store, and show a bounded excerpt in the existing subtitle line.
- **Implementation:** Added a reactive Room query for message/document matches, a 500-row result cap and 120-character excerpts, repository merging for volatile incognito messages, and ViewModel filtering over both titles and content. Matching rows show the excerpt where the date normally appears; opening a content result scrolls to the exact matching message, accounts for a leading streaming row, suppresses the initial newest-message auto-scroll, and clears stale navigation when the chat closes. No document contents are written to logs or added to exports.
- **Validation:** `testDebugUnitTest assembleDebug` passed; Room KSP compiled the search projection, and unit tests cover snippet matching, clipping, and short-query behavior. No device was connected for end-to-end search and scroll checks.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Bound and constrain optional web fetching

- **Finding:** Model-requested page fetches accepted redirect destinations without revalidation, used unbounded response reads, and did not consistently close OkHttp responses. A redirect could reach a private device or LAN address, and oversized pages could consume unnecessary memory.
- **Decision:** Restrict page retrieval to public HTTP(S) hosts, resolve and validate every destination, disable implicit redirects, reject HTTPS downgrade redirects, cap pages at 2 MB, cap the overall fetch at 25 seconds, and close responses on every path. Apply a 1 MB cap and response cleanup to DuckDuckGo search results as well.
- **Implementation:** Added URL/DNS address policy for private, loopback, link-local, reserved, transition, and documentation ranges; manually validate up to five redirects; added bounded charset-aware response reading and focused policy tests.
- **Validation:** `testDebugUnitTest assembleDebug` passed, including IPv4/IPv6 range checks, a private-loopback fetch rejection, and body-size enforcement. Live browsing and redirect behavior were not exercised against external servers.
- **Experiments / unsuccessful attempts:** The first compile caught Kotlin's non-SAM `Dns` interface and byte-array literal typing; switched to an explicit implementation and byte conversions, then reran successfully.

## 2026-11-09 — Serialize neural voice deletion with inference

- **Finding:** Kokoro/Kitten synthesis and model loading use a mutex, but session release did not. Removing a downloaded voice could close an ONNX session during native inference and delete a mapped model file while it was still in use.
- **Decision:** Use the same session mutex for release. Close the session and delete its model while holding that lock so active inference completes before disk mutation and new inference sees the post-delete state.
- **Implementation:** Made ONNX session release suspendable and added a serialized release-and-mutate operation. Neural voice deletion now stops playback and closes/deletes through that operation. TTS manager shutdown waits on the inference lock before closing ONNX resources.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No device was attached for native ONNX concurrency validation.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Constrain workspace project storage paths

- **Finding:** Workspace project IDs were interpolated directly into file paths, including recursive project deletion. Generated IDs are UUIDs, but malformed project metadata or a bad call could target directories outside the workspace root.
- **Decision:** Accept only bounded alphanumeric, underscore, and hyphen project IDs, then verify the canonical project directory remains an immediate child of the workspace root before any project file operation.
- **Implementation:** Routed project reads, writes, proposal persistence, and deletion through the shared path validator. Invalid IDs now fail writes/deletes and produce empty reads with a persistence error instead of touching external paths.
- **Validation:** Added a regression test that points all project operations at a sibling directory and verifies its sentinel file remains unchanged. `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Reject stale workspace agent proposals

- **Finding:** A staged agent edit or deletion could be accepted after the user changed the same file during review, replacing newer content with the proposal generated against the older version.
- **Decision:** Bind each staged proposal to a SHA-256 fingerprint of the file version it was based on, persist that fingerprint, and compare it with the current editor state before accepting.
- **Implementation:** Existing-file edits, new-file drafts, and deletions now capture a baseline hash. Proposal restore preserves the baseline; stale acceptance leaves the proposal pending and reports that it must be discarded or regenerated. Legacy proposals without a stored fingerprint remain reviewable.
- **Validation:** Added tests for baseline equality/mismatch, legacy proposal behavior, restoration, and persistence. `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Keep workspace project lifecycle consistent

- **Finding:** Project creation published a project even when its default file or project index failed to persist. Deletion removed the project from the visible list despite index-save failures and ignored recursive-delete failures; concurrent create/delete actions could also save lists from stale snapshots.
- **Decision:** Serialize project lifecycle operations, persist each change before publishing it, and preserve project files when the updated index cannot be saved. Stop an active project's agent before deleting its data.
- **Implementation:** Project creation now writes the default file before adding the project to the persisted index and cleans up on failure. Deletion leaves state and files intact if index persistence fails, cancels pending proposal saves, switches away from the active project, and reports directory-cleanup failures. Storage reports unsuccessful recursive deletes.
- **Validation:** Added a contained-directory deletion regression alongside existing traversal-boundary coverage. `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Branch conversations from a message

- **Finding:** Users could duplicate an entire session, but could not explore an alternate answer from an earlier turn without manually creating another conversation and rebuilding its context.
- **Decision:** Add a message-level branch action that copies the transcript only through the selected message, preserving session persona and reasoning settings while excluding memory summaries that may contain facts from later turns.
- **Implementation:** Added chronological-prefix copying with new IDs, a Room transaction for regular session-plus-message creation, volatile storage for incognito branches, and parent-chat restoration when returning from a branch. Attachments remain shared by reference and media lookup accounts for volatile branches.
- **Validation:** Added tests for branch cut-off/order, missing target handling, incognito transcript persistence, and attachment references. `testDebugUnitTest assembleDebug` passed.
- **Experiments / unsuccessful attempts:** The first build found a missing `selectSession` import and a missing JUnit assertion import; both were corrected before the passing run.

## 2026-11-09 — Make Image Studio a distinct home destination

- **Finding:** Image generation already ran through the local Image Studio destination and the home FAB, but the menu label “Create Image” could read like an inline chat action.
- **Decision:** Name the destination consistently in navigation and make the standalone screen useful before a user has a prompt in mind.
- **Implementation:** Renamed the home FAB action to “Image Studio” and added horizontally browsable local prompt starters for landscapes, portraits, miniature rooms, and retro posters. Selecting a starter fills the studio prompt field; generation remains on-device and outside chat.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No Android device was attached for runtime visual verification.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Protect the exported assistant trigger

- **Finding:** `AssistantTriggerReceiver` was exported and accepted a test-prompt action without caller authentication, allowing any installed app to trigger local inference with attacker-chosen input.
- **Decision:** Keep the explicit integration receiver available only to apps signed with Renai's signing key by requiring a signature-level permission.
- **Implementation:** Declared an application-scoped signature permission and attached it to the exported receiver. The system assistant and Quick Settings Tile paths continue to invoke their services directly.
- **Validation:** `testDebugUnitTest assembleDebug` completed successfully; unit tests were up to date. Inspected the packaged debug manifest and confirmed the resolved permission has `protectionLevel="signature"` and is required by the receiver.
- **Experiments / unsuccessful attempts:** The first patch context did not match the manifest comment and was reapplied using the current manifest text.

## 2026-11-09 — Keep conversation content out of diagnostic logs

- **Finding:** Successful chat inference logged the complete raw model response, embedding diagnostics logged the first 20 characters of input text, and the assistant test receiver logged prompt contents.
- **Decision:** Retain operational diagnostics while logging only content length and elapsed time, never user text or model output.
- **Implementation:** Replaced response and prompt logging with character counts; embedding diagnostics now report input length and duration only.
- **Validation:** `testDebugUnitTest assembleDebug` passed. A source search confirmed the content-bearing log statements are gone.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Continue branches from user prompts

- **Finding:** Branching at a user message created a transcript ending with an unanswered prompt. The existing “Regenerate” action applies only to the latest assistant message, so the branch could not produce an alternate answer to the selected prompt.
- **Decision:** Automatically respond to the copied user prompt when that is the final message in a newly opened branch. Branches ending at assistant messages remain ready for a new user turn.
- **Implementation:** Added a one-shot continuation ID to the chat navigation key, wait for session selection/seeding to finish, confirm the target is still the branch's last user message, then invoke normal inference with its text and copied attachments. Requests are retried when the model becomes ready and won't run for an already-advanced branch.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Added unit coverage for user versus assistant branch continuation. No Android device was attached for runtime navigation verification.
- **Experiments / unsuccessful attempts:** The first compile caught a callback default-arity mismatch and an invalid coroutine import; both were corrected before the passing build.

## 2026-11-09 — Complete incognito cleanup after ViewModel teardown

- **Finding:** `onCleared()` launched incognito deletion into `viewModelScope`, whose job is canceled as the ViewModel is cleared. Temporary session metadata could remain in Room until the next application startup if the process stayed alive.
- **Decision:** Run teardown cleanup in a process-lifetime, I/O-bound `SupervisorJob` owned by the application DI container; keep startup cleanup as an idempotent fallback for process death.
- **Implementation:** Added an application-scope cleanup entry point to `GemmaContainer` and routed `ChatViewModel.onCleared()` through it. Failures are logged without exposing session content.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Repository tests already cover purging volatile messages and durable incognito records.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Stop unfinished voice notes when leaving Chat

- **Finding:** `AudioRecorder` owns an application-level I/O scope, so a recording could keep the microphone open after Chat was disposed or its ViewModel was cleared. Starting a new recording before the old WAV writer finalized could also make the old capture loop observe the new recorder state.
- **Decision:** Scope stop/finalize operations to the recording's unique file. Discard unfinished captures when leaving Chat or tearing down its ViewModel, and wait for only that file's writer so a newer capture remains untouched.
- **Implementation:** Added per-recording output identity, a lock around recorder state transitions, finalization-job tracking, unique voice-note filenames, and a local `AudioRecord` state check in the writer loop. Chat disposal, Settings/Voice Call navigation, session close, and ViewModel teardown now stop and remove unfinished captures; normal stop still finalizes audio for sending.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No Android device was attached for microphone lifecycle verification.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Serialize downloaded model deletion

- **Finding:** Model deletion could run disk operations on the UI thread and could remove a model file before an active inference/load operation had released it.
- **Decision:** Resolve deletion candidates on I/O, serialize deletion with model load/inference operations, unload a matching active model before removing its files, and reject candidates outside the app's models directory.
- **Implementation:** Hugging Face deletion now selects exact model files and shard prefixes. Local deletion canonicalizes and validates targets, rejects symlinks, closes a matching active model under the model-operation lock, clears the matching configured path, and refreshes the downloaded-model list after deletion.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Path containment and repository filename tests passed; the symlink regression was skipped because Windows denied symlink creation in this environment.
- **Experiments / unsuccessful attempts:** The initial symlink test could not run under the current Windows privilege policy, so it remains conditionally skipped where symlinks are unavailable.

## 2026-11-09 — Cancel local model downloads

- **Finding:** Large model downloads had progress reporting and resumable partial files, but no in-app cancel action. Cancelling the coroutine alone could leave OkHttp blocked on a read timeout before cleanup.
- **Decision:** Give each repository download a single tracked job and expose cancellation beside its progress indicator. Cancel the active OkHttp call when its coroutine is cancelled so the partial file can be retained promptly for a later resume.
- **Implementation:** Added duplicate-download protection, per-model job cleanup, an accessible cancel control, and an OkHttp call cancellation hook. The existing ETag-validated partial download remains available for resume.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No Android device was attached for live network cancellation and visual verification.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Release neural TTS resources after startup failures

- **Finding:** Neural speech launched a producer before initializing `AudioTrack`, but cleanup began only after successful track startup. Audio device initialization or `play()` failures could leave synthesis running and skip track release; the ordinary neural fallback also left the speaking state set on some exceptions.
- **Decision:** Put all audio-track setup and playback under one cleanup boundary for both regular and streaming speech, cancel the associated producer on every exit, and always reset playback state after failure.
- **Implementation:** Centralized streaming `AudioTrack` creation/release, moved initialization inside `try/finally`, and reset speaking/synthesis state on the system fallback path.
- **Validation:** `testDebugUnitTest assembleDebug` passed with no Kotlin warnings. No Android device was attached to exercise audio hardware failure or playback interruption at runtime.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Keep temporary attachment URIs out of chat history

- **Finding:** Media copy failures were silently converted back to the source URI. Gallery selection uses temporary `GetContent` grants, so a saved message could point to media the app could no longer open after the grant expired. Voice-call audio was also copied on a general-purpose dispatcher.
- **Decision:** Fail message submission with a recoverable draft when media cannot be persisted. Voice calls can continue from a real recognized transcript if only the fallback audio copy fails; audio-only fallback turns retry instead of saving a broken reference.
- **Implementation:** `MediaPersistenceManager.persistMedia` now returns only app-managed durable paths or throws a user-readable persistence error. Chat attachment persistence is sequential so partial success is available for existing orphan cleanup. Voice-call media copying now runs on I/O and degrades to transcript-only when possible.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Added a strict-copy failure test that verifies no temporary residue remains. No Android device was attached for picker permission-expiry verification.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Persist session appearance media safely

- **Finding:** Chat pictures and backgrounds stored `GetContent` URIs directly, despite their temporary read grants. Home wallpaper writes also targeted the final file directly and silently accepted a missing provider stream. Session-level media was absent from the repository's media-reference set.
- **Decision:** Copy selected session images into app-managed storage, replace home wallpaper atomically, and include session appearance paths in media-reference cleanup so deleting one session cannot remove media still used elsewhere.
- **Implementation:** Session appearance updates now persist on I/O, serialize per image/background field, report failures through existing snackbar styling, and clean replaced/deleted media only when no stored message or session still refers to it. Wallpaper replacement stages and fsyncs a temporary file before atomic promotion; failure preserves the prior wallpaper.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Added successful and failed atomic replacement tests plus orphan-reference cleanup coverage. No Android device was attached for gallery permission-expiry verification.
- **Experiments / unsuccessful attempts:** The first compile exposed missing coroutine `launch` imports in the two snackbar call sites; imports were added and the build passed on rerun.

## 2026-11-09 — Scale continuity notes with model context

- **Finding:** The rolling conversation continuity note had a fixed 1,000-character persistence limit and a fixed 384-token generation cap, even when the active local model had a larger effective context window.
- **Decision:** Scale the digest budget from the active engine's `currentMaxTokens`, while keeping smaller-context models conservative and enforcing a 1,600-character / 512-token ceiling. This extends non-RAG transcript continuity without changing the custom RAG subsystem.
- **Implementation:** The compactor now selects 800, 1,000, 1,400, or 1,600 characters at 2K, 3K, 4K, or 8K+ context tiers. Its prompt, background generation limit, output truncation, and Room persistence use the same per-run budget.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Added coverage for tier selection, token-budget bounds, and context-specific prompt limits. No Android device was attached for long-session runtime verification.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Reuse prompts from Image Studio history

- **Finding:** Image Studio preserved generated prompts in its private history, but selecting an older image did not provide a direct way to continue iterating on that prompt.
- **Decision:** Keep history prompt reuse in the existing preview controls and return focus to the prompt editor, without adding a new screen or sending image content to chat.
- **Implementation:** Added a compact Reuse action to the selected image preview. It restores the saved prompt and scrolls the studio back to the prompt editor.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No Android device was attached for touch and scroll verification.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Attach Word documents to local chat

- **Finding:** The chat could attach bounded text and source files but rejected `.docx`, a common document format, even though its document pipeline already stored content locally and fit excerpts to the model's input budget.
- **Decision:** Extract Word paragraph text on-device without adding a dependency or retaining the original archive. Bound compressed input, archive entries, expanded bytes, XML size, and final text; disable DTDs and external entities while parsing.
- **Implementation:** The document picker now accepts Word files. The reader extracts paragraph text, tabs, and line breaks from `word/document.xml`, then stores it through the existing text-document message path. Text attachments remain capped at 128 KB; Word archives are capped at 8 MB and expanded archive data at 16 MB.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Added DOCX extraction, XML external-entity rejection, and extracted-text limit tests. No Android device was attached for picker and provider verification.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Keep voice-call transcription on-device

- **Finding:** Live voice calls preferred Android's on-device recognizer, but after selected on-device failures they switched to the standard recognizer. Android permits recognizer implementations to ignore the offline preference, so this fallback could send speech to a network service without an in-app choice.
- **Decision:** Use only `createOnDeviceSpeechRecognizer`. When it is unavailable or fails for a turn, preserve the captured PCM and let the existing local-model audio path handle it; never silently switch recognizers.
- **Implementation:** Removed standard-recognizer creation and added per-turn on-device failure gating so the same failed recognizer is not retried repeatedly during one utterance. Documented the behavior and added policy tests.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No Android device was attached to exercise on-device recognizer failure and raw-audio fallback.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Verify downloaded model shards before promotion

- **Finding:** Hugging Face downloads checked transfer length and resume validators but promoted files without comparing their SHA-256 metadata. The repository tree API returns file paths as `path` and LFS checksums as `lfs.oid`, which the prior parser did not model.
- **Decision:** Verify downloaded chat-model shards and the Image Studio archive against Hub SHA-256 metadata before atomic promotion. Preserve resumability for partial data, but discard a complete checksum mismatch so a later attempt starts fresh. Require a checksum for the large Image Studio archive.
- **Implementation:** Added tree-entry and LFS OID parsing, cancellable streaming SHA-256 verification, and verification on both fresh transfers and the already-complete HTTP 416 resume path. Chat model shards use their per-file LFS hash when provided; Image Studio retrieves the archive hash from the repository tree before downloading.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Added checksum match/mismatch and Hub metadata-shape tests. No Android device or multi-gigabyte transfer was used for runtime verification.
- **Experiments / unsuccessful attempts:** The first repository-tree model decoded `rfilename`, but current Hub tree responses use `path`; corrected the response model after checking the live API payload.

## 2026-11-09 — Extract readable text from HTML attachments

- **Finding:** `.html` and `.htm` were already accepted by the document picker, but their raw tags, scripts, and CSS were passed into model context as if they were prose.
- **Decision:** Normalize HTML locally with the existing Jsoup dependency, preserving the page title and body text while removing script, style, noscript, and template elements.
- **Implementation:** HTML attachments now become a compact readable text excerpt before they enter the existing user-message and prompt-budget path. The file picker and layout are unchanged.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Added coverage for title/body extraction, entity decoding, and script/style removal. No Android device was attached for picker verification.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Repeat generated images with their saved seed

- **Finding:** Image Studio stored prompts but discarded the MediaPipe random seed, so an image from history could not be rerun with the same generation inputs.
- **Decision:** Store the seed with each new history item and expose a repeat action on seeded images. Keep legacy entries and recovered images usable without a repeat action.
- **Implementation:** Generation now accepts an optional seed, persists the chosen seed with the PNG record, displays it in the preview, and repeats using the saved prompt and seed. The history reader tolerates missing or invalid seed values.
- **Validation:** `testDebugUnitTest assembleDebug` passed. Added seed parsing tests for valid, legacy, invalid, and out-of-range entries. No Android device was attached for generation determinism verification.
- **Experiments / unsuccessful attempts:** The first history-test draft instantiated Android `JSONObject` in a local JVM test, where the SDK stub throws at runtime. Moved seed coercion into a pure helper and reran successfully.

## 2026-11-09 — Save conversations as Markdown files

- **Finding:** The home session menu could copy or share a conversation, but did not provide a direct way to save the existing Markdown export as a file.
- **Decision:** Add a Save as Markdown action to the existing session menu and use Android's document picker so the user chooses the destination.
- **Implementation:** Export writes UTF-8 Markdown through the selected document URI, uses a sanitized session title for the suggested `.md` filename, and reports save results through the existing Material snackbar pattern. Existing export formatting and attachment privacy behavior are reused.
- **Validation:** Added filename sanitization tests. `testDebugUnitTest assembleDebug` passed. No Android device was attached for document-provider save verification.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Explain local model download failures

- **Finding:** Hugging Face model downloads returned to the Get action without telling users whether a transfer failed, a checksum was rejected, or they cancelled it.
- **Decision:** Keep download recovery on the existing model card and show a concise inline status with an immediate retry path.
- **Implementation:** Added per-repository transient download errors to model UI state. Failed or unverified downloads and user cancellations now display distinct explanations; starting a retry clears the prior message, and successful downloads clear the state.
- **Validation:** `testDebugUnitTest assembleDebug` passed. No Android device was attached to exercise a real interrupted transfer or checksum failure.
- **Experiments / unsuccessful attempts:** The first build exposed the typed Flow `combine` overload limit after adding a sixth source; grouped progress and error maps into one flow, then reran validation.

## 2026-11-09 — Recover voice calls when speech playback stops

- **Finding:** Conversational voice mode restarted microphone listening when TTS completed normally, but Android TTS error and stop callbacks only reset playback flags. The voice call could remain waiting indefinitely.
- **Decision:** Treat normal completion, playback errors, and unexpected stops as end-of-turn events, and consume the callback once so overlapping platform callbacks cannot restart listening multiple times.
- **Implementation:** Added a synchronized one-shot completion holder shared by the neural and Android TTS paths. Android playback errors stop queued speech before completing the voice turn; explicit user stop clears the callback to avoid rearming the microphone.
- **Validation:** Added JVM tests for one-shot consumption, explicit clearing, and replacement by a new turn. `testDebugUnitTest assembleDebug` passed. No Android device was attached to exercise platform TTS error callbacks.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Save local image generations to Pictures

- **Finding:** Generated PNGs were retained in app-private storage and could be shared, but the image studio had no direct way to save an image to the device's Pictures collection.
- **Decision:** Add a save action beside the existing share control and publish through Android MediaStore, keeping the image private until the complete copy is ready.
- **Implementation:** The action copies only a validated RenAI-generated PNG to `Pictures/Renai`, marks the MediaStore item pending during the write, removes the incomplete destination on failure, and reports success or failure in the existing snackbar.
- **Validation:** Added path-policy coverage to ensure only image files from the app's generated-image directory can be exported. `testDebugUnitTest assembleDebug` passed. No Android device was attached for MediaStore gallery verification.
- **Experiments / unsuccessful attempts:** The first patch context did not match the existing coroutine import layout; no source files changed before applying the updated patch.

## 2026-11-09 — Retain partial offline voice-note transcripts

- **Finding:** The on-device recognizer tracked partial voice-note results but discarded them when recognition ended with an error, timed out, or the audio stream ended early.
- **Decision:** Prefer a usable final result, but preserve a non-empty partial transcript as a recovery fallback so the user does not lose all recognized content.
- **Implementation:** A shared transcript selector now normalizes final candidates and falls back to the latest partial text on recognition errors, timeouts, and incomplete audio streaming.
- **Validation:** Added unit coverage for final-result priority, partial fallback, and blank-result rejection. `testDebugUnitTest assembleDebug` passed. No Android device was attached to exercise recognizer errors or timeouts.
- **Experiments / unsuccessful attempts:** The first patch context did not match existing test imports; no files changed before applying the narrower patch.

## 2026-11-09 — Scale continuity digests for large context windows

- **Finding:** Continuity digests stopped growing at 1,600 characters even when local models exposed 16K–64K context windows, limiting how much durable transcript detail could be carried into later turns.
- **Decision:** Keep existing budgets through 8K contexts and scale digest size further at 16K, 32K, and 64K, with a 6,400-character and 1,600-token ceiling.
- **Implementation:** Raised the shared digest cap, added larger context tiers, and allowed GGUF digest generation to use the corresponding output budget. Existing repository persistence, prompt insertion, and copied-digest clamping continue to use the shared cap.
- **Validation:** Added tier and generation-budget assertions for 8K through 64K contexts. `testDebugUnitTest assembleDebug` passed. No device model with a 16K+ context window was available for runtime digest-quality checks.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Reject stale voice playback callbacks

- **Finding:** A platform TTS stop event can arrive after a replacement voice turn starts. The one-shot callback alone did not identify which generation owned the event, and an old neural playback coroutine could also finish late.
- **Decision:** Bind completion callbacks to a generation and tag each Android TTS utterance with that generation so late events cannot complete or mutate the replacement turn.
- **Implementation:** The one-shot completion holder now returns a generation on registration and accepts a generation-checked consume. System-TTS clauses use unique per-turn prefixes, and neural completion uses the same generation guard.
- **Validation:** Added tests that verify current utterance IDs match, stale IDs do not match, and an older completion generation cannot consume a newer callback. `testDebugUnitTest assembleDebug` passed. No device was attached to reproduce platform callback timing.
- **Experiments / unsuccessful attempts:** The first patch expected different import and callback context than the current file; it made no changes. Applied smaller edits after inspecting the actual code.

## 2026-11-09 — Validate resumable neural TTS downloads

- **Finding:** The TTS asset downloader appended any HTTP 206 response without checking its byte range and promoted `.part` files even when the transfer stopped early. A truncated ONNX model could therefore appear installed.
- **Decision:** Validate range offsets, response lengths, ETags, and final file size, retain only resumable partial data, and atomically promote an asset after the advertised total is present.
- **Implementation:** Added a pure transfer planner, validator sidecars for safe range resumes, bounded handling of segmented responses, and atomic final-file promotion. Deleting a neural TTS tier now also clears that model's partial transfer and validator files.
- **Validation:** Added range, response-length, and HTTP 416 policy tests. `testDebugUnitTest assembleDebug` passed. No device or live interrupted transfer was used for end-to-end verification.
- **Experiments / unsuccessful attempts:** None.
