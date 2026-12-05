package com.wearbtproxy.app.proxy

import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

class ProxyWearableListenerService : WearableListenerService() {

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        if (channel.path == PhoneProxyCoordinator.CHANNEL_PATH) {
            PhoneProxyCoordinator.handleOpenedChannel(applicationContext, channel)
        }
    }

    override fun onChannelClosed(
        channel: ChannelClient.Channel,
        closeReason: Int,
        appSpecificErrorCode: Int
    ) {
        PhoneProxyCoordinator.onChannelClosed(channel)
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path == PhoneProxyCoordinator.E2E_TEST_RESPONSE_PATH) {
            val payload = messageEvent.data.toString(Charsets.UTF_8)
            PhoneProxyCoordinator.onE2eTestResponse(payload)
        }
    }
}
