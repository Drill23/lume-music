package com.adriano.lumemusic.audio

/** Tracks initial progress across READY / BUFFERING transitions, never during an intentional pause. */
internal class StartupWatch {
    private var since = -1L
    private var last = -1L
    fun reset() { since = -1L; last = -1L }
    fun stalled(now: Long, position: Long, eligible: Boolean): Boolean {
        if (!eligible || position !in 0L..999L) { reset(); return false }
        if (last != position || since < 0L) {
            last = position
            since = now
        }
        if (now - since < 12_000L) return false
        reset()
        return true
    }
}
