package com.birkneo.Renai.ai

/** Keeps the inference wake lock below Android's bounded acquisition timeout. */
internal object ModelPersistenceWakeLockPolicy {
    const val ACQUISITION_TIMEOUT_MILLIS = 10 * 60 * 1_000L
    const val RENEWAL_INTERVAL_MILLIS = 8 * 60 * 1_000L

}
