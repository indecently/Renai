package com.birkneo.Renai.util

import kotlin.math.max

internal object AppLockThrottlePolicy {
    const val FIRST_LOCKOUT_FAILURE = 5
    const val BASE_LOCKOUT_MILLIS = 30_000L
    const val MAX_LOCKOUT_MILLIS = 5 * 60_000L

    data class State(
        val consecutiveFailures: Int = 0,
        val lockedUntilEpochMillis: Long = 0L
    )

    fun registerFailure(state: State, nowEpochMillis: Long): State {
        val failures = state.consecutiveFailures.coerceAtLeast(0).let {
            if (it == Int.MAX_VALUE) it else it + 1
        }
        val delay = lockoutDuration(failures)
        return State(
            consecutiveFailures = failures,
            lockedUntilEpochMillis = if (delay == 0L) 0L else nowEpochMillis + delay
        )
    }

    fun lockoutDuration(consecutiveFailures: Int): Long {
        if (consecutiveFailures < FIRST_LOCKOUT_FAILURE) return 0L
        com.birkneo.Renai.debug.DebugFaultHooks.appLockThrottleOverrideMs()?.let { return it }
        val exponent = (consecutiveFailures - FIRST_LOCKOUT_FAILURE).coerceAtMost(30)
        var delay = BASE_LOCKOUT_MILLIS
        repeat(exponent) { delay = (delay * 2L).coerceAtMost(MAX_LOCKOUT_MILLIS) }
        return delay
    }

    fun remainingMillis(state: State, nowEpochMillis: Long): Long =
        max(0L, state.lockedUntilEpochMillis - nowEpochMillis)

    fun retryAfterSeconds(remainingMillis: Long): Int {
        val remaining = remainingMillis.coerceAtLeast(0L)
        val seconds = remaining / 1_000L + if (remaining % 1_000L == 0L) 0L else 1L
        return seconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun reset(): State = State()
}

sealed interface AppLockUnlockResult {
    data object Unlocked : AppLockUnlockResult
    data object Incorrect : AppLockUnlockResult
    data class RateLimited(val remainingMillis: Long) : AppLockUnlockResult
}
