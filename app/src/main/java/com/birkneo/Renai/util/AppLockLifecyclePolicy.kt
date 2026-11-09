package com.birkneo.Renai.util

internal object AppLockLifecyclePolicy {
    const val BACKGROUND_GRACE_PERIOD_MILLIS = 30_000L

    fun shouldRelock(backgroundedAtMillis: Long?, nowMillis: Long): Boolean {
        val backgroundedAt = backgroundedAtMillis ?: return false
        return nowMillis >= backgroundedAt &&
            nowMillis - backgroundedAt >= BACKGROUND_GRACE_PERIOD_MILLIS
    }
}
