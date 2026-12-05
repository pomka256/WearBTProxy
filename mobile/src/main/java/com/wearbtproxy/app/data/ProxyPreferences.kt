package com.wearbtproxy.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ProxyConfig(
    val enabled: Boolean = true,
    val port: Int = ProxyPreferences.DEFAULT_PORT,
    val directFallbackEnabled: Boolean = false
)

object ProxyPreferences {
    const val DEFAULT_PORT = 10809

    private const val PREFS_NAME = "wearbtproxy_prefs"
    private const val KEY_ENABLED = "proxy_enabled"
    private const val KEY_PORT = "proxy_port"
    private const val KEY_DIRECT_FALLBACK = "direct_fallback_enabled"

    private val _config = MutableStateFlow(ProxyConfig())
    val config: StateFlow<ProxyConfig> = _config.asStateFlow()

    @Volatile
    private var initialized = false

    fun load(context: Context): ProxyConfig {
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val loaded = ProxyConfig(
            enabled = p.getBoolean(KEY_ENABLED, true),
            port = p.getInt(KEY_PORT, DEFAULT_PORT).coerceIn(1, 65535),
            directFallbackEnabled = p.getBoolean(KEY_DIRECT_FALLBACK, false)
        )
        _config.value = loaded
        initialized = true
        return loaded
    }

    fun getCurrent(context: Context): ProxyConfig {
        return if (initialized) _config.value else load(context)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        update(context) { it.copy(enabled = enabled) }
    }

    fun setPort(context: Context, port: Int) {
        update(context) { it.copy(port = port.coerceIn(1, 65535)) }
    }

    fun setDirectFallbackEnabled(context: Context, enabled: Boolean) {
        update(context) { it.copy(directFallbackEnabled = enabled) }
    }

    private inline fun update(context: Context, transform: (ProxyConfig) -> ProxyConfig) {
        val appContext = context.applicationContext
        val updated = transform(getCurrent(appContext))
        _config.value = updated
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, updated.enabled)
            .putInt(KEY_PORT, updated.port)
            .putBoolean(KEY_DIRECT_FALLBACK, updated.directFallbackEnabled)
            .apply()
    }
}
