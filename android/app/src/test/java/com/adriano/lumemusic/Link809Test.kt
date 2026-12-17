package com.adriano.lumemusic

import com.adriano.lumemusic.audio.StartupWatch
import com.adriano.lumemusic.link.LinkWire
import com.adriano.lumemusic.link.LumeLink
import org.junit.Assert.*
import org.junit.Test

class Link809Test {
    @Test fun migration() {
        assertFalse(LumeLink.validHandshake(0,"lifetime",null))
        assertFalse(LumeLink.validHandshake(2,"lifetime",""))
        assertTrue(LumeLink.validHandshake(2,"lifetime","a".repeat(64)))
        assertTrue(LumeLink.validHandshake(2,"token",null))
    }
    @Test fun clocks() {
        val watch=StartupWatch(true)
        assertFalse(watch.stalled(1,0,true))
        assertFalse(watch.stalled(12501,0,true))
        assertTrue(watch.stalled(15100,0,true))
    }
    @Test fun envelope() {
        val secret = "key".repeat(24)
        val wire=LinkWire.seal("Música",secret,"sync")
        assertEquals("Música",LinkWire.open(wire,secret,"sync"))
        assertTrue(runCatching { LinkWire.open(wire,secret,"pair") }.isFailure)
        assertTrue(runCatching { LinkWire.open(wire,secret+"x","sync") }.isFailure)
    }
}
