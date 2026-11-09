# Experimental Renai Development Journal

## 2026-11-09 — Retrieval context scaling

- **Finding:** `ExtendedContextBudget.forTokenCapacity` stopped increasing allowances at 4,096 tokens. Engines with larger context windows therefore received the same LTM, episodic, and workspace retrieval limits as 4K engines.
- **Decision:** Keep the existing 2K–4K budgets intact and scale LTM facts, episodic exchanges, workspace result count, and formatted workspace characters above 4K. Cap all allowances so large windows do not create unbounded retrieval work or prompt growth. Voice workspace context scales more conservatively than text chat.
- **Implementation:** Added capacity tiers above 4K in `ExtendedContextBudget` and tests for 8K scaling and 16K caps.
- **Validation:** `testDebugUnitTest --tests com.birkneo.Renai.ai.ExtendedContextBudgetTest` passed; full `testDebugUnitTest` passed, including debug Kotlin compilation.
- **Experiments / unsuccessful attempts:** None.
