package com.wearbtproxy.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectBackoffAndStatusTest {

    @Test
    fun backoff_scalesExponentiallyAndCapsAtMaxDelay() {
        val backoff = ReconnectBackoff(initialDelayMs = 500L, factor = 2.0, maxDelayMs = 4_000L)
        assertEquals(0, backoff.currentAttemptCount())
        assertEquals(500L, backoff.nextDelayMs())
        assertEquals(1_000L, backoff.nextDelayMs())
        assertEquals(2_000L, backoff.nextDelayMs())
        assertEquals(4_000L, backoff.nextDelayMs())
        assertEquals(4_000L, backoff.nextDelayMs())
        assertEquals(5, backoff.currentAttemptCount())

        backoff.reset()
        assertEquals(0, backoff.currentAttemptCount())
        assertEquals(500L, backoff.nextDelayMs())
    }

    @Test
    fun bridgeStatusResolver_returnsExpectedTransparentHealthStates() {
        assertEquals(
            BridgeHealth.PROXY_STOPPED,
            BridgeStatusResolver.resolve(
                isServiceRunning = false,
                isPhoneConnected = true,
                hasUpstreamInternetError = false
            )
        )
        assertEquals(
            BridgeHealth.NO_PHONE_CONNECTION,
            BridgeStatusResolver.resolve(
                isServiceRunning = true,
                isPhoneConnected = false,
                hasUpstreamInternetError = false
            )
        )
        assertEquals(
            BridgeHealth.NO_PHONE_INTERNET,
            BridgeStatusResolver.resolve(
                isServiceRunning = true,
                isPhoneConnected = true,
                hasUpstreamInternetError = true
            )
        )
        assertEquals(
            BridgeHealth.CONNECTED_WORKING,
            BridgeStatusResolver.resolve(
                isServiceRunning = true,
                isPhoneConnected = true,
                hasUpstreamInternetError = false
            )
        )
    }
}
