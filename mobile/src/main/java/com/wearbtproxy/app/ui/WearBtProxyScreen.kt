package com.wearbtproxy.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearbtproxy.app.R
import com.wearbtproxy.app.data.ProxyConfig
import com.wearbtproxy.app.data.ProxyPreferences
import com.wearbtproxy.app.proxy.FallbackLogEntry
import com.wearbtproxy.app.proxy.PhoneProxySnapshot
import com.wearbtproxy.app.proxy.PhoneProxyState
import com.wearbtproxy.app.ui.theme.AccentSignal
import com.wearbtproxy.app.ui.theme.ActionPrimaryBg
import com.wearbtproxy.app.ui.theme.ActionPrimaryFg
import com.wearbtproxy.app.ui.theme.ConsoleBg
import com.wearbtproxy.app.ui.theme.ConsoleHairline
import com.wearbtproxy.app.ui.theme.ConsoleInset
import com.wearbtproxy.app.ui.theme.ConsoleSurface
import com.wearbtproxy.app.ui.theme.ConsoleSurfaceRaised
import com.wearbtproxy.app.ui.theme.StatusCaution
import com.wearbtproxy.app.ui.theme.StatusNegative
import com.wearbtproxy.app.ui.theme.StatusPositive
import com.wearbtproxy.app.ui.theme.TextMuted
import com.wearbtproxy.app.ui.theme.TextPrimary
import com.wearbtproxy.app.ui.theme.TextSecondary
import java.util.Locale

private val PanelShape = RoundedCornerShape(16.dp)
private val ControlShape = RoundedCornerShape(8.dp)
private val InsetShape = RoundedCornerShape(8.dp)
private val EaseOutExpo = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

private data class PortPreset(val port: Int, val label: String)

private val PORT_PRESETS = listOf(
    PortPreset(10809, "10809 · v2rayNG / Happ"),
    PortPreset(2080, "2080 · NekoBox"),
    PortPreset(7890, "7890 · Clash"),
    PortPreset(8080, "8080 · HTTP")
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

    val hasWatch = proxySnapshot.connectedWatchName != null
    val hasUpstreamFailure = !config.directFallbackEnabled &&
        ((localPortProbeResult?.first == false) || !proxySnapshot.lastError.isNullOrBlank())

    val statusColor by animateColorAsState(
        targetValue = when {
            !config.enabled -> TextMuted
            !hasWatch -> StatusNegative
            hasUpstreamFailure -> StatusNegative
            else -> StatusPositive
        },
        animationSpec = tween(durationMillis = 160, easing = EaseOutExpo),
        label = "statusColor"
    )
    val statusLabel = when {
        !config.enabled -> stringResource(R.string.status_disabled)
        !hasWatch -> stringResource(R.string.status_no_watch)
        hasUpstreamFailure -> stringResource(R.string.status_no_internet)
        proxySnapshot.activeConnections > 0 -> stringResource(R.string.status_traffic, proxySnapshot.activeConnections)
        else -> stringResource(R.string.status_connected_working)
    }

    val labelAllAdb = stringResource(R.string.label_all_adb)
    val labelBasicAdb = stringResource(R.string.label_basic_adb)
    val labelPermAdb = stringResource(R.string.label_perm_adb)

    Scaffold(
        containerColor = ConsoleBg,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.Top)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary,
                        letterSpacing = (-0.2).sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.subtitle_header),
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        color = TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Signature: live link dot + quiet status text
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Text(
                        text = statusLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (!config.enabled) TextSecondary else statusColor,
                        maxLines = 1
                    )
                }
            }

            // Moment: Live Bluetooth Route Console (Watch -> Phone -> Upstream)
            Surface(
                shape = PanelShape,
                color = ConsoleSurface,
                border = BorderStroke(1.dp, ConsoleHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Master bridge toggle row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(ControlShape)
                            .clickable { onToggleProxy(!config.enabled) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Text(
                                text = stringResource(R.string.bridge_title),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.bridge_subtitle),
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = config.enabled,
                            onCheckedChange = onToggleProxy,
                            colors = switchColors()
                        )
                    }

                    // Route strip: exact watch -> phone port diagram
                    RouteStrip(
                        watchName = proxySnapshot.connectedWatchName,
                        watchConnected = hasWatch,
                        bridgeEnabled = config.enabled,
                        targetPort = config.port,
                        directFallbackEnabled = config.directFallbackEnabled,
                        hasUpstreamFailure = hasUpstreamFailure,
                        onRefresh = onRefreshWatchNode
                    )

                    // Tabular telemetry row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MetricCell(
                            label = stringResource(R.string.metric_channels),
                            value = if (proxySnapshot.fallbackConnections > 0) {
                                "${proxySnapshot.totalConnections} (${proxySnapshot.fallbackConnections})"
                            } else {
                                proxySnapshot.totalConnections.toString()
                            },
                            modifier = Modifier.weight(1f)
                        )
                        MetricCell(
                            label = stringResource(R.string.metric_upload),
                            value = formatBytes(proxySnapshot.bytesUp),
                            modifier = Modifier.weight(1f)
                        )
                        MetricCell(
                            label = stringResource(R.string.metric_download),
                            value = formatBytes(proxySnapshot.bytesDown),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Primary action: end-to-end check via watch
                    Button(
                        onClick = onRunWatchE2eTest,
                        enabled = !proxySnapshot.e2eTestInProgress,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = ControlShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ActionPrimaryBg,
                            contentColor = ActionPrimaryFg,
                            disabledContainerColor = ConsoleSurfaceRaised,
                            disabledContentColor = TextMuted
                        ),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp)
                    ) {
                        if (proxySnapshot.e2eTestInProgress) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 1.5.dp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.btn_e2e_testing),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Speed,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.btn_e2e_test),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    proxySnapshot.e2eTestResult?.let { (ok, msg) ->
                        StatusBanner(ok = ok, text = msg)
                    }

                    proxySnapshot.lastError?.let { errorText ->
                        StatusBanner(ok = false, text = stringResource(R.string.last_error_prefix, errorText))
                    }
                }
            }

            // Section: Upstream VPN port & fallback
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.port_section_title))

                Surface(
                    shape = PanelShape,
                    color = ConsoleSurface,
                    border = BorderStroke(1.dp, ConsoleHairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PORT_PRESETS.forEach { preset ->
                                val selected = config.port == preset.port
                                Surface(
                                    shape = ControlShape,
                                    color = if (selected) ConsoleSurfaceRaised else ConsoleInset,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) AccentSignal.copy(alpha = 0.65f) else ConsoleHairline
                                    ),
                                    modifier = Modifier
                                        .clip(ControlShape)
                                        .clickable {
                                            portInput = preset.port.toString()
                                            onSavePort(preset.port)
                                        }
                                ) {
                                    Text(
                                        text = preset.label,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                        color = if (selected) TextPrimary else TextSecondary,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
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
                                textStyle = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 14.sp,
                                    fontFeatureSettings = "tnum",
                                    color = TextPrimary
                                ),
                                label = {
                                    Text(
                                        text = stringResource(R.string.custom_port_label),
                                        fontSize = 12.sp
                                    )
                                },
                                placeholder = {
                                    Text(
                                        text = ProxyPreferences.DEFAULT_PORT.toString(),
                                        fontFamily = FontFamily.Monospace
                                    )
                                },
                                shape = ControlShape,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AccentSignal,
                                    unfocusedBorderColor = ConsoleHairline,
                                    focusedLabelColor = AccentSignal,
                                    unfocusedLabelColor = TextMuted,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedContainerColor = ConsoleInset,
                                    unfocusedContainerColor = ConsoleInset,
                                    cursorColor = AccentSignal
                                ),
                                modifier = Modifier.weight(1f)
                            )

                            OutlinedButton(
                                onClick = {
                                    if (parsedPort != null && isPortValid) {
                                        onSavePort(parsedPort)
                                    }
                                },
                                enabled = hasPendingPortChange,
                                shape = ControlShape,
                                border = BorderStroke(
                                    1.dp,
                                    if (hasPendingPortChange) AccentSignal else ConsoleHairline
                                ),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (hasPendingPortChange) AccentSignal.copy(alpha = 0.14f) else ConsoleSurfaceRaised,
                                    contentColor = if (hasPendingPortChange) TextPrimary else TextMuted,
                                    disabledContainerColor = ConsoleInset,
                                    disabledContentColor = TextMuted
                                ),
                                modifier = Modifier.height(52.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.btn_save),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val target = parsedPort?.takeIf { it in 1..65535 } ?: config.port
                                onProbeLocalPort(target)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp),
                            shape = ControlShape,
                            border = BorderStroke(1.dp, ConsoleHairline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = ConsoleSurfaceRaised,
                                contentColor = TextPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.NetworkCheck,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.btn_probe_port, parsedPort ?: config.port),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }

                        localPortProbeResult?.let { (ok, message) ->
                            StatusBanner(ok = ok, text = message)
                        }

                        HorizontalDivider(color = ConsoleHairline)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(ControlShape)
                                .clickable { onToggleDirectFallback(!config.directFallbackEnabled) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                Text(
                                    text = stringResource(R.string.direct_fallback_title),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = TextPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.direct_fallback_subtitle),
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    color = TextSecondary
                                )
                            }
                            Switch(
                                checked = config.directFallbackEnabled,
                                onCheckedChange = onToggleDirectFallback,
                                colors = switchColors()
                            )
                        }

                        if (config.directFallbackEnabled || proxySnapshot.fallbackLogs.isNotEmpty()) {
                            FallbackDomainLogBlock(
                                logs = proxySnapshot.fallbackLogs,
                                onClear = { PhoneProxyState.clearFallbackLogs() }
                            )
                        }
                    }
                }
            }

            // Section: Background battery exemption (compact row surface)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.battery_title))

                Surface(
                    shape = PanelShape,
                    color = ConsoleSurface,
                    border = BorderStroke(1.dp, ConsoleHairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = if (isIgnoringBatteryOptimizations) {
                                Icons.Outlined.CheckCircle
                            } else {
                                Icons.Outlined.BatteryChargingFull
                            },
                            contentDescription = null,
                            tint = if (isIgnoringBatteryOptimizations) StatusPositive else StatusCaution,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(
                                    if (isIgnoringBatteryOptimizations) R.string.battery_badge_ok else R.string.battery_title
                                ),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(
                                    if (isIgnoringBatteryOptimizations) R.string.battery_desc_ok else R.string.battery_desc_warn
                                ),
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = TextSecondary
                            )
                        }
                        if (!isIgnoringBatteryOptimizations) {
                            OutlinedButton(
                                onClick = onRequestBatteryOptimizationClick,
                                shape = ControlShape,
                                border = BorderStroke(1.dp, ConsoleHairline),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = ConsoleSurfaceRaised,
                                    contentColor = TextPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.btn_disable_battery_short),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            // Section: ADB commands
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.adb_title))

                Surface(
                    shape = PanelShape,
                    color = ConsoleSurface,
                    border = BorderStroke(1.dp, ConsoleHairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.adb_subtitle),
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = TextSecondary
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(InsetShape)
                                .background(ConsoleInset)
                                .border(1.dp, ConsoleHairline, InsetShape)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.adb_comment_basic),
                                fontSize = 12.sp,
                                color = TextMuted
                            )
                            Text(
                                text = WATCH_ADB_BASIC_COMMANDS,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextPrimary
                            )
                            HorizontalDivider(color = ConsoleHairline)
                            Text(
                                text = stringResource(R.string.adb_comment_perm),
                                fontSize = 12.sp,
                                color = TextMuted
                            )
                            Text(
                                text = permissionCommand,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextPrimary
                            )
                        }

                        OutlinedButton(
                            onClick = { onCopyAdbCommandsClick(labelAllAdb, allAdbCommands) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp),
                            shape = ControlShape,
                            border = BorderStroke(1.dp, ConsoleHairline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = ConsoleSurfaceRaised,
                                contentColor = TextPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.btn_copy_all),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onCopyAdbCommandsClick(labelBasicAdb, WATCH_ADB_BASIC_COMMANDS)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp),
                                shape = ControlShape,
                                border = BorderStroke(1.dp, ConsoleHairline),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = ConsoleInset,
                                    contentColor = TextSecondary
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.btn_copy_basic),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    onCopyAdbCommandsClick(labelPermAdb, permissionCommand)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp),
                                shape = ControlShape,
                                border = BorderStroke(1.dp, ConsoleHairline),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = ConsoleInset,
                                    contentColor = TextSecondary
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.btn_copy_perm),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteStrip(
    watchName: String?,
    watchConnected: Boolean,
    bridgeEnabled: Boolean,
    targetPort: Int,
    directFallbackEnabled: Boolean,
    hasUpstreamFailure: Boolean,
    onRefresh: () -> Unit
) {
    val lineColor = when {
        !bridgeEnabled -> ConsoleHairline
        watchConnected && !hasUpstreamFailure -> AccentSignal
        else -> StatusNegative.copy(alpha = 0.6f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(InsetShape)
            .background(ConsoleInset)
            .border(1.dp, ConsoleHairline, InsetShape)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = ":8899",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (watchConnected) TextPrimary else TextMuted,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(1.dp)
                        .background(lineColor)
                )
                Text(
                    text = "BT",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = if (bridgeEnabled && watchConnected) AccentSignal else TextMuted
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(1.dp)
                        .background(lineColor)
                )
                Text(
                    text = if (hasUpstreamFailure && directFallbackEnabled) "Direct" else ":$targetPort",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (hasUpstreamFailure && !directFallbackEnabled) StatusNegative else TextPrimary,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = watchName ?: stringResource(R.string.watch_not_found),
                fontSize = 12.sp,
                color = if (watchConnected) TextSecondary else StatusNegative,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(
            onClick = onRefresh,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Refresh,
                contentDescription = stringResource(R.string.watch_refresh_desc),
                tint = TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(InsetShape)
            .background(ConsoleInset)
            .border(1.dp, ConsoleHairline, InsetShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = TextPrimary,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = TextSecondary,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun FallbackDomainLogBlock(
    logs: List<FallbackLogEntry>,
    onClear: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(InsetShape)
            .background(ConsoleInset)
            .border(1.dp, ConsoleHairline, InsetShape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.fallback_log_title, logs.size),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = TextSecondary,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (expanded && logs.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.fallback_log_clear),
                        fontSize = 11.sp,
                        color = TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onClear)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        if (expanded) {
            HorizontalDivider(color = ConsoleHairline)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (logs.isEmpty()) {
                    Text(
                        text = stringResource(R.string.fallback_log_empty),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = TextMuted
                    )
                } else {
                    logs.forEach { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 5.dp)
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (entry.ok) StatusPositive else StatusNegative)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${entry.timestamp}  ${entry.host}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    color = TextPrimary,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (entry.ok) {
                                        "-> ${entry.resolvedIp}"
                                    } else {
                                        "ERR: ${entry.error.orEmpty()}"
                                    },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = if (entry.ok) TextMuted else StatusNegative,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(ok: Boolean, text: String) {
    val dotColor: Color = if (ok) StatusPositive else StatusNegative
    Surface(
        shape = InsetShape,
        color = ConsoleInset,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 5.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = text,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = if (ok) TextPrimary else StatusNegative
            )
        }
    }
}

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = ActionPrimaryBg,
    checkedTrackColor = AccentSignal,
    checkedBorderColor = AccentSignal,
    uncheckedThumbColor = TextSecondary,
    uncheckedTrackColor = ConsoleInset,
    uncheckedBorderColor = ConsoleHairline
)

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
