package com.wearbtproxy.wear

import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executors

class ProxyTileService : TileService() {

    private val tileExecutor = Executors.newSingleThreadExecutor()

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest
    ): ListenableFuture<TileBuilders.Tile> {
        return CallbackToFutureAdapter.getFuture { completer ->
            tileExecutor.execute {
                try {
                    val lastClick = requestParams.currentState.lastClickableId
                    var isRunning = ProxyState.snapshot.value.isRunning

                    val phoneNode = SystemProxyManager.findConnectedPhoneNode(applicationContext)
                    val phoneConnected = phoneNode != null
                    ProxyState.setConnectedNode(phoneNode?.displayName)

                    if (lastClick == CLICK_ID_TOGGLE) {
                        val targetRunning = !isRunning
                        ProxyConfig.setEnabled(applicationContext, targetRunning)
                        if (targetRunning) {
                            WatchProxyService.start(applicationContext)
                            isRunning = true
                        } else {
                            WatchProxyService.stop(applicationContext)
                            isRunning = false
                        }
                        SystemProxyManager.syncForPeerAndServiceState(
                            context = applicationContext,
                            isPeerConnected = phoneConnected,
                            isServiceRunning = isRunning
                        )
                    } else {
                        SystemProxyManager.refreshState(applicationContext)
                    }

                    val snap = ProxyState.snapshot.value
                    val deviceParams = requestParams.deviceConfiguration
                    val layout = buildTileLayout(
                        deviceParams = deviceParams,
                        isRunning = isRunning,
                        phoneName = snap.connectedNodeName,
                        hasWritePerm = snap.hasWriteSecureSettings,
                        systemProxy = snap.systemHttpProxy
                    )

                    val tile = TileBuilders.Tile.Builder()
                        .setResourcesVersion(RESOURCES_VERSION)
                        .setFreshnessIntervalMillis(60_000L)
                        .setTileTimeline(
                            TimelineBuilders.Timeline.Builder()
                                .addTimelineEntry(
                                    TimelineBuilders.TimelineEntry.Builder()
                                        .setLayout(
                                            LayoutElementBuilders.Layout.Builder()
                                                .setRoot(layout)
                                                .build()
                                        )
                                        .build()
                                )
                                .build()
                        )
                        .build()

                    completer.set(tile)
                } catch (t: Throwable) {
                    completer.setException(t)
                }
            }
            "ProxyTileService.onTileRequest"
        }
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest
    ): ListenableFuture<ResourceBuilders.Resources> {
        return CallbackToFutureAdapter.getFuture { completer ->
            completer.set(
                ResourceBuilders.Resources.Builder()
                    .setVersion(RESOURCES_VERSION)
                    .build()
            )
            "ProxyTileService.onTileResourcesRequest"
        }
    }

    override fun onDestroy() {
        tileExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun buildTileLayout(
        deviceParams: DeviceParameters,
        isRunning: Boolean,
        phoneName: String?,
        hasWritePerm: Boolean,
        systemProxy: String
    ): LayoutElementBuilders.LayoutElement {
        val statusColor = if (isRunning) COLOR_SUCCESS else COLOR_ERROR
        val statusText = if (isRunning) {
            getString(R.string.tile_proxy_active, ProxyConfig.LOCAL_PORT)
        } else {
            getString(R.string.tile_proxy_stopped)
        }
        val phoneText = if (phoneName != null) {
            getString(R.string.tile_phone_connected, phoneName)
        } else {
            getString(R.string.tile_phone_disconnected)
        }
        val sysProxyLine = if (hasWritePerm) {
            getString(R.string.tile_sys_auto, systemProxy)
        } else {
            getString(R.string.tile_sys_manual, systemProxy)
        }

        val openAppAction = ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder()
                    .setPackageName(packageName)
                    .setClassName(MainActivity::class.java.name)
                    .build()
            )
            .build()

        val toggleClickable = ModifiersBuilders.Clickable.Builder()
            .setId(CLICK_ID_TOGGLE)
            .setOnClick(ActionBuilders.LoadAction.Builder().build())
            .build()

        val openClickable = ModifiersBuilders.Clickable.Builder()
            .setId(CLICK_ID_OPEN)
            .setOnClick(openAppAction)
            .build()

        val contentColumn = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(openClickable)
                    .build()
            )
            .addContent(
                Text.Builder(this, statusText)
                    .setColor(argb(statusColor))
                    .setTypography(Typography.TYPOGRAPHY_BODY1)
                    .setMaxLines(1)
                    .build()
            )
            .addContent(
                Text.Builder(this, phoneText)
                    .setColor(argb(if (phoneName != null) COLOR_TEXT_PRIMARY else COLOR_TEXT_SECONDARY))
                    .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                    .setMaxLines(1)
                    .build()
            )
            .addContent(
                Text.Builder(this, sysProxyLine)
                    .setColor(argb(COLOR_TEXT_SECONDARY))
                    .setTypography(Typography.TYPOGRAPHY_CAPTION2)
                    .setMaxLines(1)
                    .build()
            )
            .build()

        val toggleChipColors = if (isRunning) {
            ChipColors(
                argb(COLOR_SURFACE_HIGH),
                argb(COLOR_ERROR)
            )
        } else {
            ChipColors(
                argb(COLOR_ACCENT_BLUE),
                argb(COLOR_BG)
            )
        }

        val primaryChip = CompactChip.Builder(
            this,
            getString(if (isRunning) R.string.tile_btn_turn_off else R.string.tile_btn_turn_on),
            toggleClickable,
            deviceParams
        )
            .setChipColors(toggleChipColors)
            .build()

        return PrimaryLayout.Builder(deviceParams)
            .setResponsiveContentInsetEnabled(true)
            .setPrimaryLabelTextContent(
                Text.Builder(this, getString(R.string.app_name))
                    .setColor(argb(COLOR_ACCENT_BLUE))
                    .setTypography(Typography.TYPOGRAPHY_TITLE3)
                    .build()
            )
            .setContent(contentColumn)
            .setPrimaryChipContent(primaryChip)
            .build()
    }

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val CLICK_ID_TOGGLE = "toggle_proxy"
        private const val CLICK_ID_OPEN = "open_app"

        private const val COLOR_BG = 0xFF111113.toInt()
        private const val COLOR_SURFACE_HIGH = 0xFF212127.toInt()
        private const val COLOR_TEXT_PRIMARY = 0xFFF4F4F5.toInt()
        private const val COLOR_TEXT_SECONDARY = 0xFFA1A1AA.toInt()
        private const val COLOR_ACCENT_BLUE = 0xFF38BDF8.toInt()
        private const val COLOR_SUCCESS = 0xFF6EE7B7.toInt()
        private const val COLOR_ERROR = 0xFFFCA5A5.toInt()
    }
}
