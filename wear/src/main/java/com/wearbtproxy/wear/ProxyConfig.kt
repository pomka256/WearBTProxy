package com.wearbtproxy.wear

import android.content.Context

object ProxyConfig {
    const val LOCAL_HOST = "127.0.0.1"
    const val LOCAL_PORT = 8899
    const val LOCAL_PROXY_VALUE = "$LOCAL_HOST:$LOCAL_PORT"
    const val CHANNEL_PATH = "/wearbtproxy/http_proxy"
    const val E2E_TEST_REQUEST_PATH = "/wearbtproxy/e2e_test_request"
    const val E2E_TEST_RESPONSE_PATH = "/wearbtproxy/e2e_test_response"
    const val PHONE_CAPABILITY = "wear_bt_proxy_phone"

    private const val PREFS_NAME = "wearbtproxy_watch_prefs"
    private const val KEY_ENABLED = "proxy_enabled"
    private const val KEY_AUTO_RESET = "auto_reset_without_bt"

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

    fun isAutoResetEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_RESET, true)
    }

    fun setAutoResetEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_RESET, enabled)
            .apply()
    }
}
