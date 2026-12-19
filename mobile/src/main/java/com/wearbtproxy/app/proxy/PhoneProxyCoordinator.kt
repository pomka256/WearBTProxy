package com.wearbtproxy.app.proxy

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import com.wearbtproxy.app.R
import com.wearbtproxy.app.data.ProxyPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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
    private const val IDLE_GRACE_MS = 20_000L

    private val threadCounter = AtomicInteger(1)
    private val executor = ThreadPoolExecutor(
        2,
        64,
        30L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        ThreadFactory { runnable ->
            Thread(runnable, "WearBTPhone-${threadCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        },
        ThreadPoolExecutor.CallerRunsPolicy()
    )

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
                    return@runCatching false to appContext.getString(R.string.err_no_watch)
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
                    ?: return@runCatching false to appContext.getString(R.string.err_e2e_timeout)

                parseE2eResponse(appContext, rawResponse)
            }.getOrElse { e ->
                val detail = e.message.orEmpty().ifBlank { e.javaClass.simpleName }
                false to appContext.getString(R.string.err_e2e_send, detail)
            }.also {
                pendingE2eDeferred = null
            }
        }

        PhoneProxyState.setE2eTestResult(result)
        return result
    }

    private fun parseE2eResponse(context: Context, raw: String): Pair<Boolean, String> {
        val parts = raw.split('|', limit = 3)
        return when (parts.firstOrNull()) {
            "OK" -> {
                val ms = parts.getOrNull(1)?.toLongOrNull()
                val details = parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: "HTTPS 204"
                val summary = if (ms != null) {
                    context.getString(R.string.e2e_success_ms, ms, details)
                } else {
                    context.getString(R.string.e2e_success_simple, details)
                }
                true to summary
            }
            "ERR" -> {
                val msg = parts.getOrNull(1).orEmpty().ifBlank {
                    context.getString(R.string.err_e2e_generic)
                }
                false to msg
            }
            else -> false to raw.ifBlank { context.getString(R.string.err_e2e_empty) }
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
                    PhoneProxyState.setError(formatLocalPortError(appContext, targetPort, e))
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
                StreamForwarder.bridgeStreams(
                    executor = executor,
                    channelIn = channelIn,
                    channelOut = channelOut,
                    upstreamSocket = upstream,
                    upstreamIn = upstream.getInputStream(),
                    upstreamOut = upstream.getOutputStream(),
                    trailingUploadBytes = ByteArray(0),
                    onUploadBytes = PhoneProxyState::addBytesUp,
                    onDownloadBytes = PhoneProxyState::addBytesDown
                )
            } else {
                upstream = bridgeDirectFallback(channel, channelIn, channelOut)
            }
        } catch (e: Exception) {
            if (!isNormalAbort(e)) {
                Log.w(TAG, "Bridge error on port $targetPort: ${e.message}")
                PhoneProxyState.setError(formatLocalPortError(appContext, targetPort, e))
            }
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
        val headResult = HttpProxyParser.readHttpHead(channelIn) ?: return null
        return when (val parsed = HttpProxyParser.parseRequestHead(headResult.headerBytes)) {
            is HttpProxyParser.ParsedProxyRequest.Invalid -> {
                sendBadGateway(channelOut, parsed.reason)
                null
            }
            is HttpProxyParser.ParsedProxyRequest.Connect -> {
                val direct = try {
                    DirectAddressConnector.connect(
                        host = parsed.host,
                        port = parsed.port,
                        connectTimeoutMs = DIRECT_CONNECT_TIMEOUT_MS,
                        soTimeoutMs = UPSTREAM_SO_TIMEOUT_MS
                    )
                } catch (e: IOException) {
                    PhoneProxyState.recordFallbackAttempt(
                        host = "${parsed.host}:${parsed.port}",
                        resolvedIp = "-",
                        ok = false,
                        error = e.message?.take(64) ?: e.javaClass.simpleName
                    )
                    throw e
                }
                activeSockets[channel] = direct
                PhoneProxyState.onDirectFallbackUsed()
                PhoneProxyState.recordFallbackAttempt(
                    host = "${parsed.host}:${parsed.port}",
                    resolvedIp = direct.inetAddress?.hostAddress ?: "?",
                    ok = true
                )

                channelOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
                channelOut.flush()

                StreamForwarder.bridgeStreams(
                    executor = executor,
                    channelIn = channelIn,
                    channelOut = channelOut,
                    upstreamSocket = direct,
                    upstreamIn = direct.getInputStream(),
                    upstreamOut = direct.getOutputStream(),
                    trailingUploadBytes = headResult.trailingBytes,
                    onUploadBytes = PhoneProxyState::addBytesUp,
                    onDownloadBytes = PhoneProxyState::addBytesDown
                )
                direct
            }
            is HttpProxyParser.ParsedProxyRequest.PlainHttp -> {
                val direct = try {
                    DirectAddressConnector.connect(
                        host = parsed.host,
                        port = parsed.port,
                        connectTimeoutMs = DIRECT_CONNECT_TIMEOUT_MS,
                        soTimeoutMs = UPSTREAM_SO_TIMEOUT_MS
                    )
                } catch (e: IOException) {
                    PhoneProxyState.recordFallbackAttempt(
                        host = "${parsed.host}:${parsed.port}",
                        resolvedIp = "-",
                        ok = false,
                        error = e.message?.take(64) ?: e.javaClass.simpleName
                    )
                    throw e
                }
                activeSockets[channel] = direct
                PhoneProxyState.onDirectFallbackUsed()
                PhoneProxyState.recordFallbackAttempt(
                    host = "${parsed.host}:${parsed.port}",
                    resolvedIp = direct.inetAddress?.hostAddress ?: "?",
                    ok = true
                )

                val directOut = direct.getOutputStream()
                directOut.write(parsed.rawHeaderBytes)
                directOut.flush()

                StreamForwarder.bridgeStreams(
                    executor = executor,
                    channelIn = channelIn,
                    channelOut = channelOut,
                    upstreamSocket = direct,
                    upstreamIn = direct.getInputStream(),
                    upstreamOut = directOut,
                    trailingUploadBytes = headResult.trailingBytes,
                    onUploadBytes = PhoneProxyState::addBytesUp,
                    onDownloadBytes = PhoneProxyState::addBytesDown
                )
                direct
            }
        }
    }

    private fun isNormalAbort(e: Throwable): Boolean {
        val msg = e.message.orEmpty().lowercase()
        return msg.contains("broken pipe") || msg.contains("connection reset") || msg.contains("socket closed")
    }

    private fun sendBadGateway(output: OutputStream, reason: String) {
        runCatching {
            val body = "502 Bad Gateway: $reason\r\n"
            val response = "HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
            output.write(response.toByteArray(Charsets.UTF_8))
            output.flush()
        }
    }

    private fun formatLocalPortError(context: Context, targetPort: Int, e: Throwable): String {
        val msg = e.message.orEmpty()
        return when {
            e is ConnectException || msg.contains("ECONNREFUSED", ignoreCase = true) ->
                context.getString(R.string.probe_refused, targetPort)
            e is SocketTimeoutException ->
                context.getString(R.string.probe_timeout, targetPort)
            else ->
                context.getString(
                    R.string.err_port_generic,
                    targetPort,
                    msg.ifBlank { context.getString(R.string.err_connection_failed) }
                )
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
