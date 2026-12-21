package io.github.oorgalorg.budgie

import android.util.Log
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** What the live feed hands the recording to: [LiveSegmenter] in the app, a fake in the tests. */
internal interface LiveSink {
    fun feed(samples: FloatArray, length: Int = samples.size)
    fun cancel()

    /** True once the sink takes no more audio (a part failed, or it was cancelled): feeding stops. */
    val closed: Boolean get() = false
}

/**
 * The capture buffer of one recording and its live-segmenter thread
 * (docs/specs/03-live-transcription.md, "The live feed"). No Android types.
 *
 * The recorder thread only copies bytes in under a short lock and offers a wakeup; it never waits
 * for the segmenter. Stored bytes are never rewritten (growth copies into a new array), so the
 * segmenter thread converts a slice outside the lock.
 *
 * The sink ends up with exactly one owner: the segmenter thread, the caller of [takeSegmenter],
 * or nobody once cancelled. Whoever owns it last finishes or cancels it.
 *
 * [capacityLimit] (bytes, 0 = none) is the most the buffer grows to ahead of need, the recording
 * limit plus a little slack: a recording that runs past it still grows, but a buffer for a 10-minute
 * limit isn't made half as large again as that.
 */
internal class LiveCapture<S : LiveSink>(
    initialBytes: Int = Audio.SAMPLE_RATE * 2 * 60,
    private val joinTimeoutMs: Long = 2000,
    private val sliceSamples: Int = Audio.SAMPLE_RATE,
    private val capacityLimit: Int = 0,
) {
    private val lock = Any()
    // Guarded by [lock].
    private var pcm = ByteArray(if (capacityLimit > 0) minOf(initialBytes, capacityLimit) else initialBytes)
    private var stored = 0

    private val pump = LiveFeedPump()
    /** False until a segmenter thread wants audio, and again once it has ended. */
    @Volatile private var offerWakeups = false
    /** Set before the pump is closed for a stop: only then has the thread's last drain seen every sample. */
    @Volatile private var stopping = false
    private val owner = AtomicInteger(THREAD)
    private val handedOver = AtomicReference<S?>(null)
    /** Segmenter thread only: the bytes it has fed so far, always whole samples. */
    private var fedBytes = 0

    /** Recorder thread. Any [count]; only whole samples are ever fed. */
    fun append(buf: ByteArray, count: Int) {
        if (count <= 0) return
        synchronized(lock) {
            val needed = stored + count
            if (needed > pcm.size) pcm = pcm.copyOf(grownCapacity(needed))
            System.arraycopy(buf, 0, pcm, stored, count)
            stored = needed
        }
        if (offerWakeups) pump.offerAudio()
    }

    /**
     * Starts the thread `Budgie:segmenter`, which makes the sink with [create] (it may take a
     * moment: the recording is buffered meanwhile) and then feeds it everything stored, in order.
     * Throws if the thread can't be started.
     */
    fun startLive(create: () -> S?) {
        offerWakeups = true
        try {
            pump.start(THREAD_NAME) { runSegmenter(create) }
        } catch (t: Throwable) {
            offerWakeups = false
            throw t
        }
    }

    /**
     * Stops the feed and waits at most the join timeout for the thread. Returns the sink with every
     * stored sample fed, or null: none was made, it failed, or the thread is still busy (it then
     * cancels the sink itself).
     */
    fun takeSegmenter(): S? {
        stopping = true
        pump.close()
        // Already given up by cancelLive: nothing to wait for.
        if (owner.get() == CANCELLED) return null
        if (!pump.join(joinTimeoutMs) && owner.compareAndSet(THREAD, ABANDONED)) {
            Log.w(TAG, "Live segmenter still busy after $joinTimeoutMs ms; using the normal path")
            return null
        }
        return if (owner.get() == HANDED) handedOver.get() else null
    }

    /**
     * Doesn't wait for the segmenter thread, which cancels its sink at its next check. A sink
     * already handed over is cancelled here, which may take the VAD pool's lock for a load.
     */
    fun cancelLive() {
        offerWakeups = false
        if (!owner.compareAndSet(THREAD, CANCELLED) && owner.get() == HANDED) {
            handedOver.getAndSet(null)?.let { sink ->
                try {
                    sink.cancel()
                } catch (t: Throwable) {
                    Log.w(TAG, "Cancelling the live segmenter failed", t)
                }
            }
        }
        pump.close()
    }

    /** The recording so far, whole samples only. */
    fun snapshot(): ByteArray {
        val bytes: ByteArray
        val length: Int
        synchronized(lock) {
            bytes = pcm
            length = stored and 1.inv()
        }
        return bytes.copyOf(length)
    }

    /** Frees the buffer once the recording was copied out. */
    fun drop() {
        synchronized(lock) {
            pcm = ByteArray(0)
            stored = 0
        }
    }

    /** The buffer's current size in bytes, for the tests of its growth. */
    val capacity: Int get() = synchronized(lock) { pcm.size }

    /** True once the segmenter thread has ended, or if none was started. */
    fun joinLive(timeoutMs: Long): Boolean = pump.join(timeoutMs)

    private fun runSegmenter(create: () -> S?) {
        var sink: S? = null
        try {
            sink = create() ?: return
            val floats = FloatArray(sliceSamples)
            // Catch up on what was recorded while the sink was being made.
            feedStored(sink, floats)
            while (owner.get() == THREAD && !sink.closed && pump.awaitDrain()) feedStored(sink, floats)
            if (sink.closed) {
                // A part failed: the recording takes the normal path, and the rest isn't converted.
                Log.i(TAG, "Live segmenter closed; feeding stopped")
                return
            }
            if (owner.get() == THREAD && !stopping) {
                // awaitDrain was interrupted: the tail may be missing, so this sink isn't handed over.
                Log.w(TAG, "Live segmenter interrupted before the stop")
                return
            }
            // An interrupt can also cut short the drain after the stop: catch up on what is left.
            feedStored(sink, floats)
            if (sink.closed) return
            handedOver.set(sink)
            if (owner.compareAndSet(THREAD, HANDED)) sink = null else handedOver.set(null)
        } catch (t: Throwable) {
            // The recording goes on; at the stop there is no segmenter, so it takes the normal path.
            Log.e(TAG, "Live segmenter failed", t)
        } finally {
            offerWakeups = false
            sink?.let { unowned ->
                try {
                    unowned.cancel()
                } catch (t: Throwable) {
                    Log.w(TAG, "Cancelling the live segmenter failed", t)
                }
            }
        }
    }

    /** Feeds every stored sample not fed yet, a slice at a time, until done or no longer owned. */
    private fun feedStored(sink: S, floats: FloatArray) {
        while (owner.get() == THREAD && !sink.closed) {
            val bytes: ByteArray
            val end: Int
            synchronized(lock) {
                bytes = pcm
                end = stored and 1.inv()
            }
            if (fedBytes >= end) return
            val count = minOf((end - fedBytes) / 2, sliceSamples)
            Audio.pcmToFloats(bytes, count * 2, floats, fedBytes)
            sink.feed(floats, count)
            fedBytes += count * 2
        }
    }

    /** Guarded by [lock]. About 1.5 times the size, but not past [capacityLimit] while below it. */
    private fun grownCapacity(needed: Int): Int {
        var next = pcm.size + pcm.size / 2 + 1
        if (capacityLimit > 0 && pcm.size < capacityLimit) next = minOf(next, capacityLimit)
        return maxOf(next, needed)
    }

    private companion object {
        const val TAG = "Budgie"
        const val THREAD_NAME = "Budgie:segmenter"
        // Who owns the sink: the segmenter thread, the caller of takeSegmenter, or nobody.
        const val THREAD = 0
        const val HANDED = 1
        const val ABANDONED = 2
        const val CANCELLED = 3
    }
}

/**
 * Keeps the recorder's reads aligned to whole 16-bit samples (§5.8): a stray byte at the end of a
 * read is moved to the front of the buffer and the next read lands after it.
 */
internal class SampleAligner {
    var readOffset: Int = 0
        private set
    private var filled = 0

    fun received(n: Int): Int {
        filled = readOffset + n
        return filled and 1.inv()
    }

    fun carry(buf: ByteArray) {
        if (filled and 1 == 0) {
            readOffset = 0
        } else {
            buf[0] = buf[filled - 1]
            readOffset = 1
        }
    }
}
