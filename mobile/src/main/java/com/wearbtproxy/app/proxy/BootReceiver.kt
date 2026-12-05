package com.wearbtproxy.app.proxy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wearbtproxy.app.data.ProxyPreferences

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (ProxyPreferences.getCurrent(context).enabled) {
                    PhoneProxyKeepAliveService.start(context)
                }
            }
        }
    }
}
