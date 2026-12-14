package com.adriano.lumemusic

import com.adriano.lumemusic.data.*
import com.adriano.lumemusic.engine.SmartRadio
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ContinuousRadioTest {
    @Before fun setup() { MusicStyle.load(File("../../windows/style/genres.json").readText()) }
    private val alicia = newTrack(title = "If I Ain't Got You", artist = "Alicia Keys")
    private val pagode = newTrack(title = "Teste", artist = "Ferrugem")
    private val viola = newTrack(title = "Modão", artist = "Tião Carreiro")
    private val univ = newTrack(title = "Teste", artist = "Jorge & Mateus")
    private val funk = newTrack(title = "Baile funk", artist = "MC Livinho")

    @Test fun chartAndStationAreStrict() {
        assertNull(MusicStyle.chartTrack(pagode, "rnb", SertanejoSubgenre.ALL))
        assertNull(MusicStyle.chartTrack(alicia, "pagode", SertanejoSubgenre.ALL))
        assertNull(MusicStyle.chartTrack(univ, "sertanejo", SertanejoSubgenre.MODAO))
        assertNull(MusicStyle.chartTrack(viola, "sertanejo", SertanejoSubgenre.UNIVERSITARIO))
        assertNull(MusicStyle.chartTrack(funk, "sertanejo", SertanejoSubgenre.UNIVERSITARIO))
        assertEquals("sertanejo_univ", MusicStyle.station(univ))
        assertEquals("sertanejo_modao", MusicStyle.station(viola))
        assertNotEquals(MusicStyle.artists("rnb", 0), MusicStyle.artists("rnb", 5))
    }

    @Test fun refillsPastThreeHundredWithoutChangingStyle() {
        val seed = requireNotNull(MusicStyle.chartTrack(alicia, "rnb", SertanejoSubgenre.ALL))
        val names = listOf("Alicia Keys", "Usher", "SZA", "Sade", "Frank Ocean", "Daniel Caesar")
        val chart = List(87) { i -> newTrack(title = "Faixa $i", artist = "Nome ${i%20}") }
            .mapNotNull { MusicStyle.chartTrack(it, "rnb", SertanejoSubgenre.ALL) }
        var queue = SmartRadio.opening(seed, chart + listOf(seed, pagode, viola))
        assertEquals(seed, queue.first())
        assertEquals(9, queue.map { it.artist }.distinct().size)
        assertTrue(queue.all { it.radioGenre == "rnb" })
        val seen = mutableSetOf<String>()
        repeat(40) { n ->
            val hits = listOf(pagode, viola, univ, funk, queue.last(), newTrack(title="X",artist="???")) +
                List(18) { i -> newTrack(title = "Canção $n-$i", artist = names[i % names.size]).copy(videoId = "record$n-$i") }
            val next = SmartRadio.stationPage("rnb", seed, hits + hits, queue, queue.lastIndex, emptyList())
            assertTrue(next.size >= 8)
            assertTrue(next.all { MusicStyle.genre(it) == "rnb" && seen.add(requireNotNull(it.videoId)) })
            assertTrue((listOf(queue.last()) + next).zipWithNext().all { (a,b) -> a.artist != b.artist })
            queue = (queue + next).takeLast(100)
        }
        assertTrue(seen.size > 300)
        val fallback = SmartRadio.stationPage("rnb", seed, listOf(pagode), queue, queue.lastIndex-1, emptyList())
        assertTrue(fallback.isNotEmpty())
        assertTrue(fallback.none { it in queue.takeLast(2) })
    }

    @Test fun sameRecordingCannotAppearUnderAnotherTitle() {
        val first = alicia.copy(videoId = "same")
        val second = newTrack(title = "Outro nome", artist = "SZA").copy(videoId = "same")
        assertTrue(SmartRadio.freshAudio(listOf(first), listOf(second)).isEmpty())
    }
}
