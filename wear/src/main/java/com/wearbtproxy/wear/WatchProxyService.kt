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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class WatchProxyService : Service() {

    private val running = AtomicBoolean(false)
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private lateinit var executor: ExecutorService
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
        executor = Executors.newCachedThreadPool()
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
            "WearBTProxy Bluetooth Proxy",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Локальный HTTP-прокси 127.0.0.1:8899 через Bluetooth"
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
            .setContentTitle("WearBTProxy активен")
            .setContentText("${ProxyConfig.LOCAL_HOST}:${ProxyConfig.LOCAL_PORT} -> телефон")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openIntent)
            .addAction(0, "Остановить", stopIntent)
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
        if (!running.compareAndSet(false, true)) return
        acceptThread = Thread({ runAcceptLoop() }, "WearProxyAccept").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopServer() {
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
        acceptThread = null
        ProxyState.setRunning(false)
        SystemProxyManager.syncForPeerAndServiceState(
            context = applicationContext,
            isServiceRunning = false
        )
    }

    private fun runAcceptLoop() {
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
            ProxyState.setError("Ошибка порта ${ProxyConfig.LOCAL_PORT}: ${e.message}")
            ProxyState.setRunning(false)
            SystemProxyManager.syncForPeerAndServiceState(
                context = applicationContext,
                isServiceRunning = false
            )
        } finally {
            running.set(false)
            closeQuietly(serverSocket)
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
                ProxyState.setError("Нет подключённого телефона")
                SystemProxyManager.syncForPeerAndServiceState(
                    context = applicationContext,
                    isPeerConnected = false,
                    isServiceRunning = running.get()
                )
                sendBadGateway(clientSocket, "Phone node not connected")
                return
            }
            ProxyState.setConnectedNode(node.displayName)

            channel = try {
                Tasks.await(
                    channelClient.openChannel(node.id, ProxyConfig.CHANNEL_PATH),
                    OPEN_TIMEOUT_SEC,
                    TimeUnit.SECONDS
                )
            } catch (e: Exception) {
                cachedNodeId = null
                val refreshed = resolvePhoneNode(forceRefresh = true)
                if (refreshed != null && refreshed.id != node.id) {
                    ProxyState.setConnectedNode(refreshed.displayName)
                    Tasks.await(
                        channelClient.openChannel(refreshed.id, ProxyConfig.CHANNEL_PATH),
                        OPEN_TIMEOUT_SEC,
                        TimeUnit.SECONDS
                    )
                } else {
                    throw e
                }
            }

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
                    runCatching { clientSocket.soTimeout = HALF_CLOSE_TIMEOUT_MS }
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
                runCatching { clientSocket.soTimeout = HALF_CLOSE_TIMEOUT_MS }
            } catch (_: IOException) {
                closeQuietly(clientSocket)
            } finally {
                doneLatch.countDown()
            }

            doneLatch.await(30, TimeUnit.SECONDS)
            uploadFuture.cancel(true)
        } catch (e: Exception) {
            Log.w(TAG, "Channel proxy error: ${e.message}")
            ProxyState.setError(e.message ?: "Ошибка канала")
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

    private fun resolvePhoneNode(forceRefresh: Boolean = false): Node? {
        val now = System.currentTimeMillis()
        val nodes = runCatching {
            Tasks.await(
                Wearable.getNodeClient(this).connectedNodes,
                5,
                TimeUnit.SECONDS
            )
        }.getOrNull().orEmpty()
        if (nodes.isEmpty()) {
            cachedNodeId = null
            return null
        }
        if (!forceRefresh && cachedNodeId != null && now - cachedNodeAtMs < NODE_CACHE_TTL_MS) {
            nodes.firstOrNull { it.id == cachedNodeId }?.let { return it }
        }
        val chosen = nodes.firstOrNull { it.isNearby } ?: nodes.first()
        cachedNodeId = chosen.id
        cachedNodeAtMs = now
        return chosen
    }

    @Throws(IOException::class)
    private fun pumpStream(input: InputStream, output: OutputStream, isUpload: Boolean) {
        val buffer = ByteArray(BUFFER_SIZE)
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
        private const val BUFFER_SIZE = 32 * 1024
        private const val OPEN_TIMEOUT_SEC = 10L
        private const val NODE_CACHE_TTL_MS = 10_000L
        private const val CLIENT_SO_TIMEOUT_MS = 120_000
        private const val HALF_CLOSE_TIMEOUT_MS = 15_000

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
