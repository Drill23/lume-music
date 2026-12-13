package com.adriano.lumemusic

import com.adriano.lumemusic.ui.screens.TvFocusScroll
import org.junit.Assert.assertEquals
import org.junit.Test

class TvFocusScrollTest {
    private val scroll = TvFocusScroll(12f)
    private fun distance(y: Float, height: Float = 390f) =
        scroll.calculateScrollDistance(y, height, 972f)

    @Test fun horizontalMovementDoesNotPullVisibleShelfToPivot() {
        for (y in listOf(290f,280f,290f,509f,12f,570f)) {
            assertEquals(0f, distance(y), 0f)
        }
    }
    @Test fun verticalNavigationStopsAtNearestSafeEdge() {
        assertEquals(-44f, distance(-32f), 0f)
        assertEquals(54f, distance(624f), 0f)
        for (y in listOf(-15f,624f,770f)) assertEquals(0f, distance(y-distance(y)), 0f)
        assertEquals(0f,distance(570.4f),0f)
    }
    @Test fun largeItemsNeverOscillateBetweenEdges() {
        assertEquals(0f,distance(-12f,1000f),0f)
        assertEquals(0f,distance(0f,972f),0f)
        assertEquals(0f,distance(2f,968f),0f)
        assertEquals(0f,distance(5f,0f),0f)
    }
}
