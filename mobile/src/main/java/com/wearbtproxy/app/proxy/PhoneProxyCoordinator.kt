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
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object PhoneProxyCoordinator {
    private const val TAG = "PhoneProxyCoordinator"
    const val CHANNEL_PATH = "/wearbtproxy/http_proxy"
    private const val UPSTREAM_HOST = "127.0.0.1"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val STREAM_OPEN_TIMEOUT_SEC = 10L
    private const val HALF_CLOSE_TIMEOUT_MS = 15_000
    private const val IDLE_GRACE_MS = 20_000L
    private const val BUFFER_SIZE = 32 * 1024

    private val executor = Executors.newCachedThreadPool()
    private val activeSockets = ConcurrentHashMap<ChannelClient.Channel, Socket>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wakeLockGuard = Any()
    private var wakeLock: PowerManager.WakeLock? = null
    private var pendingStopRunnable: Runnable? = null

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
            bridgeChannel(appContext, channelClient, channel, config.port)
        }
    }

    fun onChannelClosed(channel: ChannelClient.Channel) {
        activeSockets.remove(channel)?.let { socket ->
            closeQuietly(socket)
        }
    }

    private fun bridgeChannel(
        appContext: Context,
        channelClient: ChannelClient,
        channel: ChannelClient.Channel,
        targetPort: Int
    ) {
        var upstream: Socket? = null
        var channelIn: InputStream? = null
        var channelOut: OutputStream? = null

        try {
            upstream = Socket().apply {
                tcpNoDelay = true
                connect(InetSocketAddress(UPSTREAM_HOST, targetPort), CONNECT_TIMEOUT_MS)
            }
            activeSockets[channel] = upstream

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

            val upstreamIn = upstream.getInputStream()
            val upstreamOut = upstream.getOutputStream()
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
        } catch (e: Exception) {
            Log.w(TAG, "Bridge error on 127.0.0.1:$targetPort: ${e.message}")
            PhoneProxyState.setError("127.0.0.1:$targetPort - ${e.message ?: "connection failed"}")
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
