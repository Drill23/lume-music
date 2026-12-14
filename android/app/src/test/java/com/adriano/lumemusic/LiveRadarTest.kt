package com.adriano.lumemusic

import com.adriano.lumemusic.data.*
import com.adriano.lumemusic.engine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Test
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import java.io.File
import okhttp3.Request

@OptIn(ExperimentalCoroutinesApi::class)
class LiveRadarTest {
    @Test fun rotateAndReadSong() {
        assumeTrue(System.getenv("LUME_RADAR_LIVE") == "1")
        Dispatchers.setMain(Dispatchers.Default)
        try {
            runBlocking {
                MusicStyle.load(File("../../windows/style/genres.json").readText())
                val chip = LumeDNAEngine.discoveryFilterChips().first()
                var prev = emptySet<String>()
                repeat(3) { round ->
                    val start = System.nanoTime()
                    val list = LumeDNAEngine.discoverForYou(chip,round,25).map { it.track }
                    println("Round $round: ${list.size} tracks in ${(System.nanoTime()-start)/1000000} ms")
                    assertTrue(list.isNotEmpty())
                    val ids = list.map { LumeDNAEngine.fingerprint(it) }.toSet()
                    assertEquals(list.size, ids.size)
                    assertTrue(prev.intersect(ids).isEmpty())
                    LumeDNAEngine.markShownInRound(list)
                    prev = ids
                }
                val t = Track("sample",title="Tiro Certo (Ao Vivo)",artist="Zé Felipe",duration=178.0)
                val start = System.nanoTime()
                val id = requireNotNull(MusicEngine.resolveVideoId(t))
                val stream = requireNotNull(MusicEngine.resolveStream(id))
                for (offset in listOf(0,224000,1100000)) {
                    val req = Request.Builder().url(stream.url).header("User-Agent",stream.headers.getValue("User-Agent")).header("Range","bytes=$offset-").build()
                    DiscNet.client.newCall(req).execute().use {
                        assertEquals(206,it.code)
                        assertTrue(it.body!!.source().request(32768L))
                        println("Audio $id ${stream.itag} offset $offset after ${(System.nanoTime()-start)/1000000} ms")
                    }
                }
            }
        } finally { Dispatchers.resetMain() }
    }
}
