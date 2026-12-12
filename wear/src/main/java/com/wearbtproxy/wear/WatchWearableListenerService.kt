package com.wearbtproxy.wear

import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WatchWearableListenerService : WearableListenerService() {

    private val testExecutor = Executors.newSingleThreadExecutor()

    override fun onCapabilityChanged(capabilityInfo: CapabilityInfo) {
        if (capabilityInfo.name == ProxyConfig.PHONE_CAPABILITY) {
            val capNode = capabilityInfo.nodes.firstOrNull { it.isNearby }
                ?: capabilityInfo.nodes.firstOrNull()
            val resolvedNode = capNode ?: SystemProxyManager.findConnectedPhoneNode(applicationContext)
            ProxyState.setConnectedNode(resolvedNode?.displayName)
            SystemProxyManager.syncForPeerAndServiceState(
                context = applicationContext,
                isPeerConnected = resolvedNode != null
            )
            if (resolvedNode != null && ProxyConfig.isEnabled(applicationContext) && !ProxyState.snapshot.value.isRunning) {
                WatchProxyService.start(applicationContext)
            }
        }
    }

    override fun onConnectedNodes(connectedNodes: MutableList<Node>) {
        val node = connectedNodes.firstOrNull { it.isNearby } ?: connectedNodes.firstOrNull()
        ProxyState.setConnectedNode(node?.displayName)
        SystemProxyManager.syncForPeerAndServiceState(
            context = applicationContext,
            isPeerConnected = node != null
        )
        if (node != null && ProxyConfig.isEnabled(applicationContext) && !ProxyState.snapshot.value.isRunning) {
            WatchProxyService.start(applicationContext)
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path == ProxyConfig.E2E_TEST_REQUEST_PATH) {
            val sourceNodeId = messageEvent.sourceNodeId
            testExecutor.execute {
                val result = WatchProxyTester.runTest(applicationContext)
                runCatching {
                    Tasks.await(
                        Wearable.getMessageClient(applicationContext).sendMessage(
                            sourceNodeId,
                            ProxyConfig.E2E_TEST_RESPONSE_PATH,
                            result.toWirePayload().toByteArray(Charsets.UTF_8)
                        ),
                        5,
                        TimeUnit.SECONDS
                    )
                }.onFailure { e ->
                    Log.w(TAG, "Failed sending E2E test response: ${e.message}")
                }
            }
        }
    }

    override fun onDestroy() {
        testExecutor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WatchWearableListener"
    }
}
