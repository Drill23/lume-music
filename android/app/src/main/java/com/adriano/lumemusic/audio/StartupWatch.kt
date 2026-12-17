package com.adriano.lumemusic.audio

/** Tracks progress throughout a song across READY / BUFFERING transitions, never during an intentional pause. */
internal class StartupWatch(private val tv: Boolean = false) {
    private var since = -1L
    private var last = -1L
    fun reset() { since = -1L; last = -1L }
    fun stalled(now: Long, position: Long, eligible: Boolean): Boolean {
        if (!eligible || position < 0L) { reset(); return false }
        if (position < last || position - last >= 100 || since < 0L) {
            last = position
            since = now
        }
        if (now - since < (if (tv && position < 1000) 15_000L else if (position < 1000) 12_000L else 8_000L)) return false
        reset()
        return true
    }
}
