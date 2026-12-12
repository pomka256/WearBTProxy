package com.wearbtproxy.app.proxy

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object StreamForwarder {
    private const val HALF_CLOSE_TIMEOUT_MS = 15_000

    fun pumpStream(
        input: InputStream,
        output: OutputStream,
        onBytes: (Long) -> Unit
    ) {
        val buffer = ByteBufferPool.acquire()
        try {
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                if (read > 0) {
                    output.write(buffer, 0, read)
                    output.flush()
                    onBytes(read.toLong())
                }
            }
        } finally {
            ByteBufferPool.release(buffer)
        }
    }

    fun bridgeStreams(
        executor: ExecutorService,
        channelIn: InputStream,
        channelOut: OutputStream,
        upstreamSocket: Socket,
        upstreamIn: InputStream,
        upstreamOut: OutputStream,
        trailingUploadBytes: ByteArray,
        onUploadBytes: (Long) -> Unit,
        onDownloadBytes: (Long) -> Unit
    ) {
        if (trailingUploadBytes.isNotEmpty()) {
            upstreamOut.write(trailingUploadBytes)
            upstreamOut.flush()
            onUploadBytes(trailingUploadBytes.size.toLong())
        }

        val doneLatch = CountDownLatch(2)
        val downloadFinished = AtomicBoolean(false)

        val uploadFuture = executor.submit {
            try {
                pumpStream(channelIn, upstreamOut, onUploadBytes)
                runCatching {
                    upstreamOut.flush()
                    upstreamSocket.shutdownOutput()
                }
            } catch (_: IOException) {
                closeQuietly(upstreamSocket)
            } finally {
                doneLatch.countDown()
            }
        }

        try {
            pumpStream(upstreamIn, channelOut, onDownloadBytes)
            downloadFinished.set(true)
            runCatching {
                channelOut.flush()
                channelOut.close()
            }
            // Only shorten socket read timeout after server response finished, so upload half-close doesn't hang.
            runCatching { upstreamSocket.soTimeout = HALF_CLOSE_TIMEOUT_MS }
        } catch (_: IOException) {
            closeQuietly(upstreamSocket)
        } finally {
            doneLatch.countDown()
        }

        // Wait briefly for the half-closed upload worker to notice shutdown; force-close socket on timeout.
        if (!doneLatch.await(15, TimeUnit.SECONDS)) {
            closeQuietly(upstreamSocket)
            closeQuietly(channelIn)
            uploadFuture.cancel(true)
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
