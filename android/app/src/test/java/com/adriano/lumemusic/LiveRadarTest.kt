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
                    DNAFilterChip("sertanejo_univ","Sertanejo","","sertanejo", SertanejoSubgenre.UNIVERSITARIO),
                    DNAFilterChip("sertanejo_modao","Modão & Raiz","","sertanejo", SertanejoSubgenre.MODAO),
                )
                val prior = hashSetOf<String>()
                for (chip in filters) repeat(3) { round ->
                    val start = System.nanoTime()
                    val list = LumeDNAEngine.discoverForYou(chip,round,25).map { it.track }
                    val artists = list.map { it.artist }.distinct().size
                    val withVid = list.count { it.videoId != null }
                    println("$chip round $round: " + list.size + " tracks, $artists artists, videoIds=$withVid, ms=" + (System.nanoTime()-start)/1000000)
                    assertTrue("Expected >=12 for $chip round $round, got ${list.size}", list.size >= 12)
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
                val mandatory = listOf(
                    Track("sample_tiro", title = "Tiro Certo (Ao Vivo)", artist = "Zé Felipe", duration = 178.0),
                    Track("sample_chorar", title = "Pode Chorar", artist = "Jorge & Mateus", duration = 205.0),
                    Track("sample_sentimento", title = "Expondo Meu Sentimento", artist = "", duration = 0.0),
                )
                for (t in mandatory) {
                    val start = System.nanoTime()
                    val id = requireNotNull(MusicEngine.resolveVideoId(t)) { "Failed resolveVideoId for ${t.title}" }
                    val stream = requireNotNull(MusicEngine.resolveStream(id)) { "Failed resolveStream for ${t.title} ($id)" }
                    for (offset in listOf(0, 224000, 1100000)) {
                        val req = Request.Builder().url(stream.url).header("User-Agent", stream.headers.getValue("User-Agent")).header("Range", "bytes=$offset-").build()
                        DiscNet.streamClient.newCall(req).execute().use {
                            assertTrue("Expected 200/206/416 for ${t.title} offset=$offset, got ${it.code}", it.code == 206 || it.code == 200 || (offset > 0 && it.code == 416))
                            if (it.code != 416) assertTrue(it.body!!.source().request(32768L))
                            println("Audio ${t.title} -> $id itag=${stream.itag} offset=$offset code=${it.code} after ${(System.nanoTime()-start)/1000000} ms")
                        }
                    }
                }
            }
        } finally { Dispatchers.resetMain() }
    }
}
