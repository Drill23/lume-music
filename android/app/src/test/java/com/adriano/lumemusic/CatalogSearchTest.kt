package com.adriano.lumemusic

import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.ArtistInfo
import com.adriano.lumemusic.data.LyricSearchHit
import com.adriano.lumemusic.data.RemotePlaylist
import com.adriano.lumemusic.data.newTrack
import com.adriano.lumemusic.ui.screens.CatalogResults
import com.adriano.lumemusic.ui.screens.CatalogSearch
import com.adriano.lumemusic.ui.screens.TvSearchState
import com.adriano.lumemusic.ui.screens.searchScopes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class CatalogSearchTest {
    private val query = "Bruno e Marrone"
    private val album = AlbumShowcase("dzalb_1219040", "Acústico - Ao Vivo", "Bruno & Marrone", deezerId = 1219040L)
    private val track = newTrack(title = "Faixa de teste", artist = "Exemplo")
    private val calls = mutableListOf<String>()
    private val source = CatalogSearch(
        songs = { _, limit -> calls.add("Músicas"); assertTrue(limit in listOf(25, 30)); listOf(track) },
        artists = { calls.add("Artistas"); listOf(ArtistInfo("a", "Exemplo")) },
        albums = { calls.add("Álbuns"); listOf(album) },
        playlists = { calls.add("Playlists"); listOf(RemotePlaylist(2, "Lista", "", "", 1, "Teste")) },
        lyrics = { calls.add("Letras"); listOf(LyricSearchHit(track, "trecho de teste")) },
    )

    @Test fun scopesAndQueriesAreSharedByPhoneAndTv() = runTest {
        assertEquals(listOf("Tudo", "Músicas", "Artistas", "Álbuns", "Playlists", "Letras"), searchScopes)
        for (filter in searchScopes) {
            calls.clear()
            val steps = mutableListOf<CatalogResults>()
            source.run(query, filter, 25) { steps.add(it) }
            val expected = if (filter == "Tudo") searchScopes.drop(1) else listOf(filter)
            assertEquals(expected.sorted(), calls.sorted())
            assertEquals(expected.size, steps.size)
            val result = steps.last()
            assertEquals("Músicas" in expected, result.songs.isNotEmpty())
            assertEquals("Artistas" in expected, result.artists.isNotEmpty())
            assertEquals("Álbuns" in expected, result.albums.isNotEmpty())
            assertEquals("Playlists" in expected, result.playlists.isNotEmpty())
            assertEquals("Letras" in expected, result.lyrics.isNotEmpty())
        }
    }

    @Test fun partialFailureKeepsOtherSections() = runTest {
        val search = CatalogSearch(songs = { _, _ -> error("offline") }, artists = { emptyList() },
            albums = { listOf(album) }, playlists = { emptyList() }, lyrics = { emptyList() })
        var result = CatalogResults()
        search.run(query, "Tudo", 30) { result = it }
        assertEquals(listOf(album), result.albums)
        assertTrue(result.songs.isEmpty())
    }

    @Test fun backKeepsAlbumAndClearingOrSwitchingImmediatelyRemovesIt() = runTest {
        val state = TvSearchState()
        state.update("  $query  ", "Álbuns")
        state.load(source)
        state.load(source)
        assertEquals(listOf("Álbuns"), calls)
        assertEquals(query, state.query.trim())
        assertEquals("Álbuns", state.scope)
        assertEquals(1219040L, state.results.albums.single().deezerId)
        state.update(query, "Playlists")
        assertTrue(state.results.empty)
        state.load(source)
        assertEquals(2L, state.results.playlists.single().deezerId)
        state.update(" ")
        state.load(source)
        assertTrue(state.results.empty)
        assertEquals(2, calls.size)
    }

    @Test fun slowPreviousResponseAndCancellationNeverOverwriteCurrentSearch() = runTest {
        for (cancel in listOf(false, true)) {
            val state = TvSearchState()
            val started = CompletableDeferred<Unit>()
            val allow = CompletableDeferred<Unit>()
            state.update(query, "Álbuns")
            val old = launch {
                state.load(CatalogSearch(albums = { started.complete(Unit); allow.await(); listOf(album) }))
            }
            started.await()
            state.update("Janis Joplin", "Artistas")
            state.load(source)
            if (cancel) old.cancelAndJoin()
            allow.complete(Unit)
            old.join()
            assertTrue(state.results.albums.isEmpty())
            assertEquals("Exemplo", state.results.artists.single().name)
            assertTrue(state.complete)
        }
    }

    @Test fun backWhileAllLoadsRetainsFinishedSectionsAndResumesOnlyMissingOnes() = runTest {
        val state = TvSearchState()
        val waiting = CompletableDeferred<Unit>()
        val resumed = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val partial = CatalogSearch(
            songs = { _, _ -> calls.add("Músicas"); listOf(track) },
            artists = { calls.add("Artistas"); emptyList() },
            albums = { calls.add("Álbuns"); listOf(album) },
            playlists = { calls.add("Playlists"); emptyList() },
            lyrics = {
                calls.add("Letras")
                if (!waiting.complete(Unit)) resumed.complete(Unit)
                release.await()
                listOf(LyricSearchHit(track, "teste"))
            },
        )
        state.update(query)
        val first = launch { state.load(partial) }
        waiting.await()
        first.cancelAndJoin() // abriu o disco enquanto Letras ainda carregava
        val before = state.results
        assertEquals(listOf(album), before.albums)
        assertFalse(state.complete)
        val back = launch { state.load(partial) }
        resumed.await()
        assertEquals(before, state.results)
        release.complete(Unit)
        back.join()
        assertTrue(state.complete)
        assertEquals(listOf(album), state.results.albums)
        assertEquals(listOf(track), state.results.songs)
        assertEquals(1, state.results.lyrics.size)
        assertEquals((searchScopes.drop(1) + "Letras").sorted(), calls.sorted())
        state.update("outra busca")
        state.load(source)
        assertEquals(11, calls.size)
    }

    @Test fun emptyResultCanBeRetriedWithSameButton() = runTest {
        val state = TvSearchState()
        state.update(query, "Álbuns")
        state.load(CatalogSearch(albums = { emptyList() }))
        assertTrue(state.complete && state.results.empty)
        state.update(query, "Álbuns")
        state.load(source)
        assertEquals(listOf(album), state.results.albums)
    }
}
