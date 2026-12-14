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
                val filters = listOf(
                    LumeDNAEngine.discoveryFilterChips().first(),
                    DNAFilterChip("funk_br", "Funk", "", "funk_br"),
                    DNAFilterChip("sertanejo_univ","Sertanejo","","sertanejo", SertanejoSubgenre.UNIVERSITARIO)
                )
                val prior = hashSetOf<String>()
                for (chip in filters) repeat(3) { round ->
                    val start = System.nanoTime()
                    val list = LumeDNAEngine.discoverForYou(chip,round,25).map { it.track }
                    val artists = list.map { it.artist }.distinct().size
                    println("$chip round $round: " + list.size + " tracks, $artists artists, ms=" + (System.nanoTime()-start)/1000000)
                    assertTrue(list.size >= 12)
                    for (t in list) {
                        assertTrue(prior.add(LumeDNAEngine.fingerprint(t)))
                        chip.genreId?.let { id ->
                            assertEquals(chip.id, t.radioGenre)
                            assertTrue(MusicStyle.allows(t, id, chip.sertanejoSub) ||
                                (id == "funk_br" && t.radioGenre == id && MusicStyle.genre(t) == null))
                        }
                    }
                    LumeDNAEngine.markShownInRound(list)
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
