package com.wearbtproxy.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import com.wearbtproxy.app.data.ProxyPreferences
import com.wearbtproxy.app.proxy.PhoneProxyCoordinator
import com.wearbtproxy.app.proxy.PhoneProxyState
import com.wearbtproxy.app.ui.WearBtProxyScreen
import com.wearbtproxy.app.ui.theme.WearBtProxyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        ProxyPreferences.load(this)

        setContent {
            WearBtProxyTheme {
                val config by ProxyPreferences.config.collectAsState()
                val proxySnapshot by PhoneProxyState.snapshot.collectAsState()
                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                val lifecycleOwner = LocalLifecycleOwner.current

                var isIgnoringBattery by remember { mutableStateOf(checkIgnoringBattery()) }
                var probeResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            isIgnoringBattery = checkIgnoringBattery()
                            scope.launch { refreshConnectedWatch() }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                WearBtProxyScreen(
                    appPackageName = packageName,
                    config = config,
                    proxySnapshot = proxySnapshot,
                    localPortProbeResult = probeResult,
                    isIgnoringBatteryOptimizations = isIgnoringBattery,
                    snackbarHostState = snackbarHostState,
                    onToggleProxy = { enabled ->
                        ProxyPreferences.setEnabled(this, enabled)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (enabled) "Bluetooth-мост включён" else "Bluetooth-мост отключён"
                            )
                        }
                    },
                    onToggleDirectFallback = { enabled ->
                        ProxyPreferences.setDirectFallbackEnabled(this, enabled)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (enabled) {
                                    "Прямой выход при недоступном VPN включён"
                                } else {
                                    "Прямой выход при недоступном VPN отключён"
                                }
                            )
                        }
                    },
                    onSavePort = { port ->
                        ProxyPreferences.setPort(this, port)
                        probeResult = null
                        scope.launch {
                            snackbarHostState.showSnackbar("Сохранён порт: 127.0.0.1:$port")
                        }
                    },
                    onProbeLocalPort = { port ->
                        scope.launch {
                            probeResult = probeLocalSocket(port)
                        }
                    },
                    onRunWatchE2eTest = {
                        scope.launch {
                            PhoneProxyCoordinator.runWatchE2eTest(this@MainActivity)
                        }
                    },
                    onRefreshWatchNode = {
                        scope.launch { refreshConnectedWatch() }
                    },
                    onRequestBatteryOptimizationClick = {
                        requestBatteryExemption()
                    },
                    onCopyAdbCommandsClick = { label, commands ->
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("WearBTProxy ADB", commands))
                        scope.launch {
                            snackbarHostState.showSnackbar("$label скопированы")
                        }
                    }
                )
            }
        }
    }

    private suspend fun probeLocalSocket(port: Int): Pair<Boolean, String> {
        return withContext(Dispatchers.IO) {
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                }
                true to "OK: локальный прокси отвечает на 127.0.0.1:$port"
            }.getOrElse { e ->
                val msg = e.message.orEmpty()
                val friendly = when {
                    e is ConnectException || msg.contains("ECONNREFUSED", ignoreCase = true) ->
                        "Порт 127.0.0.1:$port недоступен — проверьте, включён ли VPN и локальный HTTP-порт"
                    e is SocketTimeoutException ->
                        "Таймаут подключения к 127.0.0.1:$port — проверьте VPN-клиент"
                    else ->
                        "Порт 127.0.0.1:$port недоступен (${msg.ifBlank { "проверьте VPN-клиент" }})"
                }
                false to friendly
            }
        }
    }

    private suspend fun refreshConnectedWatch() {
        val watchName = withContext(Dispatchers.IO) {
            runCatching {
                val nodes = Tasks.await(
                    Wearable.getNodeClient(this@MainActivity).connectedNodes,
                    3,
                    TimeUnit.SECONDS
                )
                (nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull())?.displayName
            }.getOrNull()
        }
        PhoneProxyState.setConnectedWatchName(watchName)
    }

    private fun checkIgnoringBattery(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }
}
