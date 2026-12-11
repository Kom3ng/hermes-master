package moe.okay.hermes_master.core.network

import moe.okay.hermes_master.core.model.GatewayCloseCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesReconnectPolicyTest {
    @Test
    fun fatalVsRetryableCloseCodes_matchContract() {
        assertTrue(HermesReconnectPolicy.isFatalCloseCode(GatewayCloseCodes.UNAUTHORIZED))
        assertTrue(HermesReconnectPolicy.isFatalCloseCode(GatewayCloseCodes.FORBIDDEN))
        assertTrue(HermesReconnectPolicy.isFatalCloseCode(GatewayCloseCodes.LOOPBACK_ONLY))

        assertFalse(HermesReconnectPolicy.isFatalCloseCode(GatewayCloseCodes.INTERNAL_ERROR))
        assertFalse(HermesReconnectPolicy.isFatalCloseCode(GatewayCloseCodes.TRY_AGAIN_LATER))
        assertFalse(HermesReconnectPolicy.isFatalCloseCode(GatewayCloseCodes.GATEWAY_UNAVAILABLE))
        assertFalse(HermesReconnectPolicy.isFatalCloseCode(GatewayCloseCodes.GATEWAY_LOST))
    }

    @Test
    fun awsFullJitter_clampsWithinCapAndHandlesHighAttempts() {
        assertEquals(300L, HermesReconnectPolicy.computeDelayMs(attempt = 0, randomFraction = 1.0))
        assertEquals(0L, HermesReconnectPolicy.computeDelayMs(attempt = 3, randomFraction = 0.0))
        assertEquals(1_200L, HermesReconnectPolicy.computeDelayMs(attempt = 2, randomFraction = 1.0))
        assertEquals(7_500L, HermesReconnectPolicy.computeDelayMs(attempt = 10, randomFraction = 0.5))
        assertEquals(15_000L, HermesReconnectPolicy.computeDelayMs(attempt = 999, randomFraction = 1.0))
    }

    @Test
    fun stableOpenResetRule_requiresAtLeast5000Ms() {
        assertFalse(HermesReconnectPolicy.shouldResetAttempts(0L))
        assertFalse(HermesReconnectPolicy.shouldResetAttempts(4_999L))
        assertTrue(HermesReconnectPolicy.shouldResetAttempts(5_000L))
        assertTrue(HermesReconnectPolicy.shouldResetAttempts(25_000L))
    }
}
