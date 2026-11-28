package com.adriano.lumemusic.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.SuggestionService
import com.adriano.lumemusic.engine.TrackSuggestions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Estado das sugestões do Tocando agora (uma faixa por vez). Carrega só quando a faixa muda; falhas deixam a seção escondida. */
object SuggestionsModel {
    var trackId by mutableStateOf<String?>(null); private set
    var data by mutableStateOf<TrackSuggestions?>(null); private set
    var loading by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set

    /** Sem sugestões para esta faixa (já tentou e não veio nada): o botão some. */
    fun unavailable(track: Track?): Boolean = track != null && failed && trackId == track.id

    fun dataFor(track: Track?): TrackSuggestions? = if (track != null && trackId == track.id) data else null

    suspend fun ensure(track: Track, debounceMs: Long = 0) {
        if (trackId == track.id && (data != null || loading || failed)) return
        if (debounceMs > 0) delay(debounceMs)   // pular faixas rápido não dispara rede (o efeito é cancelado durante a espera)
        if (trackId == track.id && (data != null || loading || failed)) return
        trackId = track.id; data = null; failed = false; loading = true
        try {
            val r = SuggestionService.load(track)
            if (trackId != track.id) return
            data = r; failed = r == null
            loading = false
        } catch (e: CancellationException) {
            if (trackId == track.id && loading) { loading = false; trackId = null }
            throw e
        } catch (_: Throwable) {
            if (trackId == track.id) { failed = true; loading = false }
        }
    }
}
