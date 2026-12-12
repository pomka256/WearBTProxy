package com.wearbtproxy.app.proxy

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

object ByteBufferPool {
    const val BUFFER_SIZE = 32 * 1024
    private const val MAX_POOLED = 16

    private val pool = ConcurrentLinkedQueue<ByteArray>()
    private val count = AtomicInteger(0)

    fun acquire(): ByteArray {
        val pooled = pool.poll()
        if (pooled != null) {
            count.decrementAndGet()
            return pooled
        }
        return ByteArray(BUFFER_SIZE)
    }

    fun release(buffer: ByteArray) {
        if (buffer.size != BUFFER_SIZE) return
        if (count.get() >= MAX_POOLED) return
        if (count.incrementAndGet() <= MAX_POOLED) {
            pool.offer(buffer)
        } else {
            count.decrementAndGet()
        }
    }
}
