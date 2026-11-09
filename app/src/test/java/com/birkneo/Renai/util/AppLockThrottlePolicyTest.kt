package com.birkneo.Renai.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockThrottlePolicyTest {
    @Test
    fun appliesEscalatingLockoutsAfterFiveFailedAttemptsAndCapsTheDelay() {
        var state = AppLockThrottlePolicy.State()
        repeat(4) { attempt ->
            state = AppLockThrottlePolicy.registerFailure(state, nowEpochMillis = attempt * 1_000L)
            assertEquals(0L, state.lockedUntilEpochMillis)
        }

        state = AppLockThrottlePolicy.registerFailure(state, nowEpochMillis = 10_000L)
        assertEquals(40_000L, state.lockedUntilEpochMillis)
        assertEquals(30_000L, AppLockThrottlePolicy.remainingMillis(state, 10_000L))

        state = AppLockThrottlePolicy.registerFailure(state, nowEpochMillis = 50_000L)
        assertEquals(110_000L, state.lockedUntilEpochMillis)

        repeat(6) { state = AppLockThrottlePolicy.registerFailure(state, nowEpochMillis = 200_000L) }
        assertEquals(AppLockThrottlePolicy.MAX_LOCKOUT_MILLIS, AppLockThrottlePolicy.lockoutDuration(state.consecutiveFailures))
    }

    @Test
    fun expiredWaitDoesNotBlockAndVisibleSecondsRoundUp() {
        val state = AppLockThrottlePolicy.State(consecutiveFailures = 5, lockedUntilEpochMillis = 20_001L)
        assertEquals(2, AppLockThrottlePolicy.retryAfterSeconds(AppLockThrottlePolicy.remainingMillis(state, 18_999L)))
        assertEquals(0L, AppLockThrottlePolicy.remainingMillis(state, 20_001L))
        assertEquals(0, AppLockThrottlePolicy.retryAfterSeconds(-1L))
        assertEquals(AppLockThrottlePolicy.State(), AppLockThrottlePolicy.reset())
        assertTrue(AppLockThrottlePolicy.lockoutDuration(100) <= AppLockThrottlePolicy.MAX_LOCKOUT_MILLIS)
    }
}
