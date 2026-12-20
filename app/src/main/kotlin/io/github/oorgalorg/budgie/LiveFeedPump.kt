package io.github.oorgalorg.budgie

import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Moves live VAD work off the recorder thread.
 * The recorder offers a wakeup and never waits.
 * One consumer thread drains unseen samples in order.
 * Extra wakeups collapse. The next drain still reads every unseen sample.
 */
internal class LiveFeedPump {
    private val signal = Semaphore(0)
    private val pending = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    @Volatile var thread: Thread? = null
        private set

    /** Recorder thread. Returns at once. */
    fun offerAudio() {
        if (closed.get()) return
        pending.set(true)
        signal.release()
    }

    /**
     * Consumer thread. True when the caller must drain unseen samples.
     * False when the pump is closed and no audio remains to drain, or when the thread was
     * interrupted: the consumer ends then.
     */
    fun awaitDrain(): Boolean {
        while (!closed.get()) {
            if (pending.compareAndSet(true, false)) {
                // Permits from offers this drain covers would only cause empty loop turns.
                signal.drainPermits()
                return true
            }
            try {
                signal.acquire()
            } catch (e: InterruptedException) {
                // Not true while the pump is open: with the flag set again, the caller's next
                // call would throw here at once, and the loop would spin.
                Thread.currentThread().interrupt()
                return false
            }
        }
        return pending.getAndSet(false)
    }

    /** Stop accepting audio. The consumer drains once more, then [awaitDrain] returns false. */
    fun close() {
        closed.set(true)
        pending.set(true)
        signal.release()
    }

    fun start(name: String, body: () -> Unit) {
        thread = kotlin.concurrent.thread(name = name, block = body)
    }

    /** True when the thread stopped, or when none was started. */
    fun join(timeoutMs: Long = 0): Boolean {
        val t = thread ?: return true
        if (timeoutMs > 0) t.join(timeoutMs) else t.join()
        val stopped = !t.isAlive
        if (stopped) thread = null
        return stopped
    }
}
