package com.adriano.lumemusic

import com.adriano.lumemusic.data.newTrack
import com.adriano.lumemusic.engine.SuggestionService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistRecommendationsTest {
    @Test fun normTrackKeyDeduplicatesVersionsAndFeats() {
        val a = newTrack(title = "Moves Like Jagger (feat. Christina Aguilera)", artist = "Maroon 5, Christina Aguilera")
        val b = newTrack(title = "Moves Like Jagger - Remastered", artist = "Maroon 5")
        assertEquals(SuggestionService.normTrackKey(a), SuggestionService.normTrackKey(b))
    }

    @Test fun livePlaylistRecommendationsForSingleArtistAndRefresh() = runBlocking {
        org.junit.Assume.assumeTrue("Teste externo opcional", System.getenv("LUME_LIVE_TEST") == "1")
        val seed = newTrack(title = "Sugar", artist = "Maroon 5", duration = 235.0)
        val firstBatch = SuggestionService.playlistRecommendations(
            tracks = listOf(seed),
            playlistName = "Pop Hits",
        )
        println("=== PLAYLIST RECS (Maroon 5 - Sugar): ${firstBatch.size} ===")
        firstBatch.take(8).forEachIndexed { i, t ->
            println("  ${i + 1}. ${t.title} — ${t.artist} [${t.album}]")
        }
        // Deve retornar recomendações reais quando houver rede
        assertTrue("Esperado >= 8 recomendações, veio ${firstBatch.size}", firstBatch.size >= 8)
        // Nunca deve repetir a música que já está na playlist
        val seedKey = SuggestionService.normTrackKey(seed)
        assertFalse("Recomendou música já na playlist!", firstBatch.any { SuggestionService.normTrackKey(it) == seedKey })
        // Deve misturar músicas do próprio artista + artistas parecidos (igual Spotify)
        val sameArtistCount = firstBatch.take(8).count { it.artist.contains("Maroon 5", ignoreCase = true) }
        val otherArtistCount = firstBatch.take(8).count { !it.artist.contains("Maroon 5", ignoreCase = true) }
        assertTrue("Esperado faixas do mesmo artista no top 8 (veio $sameArtistCount)", sameArtistCount >= 1)
        assertTrue("Esperado artistas parecidos no top 8 (veio $otherArtistCount)", otherArtistCount >= 3)
        // Sem duplicadas no resultado
        val keys = firstBatch.map { SuggestionService.normTrackKey(it) }
        assertEquals("Recomendações duplicadas encontradas!", keys.size, keys.toSet().size)

        // Testar botão "Atualizar": deve trazer faixas novas sem repetir as 8 anteriores
        val dismissed = firstBatch.take(8).map { SuggestionService.normTrackKey(it) }.toSet()
        val refreshed = SuggestionService.playlistRecommendations(
            tracks = listOf(seed),
            playlistName = "Pop Hits",
            excluding = dismissed,
            seedOffset = 1,
        )
        assertTrue("Atualizar retornou poucas faixas: ${refreshed.size}", refreshed.size >= 6)
        assertTrue("Atualizar repetiu faixas já descartadas", refreshed.none { SuggestionService.normTrackKey(it) in dismissed })
    }

    @Test fun liveEmptyPlaylistByTitleReturnsRelevantTracks() = runBlocking {
        org.junit.Assume.assumeTrue("Teste externo opcional", System.getenv("LUME_LIVE_TEST") == "1")
        val recs = SuggestionService.playlistRecommendations(
            tracks = emptyList(),
            playlistName = "Maroon 5",
        )
        println("=== EMPTY PLAYLIST RECS ('Maroon 5'): ${recs.size} ===")
        recs.take(5).forEachIndexed { i, t -> println("  ${i + 1}. ${t.title} — ${t.artist}") }
        assertTrue("Esperado recomendações pelo título da playlist", recs.size >= 8)
    }
}
