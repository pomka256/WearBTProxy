package com.wearbtproxy.wear

class ReconnectBackoff(
    private val initialDelayMs: Long = 500L,
    private val factor: Double = 2.0,
    private val maxDelayMs: Long = 30_000L
) {
    private var currentDelayMs: Long = initialDelayMs
    private var attempts: Int = 0

    @Synchronized
    fun nextDelayMs(): Long {
        val delay = currentDelayMs
        attempts += 1
        val next = (currentDelayMs * factor).toLong().coerceAtLeast(delay)
        currentDelayMs = next.coerceAtMost(maxDelayMs)
        return delay
    }

    @Synchronized
    fun currentAttemptCount(): Int = attempts

    @Synchronized
    fun reset() {
        currentDelayMs = initialDelayMs
        attempts = 0
    }
}
