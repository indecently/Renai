package com.birkneo.Renai.util

internal object AppLockLifecyclePolicy {
    const val BACKGROUND_GRACE_PERIOD_MILLIS = 30_000L

    fun shouldRelock(backgroundedAtMillis: Long?, nowMillis: Long): Boolean {
        val backgroundedAt = backgroundedAtMillis ?: return false
        val graceMillis = com.birkneo.Renai.debug.DebugFaultHooks.appLockGracePeriodOverrideMs()
            ?: BACKGROUND_GRACE_PERIOD_MILLIS
        return nowMillis >= backgroundedAt &&
            nowMillis - backgroundedAt >= graceMillis
    }
}
