package com.wearbtproxy.wear

import android.content.Context

object ProxyConfig {
    const val LOCAL_HOST = "127.0.0.1"
    const val LOCAL_PORT = 8899
    const val CHANNEL_PATH = "/wearbtproxy/http_proxy"

    private const val PREFS_NAME = "wearbtproxy_watch_prefs"
    private const val KEY_ENABLED = "proxy_enabled"

    fun isEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }
}
