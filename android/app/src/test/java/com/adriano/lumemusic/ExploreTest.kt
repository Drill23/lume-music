package com.adriano.lumemusic
import com.adriano.lumemusic.data.*
import com.adriano.lumemusic.engine.GenreSources
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ExploreTest {
    @Before fun setup() { MusicStyle.load(File("../../windows/style/genres.json").readText()) }
    @Test fun verifiedChartIsNotAnArtistWhitelist() {
        val songs = (1..95).map { newTrack(title = "Faixa $it", artist = "Artista $it") }
        assertEquals(95, GenreSources.chartTracks("forro", 1223, songs).count {
            MusicStyle.visibleInChart(it, "forro", SertanejoSubgenre.ALL)
        })
        assertFalse(MusicStyle.allows(songs.first(), "forro"))
        assertFalse(MusicStyle.visibleInChart(songs.first(), "sertanejo", SertanejoSubgenre.MODAO))
        MusicStyle.toggle("Artista 1")
        try { assertFalse(MusicStyle.visibleInChart(songs.first(), "forro", SertanejoSubgenre.ALL)) }
        finally { MusicStyle.toggle("Artista 1") }
    }
    @Test fun supplementalRapIsNotFunk() {
        val songs = listOf(newTrack(title = "One", artist = "Artista X"), newTrack(title = "Two", artist = "MC Hariel"))
        assertEquals(songs, GenreSources.chartTracks("funk_br",1229,songs))
        assertEquals(listOf(songs.last()), GenreSources.chartTracks("funk_br",18,songs))
    }
    @Test fun combinedChartsReachBeyondPreview() {
        val result = GenreSources.interleave(listOf((1..100).toList(), (80..175).toList()), 200) { it.toString() }
        assertEquals(175, result.size)
        assertTrue(175 in result)
    }
    @Test fun rejectMisdirectedFeedAndAcceptSingleEntry() {
        val path = "/br/rss/topsongs/limit=200/genre=1229/json"
        val feed = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"feed":{"id":{"label":"https://itunes.apple.com$path"},"entry":{"im:name":{"label":"Song"},"im:artist":{"label":"Unknown"}}}}""")
        assertEquals("Song",GenreSources.parseFeed(feed, path,"Funk").single().title)
        assertTrue(GenreSources.parseFeed(feed, path.replace("1229","1223"),"Forró").isEmpty())
    }

    @Test fun regionalFingerprintsPreserveNonLatinLettersAndVowels() {
        val titles = listOf("日本", "音楽", "별빛", "노래", "دنيا", "موسيقى", "तुम", "तम", "ที่", "ที", "песня", "песни", "が", "か")
        assertEquals(titles.size, titles.map { LumeDNAEngine.normalizeText(it) }.toSet().size)
        assertEquals(titles.size, titles.map { MusicStyle.key(it) }.toSet().size)
        assertEquals("forro", LumeDNAEngine.normalizeText("Forró"))
    }
    @Test fun recordedCharts() {
        val dir = System.getenv("LUME_EXPLORE_FIXTURES") ?: return
        val charts = mapOf("rnb" to listOf(15), "funk_br" to listOf(1229,18), "forro" to listOf(1223), "pagode" to listOf(1226,1227))
        for ((genre, ids) in charts) {
            val groups = ids.map { id ->
                val obj = kotlinx.serialization.json.Json.parseToJsonElement(File(dir,"$id-200.json").readText())
                GenreSources.chartTracks(genre,id,GenreSources.parseFeed(obj,"/br/rss/topsongs/limit=200/genre=$id/json",genre))
            }
            val tracks = GenreSources.interleave(groups,200) { it.id }.distinctBy { MusicStyle.key(it.artist) to MusicStyle.key(it.title) }
            println("Explore $genre = " + tracks.size)
            assertTrue(tracks.size > 40)
        }
    }
}
