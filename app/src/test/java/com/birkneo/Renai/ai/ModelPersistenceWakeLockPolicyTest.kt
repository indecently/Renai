package com.birkneo.Renai.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPersistenceWakeLockPolicyTest {
    @Test
    fun renewalRunsBeforeTheBoundedWakeLockAcquisitionExpires() {
        assertTrue(
            ModelPersistenceWakeLockPolicy.RENEWAL_INTERVAL_MILLIS <
                ModelPersistenceWakeLockPolicy.ACQUISITION_TIMEOUT_MILLIS
        )
        assertEquals(
            2 * 60 * 1_000L,
            ModelPersistenceWakeLockPolicy.ACQUISITION_TIMEOUT_MILLIS -
                ModelPersistenceWakeLockPolicy.RENEWAL_INTERVAL_MILLIS
        )
    }
}
