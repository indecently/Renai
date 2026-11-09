package com.birkneo.Renai.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockLifecyclePolicyTest {
    @Test
    fun doesNotRelockDuringTheBackgroundGracePeriod() {
        assertFalse(AppLockLifecyclePolicy.shouldRelock(null, 40_000L))
        assertFalse(AppLockLifecyclePolicy.shouldRelock(10_000L, 39_999L))
    }

    @Test
    fun relocksAtTheGracePeriodBoundaryAndAfterward() {
        val backgroundedAt = 10_000L
        val timeout = AppLockLifecyclePolicy.BACKGROUND_GRACE_PERIOD_MILLIS

        assertTrue(AppLockLifecyclePolicy.shouldRelock(backgroundedAt, backgroundedAt + timeout))
        assertTrue(AppLockLifecyclePolicy.shouldRelock(backgroundedAt, backgroundedAt + timeout + 1L))
    }

    @Test
    fun ignoresAnElapsedTimeValueEarlierThanTheBackgroundTimestamp() {
        assertFalse(AppLockLifecyclePolicy.shouldRelock(10_000L, 9_999L))
    }
}
