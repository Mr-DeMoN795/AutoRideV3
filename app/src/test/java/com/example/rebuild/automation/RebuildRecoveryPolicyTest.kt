package com.example.rebuild.automation

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RebuildRecoveryPolicyTest {

    @Test
    fun `render burst stays bounded at 2 8 16 32 ms`() {
        assertArrayEquals(longArrayOf(2L, 8L, 16L, 32L), RebuildRecoveryPolicy.BURST_DELAYS_MS)
    }

    @Test
    fun `supported foreground recovery is 100 ms`() {
        assertEquals(100L, RebuildRecoveryPolicy.recoveryDelayMs(true))
        assertEquals(100L, RebuildRecoveryPolicy.SUPPORTED_RECOVERY_MS)
    }

    @Test
    fun `unsupported foreground recovery is 500 ms`() {
        assertEquals(500L, RebuildRecoveryPolicy.recoveryDelayMs(false))
        assertEquals(500L, RebuildRecoveryPolicy.UNSUPPORTED_RECOVERY_MS)
    }

    @Test
    fun `unknown startup state stays on responsive supported cadence`() {
        assertEquals(100L, RebuildRecoveryPolicy.recoveryDelayMs(null))
    }

    @Test
    fun `unsupported foreground departure requires two recovery observations`() {
        assertEquals(2, RebuildRecoveryPolicy.REQUIRED_UNSUPPORTED_OBSERVATIONS)
    }

    @Test
    fun `periodic recovery never becomes a permanent two millisecond poll`() {
        assertTrue(RebuildRecoveryPolicy.SUPPORTED_RECOVERY_MS > RebuildRecoveryPolicy.BURST_DELAYS_MS.first())
        assertTrue(RebuildRecoveryPolicy.UNSUPPORTED_RECOVERY_MS > RebuildRecoveryPolicy.SUPPORTED_RECOVERY_MS)
    }
}
