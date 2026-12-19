package com.wearbtproxy.app.proxy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class FallbackLogEntry(
    val timestamp: String,
    val host: String,
    val resolvedIp: String,
    val ok: Boolean,
    val error: String? = null
)

data class PhoneProxySnapshot(
    val activeConnections: Int = 0,
    val totalConnections: Long = 0L,
    val fallbackConnections: Long = 0L,
    val bytesUp: Long = 0L,
    val bytesDown: Long = 0L,
    val keepAliveActive: Boolean = false,
    val connectedWatchName: String? = null,
    val lastError: String? = null,
    val e2eTestInProgress: Boolean = false,
    val e2eTestResult: Pair<Boolean, String>? = null,
    val fallbackLogs: List<FallbackLogEntry> = emptyList()
)

object PhoneProxyState {
    const val MAX_FALLBACK_LOGS = 12

    private val _snapshot = MutableStateFlow(PhoneProxySnapshot())
    val snapshot: StateFlow<PhoneProxySnapshot> = _snapshot.asStateFlow()

    private val activeCounter = AtomicInteger(0)
    private val totalCounter = AtomicLong(0)
    private val fallbackCounter = AtomicLong(0)
    private val upCounter = AtomicLong(0)
    private val downCounter = AtomicLong(0)
    private val timeFormatter = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss", Locale.US)
    }

    fun onConnectionOpened(): Int {
        val active = activeCounter.incrementAndGet()
        val total = totalCounter.incrementAndGet()
        _snapshot.update {
            it.copy(
                activeConnections = active,
                totalConnections = total,
                lastError = null
            )
        }
        return active
    }

    fun onDirectFallbackUsed() {
        val totalFallback = fallbackCounter.incrementAndGet()
        _snapshot.update { it.copy(fallbackConnections = totalFallback, lastError = null) }
    }

    fun recordFallbackAttempt(
        host: String,
        resolvedIp: String,
        ok: Boolean,
        error: String? = null
    ) {
        val ts = timeFormatter.get()?.format(Date()).orEmpty()
        val entry = FallbackLogEntry(
            timestamp = ts,
            host = host,
            resolvedIp = resolvedIp,
            ok = ok,
            error = error
        )
        _snapshot.update { current ->
            val updated = ArrayList<FallbackLogEntry>(MAX_FALLBACK_LOGS)
            updated.add(entry)
            val keep = (MAX_FALLBACK_LOGS - 1).coerceAtMost(current.fallbackLogs.size)
            for (i in 0 until keep) {
                updated.add(current.fallbackLogs[i])
            }
            current.copy(fallbackLogs = updated)
        }
    }

    fun clearFallbackLogs() {
        _snapshot.update { it.copy(fallbackLogs = emptyList()) }
    }

    fun onConnectionClosed(): Int {
        val active = activeCounter.decrementAndGet().coerceAtLeast(0)
        if (active == 0) {
            activeCounter.set(0)
        }
        _snapshot.update { it.copy(activeConnections = active) }
        return active
    }

    fun addBytesUp(delta: Long) {
        if (delta <= 0L) return
        val total = upCounter.addAndGet(delta)
        _snapshot.update { it.copy(bytesUp = total) }
    }

    fun addBytesDown(delta: Long) {
        if (delta <= 0L) return
        val total = downCounter.addAndGet(delta)
        _snapshot.update { it.copy(bytesDown = total) }
    }

    fun setKeepAliveActive(active: Boolean) {
        _snapshot.update { it.copy(keepAliveActive = active) }
    }

    fun setConnectedWatchName(name: String?) {
        _snapshot.update { it.copy(connectedWatchName = name) }
    }

    fun setError(message: String?) {
        _snapshot.update { it.copy(lastError = message) }
    }

    fun setE2eTestInProgress(inProgress: Boolean) {
        _snapshot.update { it.copy(e2eTestInProgress = inProgress) }
    }

    fun setE2eTestResult(result: Pair<Boolean, String>?) {
        _snapshot.update { it.copy(e2eTestInProgress = false, e2eTestResult = result) }
    }
}
