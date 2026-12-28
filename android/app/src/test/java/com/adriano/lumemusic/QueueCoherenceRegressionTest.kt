package com.adriano.lumemusic

import com.adriano.lumemusic.data.MusicStyle
import com.adriano.lumemusic.data.SertanejoSubgenre
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.newTrack
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.engine.SmartRadio
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Testes permanentes de regressão para coerência de fila ("A seguir") e trava de sub-ritmos.
 * Garante as invariantes documentadas em REGRAS-RECOMENDACAO.md.
 */
class QueueCoherenceRegressionTest {
    private fun track(artist: String, title: String, videoId: String? = null) =
        newTrack(title = title, artist = artist, videoId = videoId)

    @Before fun setup() {
        MusicStyle.load(File("../../windows/style/genres.json").readText())
    }

    @Test fun automotivoRejectsMainstreamFunkPopAndConsciente() {
        val seed = track("dj vitinho br", "Automotivo Sentabilidade Das Taradas")
        assertEquals("funk_br", MusicStyle.genre(seed))
        assertEquals("funk_automotivo", MusicStyle.substyle(seed))

        val pool = listOf(
            track("Anitta", "Eu vou ficar"),
            track("LUDMILLA", "Favela chegou (Ao vivo)"),
            track("PEDRO SAMPAIO", "SEQUÊNCIA FEITICEIRA"),
            track("MC Loma e as Gêmeas Lacração", "Passinho do Japonês"),
            track("Mc G15", "Set do G15"),
            track("MC Hariel", "Maçã Verde"),
            track("Matuê", "Máquina do Tempo"),
            track("Jorge & Mateus", "Pode Chorar"),
            track("DJ LZ 011", "QUEM É O DJ LZ - A VIDA DE DJ"),
            track("DJ Kennedy OBraboo", "Paredão do Alemão"),
            track("DJ Matheus da Sul", "Tiger Sport"),
            track("Dj vinni zs", "Automotivo Relíquias Da Putaria"),
            track("PROD VK", "Seduz O Teu Preto Safado"),
        )
        val filtered = MusicStyle.followCoherent(seed, pool)
        val artists = filtered.map { it.artist.lowercase() }
        assertTrue("Esperava faixas Automotivo/Mandelão válidas: $artists", filtered.size == 5)
        assertFalse(artists.any { "anitta" in it || "ludmilla" in it || "pedro sampaio" in it || "loma" in it || "g15" in it || "hariel" in it || "matuê" in it || "jorge" in it })
        assertTrue(artists.any { "dj lz" in it })
        assertTrue(artists.any { "dj matheus" in it })
        assertTrue(artists.any { "dj vinni" in it })
    }

    @Test fun popRejectsSertanejoFunkEletronicaAndAnime() {
        val gaga = track("Lady Gaga", "Alejandro")
        val taylor = track("Taylor Swift", "Long Live")
        assertEquals("pop", MusicStyle.genre(gaga))
        assertEquals("pop", MusicStyle.genre(taylor))

        val naruto = track("FLOW", "Naruto Shippuden Opening 6 - Sign")
        assertEquals("soundtrack", MusicStyle.genre(naruto))

        val leaked = listOf(
            track("Jorge & Mateus", "Pode Chorar"),
            track("DJ Glenner", "Tô Pra Toda Inveja"),
            track("David Guetta", "Titanium"),
            track("MC IG", "Contagem Regressiva"),
            naruto,
        )
        val goodPop = listOf(
            track("Rihanna", "S&M"),
            track("Katy Perry", "E.T."),
            track("Britney Spears", "Toxic"),
            track("Avril Lavigne", "Complicated"),
            track("Paramore", "The Only Exception"),
        )
        for (seed in listOf(gaga, taylor)) {
            val out = MusicStyle.followCoherent(seed, leaked + goodPop)
            assertEquals("Nenhuma faixa de outro gênero pode vazar em Pop (${seed.artist})", goodPop.map { it.title }.toSet(), out.map { it.title }.toSet())
        }
        for (bad in leaked) {
            assertNull("chartTrack('pop') deve rejeitar ${bad.artist} - ${bad.title}", MusicStyle.chartTrack(bad, "pop", SertanejoSubgenre.ALL))
        }
    }

    @Test fun liveRadioCoherenceForReportedSongs() = runBlocking {
        org.junit.Assume.assumeTrue("Teste externo opcional", System.getenv("LUME_LIVE_TEST") == "1")
        // 1) Automotivo Sentabilidade Das Taradas — dj vitinho br
        val autoSeed = track("dj vitinho br", "Automotivo Sentabilidade Das Taradas", videoId = "EBxCojcp7oI")
        val autoQueue = MusicStyle.followCoherent(
            autoSeed,
            SmartRadio.nextBatch(autoSeed, autoSeed, emptyList(), emptySet(), emptyList(), { MusicEngine.fetchRadioQueue("EBxCojcp7oI", 30) })
        )
        println("LIVE_QUEUE_AUTOMOTIVO=" + autoQueue.take(10).joinToString(" | ") { "${it.title} — ${it.artist}" })
        assertTrue("Fila Automotivo precisa ter >= 6 faixas, teve ${autoQueue.size}", autoQueue.size >= 6)
        assertTrue(
            "Automotivo não pode conter Anitta/Ludmilla/Pedro Sampaio/MC Loma/Jorge & Mateus",
            autoQueue.none { t ->
                val a = t.artist.lowercase()
                "anitta" in a || "ludmilla" in a || "pedro sampaio" in a || "mc loma" in a || "mc g15" in a || "jorge" in a
            }
        )

        // 2) Lady Gaga — Alejandro
        val gagaSeed = track("Lady Gaga", "Alejandro", videoId = "DVEoBIZm0V8")
        val gagaQueue = MusicStyle.followCoherent(
            gagaSeed,
            SmartRadio.nextBatch(gagaSeed, gagaSeed, emptyList(), emptySet(), emptyList(), { MusicEngine.fetchRadioQueue("DVEoBIZm0V8", 30) })
        )
        println("LIVE_QUEUE_GAGA=" + gagaQueue.take(10).joinToString(" | ") { "${it.title} — ${it.artist}" })
        assertTrue("Fila Lady Gaga precisa ter >= 6 faixas, teve ${gagaQueue.size}", gagaQueue.size >= 6)
        assertTrue(
            "Lady Gaga não pode conter Sertanejo/Funk/Anime/David Guetta",
            gagaQueue.none { t ->
                val g = MusicStyle.genre(t)
                val full = (t.artist + " " + t.title).lowercase()
                (g != null && g != "pop") || "jorge" in full || "glenner" in full || "mc ig" in full || "naruto" in full || "david guetta" in full
            }
        )

        // 3) Taylor Swift — Long Live
        val taylorSeed = track("Taylor Swift", "Long Live", videoId = "R_eQOYSHDi8")
        val taylorQueue = MusicStyle.followCoherent(
            taylorSeed,
            SmartRadio.nextBatch(taylorSeed, taylorSeed, emptyList(), emptySet(), emptyList(), { MusicEngine.fetchRadioQueue("R_eQOYSHDi8", 30) })
        )
        println("LIVE_QUEUE_TAYLOR=" + taylorQueue.take(10).joinToString(" | ") { "${it.title} — ${it.artist}" })
        assertTrue("Fila Taylor Swift precisa ter >= 6 faixas, teve ${taylorQueue.size}", taylorQueue.size >= 6)
        assertTrue(
            "Taylor Swift não pode conter DJ Glenner/David Guetta/MC IG/Naruto/Jorge & Mateus",
            taylorQueue.none { t ->
                val g = MusicStyle.genre(t)
                val full = (t.artist + " " + t.title).lowercase()
                (g != null && g != "pop") || "jorge" in full || "glenner" in full || "mc ig" in full || "naruto" in full || "david guetta" in full
            }
        )
    }
}
