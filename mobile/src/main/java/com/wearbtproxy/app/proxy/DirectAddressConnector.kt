package com.wearbtproxy.app.proxy

import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

internal object DirectAddressConnector {

    fun orderAddressesIpv4First(addresses: Array<InetAddress>): List<InetAddress> {
        val ipv4 = ArrayList<InetAddress>(addresses.size)
        val other = ArrayList<InetAddress>(addresses.size)
        for (addr in addresses) {
            if (addr is Inet4Address) {
                ipv4.add(addr)
            } else {
                other.add(addr)
            }
        }
        return ipv4 + other
    }

    @Throws(IOException::class)
    fun connect(host: String, port: Int, connectTimeoutMs: Int, soTimeoutMs: Int): Socket {
        val resolved = orderAddressesIpv4First(InetAddress.getAllByName(host))
        if (resolved.isEmpty()) {
            throw IOException("Unable to resolve host: $host")
        }

        val perAttemptTimeout = if (resolved.size > 1) {
            (connectTimeoutMs / 2).coerceAtLeast(2_000)
        } else {
            connectTimeoutMs
        }

        var lastException: IOException? = null
        for (addr in resolved) {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.soTimeout = soTimeoutMs
                socket.connect(InetSocketAddress(addr, port), perAttemptTimeout)
                return socket
            } catch (e: IOException) {
                runCatching { socket.close() }
                lastException = e
            }
        }
        throw lastException ?: IOException("Connection failed to $host:$port")
    }
}
