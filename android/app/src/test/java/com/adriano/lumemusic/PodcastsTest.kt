package com.adriano.lumemusic

import com.adriano.lumemusic.ui.screens.PodcastRssParser
import com.adriano.lumemusic.ui.screens.PodcastsService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastsTest {
    @Test fun durationParserHandlesSecondsMinutesAndHours() {
        assertEquals(3665.0, PodcastRssParser.parseDuration("01:01:05"), 0.01)
        assertEquals(185.0, PodcastRssParser.parseDuration("03:05"), 0.01)
        assertEquals(2400.0, PodcastRssParser.parseDuration("2400"), 0.01)
    }

    @Test fun livePodcastsByLanguageAndRealRssEpisodes() = runBlocking {
        org.junit.Assume.assumeTrue("Teste externo opcional", System.getenv("LUME_LIVE_TEST") == "1")
        val brShows = PodcastsService.shows("br", "", "")
        println("=== TOP PODCASTS BR (${brShows.size}) ===")
        brShows.take(5).forEachIndexed { i, s -> println("  ${i + 1}. ${s.title} — ${s.author}") }
        assertTrue("Esperado Top Podcasts BR >= 10, veio ${brShows.size}", brShows.size >= 10)

        val frShows = PodcastsService.shows("fr", "", "")
        println("=== TOP PODCASTS FR (${frShows.size}) ===")
        frShows.take(3).forEachIndexed { i, s -> println("  ${i + 1}. ${s.title} — ${s.author}") }
        assertTrue("Esperado Top Podcasts FR >= 10, veio ${frShows.size}", frShows.size >= 10)

        val itShows = PodcastsService.shows("it", "", "")
        assertTrue("Esperado Top Podcasts IT >= 10, veio ${itShows.size}", itShows.size >= 10)

        // Carrega episódios reais do #1 do Brasil via RSS XML
        val first = brShows.first()
        val loaded = PodcastsService.loadEpisodes(first)
        assertTrue("Falhou ao carregar episódios RSS de ${first.title}", loaded != null && loaded.second.isNotEmpty())
        val (updatedShow, episodes) = loaded!!
        println("=== RSS EPISÓDIOS DE '${updatedShow.title}' (${episodes.size}) ===")
        episodes.take(3).forEachIndexed { i, ep ->
            println("  ${i + 1}. ${ep.title} [${ep.pubDateText}] -> ${ep.audioUrl.take(65)}")
        }
        assertTrue("Episódio sem áudio HTTP(S)", episodes.first().audioUrl.startsWith("http"))
    }
}
