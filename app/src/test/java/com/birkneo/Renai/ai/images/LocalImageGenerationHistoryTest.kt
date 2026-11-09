package com.birkneo.Renai.ai.images

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalImageGenerationHistoryTest {
    @Test
    fun acceptsPersistedIntegerSeeds() {
        assertEquals(-731, generatedImageSeedFromHistoryValue(-731))
        assertEquals(2_147_483_647, generatedImageSeedFromHistoryValue(2_147_483_647L))
    }

    @Test
    fun legacyAndInvalidSeedEntriesRemainReadableWithoutARepeatSeed() {
        assertNull(generatedImageSeedFromHistoryValue(null))
        assertNull(generatedImageSeedFromHistoryValue("invalid"))
        assertNull(generatedImageSeedFromHistoryValue(Long.MAX_VALUE))
    }
}
