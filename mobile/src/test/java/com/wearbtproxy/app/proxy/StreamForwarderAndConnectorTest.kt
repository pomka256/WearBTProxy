package com.wearbtproxy.app.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

class StreamForwarderAndConnectorTest {

    @Test
    fun orderAddressesIpv4First_prioritizesIpv4AndKeepsOrder() {
        val v6 = InetAddress.getByName("2001:db8::1")
        val v4a = InetAddress.getByName("1.1.1.1")
        val v4b = InetAddress.getByName("8.8.8.8")
        val ordered = DirectAddressConnector.orderAddressesIpv4First(arrayOf(v6, v4a, v4b))
        assertEquals(listOf(v4a, v4b, v6), ordered)
    }

    @Test
    fun bridgeStreams_forwardsBidirectionalTrafficAndHandlesHalfClose() {
        val executor = Executors.newCachedThreadPool()
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        try {
            val serverFuture = executor.submit {
                server.accept().use { accepted ->
                    val received = accepted.getInputStream().readBytes()
                    assertEquals("HELLO_FROM_WATCH", received.toString(Charsets.UTF_8))
                    // Simulate delayed response after client shutdownOutput
                    Thread.sleep(60)
                    accepted.getOutputStream().write("RESPONSE_FROM_PHONE".toByteArray(Charsets.UTF_8))
                    accepted.getOutputStream().flush()
                }
            }

            val upstreamSocket = Socket("127.0.0.1", server.localPort)
            val channelIn = ByteArrayInputStream("FROM_WATCH".toByteArray(Charsets.UTF_8))
            val channelOut = ByteArrayOutputStream()
            val upBytes = AtomicLong(0)
            val downBytes = AtomicLong(0)

            upstreamSocket.use { sock ->
                StreamForwarder.bridgeStreams(
                    executor = executor,
                    channelIn = channelIn,
                    channelOut = channelOut,
                    upstreamSocket = sock,
                    upstreamIn = sock.getInputStream(),
                    upstreamOut = sock.getOutputStream(),
                    trailingUploadBytes = "HELLO_".toByteArray(Charsets.UTF_8),
                    onUploadBytes = { upBytes.addAndGet(it) },
                    onDownloadBytes = { downBytes.addAndGet(it) }
                )
            }

            serverFuture.get()
            assertEquals("RESPONSE_FROM_PHONE", channelOut.toString("UTF-8"))
            assertTrue(upBytes.get() >= 16L)
            assertEquals("RESPONSE_FROM_PHONE".length.toLong(), downBytes.get())
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun bridgeStreams_exitsCleanlyOnAbruptUpstreamReset() {
        val executor = Executors.newCachedThreadPool()
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        try {
            val serverFuture = executor.submit {
                server.accept().use { accepted ->
                    accepted.setSoLinger(true, 0) // Force immediate RST on close
                }
            }

            val upstreamSocket = Socket("127.0.0.1", server.localPort)
            val blockingIn = ByteArrayInputStream(ByteArray(0))
            val channelOut = ByteArrayOutputStream()

            upstreamSocket.use { sock ->
                StreamForwarder.bridgeStreams(
                    executor = executor,
                    channelIn = blockingIn,
                    channelOut = channelOut,
                    upstreamSocket = sock,
                    upstreamIn = sock.getInputStream(),
                    upstreamOut = sock.getOutputStream(),
                    trailingUploadBytes = ByteArray(0),
                    onUploadBytes = {},
                    onDownloadBytes = {}
                )
            }
            serverFuture.get()
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun fallbackDomainLog_capsAtMaxAndOrdersNewestFirst() {
        PhoneProxyState.clearFallbackLogs()
        for (i in 1..(PhoneProxyState.MAX_FALLBACK_LOGS + 3)) {
            PhoneProxyState.recordFallbackAttempt(
                host = "host$i.example:443",
                resolvedIp = "1.2.3.$i",
                ok = true
            )
        }
        val logs = PhoneProxyState.snapshot.value.fallbackLogs
        assertEquals(PhoneProxyState.MAX_FALLBACK_LOGS, logs.size)
        assertEquals("host15.example:443", logs.first().host)
        assertEquals("host4.example:443", logs.last().host)
        PhoneProxyState.clearFallbackLogs()
        assertEquals(0, PhoneProxyState.snapshot.value.fallbackLogs.size)
    }
}
