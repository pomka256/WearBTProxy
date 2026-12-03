package com.wearbtproxy.wear

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {

    private lateinit var statusText: TextView
    private lateinit var nodeText: TextView
    private lateinit var statsText: TextView
    private lateinit var checkText: TextView
    private lateinit var toggleButton: Button
    private lateinit var testButton: Button
    private lateinit var batteryButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#111113"))
            isFillViewport = true
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(32, 44, 32, 60)
        }

        val titleText = TextView(this).apply {
            text = "WearBTProxy"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }

        statusText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#F4F4F5"))
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 4)
        }

        nodeText = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#A1A1AA"))
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 6)
        }

        statsText = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 12)
        }

        toggleButton = Button(this).apply {
            textSize = 12f
            setOnClickListener {
                if (ProxyState.snapshot.value.isRunning) {
                    WatchProxyService.stop(this@MainActivity)
                } else {
                    WatchProxyService.start(this@MainActivity)
                }
            }
        }

        testButton = Button(this).apply {
            text = "Проверить мост"
            textSize = 12f
            setOnClickListener { runEndToEndTest() }
        }

        batteryButton = Button(this).apply {
            text = "Без ограничений батареи"
            textSize = 11f
            setOnClickListener { requestBatteryExemption() }
        }

        checkText = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#6EE7B7"))
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 0)
        }

        container.addView(titleText)
        container.addView(statusText)
        container.addView(nodeText)
        container.addView(statsText)
        container.addView(toggleButton)
        container.addView(testButton)
        container.addView(batteryButton)
        container.addView(checkText)
        root.addView(container)
        setContentView(root)

        if (ProxyConfig.isEnabled(this)) {
            WatchProxyService.start(this)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                refreshConnectedNode()
                ProxyState.snapshot.collect { snap ->
                    renderSnapshot(snap)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateBatteryButtonVisibility()
        lifecycleScope.launch { refreshConnectedNode() }
    }

    private fun renderSnapshot(snap: ProxyStatusSnapshot) {
        statusText.text = if (snap.isRunning) {
            "Активен: ${ProxyConfig.LOCAL_HOST}:${ProxyConfig.LOCAL_PORT}"
        } else {
            "Остановлен"
        }
        statusText.setTextColor(
            if (snap.isRunning) Color.parseColor("#6EE7B7") else Color.parseColor("#FCA5A5")
        )
        nodeText.text = "Телефон: ${snap.connectedNodeName ?: "не найден"}"
        statsText.text = "Активных: ${snap.activeConnections} | Всего: ${snap.totalConnections}\n" +
            "↑ ${formatBytes(snap.bytesUp)}  ↓ ${formatBytes(snap.bytesDown)}"
        toggleButton.text = if (snap.isRunning) "Остановить прокси" else "Запустить прокси"

        val note = snap.lastCheckMessage ?: snap.lastError
        checkText.text = note ?: ""
        checkText.setTextColor(
            if (snap.lastError != null && snap.lastCheckMessage == null) {
                Color.parseColor("#FCA5A5")
            } else {
                Color.parseColor("#6EE7B7")
            }
        )
    }

    private suspend fun refreshConnectedNode() {
        val name = withContext(Dispatchers.IO) {
            runCatching {
                val nodes = Tasks.await(
                    Wearable.getNodeClient(this@MainActivity).connectedNodes,
                    4,
                    TimeUnit.SECONDS
                )
                (nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull())?.displayName
            }.getOrNull()
        }
        ProxyState.setConnectedNode(name)
    }

    private fun runEndToEndTest() {
        ProxyState.setCheckMessage("Проверка через Bluetooth...")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    Socket().use { socket ->
                        socket.soTimeout = 10_000
                        socket.connect(
                            InetSocketAddress(ProxyConfig.LOCAL_HOST, ProxyConfig.LOCAL_PORT),
                            4_000
                        )
                        val req = "GET http://connectivitycheck.gstatic.com/generate_204 HTTP/1.1\r\n" +
                            "Host: connectivitycheck.gstatic.com\r\n" +
                            "Connection: close\r\n\r\n"
                        socket.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                        socket.getOutputStream().flush()
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                        val statusLine = reader.readLine() ?: "пустой ответ"
                        "OK: $statusLine"
                    }
                }.getOrElse { e ->
                    "Ошибка: ${e.message}"
                }
            }
            ProxyState.setCheckMessage(result)
            refreshConnectedNode()
        }
    }

    private fun updateBatteryButtonVisibility() {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        val ignoring = pm?.isIgnoringBatteryOptimizations(packageName) == true
        batteryButton.visibility = if (ignoring) Button.GONE else Button.VISIBLE
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
            )
        }
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024 -> "${bytes}B"
            bytes < 1024 * 1024 -> String.format(Locale.US, "%.1fKB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.2fMB", bytes / (1024.0 * 1024.0))
        }
    }
}
