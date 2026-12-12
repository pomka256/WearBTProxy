package com.wearbtproxy.wear

enum class BridgeHealth {
    PROXY_STOPPED,
    NO_PHONE_CONNECTION,
    NO_PHONE_INTERNET,
    CONNECTED_WORKING
}

internal object BridgeStatusResolver {
    fun resolve(
        isServiceRunning: Boolean,
        isPhoneConnected: Boolean,
        hasUpstreamInternetError: Boolean
    ): BridgeHealth {
        return when {
            !isServiceRunning -> BridgeHealth.PROXY_STOPPED
            !isPhoneConnected -> BridgeHealth.NO_PHONE_CONNECTION
            hasUpstreamInternetError -> BridgeHealth.NO_PHONE_INTERNET
            else -> BridgeHealth.CONNECTED_WORKING
        }
    }
}
