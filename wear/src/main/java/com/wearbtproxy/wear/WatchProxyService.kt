package com.wearbtproxy.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WatchProxyService : Service() {

    private val running = AtomicBoolean(false)
    private val serverLifecycleLock = Any()
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    private val threadCounter = AtomicInteger(1)
    private val bindBackoff = ReconnectBackoff(initialDelayMs = 350L, factor = 2.0, maxDelayMs = 10_000L)

    private lateinit var executor: ThreadPoolExecutor
    private lateinit var channelClient: ChannelClient
    private lateinit var capabilityClient: CapabilityClient
    private val activeChannels = ConcurrentHashMap<ChannelClient.Channel, Socket>()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()

    private var wakeLock: PowerManager.WakeLock? = null
    private val wakeLockGuard = Any()

    @Volatile
    private var cachedNodeId: String? = null
    @Volatile
    private var cachedNodeAtMs: Long = 0L

    private val channelCallback = object : ChannelClient.ChannelCallback() {
        override fun onChannelClosed(
            channel: ChannelClient.Channel,
            closeReason: Int,
            appSpecificErrorCode: Int
        ) {
            activeChannels.remove(channel)?.let { socket ->
                closeQuietly(socket)
            }
        }
    }

    private val capabilityListener = CapabilityClient.OnCapabilityChangedListener { info: CapabilityInfo ->
        executor.execute {
            val capNode = info.nodes.firstOrNull { it.isNearby } ?: info.nodes.firstOrNull()
            val resolved = capNode ?: SystemProxyManager.findConnectedPhoneNode(applicationContext)
            cachedNodeId = resolved?.id
            cachedNodeAtMs = System.currentTimeMillis()
            ProxyState.setConnectedNode(resolved?.displayName)
            SystemProxyManager.syncForPeerAndServiceState(
                context = applicationContext,
                isPeerConnected = resolved != null,
                isServiceRunning = running.get()
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        executor = ThreadPoolExecutor(
            2,
            32,
            30L,
            TimeUnit.SECONDS,
            SynchronousQueue(),
            ThreadFactory { runnable ->
                Thread(runnable, "WearBTWatch-${threadCounter.getAndIncrement()}").apply {
                    isDaemon = true
                }
            },
            ThreadPoolExecutor.CallerRunsPolicy()
        )
        channelClient = Wearable.getChannelClient(this)
        channelClient.registerChannelCallback(channelCallback)
        capabilityClient = Wearable.getCapabilityClient(this)
        runCatching {
            capabilityClient.addListener(capabilityListener, ProxyConfig.PHONE_CAPABILITY)
        }
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WearBTProxy:WearProxy")?.apply {
            setReferenceCounted(false)
        }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            ProxyConfig.setEnabled(this, false)
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        ProxyConfig.setEnabled(this, true)
        startAsForeground()
        ensureServerStarted()
        syncPeerStateAsync()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopServer()
        runCatching { channelClient.unregisterChannelCallback(channelCallback) }
        runCatching { capabilityClient.removeListener(capabilityListener) }
        executor.shutdownNow()
        releaseWakeLock()
        ProxyState.setRunning(false)
        SystemProxyManager.syncForPeerAndServiceState(
            context = applicationContext,
            isServiceRunning = false
        )
        super.onDestroy()
    }

    private fun stopSelfCleanly() {
        stopServer()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.wear_notif_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.wear_notif_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, WatchProxyService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_proxy)
            .setContentTitle(getString(R.string.wear_notif_title))
            .setContentText(getString(R.string.wear_notif_text, ProxyConfig.LOCAL_PORT))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.wear_notif_stop), stopIntent)
            .build()
    }

    private fun syncPeerStateAsync() {
        executor.execute {
            val node = SystemProxyManager.findConnectedPhoneNode(applicationContext)
            cachedNodeId = node?.id
            cachedNodeAtMs = System.currentTimeMillis()
            ProxyState.setConnectedNode(node?.displayName)
            SystemProxyManager.syncForPeerAndServiceState(
                context = applicationContext,
                isPeerConnected = node != null,
                isServiceRunning = running.get()
            )
        }
    }

    private fun ensureServerStarted() {
        synchronized(serverLifecycleLock) {
            if (!running.compareAndSet(false, true)) return
            bindBackoff.reset()
            acceptThread = Thread({ runAcceptLoop() }, "WearProxyAccept").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun stopServer() {
        synchronized(serverLifecycleLock) {
            running.set(false)
            closeQuietly(serverSocket)
            serverSocket = null
            activeSockets.forEach { closeQuietly(it) }
            activeSockets.clear()
            activeChannels.keys.forEach { ch ->
                runCatching { channelClient.close(ch) }
            }
            activeChannels.clear()
            acceptThread?.interrupt()
            runCatching { acceptThread?.join(500) }
            acceptThread = null
            ProxyState.setRunning(false)
            SystemProxyManager.syncForPeerAndServiceState(
                context = applicationContext,
                isServiceRunning = false
            )
        }
    }

    private fun bindServerWithBackoff(): ServerSocket? {
        while (running.get()) {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(
                        InetSocketAddress(
                            InetAddress.getByName(ProxyConfig.LOCAL_HOST),
                            ProxyConfig.LOCAL_PORT
                        ),
                        64
                    )
                }
                bindBackoff.reset()
                return server
            } catch (e: IOException) {
                if (!running.get()) return null
                val attempt = bindBackoff.currentAttemptCount()
                if (attempt >= MAX_BIND_RETRIES) {
                    Log.e(TAG, "Bind failed after $attempt attempts: ${e.message}")
                    ProxyState.setError(
                        getString(R.string.wear_err_port, ProxyConfig.LOCAL_PORT, e.message ?: "bind error")
                    )
                    return null
                }
                val delayMs = bindBackoff.nextDelayMs()
                Log.w(TAG, "Bind busy (${e.message}), retrying in ${delayMs}ms")
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    return null
                }
            }
        }
        return null
    }

    private fun runAcceptLoop() {
        var server: ServerSocket? = null
        try {
            server = bindServerWithBackoff()
            if (server == null) {
                ProxyState.setRunning(false)
                SystemProxyManager.syncForPeerAndServiceState(
                    context = applicationContext,
                    isServiceRunning = false
                )
                return
            }

            serverSocket = server
            ProxyState.setRunning(true)
            ProxyState.setError(null)
            SystemProxyManager.syncForPeerAndServiceState(
                context = applicationContext,
                isServiceRunning = true
            )
            Log.i(TAG, "Listening on ${ProxyConfig.LOCAL_HOST}:${ProxyConfig.LOCAL_PORT}")

            while (running.get() && !server.isClosed) {
                val client = try {
                    server.accept()
                } catch (e: SocketException) {
                    if (running.get()) {
                        Log.w(TAG, "Accept socket exception", e)
                    }
                    break
                }
                executor.execute {
                    handleClient(client)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Proxy server failed", e)
            ProxyState.setError(getString(R.string.wear_err_port, ProxyConfig.LOCAL_PORT, e.message ?: "error"))
            ProxyState.setRunning(false)
            SystemProxyManager.syncForPeerAndServiceState(
                context = applicationContext,
                isServiceRunning = false
            )
        } finally {
            running.set(false)
            closeQuietly(server)
            serverSocket = null
        }
    }

    private fun handleClient(clientSocket: Socket) {
        activeSockets.add(clientSocket)
        val activeCount = ProxyState.onConnectionOpened()
        if (activeCount == 1) {
            acquireWakeLock()
        }

        var channel: ChannelClient.Channel? = null
        var channelIn: InputStream? = null
        var channelOut: OutputStream? = null

        try {
            clientSocket.tcpNoDelay = true
            clientSocket.soTimeout = CLIENT_SO_TIMEOUT_MS
            val node = resolvePhoneNode()
            if (node == null) {
                ProxyState.setConnectedNode(null)
                ProxyState.setError(getString(R.string.wear_err_no_phone), upstreamInternetError = false)
                SystemProxyManager.syncForPeerAndServiceState(
                    context = applicationContext,
                    isPeerConnected = false,
                    isServiceRunning = running.get()
                )
                sendBadGateway(clientSocket, "Phone node not connected")
                return
            }
            ProxyState.setConnectedNode(node.displayName)

            channel = openChannelWithBackoff(node)
            activeChannels[channel] = clientSocket
            channelIn = Tasks.await(channelClient.getInputStream(channel), OPEN_TIMEOUT_SEC, TimeUnit.SECONDS)
            channelOut = Tasks.await(channelClient.getOutputStream(channel), OPEN_TIMEOUT_SEC, TimeUnit.SECONDS)

            val clientIn = clientSocket.getInputStream()
            val clientOut = clientSocket.getOutputStream()
            val doneLatch = CountDownLatch(2)

            val uploadFuture = executor.submit {
                try {
                    pumpStream(clientIn, channelOut, isUpload = true)
                    runCatching {
                        channelOut.flush()
                        channelOut.close()
                    }
                } catch (_: IOException) {
                    closeQuietly(clientSocket)
                } finally {
                    doneLatch.countDown()
                }
            }

            try {
                pumpStream(channelIn, clientOut, isUpload = false)
                runCatching {
                    clientOut.flush()
                    clientSocket.shutdownOutput()
                }
                // Shorten timeout only after server response finishes to close leftover upload cleanly.
                runCatching { clientSocket.soTimeout = HALF_CLOSE_TIMEOUT_MS }
            } catch (_: IOException) {
                closeQuietly(clientSocket)
            } finally {
                doneLatch.countDown()
            }

            if (!doneLatch.await(15, TimeUnit.SECONDS)) {
                closeQuietly(clientSocket)
                uploadFuture.cancel(true)
            }
        } catch (e: Exception) {
            if (!isNormalAbort(e)) {
                Log.w(TAG, "Channel proxy error: ${e.message}")
                ProxyState.setError(
                    e.message ?: getString(R.string.wear_err_channel),
                    upstreamInternetError = false
                )
            }
        } finally {
            if (channel != null) {
                activeChannels.remove(channel)
            }
            closeQuietly(channelIn)
            closeQuietly(channelOut)
            closeQuietly(clientSocket)
            activeSockets.remove(clientSocket)
            if (channel != null) {
                runCatching { channelClient.close(channel) }
            }
            if (ProxyState.onConnectionClosed() == 0) {
                releaseWakeLock()
            }
        }
    }

    @Throws(Exception::class)
    private fun openChannelWithBackoff(initialNode: Node): ChannelClient.Channel {
        val backoff = ReconnectBackoff(initialDelayMs = 250L, factor = 2.0, maxDelayMs = 1_500L)
        var currentNode = initialNode
        var lastError: Exception? = null

        for (attempt in 0..2) {
            try {
                return Tasks.await(
                    channelClient.openChannel(currentNode.id, ProxyConfig.CHANNEL_PATH),
                    OPEN_TIMEOUT_SEC,
                    TimeUnit.SECONDS
                )
            } catch (e: Exception) {
                lastError = e
                cachedNodeId = null
                val refreshed = resolvePhoneNode(forceRefresh = true)
                if (refreshed != null) {
                    currentNode = refreshed
                    ProxyState.setConnectedNode(refreshed.displayName)
                } else {
                    break
                }
                if (attempt < 2 && running.get()) {
                    try {
                        Thread.sleep(backoff.nextDelayMs())
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }
        throw lastError ?: IOException("Unable to open Wearable channel")
    }

    private fun resolvePhoneNode(forceRefresh: Boolean = false): Node? {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedNodeId != null && now - cachedNodeAtMs < NODE_CACHE_TTL_MS) {
            val cached = runCatching {
                Tasks.await(Wearable.getNodeClient(this).connectedNodes, 3, TimeUnit.SECONDS)
                    .firstOrNull { it.id == cachedNodeId }
            }.getOrNull()
            if (cached != null) return cached
        }

        val chosen = SystemProxyManager.findConnectedPhoneNode(this)
        if (chosen == null) {
            cachedNodeId = null
            return null
        }
        cachedNodeId = chosen.id
        cachedNodeAtMs = now
        return chosen
    }

    @Throws(IOException::class)
    private fun pumpStream(input: InputStream, output: OutputStream, isUpload: Boolean) {
        val buffer = ByteBufferPool.acquire()
        try {
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                if (read > 0) {
                    output.write(buffer, 0, read)
                    output.flush()
                    if (isUpload) {
                        ProxyState.addBytesUp(read.toLong())
                    } else {
                        ProxyState.addBytesDown(read.toLong())
                    }
                }
            }
        } finally {
            ByteBufferPool.release(buffer)
        }
    }

    private fun isNormalAbort(e: Throwable): Boolean {
        val msg = e.message.orEmpty().lowercase()
        return msg.contains("broken pipe") || msg.contains("connection reset") || msg.contains("socket closed")
    }

    private fun sendBadGateway(socket: Socket, reason: String) {
        runCatching {
            val body = "502 Bad Gateway: $reason\r\n"
            val response = "HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
            socket.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
            socket.getOutputStream().flush()
        }
    }

    private fun acquireWakeLock() {
        synchronized(wakeLockGuard) {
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

    companion object {
        private const val TAG = "WatchProxyService"
        private const val NOTIFICATION_CHANNEL_ID = "wearbtproxy_wear_proxy"
        private const val NOTIFICATION_ID = 4201
        private const val OPEN_TIMEOUT_SEC = 10L
        private const val NODE_CACHE_TTL_MS = 10_000L
        private const val CLIENT_SO_TIMEOUT_MS = 120_000
        private const val HALF_CLOSE_TIMEOUT_MS = 15_000
        private const val MAX_BIND_RETRIES = 4

        const val ACTION_START = "com.wearbtproxy.wear.ACTION_START"
        const val ACTION_STOP = "com.wearbtproxy.wear.ACTION_STOP"

        fun start(context: Context) {
            val intent = Intent(context, WatchProxyService::class.java).apply {
                action = ACTION_START
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to start foreground service: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, WatchProxyService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
