package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.ArtistInfo
import com.adriano.lumemusic.data.ArtworkStore
import com.adriano.lumemusic.data.LyricSearchHit
import com.adriano.lumemusic.data.RemotePlaylist
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.engine.SearchService
import com.adriano.lumemusic.engine.safely
import com.adriano.lumemusic.i18n.N
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

// As chaves de escopo são estáveis. Traduzir somente ao desenhar a pílula.
internal val searchScopes = listOf(N("Tudo"), N("Músicas"), N("Artistas"), N("Álbuns"), N("Playlists"), N("Letras"))

internal data class CatalogResults(
    val songs: List<Track> = emptyList(),
    val artists: List<ArtistInfo> = emptyList(),
    val albums: List<AlbumShowcase> = emptyList(),
    val playlists: List<RemotePlaylist> = emptyList(),
    val lyrics: List<LyricSearchHit> = emptyList(),
    // Uma seção sem resultados também pode ter terminado antes de sair para um detalhe.
    val finished: Set<String> = emptySet(),
) {
    val empty get() = songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty() && lyrics.isEmpty()
}

/** Celular e TV usam as mesmas fontes. Cada seção pode chegar sem esperar as demais. */
internal class CatalogSearch(
    private val songs: suspend (String, Int) -> List<Track> = { q, n -> MusicEngine.searchSongs(q, n) },
    private val artists: suspend (String) -> List<ArtistInfo> = { q ->
        SearchService.artists(q).also { safely(Unit) { ArtworkStore.register(it) } }
    },
    private val albums: suspend (String) -> List<AlbumShowcase> = SearchService::albums,
    private val playlists: suspend (String) -> List<RemotePlaylist> = { SearchService.playlists(it) },
    private val lyrics: suspend (String) -> List<LyricSearchHit> = SearchService::searchByLyrics,
) {
    // Executado no contexto da UI. As consultas suspendem e retornam à mesma fila para acumular.
    suspend fun run(
        query: String,
        scope: String,
        limit: Int,
        initial: CatalogResults = CatalogResults(),
        publish: (CatalogResults) -> Unit,
    ) = coroutineScope {
        var result = initial
        fun <T> load(label: String, fetch: suspend (String) -> List<T>, merge: CatalogResults.(List<T>) -> CatalogResults) {
            if (label in initial.finished || (scope != "Tudo" && scope != label)) return
            launch {
                val found = safely(emptyList<T>()) { fetch(query) }
                ensureActive()
                result = result.merge(found).copy(finished = result.finished + label)
                publish(result)
            }
        }
        load("Músicas", { songs(it, limit) }) { copy(songs = it) }
        load("Artistas", artists) { copy(artists = it) }
        load("Álbuns", albums) { copy(albums = it) }
        load("Playlists", playlists) { copy(playlists = it) }
        load("Letras", lyrics) { copy(lyrics = it) }
    }
}

internal val catalogSearch = CatalogSearch()
