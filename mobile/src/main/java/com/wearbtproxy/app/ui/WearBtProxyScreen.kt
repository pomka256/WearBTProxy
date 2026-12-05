package com.wearbtproxy.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearbtproxy.app.data.ProxyConfig
import com.wearbtproxy.app.data.ProxyPreferences
import com.wearbtproxy.app.proxy.PhoneProxySnapshot
import com.wearbtproxy.app.ui.theme.AccentBlue
import com.wearbtproxy.app.ui.theme.GraphiteBg
import com.wearbtproxy.app.ui.theme.GraphiteInset
import com.wearbtproxy.app.ui.theme.GraphiteStroke
import com.wearbtproxy.app.ui.theme.GraphiteSurface
import com.wearbtproxy.app.ui.theme.GraphiteSurfaceHigh
import com.wearbtproxy.app.ui.theme.StatusError
import com.wearbtproxy.app.ui.theme.StatusSuccess
import com.wearbtproxy.app.ui.theme.TextPrimary
import com.wearbtproxy.app.ui.theme.TextSecondary
import java.util.Locale

private val CardShape = RoundedCornerShape(14.dp)
private val InnerShape = RoundedCornerShape(12.dp)

private data class PortPreset(val port: Int, val label: String)

private val PORT_PRESETS = listOf(
    PortPreset(10809, "10809 (v2rayNG / Happ)"),
    PortPreset(2080, "2080 (NekoBox)"),
    PortPreset(7890, "7890 (Clash)"),
    PortPreset(8080, "8080 (HTTP)")
)

private const val WATCH_ADB_BASIC_COMMANDS =
    "adb shell settings put global private_dns_mode off\n" +
        "adb shell settings delete global private_dns_specifier\n" +
        "adb shell settings put global http_proxy 127.0.0.1:8899"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WearBtProxyScreen(
    appPackageName: String,
    config: ProxyConfig,
    proxySnapshot: PhoneProxySnapshot,
    localPortProbeResult: Pair<Boolean, String>?,
    isIgnoringBatteryOptimizations: Boolean,
    snackbarHostState: SnackbarHostState,
    onToggleProxy: (Boolean) -> Unit,
    onToggleDirectFallback: (Boolean) -> Unit,
    onSavePort: (Int) -> Unit,
    onProbeLocalPort: (Int) -> Unit,
    onRunWatchE2eTest: () -> Unit,
    onRefreshWatchNode: () -> Unit,
    onRequestBatteryOptimizationClick: () -> Unit,
    onCopyAdbCommandsClick: (label: String, commands: String) -> Unit
) {
    var portInput by remember(config.port) { mutableStateOf(config.port.toString()) }
    val parsedPort = portInput.toIntOrNull()
    val isPortValid = parsedPort != null && parsedPort in 1..65535
    val hasPendingPortChange = isPortValid && parsedPort != config.port

    val permissionCommand = "adb shell pm grant $appPackageName android.permission.WRITE_SECURE_SETTINGS"
    val allAdbCommands = "$WATCH_ADB_BASIC_COMMANDS\n$permissionCommand"

    val statusColor = when {
        !config.enabled -> TextSecondary
        proxySnapshot.activeConnections > 0 -> StatusSuccess
        else -> AccentBlue
    }
    val statusLabel = when {
        !config.enabled -> "Выключен"
        proxySnapshot.activeConnections > 0 -> "Трафик (${proxySnapshot.activeConnections})"
        else -> "Ожидание"
    }

    Scaffold(
        containerColor = GraphiteBg,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "WearBTProxy",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Text(
                        text = "Bluetooth-мост для Wear OS без Wi-Fi и Hotspot",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
                Surface(
                    shape = InnerShape,
                    color = GraphiteSurface,
                    border = BorderStroke(1.dp, GraphiteStroke)
                ) {
                    Text(
                        text = statusLabel,
                        color = statusColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Bridge toggle, port configuration & direct fallback
            Card(
                shape = CardShape,
                colors = CardDefaults.cardColors(containerColor = GraphiteSurface),
                border = BorderStroke(1.dp, GraphiteStroke)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleProxy(!config.enabled) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Bluetooth-мост ChannelClient",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                            Text(
                                text = "Принимает трафик с часов (127.0.0.1:8899) и отправляет в локальный HTTP-порт VPN",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = config.enabled,
                            onCheckedChange = onToggleProxy,
                            colors = switchColors()
                        )
                    }

                    HorizontalDivider(color = GraphiteStroke)

                    Text(
                        text = "Локальный HTTP-порт VPN-клиента (127.0.0.1)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PORT_PRESETS.forEach { preset ->
                            val selected = config.port == preset.port
                            Surface(
                                shape = InnerShape,
                                color = if (selected) AccentBlue.copy(alpha = 0.16f) else GraphiteSurfaceHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) AccentBlue else GraphiteStroke
                                ),
                                modifier = Modifier
                                    .clip(InnerShape)
                                    .clickable {
                                        portInput = preset.port.toString()
                                        onSavePort(preset.port)
                                    }
                            ) {
                                Text(
                                    text = preset.label,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) AccentBlue else TextSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = portInput,
                            onValueChange = { raw ->
                                if (raw.length <= 5 && raw.all { it.isDigit() }) {
                                    portInput = raw
                                }
                            },
                            singleLine = true,
                            isError = portInput.isNotEmpty() && !isPortValid,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            label = { Text("Свой порт (1-65535)") },
                            placeholder = { Text(ProxyPreferences.DEFAULT_PORT.toString()) },
                            shape = InnerShape,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentBlue,
                                unfocusedBorderColor = GraphiteStroke,
                                focusedLabelColor = AccentBlue,
                                unfocusedLabelColor = TextSecondary,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedContainerColor = GraphiteInset,
                                unfocusedContainerColor = GraphiteInset
                            ),
                            modifier = Modifier.weight(1f)
                        )

                        Button(
                            onClick = {
                                if (parsedPort != null && isPortValid) {
                                    onSavePort(parsedPort)
                                }
                            },
                            enabled = hasPendingPortChange,
                            shape = InnerShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentBlue,
                                contentColor = GraphiteBg,
                                disabledContainerColor = GraphiteSurfaceHigh,
                                disabledContentColor = TextSecondary
                            ),
                            modifier = Modifier.height(52.dp)
                        ) {
                            Text("Сохранить", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            val target = parsedPort?.takeIf { it in 1..65535 } ?: config.port
                            onProbeLocalPort(target)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = InnerShape,
                        border = BorderStroke(1.dp, GraphiteStroke),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NetworkCheck,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Проверить доступность 127.0.0.1:${parsedPort ?: config.port}")
                    }

                    localPortProbeResult?.let { (ok, message) ->
                        StatusBanner(ok = ok, text = message)
                    }

                    HorizontalDivider(color = GraphiteStroke)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleDirectFallback(!config.directFallbackEnabled) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Прямой выход, если порт VPN недоступен",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                            Text(
                                text = "Если VPN выключен и порт не отвечает, телефон пустит трафик часов напрямую в интернет",
                                fontSize = 11.sp,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = config.directFallbackEnabled,
                            onCheckedChange = onToggleDirectFallback,
                            colors = switchColors()
                        )
                    }
                }
            }

            // Watch connection, traffic stats & End-to-End test
            Card(
                shape = CardShape,
                colors = CardDefaults.cardColors(containerColor = GraphiteSurface),
                border = BorderStroke(1.dp, GraphiteStroke)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BluetoothConnected,
                                contentDescription = null,
                                tint = AccentBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "Часы: ${proxySnapshot.connectedWatchName ?: "не найдены"}",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (proxySnapshot.connectedWatchName != null) StatusSuccess else TextPrimary
                                )
                                val fallbackNote = if (proxySnapshot.fallbackConnections > 0) {
                                    " | Прямых: ${proxySnapshot.fallbackConnections}"
                                } else {
                                    ""
                                }
                                Text(
                                    text = "Каналов: ${proxySnapshot.totalConnections}$fallbackNote | " +
                                        "↑ ${formatBytes(proxySnapshot.bytesUp)}  ↓ ${formatBytes(proxySnapshot.bytesDown)}",
                                    fontSize = 12.sp,
                                    color = TextSecondary
                                )
                            }
                        }
                        IconButton(onClick = onRefreshWatchNode) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Обновить статус часов",
                                tint = AccentBlue
                            )
                        }
                    }

                    Button(
                        onClick = onRunWatchE2eTest,
                        enabled = !proxySnapshot.e2eTestInProgress,
                        modifier = Modifier.fillMaxWidth(),
                        shape = InnerShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentBlue,
                            contentColor = GraphiteBg,
                            disabledContainerColor = GraphiteSurfaceHigh,
                            disabledContentColor = TextSecondary
                        )
                    ) {
                        if (proxySnapshot.e2eTestInProgress) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = AccentBlue
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Проверка через часы...", fontWeight = FontWeight.SemiBold)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Тест соединения через часы", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    proxySnapshot.e2eTestResult?.let { (ok, msg) ->
                        StatusBanner(ok = ok, text = msg)
                    }

                    proxySnapshot.lastError?.let { errorText ->
                        StatusBanner(ok = false, text = "Последняя ошибка: $errorText")
                    }
                }
            }

            // Battery optimization exemption
            Card(
                shape = CardShape,
                colors = CardDefaults.cardColors(containerColor = GraphiteSurface),
                border = BorderStroke(1.dp, GraphiteStroke)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BatteryChargingFull,
                            contentDescription = null,
                            tint = if (isIgnoringBatteryOptimizations) StatusSuccess else AccentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "Работа в фоне",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                            Text(
                                text = if (isIgnoringBatteryOptimizations) {
                                    "Исключение из оптимизации батареи активно (в простое тратит 0%)"
                                } else {
                                    "Разрешите работу без ограничений, чтобы система не обрывала каналы при погасшем экране"
                                },
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                    }

                    if (!isIgnoringBatteryOptimizations) {
                        OutlinedButton(
                            onClick = onRequestBatteryOptimizationClick,
                            modifier = Modifier.fillMaxWidth(),
                            shape = InnerShape,
                            border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.65f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentBlue)
                        ) {
                            Text("Отключить оптимизацию батареи", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Surface(
                            shape = InnerShape,
                            color = GraphiteInset,
                            border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = StatusSuccess,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Ограничения батареи отключены",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StatusSuccess
                                )
                            }
                        }
                    }
                }
            }

            // Watch ADB setup snippet
            Card(
                shape = CardShape,
                colors = CardDefaults.cardColors(containerColor = GraphiteSurface),
                border = BorderStroke(1.dp, GraphiteStroke)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "Настройка часов через ADB",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                            Text(
                                text = "Включите авто-управление прокси через WRITE_SECURE_SETTINGS или задайте http_proxy вручную",
                                fontSize = 11.sp,
                                color = TextSecondary
                            )
                        }
                    }

                    Surface(
                        shape = InnerShape,
                        color = GraphiteInset,
                        border = BorderStroke(1.dp, GraphiteStroke),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "# 1. Базовая настройка (1 раз):",
                                fontSize = 11.sp,
                                color = AccentBlue
                            )
                            Text(
                                text = WATCH_ADB_BASIC_COMMANDS,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextSecondary
                            )
                            Text(
                                text = "# 2. Право авто-переключения и авто-сброса:",
                                fontSize = 11.sp,
                                color = AccentBlue
                            )
                            Text(
                                text = permissionCommand,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextSecondary
                            )
                        }
                    }

                    Button(
                        onClick = { onCopyAdbCommandsClick("Все команды ADB", allAdbCommands) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = InnerShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentBlue,
                            contentColor = GraphiteBg
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Копировать все команды", fontWeight = FontWeight.SemiBold)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onCopyAdbCommandsClick("Команды базовой настройки", WATCH_ADB_BASIC_COMMANDS)
                            },
                            modifier = Modifier.weight(1f),
                            shape = InnerShape,
                            border = BorderStroke(1.dp, GraphiteStroke),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                        ) {
                            Text("Базовая настройка", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                onCopyAdbCommandsClick("Команда выдачи прав", permissionCommand)
                            },
                            modifier = Modifier.weight(1f),
                            shape = InnerShape,
                            border = BorderStroke(1.dp, GraphiteStroke),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                        ) {
                            Text("Выдача прав", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(ok: Boolean, text: String) {
    val color = if (ok) StatusSuccess else StatusError
    Surface(
        shape = InnerShape,
        color = GraphiteInset,
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = color,
            modifier = Modifier.padding(10.dp)
        )
    }
}

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = GraphiteBg,
    checkedTrackColor = AccentBlue,
    uncheckedThumbColor = TextSecondary,
    uncheckedTrackColor = GraphiteSurfaceHigh,
    uncheckedBorderColor = GraphiteStroke
)

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
