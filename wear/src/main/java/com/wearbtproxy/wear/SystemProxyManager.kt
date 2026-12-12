package com.wearbtproxy.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.wear.tiles.TileService
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.TimeUnit

object SystemProxyManager {
    private const val TAG = "SystemProxyManager"
    private const val DISABLED_PROXY = ":0"

    fun hasWriteSecureSettings(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context.applicationContext,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun readSystemHttpProxy(context: Context): String {
        val appContext = context.applicationContext
        return try {
            val raw = Settings.Global.getString(
                appContext.contentResolver,
                Settings.Global.HTTP_PROXY
            )?.trim().orEmpty()
            if (raw.isEmpty() || raw == DISABLED_PROXY) {
                appContext.getString(R.string.wear_val_off)
            } else {
                raw
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read HTTP_PROXY: ${e.message}")
            appContext.getString(R.string.wear_val_unknown)
        }
    }

    fun isSystemProxyPointingToBridge(context: Context): Boolean {
        return try {
            val raw = Settings.Global.getString(
                context.applicationContext.contentResolver,
                Settings.Global.HTTP_PROXY
            )?.trim()
            raw == ProxyConfig.LOCAL_PROXY_VALUE
        } catch (_: Exception) {
            false
        }
    }

    fun enableSystemHttpProxy(context: Context): Boolean {
        val appContext = context.applicationContext
        if (!hasWriteSecureSettings(appContext)) {
            refreshState(appContext)
            return false
        }
        return try {
            val ok = Settings.Global.putString(
                appContext.contentResolver,
                Settings.Global.HTTP_PROXY,
                ProxyConfig.LOCAL_PROXY_VALUE
            )
            refreshState(appContext)
            ok
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException setting HTTP_PROXY: ${e.message}")
            refreshState(appContext)
            false
        } catch (e: Exception) {
            Log.w(TAG, "Failed setting HTTP_PROXY: ${e.message}")
            refreshState(appContext)
            false
        }
    }

    fun resetSystemHttpProxy(context: Context): Boolean {
        val appContext = context.applicationContext
        if (!hasWriteSecureSettings(appContext)) {
            refreshState(appContext)
            return false
        }
        return try {
            val ok = Settings.Global.putString(
                appContext.contentResolver,
                Settings.Global.HTTP_PROXY,
                DISABLED_PROXY
            )
            refreshState(appContext)
            ok
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException resetting HTTP_PROXY: ${e.message}")
            refreshState(appContext)
            false
        } catch (e: Exception) {
            Log.w(TAG, "Failed resetting HTTP_PROXY: ${e.message}")
            refreshState(appContext)
            false
        }
    }

    fun refreshState(context: Context) {
        val appContext = context.applicationContext
        ProxyState.setSystemProxyInfo(
            hasWriteSecureSettings = hasWriteSecureSettings(appContext),
            systemHttpProxy = readSystemHttpProxy(appContext),
            autoResetEnabled = ProxyConfig.isAutoResetEnabled(appContext)
        )
    }

    fun findConnectedPhoneNode(context: Context): Node? {
        val appContext = context.applicationContext
        val byCapability = runCatching {
            val info = Tasks.await(
                Wearable.getCapabilityClient(appContext).getCapability(
                    ProxyConfig.PHONE_CAPABILITY,
                    CapabilityClient.FILTER_REACHABLE
                ),
                3,
                TimeUnit.SECONDS
            )
            info.nodes.firstOrNull { it.isNearby } ?: info.nodes.firstOrNull()
        }.getOrNull()

        if (byCapability != null) return byCapability

        return runCatching {
            val nodes = Tasks.await(
                Wearable.getNodeClient(appContext).connectedNodes,
                3,
                TimeUnit.SECONDS
            )
            nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
        }.getOrNull()
    }

    @Synchronized
    fun syncForPeerAndServiceState(
        context: Context,
        isPeerConnected: Boolean? = null,
        isServiceRunning: Boolean = ProxyState.snapshot.value.isRunning
    ) {
        val appContext = context.applicationContext
        val connected = isPeerConnected ?: ProxyState.snapshot.value.isPhoneConnected
        val hasPerm = hasWriteSecureSettings(appContext)
        val autoReset = ProxyConfig.isAutoResetEnabled(appContext)
        val desiredEnabled = ProxyConfig.isEnabled(appContext)

        if (hasPerm) {
            if (!isServiceRunning || !desiredEnabled) {
                if (isSystemProxyPointingToBridge(appContext)) {
                    resetSystemHttpProxy(appContext)
                }
            } else if (autoReset) {
                if (connected) {
                    if (!isSystemProxyPointingToBridge(appContext)) {
                        enableSystemHttpProxy(appContext)
                    }
                } else {
                    if (isSystemProxyPointingToBridge(appContext)) {
                        resetSystemHttpProxy(appContext)
                    }
                }
            } else {
                if (!isSystemProxyPointingToBridge(appContext)) {
                    enableSystemHttpProxy(appContext)
                }
            }
        }

        refreshState(appContext)
        requestTileUpdate(appContext)
    }

    fun requestTileUpdate(context: Context) {
        runCatching {
            TileService.getUpdater(context.applicationContext)
                .requestUpdate(ProxyTileService::class.java)
        }
    }
}
