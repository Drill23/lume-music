package com.adriano.lumemusic
import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.data.Track
import org.junit.Test
import org.junit.Assert.*
class SwipeTest {
    @Test fun moveOnce() {
        val q=listOf("a","b","c","d").map { Track(it,title=it,artist="test") }
        val (r,i)=QueueLogic.moveNext(q,1,q.last())
        assertEquals(listOf("a","b","d","c"),r.map { it.id })
        assertEquals(r to i,QueueLogic.moveNext(r,i,q.last()))
        val (s,j)=QueueLogic.moveNext(r,i,q.first())
        assertEquals("b",s[j].id)
        assertEquals("a",s[j+1].id)
    }
}
