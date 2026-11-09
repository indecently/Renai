# Experimental Renai Development Journal

## 2026-11-09 — Retrieval context scaling

- **Finding:** `ExtendedContextBudget.forTokenCapacity` stopped increasing allowances at 4,096 tokens. Engines with larger context windows therefore received the same LTM, episodic, and workspace retrieval limits as 4K engines.
- **Decision:** Keep the existing 2K–4K budgets intact and scale LTM facts, episodic exchanges, workspace result count, and formatted workspace characters above 4K. Cap all allowances so large windows do not create unbounded retrieval work or prompt growth. Voice workspace context scales more conservatively than text chat.
- **Implementation:** Added capacity tiers above 4K in `ExtendedContextBudget` and tests for 8K scaling and 16K caps.
- **Validation:** `testDebugUnitTest --tests com.birkneo.Renai.ai.ExtendedContextBudgetTest` passed; full `testDebugUnitTest` passed, including debug Kotlin compilation.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Voice calls use reconciled long-term facts

- **Finding:** Voice turns ranked only the session's legacy memory text, while text chat ranked active, reconciled `LtmFactEntity` rows and recorded fact access for memory lifecycle tracking.
- **Decision:** Bring voice retrieval onto the same active-fact path, preserving legacy text retrieval as a fallback for sessions without fact rows.
- **Implementation:** Voice turns now load active facts, rank them against the utterance using the current context allowance, record the selected fact accesses, and format them through the existing tagged-line representation.
- **Validation:** `testDebugUnitTest assembleDebug` passed, including the full JVM unit suite and debug APK packaging. `adb devices -l` found no connected device, so voice behavior was not device-tested.
- **Experiments / unsuccessful attempts:** None.

## 2026-11-09 — Trustworthy truncated workspace excerpts

- **Finding:** When the formatted workspace context exceeded its character cap, the formatter cut the serialized section at an arbitrary character. This could split a source line and retain a header that claimed the original full line range.
- **Decision:** Preserve whole code lines and update the displayed end line to match the excerpt. Include an explicit omitted-line marker and never exceed the requested character cap.
- **Implementation:** Added a line-aware excerpt formatter and a regression test covering line boundaries, line-range metadata, and the output cap.
- **Validation:** Targeted `WorkspaceRagPipelineTest` passed; `testDebugUnitTest assembleDebug` passed for the full unit suite and debug APK. Gradle emitted an Android SDK package-location warning for the local `android-37` directory, but it did not block the build.
- **Experiments / unsuccessful attempts:** None.
