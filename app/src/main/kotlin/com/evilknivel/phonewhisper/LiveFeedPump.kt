package com.evilknivel.phonewhisper

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Moves live VAD work off the recorder thread.
 * The recorder offers a wakeup and never waits.
 * One consumer thread drains unseen samples in order.
 * A full queue drops the wakeup. The next drain still reads every unseen sample.
 */
internal class LiveFeedPump(capacity: Int = CAPACITY) {
    private val queue = ArrayBlockingQueue<Any>(capacity)
    private val wakeup = Any()
    private val overflow = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    @Volatile var thread: Thread? = null
        private set

    /** Recorder thread. Returns at once, even when the queue is full. */
    fun offerAudio() {
        if (closed.get()) return
        if (!queue.offer(wakeup)) overflow.set(true)
    }

    /**
     * Consumer thread. True when the caller must drain unseen samples.
     * False when the pump is closed and no audio remains to drain.
     */
    fun awaitDrain(): Boolean {
        while (true) {
            if (overflow.getAndSet(false)) {
                queue.clear()
                return true
            }
            val item = queue.poll(POLL_MS, TimeUnit.MILLISECONDS)
            if (item != null) {
                queue.clear()
                overflow.set(false)
                return true
            }
            if (closed.get()) return overflow.get() || queue.isNotEmpty()
        }
    }

    /** Stop accepting audio. The consumer drains once more, then [awaitDrain] returns false. */
    fun close() {
        closed.set(true)
        overflow.set(true)
        queue.offer(wakeup)
    }

    fun start(name: String, body: () -> Unit) {
        thread = kotlin.concurrent.thread(name = name, block = body)
    }

    fun join(timeoutMs: Long = 0) {
        if (timeoutMs > 0) thread?.join(timeoutMs) else thread?.join()
        thread = null
    }

    companion object {
        const val CAPACITY = 32
        private const val POLL_MS = 50L
    }
}
