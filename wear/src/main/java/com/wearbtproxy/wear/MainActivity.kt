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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.TextStyle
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

private val OledBlack = Color(0xFF000000)
private val WearSurface = Color(0xFF14171C)
private val WearSurfaceRaised = Color(0xFF1E2229)
private val WearHairline = Color(0x18EEF0F5)
private val TextPrimary = Color(0xFFECEEF2)
private val TextSecondary = Color(0xFF9EA4B0)
private val TextMuted = Color(0xFF7B8291)
private val ActionPrimaryBg = Color(0xFFECEEF2)
private val ActionPrimaryFg = Color(0xFF0E1013)
private val AccentSignal = Color(0xFF52A5E0)
private val StatusPositive = Color(0xFF4CC38A)
private val StatusNegative = Color(0xFFE5484D)

private val WearInstrumentColors = Colors(
    primary = AccentSignal,
    primaryVariant = AccentSignal,
    secondary = ActionPrimaryBg,
    secondaryVariant = ActionPrimaryBg,
    background = OledBlack,
    surface = WearSurface,
    error = StatusNegative,
    onPrimary = OledBlack,
    onSecondary = ActionPrimaryFg,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextSecondary,
    onError = OledBlack
)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (ProxyConfig.isEnabled(this)) {
            WatchProxyService.start(this)
        }
        SystemProxyManager.refreshState(this)

        setContent {
            MaterialTheme(colors = WearInstrumentColors) {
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
        BridgeHealth.CONNECTED_WORKING -> stringResource(R.string.wear_health_working) to StatusPositive
        BridgeHealth.NO_PHONE_CONNECTION -> stringResource(R.string.wear_health_no_phone) to StatusNegative
        BridgeHealth.NO_PHONE_INTERNET -> stringResource(R.string.wear_health_no_net) to StatusNegative
        BridgeHealth.PROXY_STOPPED -> stringResource(R.string.wear_health_stopped) to TextMuted
    }

    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(OledBlack),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Wordmark + Signature live link indicator
            item {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextSecondary,
                        textAlign = TextAlign.Center
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(healthColor)
                        )
                        Text(
                            text = healthText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (snapshot.health == BridgeHealth.PROXY_STOPPED) TextSecondary else TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Primary action: high-contrast off-white when stopped, quiet dark stop button when active
            item {
                val active = snapshot.isRunning
                Chip(
                    onClick = onToggleProxy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ChipDefaults.chipColors(
                        backgroundColor = if (active) WearSurfaceRaised else ActionPrimaryBg,
                        contentColor = if (active) StatusNegative else ActionPrimaryFg
                    ),
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_power),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(
                                if (active) R.string.wear_btn_stop_proxy else R.string.wear_btn_start_proxy
                            ),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = stringResource(
                                if (snapshot.hasWriteSecureSettings) R.string.wear_sub_manages_both else R.string.wear_sub_port_only
                            ),
                            fontSize = 11.sp,
                            color = if (active) TextSecondary else ActionPrimaryFg.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }

            // Compact route telemetry readout
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(WearSurface)
                        .border(1.dp, WearHairline, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusLine(
                        label = stringResource(R.string.wear_label_phone),
                        value = snapshot.connectedNodeName ?: stringResource(R.string.wear_val_not_connected),
                        valueColor = if (snapshot.isPhoneConnected) TextPrimary else StatusNegative,
                        isMono = false
                    )
                    StatusLine(
                        label = stringResource(R.string.wear_label_server),
                        value = if (snapshot.isRunning) {
                            "${ProxyConfig.LOCAL_HOST}:${ProxyConfig.LOCAL_PORT}"
                        } else {
                            stringResource(R.string.wear_val_stopped)
                        },
                        valueColor = if (snapshot.isRunning) StatusPositive else TextMuted,
                        isMono = snapshot.isRunning
                    )
                    StatusLine(
                        label = stringResource(R.string.wear_label_http_proxy),
                        value = snapshot.systemHttpProxy.ifBlank { stringResource(R.string.wear_val_off) },
                        valueColor = if (snapshot.systemHttpProxy == ProxyConfig.LOCAL_PROXY_VALUE) {
                            TextPrimary
                        } else {
                            TextMuted
                        },
                        isMono = true
                    )
                    StatusLine(
                        label = stringResource(R.string.wear_label_auto_perms),
                        value = stringResource(
                            if (snapshot.hasWriteSecureSettings) R.string.wear_val_granted else R.string.wear_val_not_granted_adb
                        ),
                        valueColor = if (snapshot.hasWriteSecureSettings) StatusPositive else TextMuted,
                        isMono = false
                    )
                }
            }

            // Quiet secondary check action
            item {
                Chip(
                    onClick = onTestBridge,
                    enabled = !isTestingBridge,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ChipDefaults.chipColors(
                        backgroundColor = WearSurface,
                        contentColor = TextPrimary
                    ),
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_speed),
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(
                                if (isTestingBridge) R.string.wear_btn_testing else R.string.wear_btn_test
                            ),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                )
            }

            val bannerText = snapshot.lastCheckMessage ?: snapshot.lastError
            if (!bannerText.isNullOrBlank()) {
                item {
                    val isOk = snapshot.lastCheckOk == true && snapshot.lastCheckMessage != null
                    val dotColor = when {
                        snapshot.lastCheckMessage != null && snapshot.lastCheckOk == null -> AccentSignal
                        isOk -> StatusPositive
                        else -> StatusNegative
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(WearSurface)
                            .border(1.dp, dotColor.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = bannerText,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = if (isOk || snapshot.lastCheckOk == null) TextPrimary else StatusNegative,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Auto-reset toggle
            item {
                ToggleChip(
                    checked = snapshot.autoResetEnabled,
                    onCheckedChange = onToggleAutoReset,
                    enabled = snapshot.hasWriteSecureSettings,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ToggleChipDefaults.toggleChipColors(
                        checkedStartBackgroundColor = WearSurface,
                        checkedEndBackgroundColor = WearSurface,
                        uncheckedStartBackgroundColor = WearSurface,
                        uncheckedEndBackgroundColor = WearSurface,
                        checkedContentColor = TextPrimary,
                        uncheckedContentColor = TextSecondary
                    ),
                    label = {
                        Text(
                            text = stringResource(R.string.wear_toggle_auto_reset),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = stringResource(
                                if (snapshot.hasWriteSecureSettings) R.string.wear_sub_auto_reset_on else R.string.wear_sub_needs_perm
                            ),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    toggleControl = {
                        Switch(
                            checked = snapshot.autoResetEnabled,
                            enabled = snapshot.hasWriteSecureSettings,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ActionPrimaryBg,
                                checkedTrackColor = AccentSignal,
                                uncheckedThumbColor = TextSecondary,
                                uncheckedTrackColor = WearSurfaceRaised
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
                            .background(WearSurface)
                            .border(1.dp, WearHairline, RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.wear_adb_hint_title),
                            fontSize = 11.sp,
                            color = TextSecondary,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS",
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            color = TextMuted
                        )
                    }
                }
            }

            if (!isIgnoringBattery) {
                item {
                    Chip(
                        onClick = onRequestBatteryExemption,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ChipDefaults.chipColors(
                            backgroundColor = WearSurface,
                            contentColor = TextPrimary
                        ),
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_battery),
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.wear_btn_battery),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            // Quiet tabular traffic meta at the bottom
            item {
                Text(
                    text = stringResource(
                        R.string.wear_stats_line,
                        snapshot.activeConnections,
                        snapshot.totalConnections,
                        formatBytes(snapshot.bytesUp),
                        formatBytes(snapshot.bytesDown)
                    ),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    color = TextMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }
        }
    }
}

@Composable
private fun StatusLine(
    label: String,
    value: String,
    valueColor: Color,
    isMono: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = TextMuted,
            modifier = Modifier.padding(end = 8.dp)
        )
        Text(
            text = value,
            fontSize = 11.sp,
            fontFamily = if (isMono) FontFamily.Monospace else FontFamily.Default,
            style = TextStyle(fontFeatureSettings = "tnum"),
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
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1fK", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1fM", bytes / (1024.0 * 1024.0))
    }
}
