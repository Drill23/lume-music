package com.adriano.lumemusic.ui.screens

import androidx.compose.foundation.gestures.BringIntoViewSpec

/** Keep visible items still. The automatic TV pivot otherwise moves the parent
 * column even on horizontal key presses inside a nested row. */
internal class TvFocusScroll(private val edge: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (size <= 0f || containerSize <= 0f) return 0f
        if (size >= containerSize) {
            return when {
                offset > 0f -> offset
                offset + size < containerSize -> offset + size - containerSize
                else -> 0f
            }
        }
        val space = containerSize - size
        val inset = minOf(edge, space / 2f)
        val delta = offset - offset.coerceIn(inset, space - inset)
        return if (kotlin.math.abs(delta) < 1f) 0f else delta
    }
}
