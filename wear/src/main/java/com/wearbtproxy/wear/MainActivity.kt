package com.wearbtproxy.wear

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Switch
import androidx.wear.compose.material.SwitchDefaults
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.material.ToggleChipDefaults
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val GraphiteBg = Color(0xFF111113)
private val GraphiteSurface = Color(0xFF19191D)
private val GraphiteSurfaceHigh = Color(0xFF212127)
private val GraphiteStroke = Color(0xFF2A2A30)
private val TextPrimary = Color(0xFFF4F4F5)
private val TextSecondary = Color(0xFFA1A1AA)
private val AccentBlue = Color(0xFF38BDF8)
private val StatusSuccess = Color(0xFF6EE7B7)
private val StatusError = Color(0xFFFCA5A5)

private val WearGraphiteColors = Colors(
    primary = AccentBlue,
    primaryVariant = AccentBlue,
    secondary = StatusSuccess,
    secondaryVariant = StatusSuccess,
    background = GraphiteBg,
    surface = GraphiteSurface,
    error = StatusError,
    onPrimary = GraphiteBg,
    onSecondary = GraphiteBg,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextSecondary,
    onError = GraphiteBg
)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (ProxyConfig.isEnabled(this)) {
            WatchProxyService.start(this)
        }
        SystemProxyManager.refreshState(this)

        setContent {
            MaterialTheme(colors = WearGraphiteColors) {
                val snapshot by ProxyState.snapshot.collectAsState()
                val scope = rememberCoroutineScope()
                val lifecycleOwner = LocalLifecycleOwner.current

                var isIgnoringBattery by remember { mutableStateOf(checkIgnoringBattery()) }
                var testingBridge by remember { mutableStateOf(false) }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            isIgnoringBattery = checkIgnoringBattery()
                            scope.launch { refreshNodeAndSystemProxy() }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                WearProxyScreen(
                    packageName = packageName,
                    snapshot = snapshot,
                    isIgnoringBattery = isIgnoringBattery,
                    isTestingBridge = testingBridge,
                    onToggleProxy = {
                        scope.launch(Dispatchers.IO) {
                            val currentlyRunning = ProxyState.snapshot.value.isRunning
                            val nextEnabled = !currentlyRunning
                            ProxyConfig.setEnabled(this@MainActivity, nextEnabled)
                            if (nextEnabled) {
                                WatchProxyService.start(this@MainActivity)
                            } else {
                                WatchProxyService.stop(this@MainActivity)
                            }
                            val node = SystemProxyManager.findConnectedPhoneNode(this@MainActivity)
                            ProxyState.setConnectedNode(node?.displayName)
                            SystemProxyManager.syncForPeerAndServiceState(
                                context = this@MainActivity,
                                isPeerConnected = node != null,
                                isServiceRunning = nextEnabled
                            )
                        }
                    },
                    onToggleAutoReset = { enabled ->
                        ProxyConfig.setAutoResetEnabled(this@MainActivity, enabled)
                        scope.launch(Dispatchers.IO) {
                            val node = SystemProxyManager.findConnectedPhoneNode(this@MainActivity)
                            ProxyState.setConnectedNode(node?.displayName)
                            SystemProxyManager.syncForPeerAndServiceState(
                                context = this@MainActivity,
                                isPeerConnected = node != null
                            )
                        }
                    },
                    onTestBridge = {
                        if (!testingBridge) {
                            testingBridge = true
                            ProxyState.setCheckMessage(getString(R.string.wear_testing_status), ok = null)
                            scope.launch(Dispatchers.IO) {
                                WatchProxyTester.runTest(this@MainActivity)
                                val node = SystemProxyManager.findConnectedPhoneNode(this@MainActivity)
                                ProxyState.setConnectedNode(node?.displayName)
                                withContext(Dispatchers.Main) {
                                    testingBridge = false
                                }
                            }
                        }
                    },
                    onRequestBatteryExemption = { requestBatteryExemption() }
                )
            }
        }
    }

    private suspend fun refreshNodeAndSystemProxy() {
        withContext(Dispatchers.IO) {
            val node = SystemProxyManager.findConnectedPhoneNode(this@MainActivity)
            ProxyState.setConnectedNode(node?.displayName)
            SystemProxyManager.syncForPeerAndServiceState(
                context = this@MainActivity,
                isPeerConnected = node != null
            )
        }
    }

    private fun checkIgnoringBattery(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(packageName)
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
}

@Composable
private fun WearProxyScreen(
    packageName: String,
    snapshot: ProxyStatusSnapshot,
    isIgnoringBattery: Boolean,
    isTestingBridge: Boolean,
    onToggleProxy: () -> Unit,
    onToggleAutoReset: (Boolean) -> Unit,
    onTestBridge: () -> Unit,
    onRequestBatteryExemption: () -> Unit
) {
    val listState = rememberScalingLazyListState()

    val (healthText, healthColor) = when (snapshot.health) {
        BridgeHealth.CONNECTED_WORKING -> stringResource(R.string.wear_health_working) to StatusSuccess
        BridgeHealth.NO_PHONE_CONNECTION -> stringResource(R.string.wear_health_no_phone) to StatusError
        BridgeHealth.NO_PHONE_INTERNET -> stringResource(R.string.wear_health_no_net) to StatusError
        BridgeHealth.PROXY_STOPPED -> stringResource(R.string.wear_health_stopped) to TextSecondary
    }

    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(GraphiteBg),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(
                    text = stringResource(R.string.app_name),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = AccentBlue,
                    textAlign = TextAlign.Center
                )
            }

            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(GraphiteSurface)
                        .border(1.dp, healthColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = healthText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = healthColor,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(GraphiteSurface)
                        .border(1.dp, GraphiteStroke, RoundedCornerShape(14.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StatusLine(
                        label = stringResource(R.string.wear_label_phone),
                        value = snapshot.connectedNodeName ?: stringResource(R.string.wear_val_not_connected),
                        valueColor = if (snapshot.isPhoneConnected) StatusSuccess else StatusError
                    )
                    StatusLine(
                        label = stringResource(R.string.wear_label_server),
                        value = if (snapshot.isRunning) {
                            "${ProxyConfig.LOCAL_HOST}:${ProxyConfig.LOCAL_PORT}"
                        } else {
                            stringResource(R.string.wear_val_stopped)
                        },
                        valueColor = if (snapshot.isRunning) StatusSuccess else StatusError
                    )
                    StatusLine(
                        label = stringResource(R.string.wear_label_http_proxy),
                        value = snapshot.systemHttpProxy.ifBlank { stringResource(R.string.wear_val_off) },
                        valueColor = if (snapshot.systemHttpProxy == ProxyConfig.LOCAL_PROXY_VALUE) {
                            StatusSuccess
                        } else {
                            TextSecondary
                        }
                    )
                    StatusLine(
                        label = stringResource(R.string.wear_label_auto_perms),
                        value = stringResource(
                            if (snapshot.hasWriteSecureSettings) R.string.wear_val_granted else R.string.wear_val_not_granted_adb
                        ),
                        valueColor = if (snapshot.hasWriteSecureSettings) StatusSuccess else TextSecondary
                    )
                }
            }

            item {
                val active = snapshot.isRunning
                Chip(
                    onClick = onToggleProxy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ChipDefaults.chipColors(
                        backgroundColor = if (active) GraphiteSurfaceHigh else AccentBlue,
                        contentColor = if (active) StatusError else GraphiteBg
                    ),
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_power),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(
                                if (active) R.string.wear_btn_stop_proxy else R.string.wear_btn_start_proxy
                            ),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = stringResource(
                                if (snapshot.hasWriteSecureSettings) R.string.wear_sub_manages_both else R.string.wear_sub_port_only
                            ),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }

            item {
                ToggleChip(
                    checked = snapshot.autoResetEnabled,
                    onCheckedChange = onToggleAutoReset,
                    enabled = snapshot.hasWriteSecureSettings,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ToggleChipDefaults.toggleChipColors(
                        checkedStartBackgroundColor = GraphiteSurface,
                        checkedEndBackgroundColor = GraphiteSurface,
                        uncheckedStartBackgroundColor = GraphiteSurface,
                        uncheckedEndBackgroundColor = GraphiteSurface,
                        checkedContentColor = TextPrimary,
                        uncheckedContentColor = TextSecondary
                    ),
                    label = {
                        Text(
                            text = stringResource(R.string.wear_toggle_auto_reset),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = stringResource(
                                if (snapshot.hasWriteSecureSettings) R.string.wear_sub_auto_reset_on else R.string.wear_sub_needs_perm
                            ),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    toggleControl = {
                        Switch(
                            checked = snapshot.autoResetEnabled,
                            enabled = snapshot.hasWriteSecureSettings,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = AccentBlue,
                                checkedTrackColor = AccentBlue.copy(alpha = 0.4f)
                            )
                        )
                    }
                )
            }

            if (!snapshot.hasWriteSecureSettings) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(GraphiteSurface)
                            .border(1.dp, AccentBlue.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.wear_adb_hint_title),
                            fontSize = 10.sp,
                            color = AccentBlue,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS",
                            fontSize = 9.sp,
                            lineHeight = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = TextSecondary
                        )
                    }
                }
            }

            item {
                Chip(
                    onClick = onTestBridge,
                    enabled = !isTestingBridge,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ChipDefaults.chipColors(
                        backgroundColor = GraphiteSurfaceHigh,
                        contentColor = TextPrimary
                    ),
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_speed),
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(
                                if (isTestingBridge) R.string.wear_btn_testing else R.string.wear_btn_test
                            ),
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                )
            }

            val bannerText = snapshot.lastCheckMessage ?: snapshot.lastError
            if (!bannerText.isNullOrBlank()) {
                item {
                    val isOk = snapshot.lastCheckOk == true && snapshot.lastCheckMessage != null
                    val bannerColor = when {
                        snapshot.lastCheckMessage != null && snapshot.lastCheckOk == null -> AccentBlue
                        isOk -> StatusSuccess
                        else -> StatusError
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(GraphiteSurface)
                            .border(1.dp, bannerColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = bannerText,
                            fontSize = 11.sp,
                            color = bannerColor,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Icon(
                        painter = painterResource(
                            if (snapshot.isPhoneConnected) R.drawable.ic_bt_on else R.drawable.ic_bt_off
                        ),
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = stringResource(
                            R.string.wear_stats_line,
                            snapshot.activeConnections,
                            snapshot.totalConnections,
                            formatBytes(snapshot.bytesUp),
                            formatBytes(snapshot.bytesDown)
                        ),
                        fontSize = 10.sp,
                        color = TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }

            if (!isIgnoringBattery) {
                item {
                    Chip(
                        onClick = onRequestBatteryExemption,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ChipDefaults.chipColors(
                            backgroundColor = GraphiteSurface,
                            contentColor = AccentBlue
                        ),
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_battery),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.wear_btn_battery),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(6.dp)) }
        }
    }
}

@Composable
private fun StatusLine(
    label: String,
    value: String,
    valueColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = TextSecondary
        )
        Text(
            text = value,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1fKB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2fMB", bytes / (1024.0 * 1024.0))
    }
}
