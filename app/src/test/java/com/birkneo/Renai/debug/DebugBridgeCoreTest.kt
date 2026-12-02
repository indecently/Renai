package com.birkneo.Renai.debug

import com.birkneo.Renai.util.AppLockLifecyclePolicy
import com.birkneo.Renai.util.AppLockThrottlePolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugBridgeCoreTest {

    @After
    fun tearDown() {
        DebugFaultHooks.reset()
    }

    @Test
    fun `event store enforces 2000 event ring buffer limit`() {
        val store = DebugEventStore()
        repeat(2050) { idx ->
            store.emit(subsystem = "rag", name = "step", message = "event-$idx")
        }
        val events = store.events.value
        assertEquals(2000, events.size)
        assertEquals("event-50", events.first().message)
        assertEquals("event-2049", events.last().message)
    }

    @Test
    fun `lock watchdog permits canonical hierarchy without violations`() {
        val store = DebugEventStore()
        store.onLockAcquired("modelOperationMutex", "ownerA")
        store.onLockAcquired("loadMutex", "ownerA")
        store.onLockAcquired("engineMutex", "ownerA")
        store.onLockReleased("engineMutex", "ownerA")
        store.onLockReleased("loadMutex", "ownerA")
        store.onLockReleased("modelOperationMutex", "ownerA")

        val spans = store.lockSpans.value
        assertEquals(3, spans.size)
        assertTrue(spans.none { it.orderViolation })
        assertTrue(store.events.value.none { it.name == "lock_order_violation" })
        assertTrue(store.activeLocks.value.isEmpty())
    }

    @Test
    fun `lock watchdog detects inverted lock acquisition order`() {
        val store = DebugEventStore()
        store.onLockAcquired("engineMutex", "badCaller")
        store.onLockAcquired("loadMutex", "badCaller")
        store.onLockReleased("loadMutex", "badCaller")
        store.onLockReleased("engineMutex", "badCaller")

        val violationSpan = store.lockSpans.value.firstOrNull { it.orderViolation }
        assertTrue(violationSpan != null)
        assertTrue(store.events.value.any { it.name == "lock_order_violation" && it.level == "ERROR" })
    }

    @Test
    fun `fault hooks cleanly override and restore policies`() {
        assertFalse(DebugFaultHooks.shouldForceFts5Unavailable())
        assertFalse(DebugFaultHooks.shouldForceSemanticUnverified())
        assertFalse(DebugFaultHooks.shouldForceColdKvReset())
        assertFalse(AppLockLifecyclePolicy.shouldRelock(backgroundedAtMillis = 1000L, nowMillis = 1300L))

        DebugFaultHooks.update {
            DebugFaultConfig(
                simulateFts5Unavailable = true,
                forceSemanticUnverified = true,
                forceColdKvReset = true,
                appLockGracePeriodOverrideMs = 250L,
                appLockThrottleOverrideMs = 1500L,
                scriptedAgentResponses = listOf("<thought>1</thought>", "<thought>2</thought>")
            )
        }

        assertTrue(DebugFaultHooks.shouldForceFts5Unavailable())
        assertTrue(DebugFaultHooks.shouldForceSemanticUnverified())
        assertTrue(DebugFaultHooks.shouldForceColdKvReset())
        assertTrue(AppLockLifecyclePolicy.shouldRelock(backgroundedAtMillis = 1000L, nowMillis = 1300L))
        val throttled = AppLockThrottlePolicy.registerFailure(
            state = AppLockThrottlePolicy.State(consecutiveFailures = 4, lockedUntilEpochMillis = 0L),
            nowEpochMillis = 1000L
        )
        assertEquals(2500L, throttled.lockedUntilEpochMillis)
        assertEquals("<thought>1</thought>", DebugFaultHooks.pollScriptedAgentResponse())
        assertEquals("<thought>2</thought>", DebugFaultHooks.pollScriptedAgentResponse())
        assertNull(DebugFaultHooks.pollScriptedAgentResponse())

        DebugFaultHooks.reset()
        assertFalse(DebugFaultHooks.shouldForceFts5Unavailable())
        assertFalse(AppLockLifecyclePolicy.shouldRelock(backgroundedAtMillis = 1000L, nowMillis = 1300L))
    }

    @Test
    fun `debug models roundtrip cleanly via kotlinx serialization`() {
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val waterfall = DebugPromptWaterfall(
            sessionId = "s1",
            timestampMs = 1234L,
            engineType = "LITERT",
            accelerator = "GPU",
            kvWarm = true,
            kvResetReason = "warm",
            maxTokens = 3072,
            generationReserveTokens = 512,
            inputContextLimitTokens = 2560,
            staticSystemTokens = 120,
            digestTokens = 80,
            seededHistoryTokens = 400,
            seededHistoryCount = 6,
            ltmTokens = 90,
            ltmCount = 3,
            episodicTokens = 60,
            episodicCount = 2,
            workspaceTokens = 210,
            workspaceChunkCount = 2,
            attachedDocTokens = 0,
            userTurnTokens = 25,
            totalEstimatedInputTokens = 985,
            warmOccupancyTokens = 520,
            ragDurationMs = 18L,
            rawPromptPreview = "preview"
        )
        val encoded = json.encodeToJsonElement(waterfall)
        val decoded = json.decodeFromJsonElement<DebugPromptWaterfall>(encoded)
        assertEquals(waterfall, decoded)
    }
}
