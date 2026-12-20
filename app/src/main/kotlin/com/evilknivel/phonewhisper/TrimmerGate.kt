package com.evilknivel.phonewhisper

/**
 * Serializes silence trimming.
 * A trim takes the trimmer under the lock, then runs outside the lock.
 * Unload waits until the current trim finishes, then releases the trimmer.
 * Only one trim runs at a time. The trimmer is not thread-safe.
 */
internal class TrimmerGate {
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()
    private var inUse = false

    fun <R> run(block: () -> R): R {
        synchronized(lock) {
            while (inUse) waitForIdle()
            inUse = true
        }
        try {
            return block()
        } finally {
            synchronized(lock) {
                inUse = false
                lock.notifyAll()
            }
        }
    }

    fun awaitIdleThen(block: () -> Unit) {
        synchronized(lock) {
            while (inUse) waitForIdle()
            block()
        }
    }

    private fun waitForIdle() {
        try {
            lock.wait()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
        }
    }
}
