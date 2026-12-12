package com.wearbtproxy.wear

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class ProxyStatusSnapshot(
    val isRunning: Boolean = false,
    val connectedNodeName: String? = null,
    val isPhoneConnected: Boolean = false,
    val hasWriteSecureSettings: Boolean = false,
    val systemHttpProxy: String = "",
    val autoResetEnabled: Boolean = true,
    val activeConnections: Int = 0,
    val totalConnections: Long = 0L,
    val bytesUp: Long = 0L,
    val bytesDown: Long = 0L,
    val lastError: String? = null,
    val hasUpstreamInternetError: Boolean = false,
    val lastCheckOk: Boolean? = null,
    val lastCheckMessage: String? = null
) {
    val health: BridgeHealth
        get() = BridgeStatusResolver.resolve(
            isServiceRunning = isRunning,
            isPhoneConnected = isPhoneConnected,
            hasUpstreamInternetError = hasUpstreamInternetError
        )
}

object ProxyState {
    private val _snapshot = MutableStateFlow(ProxyStatusSnapshot())
    val snapshot: StateFlow<ProxyStatusSnapshot> = _snapshot.asStateFlow()

    private val activeCounter = AtomicInteger(0)
    private val totalCounter = AtomicLong(0)
    private val upCounter = AtomicLong(0)
    private val downCounter = AtomicLong(0)

    fun setRunning(running: Boolean) {
        _snapshot.update {
            it.copy(
                isRunning = running,
                hasUpstreamInternetError = if (!running) false else it.hasUpstreamInternetError
            )
        }
    }

    fun setConnectedNode(name: String?) {
        _snapshot.update {
            it.copy(
                connectedNodeName = name,
                isPhoneConnected = name != null,
                hasUpstreamInternetError = if (name == null) false else it.hasUpstreamInternetError
            )
        }
    }

    fun setSystemProxyInfo(
        hasWriteSecureSettings: Boolean,
        systemHttpProxy: String,
        autoResetEnabled: Boolean
    ) {
        _snapshot.update {
            it.copy(
                hasWriteSecureSettings = hasWriteSecureSettings,
                systemHttpProxy = systemHttpProxy,
                autoResetEnabled = autoResetEnabled
            )
        }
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
        _snapshot.update {
            it.copy(
                bytesDown = total,
                hasUpstreamInternetError = false
            )
        }
    }

    fun setError(message: String?, upstreamInternetError: Boolean = false) {
        _snapshot.update {
            it.copy(
                lastError = message,
                hasUpstreamInternetError = upstreamInternetError
            )
        }
    }

    fun setCheckMessage(message: String?, ok: Boolean? = null, upstreamInternetError: Boolean? = null) {
        _snapshot.update { cur ->
            cur.copy(
                lastCheckMessage = message,
                lastCheckOk = ok,
                hasUpstreamInternetError = upstreamInternetError ?: cur.hasUpstreamInternetError
            )
        }
    }
}
