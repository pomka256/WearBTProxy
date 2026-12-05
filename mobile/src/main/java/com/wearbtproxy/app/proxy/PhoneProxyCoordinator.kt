package com.wearbtproxy.app.proxy

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import com.wearbtproxy.app.data.ProxyPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object PhoneProxyCoordinator {
    private const val TAG = "PhoneProxyCoordinator"
    const val CHANNEL_PATH = "/wearbtproxy/http_proxy"
    const val E2E_TEST_REQUEST_PATH = "/wearbtproxy/e2e_test_request"
    const val E2E_TEST_RESPONSE_PATH = "/wearbtproxy/e2e_test_response"

    private const val UPSTREAM_HOST = "127.0.0.1"
    private const val LOCAL_CONNECT_TIMEOUT_MS = 4_000
    private const val FALLBACK_PROBE_TIMEOUT_MS = 650
    private const val DIRECT_CONNECT_TIMEOUT_MS = 8_000
    private const val STREAM_OPEN_TIMEOUT_SEC = 10L
    private const val UPSTREAM_SO_TIMEOUT_MS = 120_000
    private const val HALF_CLOSE_TIMEOUT_MS = 15_000
    private const val IDLE_GRACE_MS = 20_000L
    private const val BUFFER_SIZE = 32 * 1024
    private const val MAX_HTTP_HEADER_BYTES = 64 * 1024

    private val executor = Executors.newCachedThreadPool()
    private val activeSockets = ConcurrentHashMap<ChannelClient.Channel, Socket>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wakeLockGuard = Any()
    private var wakeLock: PowerManager.WakeLock? = null
    private var pendingStopRunnable: Runnable? = null

    @Volatile
    private var pendingE2eDeferred: CompletableDeferred<String>? = null

    fun handleOpenedChannel(context: Context, channel: ChannelClient.Channel) {
        val appContext = context.applicationContext
        val config = ProxyPreferences.getCurrent(appContext)
        val channelClient = Wearable.getChannelClient(appContext)

        if (!config.enabled) {
            executor.execute {
                runCatching { channelClient.close(channel) }
            }
            return
        }

        cancelPendingIdleStop()
        PhoneProxyKeepAliveService.start(appContext)

        val active = PhoneProxyState.onConnectionOpened()
        if (active == 1) {
            acquireWakeLock(appContext)
        }

        executor.execute {
            bridgeChannel(
                appContext = appContext,
                channelClient = channelClient,
                channel = channel,
                targetPort = config.port,
                directFallbackEnabled = config.directFallbackEnabled
            )
        }
    }

    fun onChannelClosed(channel: ChannelClient.Channel) {
        activeSockets.remove(channel)?.let { socket ->
            closeQuietly(socket)
        }
    }

    fun onE2eTestResponse(payload: String) {
        pendingE2eDeferred?.complete(payload)
    }

    suspend fun runWatchE2eTest(context: Context): Pair<Boolean, String> {
        val appContext = context.applicationContext
        PhoneProxyState.setE2eTestInProgress(true)

        val result = withContext(Dispatchers.IO) {
            runCatching {
                val nodes = Tasks.await(
                    Wearable.getNodeClient(appContext).connectedNodes,
                    4,
                    TimeUnit.SECONDS
                )
                val targetNode = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
                if (targetNode == null) {
                    return@runCatching false to "Часы не подключены по Bluetooth"
                }
                PhoneProxyState.setConnectedWatchName(targetNode.displayName)

                val deferred = CompletableDeferred<String>()
                pendingE2eDeferred = deferred

                Tasks.await(
                    Wearable.getMessageClient(appContext)
                        .sendMessage(targetNode.id, E2E_TEST_REQUEST_PATH, ByteArray(0)),
                    5,
                    TimeUnit.SECONDS
                )

                val rawResponse = withTimeoutOrNull(14_000L) { deferred.await() }
                    ?: return@runCatching false to "Таймаут ответа от часов (проверьте, установлено ли WearBTProxy на часах)"

                parseE2eResponse(rawResponse)
            }.getOrElse { e ->
                false to "Ошибка отправки теста на часы: ${e.message ?: "проверьте соединение"}"
            }.also {
                pendingE2eDeferred = null
            }
        }

        PhoneProxyState.setE2eTestResult(result)
        return result
    }

    private fun parseE2eResponse(raw: String): Pair<Boolean, String> {
        val parts = raw.split('|', limit = 3)
        return when (parts.firstOrNull()) {
            "OK" -> {
                val ms = parts.getOrNull(1)?.toLongOrNull()
                val details = parts.getOrNull(2)?.takeIf { it.isNotBlank() }
                val summary = buildString {
                    append("Успешно")
                    if (ms != null) append(" • $ms мс")
                    if (details != null) append(" ($details)")
                }
                true to summary
            }
            "ERR" -> {
                val msg = parts.getOrNull(1).orEmpty().ifBlank { "Ошибка соединения через часы" }
                false to msg
            }
            else -> false to raw.ifBlank { "Пустой ответ от часов" }
        }
    }

    private fun bridgeChannel(
        appContext: Context,
        channelClient: ChannelClient,
        channel: ChannelClient.Channel,
        targetPort: Int,
        directFallbackEnabled: Boolean
    ) {
        var upstream: Socket? = null
        var channelIn: InputStream? = null
        var channelOut: OutputStream? = null

        try {
            val probeTimeout = if (directFallbackEnabled) FALLBACK_PROBE_TIMEOUT_MS else LOCAL_CONNECT_TIMEOUT_MS
            val localUpstream = try {
                Socket().apply {
                    tcpNoDelay = true
                    soTimeout = UPSTREAM_SO_TIMEOUT_MS
                    connect(InetSocketAddress(UPSTREAM_HOST, targetPort), probeTimeout)
                }
            } catch (e: IOException) {
                if (!directFallbackEnabled) {
                    Log.w(TAG, "Local proxy connect failed on 127.0.0.1:$targetPort: ${e.message}")
                    PhoneProxyState.setError(formatLocalPortError(targetPort, e))
                    return
                }
                null
            }

            channelIn = Tasks.await(
                channelClient.getInputStream(channel),
                STREAM_OPEN_TIMEOUT_SEC,
                TimeUnit.SECONDS
            )
            channelOut = Tasks.await(
                channelClient.getOutputStream(channel),
                STREAM_OPEN_TIMEOUT_SEC,
                TimeUnit.SECONDS
            )

            if (localUpstream != null) {
                upstream = localUpstream
                activeSockets[channel] = upstream
                pumpBidirectional(upstream, channelIn, channelOut, trailingBytes = ByteArray(0))
            } else {
                upstream = bridgeDirectFallback(channel, channelIn, channelOut)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Bridge error on port $targetPort: ${e.message}")
            PhoneProxyState.setError(formatLocalPortError(targetPort, e))
        } finally {
            activeSockets.remove(channel)
            closeQuietly(channelIn)
            closeQuietly(channelOut)
            closeQuietly(upstream)
            runCatching { channelClient.close(channel) }

            if (PhoneProxyState.onConnectionClosed() == 0) {
                releaseWakeLock()
                scheduleIdleStop(appContext)
            }
        }
    }

    private fun bridgeDirectFallback(
        channel: ChannelClient.Channel,
        channelIn: InputStream,
        channelOut: OutputStream
    ): Socket? {
        val headResult = readHttpHead(channelIn) ?: return null
        val headerText = headResult.headerBytes.toString(Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        val requestLine = lines.firstOrNull()?.trim().orEmpty()
        val requestParts = requestLine.split(' ')
        if (requestParts.size < 3) {
            sendBadGateway(channelOut, "Unsupported request line for direct fallback")
            return null
        }

        val method = requestParts[0].uppercase()
        val target = requestParts[1]
        val version = requestParts[2]
        val headers = lines.drop(1).filter { it.isNotEmpty() }

        return if (method == "CONNECT") {
            val hostPort = parseHostPort(target, defaultPort = 443)
            if (hostPort == null) {
                sendBadGateway(channelOut, "Invalid CONNECT target: $target")
                return null
            }
            val direct = Socket().apply {
                tcpNoDelay = true
                soTimeout = UPSTREAM_SO_TIMEOUT_MS
                connect(InetSocketAddress(hostPort.first, hostPort.second), DIRECT_CONNECT_TIMEOUT_MS)
            }
            activeSockets[channel] = direct
            PhoneProxyState.onDirectFallbackUsed()

            channelOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
            channelOut.flush()

            pumpBidirectional(direct, channelIn, channelOut, trailingBytes = headResult.trailingBytes)
            direct
        } else {
            val parsedRequest = rewritePlainHttpRequest(method, target, version, headers)
            if (parsedRequest == null) {
                sendBadGateway(channelOut, "Cannot resolve target host for $target")
                return null
            }
            val direct = Socket().apply {
                tcpNoDelay = true
                soTimeout = UPSTREAM_SO_TIMEOUT_MS
                connect(InetSocketAddress(parsedRequest.host, parsedRequest.port), DIRECT_CONNECT_TIMEOUT_MS)
            }
            activeSockets[channel] = direct
            PhoneProxyState.onDirectFallbackUsed()

            val directOut = direct.getOutputStream()
            directOut.write(parsedRequest.rawHeaderBytes)
            if (headResult.trailingBytes.isNotEmpty()) {
                directOut.write(headResult.trailingBytes)
                PhoneProxyState.addBytesUp(headResult.trailingBytes.size.toLong())
            }
            directOut.flush()

            pumpBidirectional(direct, channelIn, channelOut, trailingBytes = ByteArray(0))
            direct
        }
    }

    private fun pumpBidirectional(
        upstream: Socket,
        channelIn: InputStream,
        channelOut: OutputStream,
        trailingBytes: ByteArray
    ) {
        val upstreamIn = upstream.getInputStream()
        val upstreamOut = upstream.getOutputStream()
        if (trailingBytes.isNotEmpty()) {
            upstreamOut.write(trailingBytes)
            upstreamOut.flush()
            PhoneProxyState.addBytesUp(trailingBytes.size.toLong())
        }

        val doneLatch = CountDownLatch(2)

        val uploadFuture = executor.submit {
            try {
                pumpStream(channelIn, upstreamOut, isUploadFromWatch = true)
                runCatching {
                    upstreamOut.flush()
                    upstream.shutdownOutput()
                }
                runCatching { upstream.soTimeout = HALF_CLOSE_TIMEOUT_MS }
            } catch (_: IOException) {
                closeQuietly(upstream)
            } finally {
                doneLatch.countDown()
            }
        }

        try {
            pumpStream(upstreamIn, channelOut, isUploadFromWatch = false)
            runCatching {
                channelOut.flush()
                channelOut.close()
            }
            runCatching { upstream.soTimeout = HALF_CLOSE_TIMEOUT_MS }
        } catch (_: IOException) {
            closeQuietly(upstream)
        } finally {
            doneLatch.countDown()
        }

        doneLatch.await(30, TimeUnit.SECONDS)
        uploadFuture.cancel(true)
    }

    private data class HttpHeadReadResult(
        val headerBytes: ByteArray,
        val trailingBytes: ByteArray
    )

    private fun readHttpHead(input: InputStream): HttpHeadReadResult? {
        val accumulator = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (accumulator.size() < MAX_HTTP_HEADER_BYTES) {
            val read = input.read(buf)
            if (read == -1) return null
            if (read > 0) {
                accumulator.write(buf, 0, read)
                val all = accumulator.toByteArray()
                val headerEnd = findHeaderEnd(all)
                if (headerEnd != -1) {
                    val headerBytes = all.copyOfRange(0, headerEnd)
                    val trailing = if (headerEnd + 4 < all.size) {
                        all.copyOfRange(headerEnd + 4, all.size)
                    } else {
                        ByteArray(0)
                    }
                    return HttpHeadReadResult(headerBytes, trailing)
                }
            }
        }
        return null
    }

    private fun findHeaderEnd(bytes: ByteArray): Int {
        for (i in 0..bytes.size - 4) {
            if (bytes[i] == '\r'.code.toByte() &&
                bytes[i + 1] == '\n'.code.toByte() &&
                bytes[i + 2] == '\r'.code.toByte() &&
                bytes[i + 3] == '\n'.code.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    private data class RewrittenHttpRequest(
        val host: String,
        val port: Int,
        val rawHeaderBytes: ByteArray
    )

    private fun rewritePlainHttpRequest(
        method: String,
        target: String,
        version: String,
        headers: List<String>
    ): RewrittenHttpRequest? {
        var host: String? = null
        var port = 80
        var originPath = target

        if (target.startsWith("http://", ignoreCase = true) ||
            target.startsWith("https://", ignoreCase = true)
        ) {
            val uri = runCatching { URI(target) }.getOrNull() ?: return null
            host = uri.host ?: return null
            port = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
            val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            val rawQuery = uri.rawQuery?.let { "?$it" }.orEmpty()
            originPath = "$rawPath$rawQuery"
        } else {
            val hostHeader = headers.firstOrNull {
                it.startsWith("host:", ignoreCase = true)
            }?.substringAfter(':')?.trim()
            val parsed = hostHeader?.let { parseHostPort(it, defaultPort = 80) } ?: return null
            host = parsed.first
            port = parsed.second
        }

        val sb = StringBuilder()
        sb.append(method).append(' ').append(originPath).append(' ').append(version).append("\r\n")
        var hasHostHeader = false
        for (line in headers) {
            val lower = line.lowercase()
            if (lower.startsWith("proxy-connection:") || lower.startsWith("proxy-authorization:")) {
                continue
            }
            if (lower.startsWith("host:")) {
                hasHostHeader = true
            }
            sb.append(line).append("\r\n")
        }
        if (!hasHostHeader) {
            sb.append("Host: ").append(host)
            if (port != 80) sb.append(':').append(port)
            sb.append("\r\n")
        }
        sb.append("\r\n")

        return RewrittenHttpRequest(
            host = host,
            port = port,
            rawHeaderBytes = sb.toString().toByteArray(Charsets.ISO_8859_1)
        )
    }

    private fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int>? {
        val trimmed = authority.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx <= 1) return null
            val host = trimmed.substring(1, closeIdx)
            val rest = trimmed.substring(closeIdx + 1)
            val port = if (rest.startsWith(":")) {
                rest.substring(1).toIntOrNull() ?: return null
            } else {
                defaultPort
            }
            host to port
        } else {
            val colonIdx = trimmed.lastIndexOf(':')
            if (colonIdx > 0) {
                val host = trimmed.substring(0, colonIdx)
                val port = trimmed.substring(colonIdx + 1).toIntOrNull() ?: return null
                host to port
            } else {
                trimmed to defaultPort
            }
        }
    }

    private fun sendBadGateway(output: OutputStream, reason: String) {
        runCatching {
            val body = "502 Bad Gateway: $reason\r\n"
            val response = "HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
            output.write(response.toByteArray(Charsets.UTF_8))
            output.flush()
        }
    }

    private fun formatLocalPortError(targetPort: Int, e: Throwable): String {
        val msg = e.message.orEmpty()
        return when {
            e is ConnectException || msg.contains("ECONNREFUSED", ignoreCase = true) ->
                "Порт 127.0.0.1:$targetPort недоступен — проверьте, включён ли VPN и локальный HTTP-порт"
            e is SocketTimeoutException ->
                "Таймаут подключения к 127.0.0.1:$targetPort — проверьте VPN-клиент"
            else ->
                "127.0.0.1:$targetPort — ${msg.ifBlank { "ошибка подключения" }}"
        }
    }

    @Throws(IOException::class)
    private fun pumpStream(
        input: InputStream,
        output: OutputStream,
        isUploadFromWatch: Boolean
    ) {
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            if (read > 0) {
                output.write(buffer, 0, read)
                output.flush()
                if (isUploadFromWatch) {
                    PhoneProxyState.addBytesUp(read.toLong())
                } else {
                    PhoneProxyState.addBytesDown(read.toLong())
                }
            }
        }
    }

    private fun scheduleIdleStop(appContext: Context) {
        synchronized(mainHandler) {
            pendingStopRunnable?.let { mainHandler.removeCallbacks(it) }
            val runnable = Runnable {
                if (PhoneProxyState.snapshot.value.activeConnections == 0) {
                    PhoneProxyKeepAliveService.stop(appContext)
                }
            }
            pendingStopRunnable = runnable
            mainHandler.postDelayed(runnable, IDLE_GRACE_MS)
        }
    }

    private fun cancelPendingIdleStop() {
        synchronized(mainHandler) {
            pendingStopRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingStopRunnable = null
        }
    }

    private fun acquireWakeLock(context: Context) {
        synchronized(wakeLockGuard) {
            if (wakeLock == null) {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WearBTProxy:PhoneProxy")?.apply {
                    setReferenceCounted(false)
                }
            }
            val wl = wakeLock ?: return
            if (!wl.isHeld) {
                wl.acquire(10 * 60 * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        synchronized(wakeLockGuard) {
            val wl = wakeLock ?: return
            if (wl.isHeld) {
                runCatching { wl.release() }
            }
        }
    }

    private fun closeQuietly(closeable: Closeable?) {
        if (closeable == null) return
        try {
            closeable.close()
        } catch (_: Throwable) {
        }
    }
}
