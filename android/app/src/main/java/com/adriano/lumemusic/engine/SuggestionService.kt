package com.adriano.lumemusic.engine

import com.adriano.lumemusic.data.Track
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import java.util.concurrent.ConcurrentHashMap

/** Sugestões do Tocando agora: "Mais de <artista>" e "Parecidas" (mesmo estilo, via mix de artistas semelhantes do Deezer). */
data class TrackSuggestions(
    val artistName: String,
    val artistId: Long,
    val moreFromArtist: List<Track>,
    val similar: List<Track>,
) {
    val isEmpty: Boolean get() = moreFromArtist.isEmpty() && similar.isEmpty()
}

object SuggestionService {
    private const val TTL = 30 * 60_000L
    const val MAX_MORE = 15
    const val MAX_SIMILAR = 15
    const val MAX_PER_ARTIST = 2

    private class Raw(val top: List<RawTrack>, val similar: List<RawTrack>, val at: Long)
    /** Faixa do Deezer com o id do artista (para separar o próprio artista e limitar por artista). */
    class RawTrack(val track: Track, val artistId: Long?)

    private val artistIdCache = ConcurrentHashMap<String, Long>()
    private val cache = ConcurrentHashMap<Long, Raw>()

    private fun <K, V> trimMap(m: ConcurrentHashMap<K, V>, maxSize: Int = 400) {
        if (m.size > maxSize) m.keys.take(m.size - maxSize + 50).forEach { m.remove(it) }
    }

    /** Busca (com cache de 30 min por artista). Qualquer falha de rede/JSON vira null: a interface simplesmente não mostra a seção. */
    suspend fun load(track: Track): TrackSuggestions? {
        return try {
            val artist = CatalogExplorerService.primaryArtist(track.artist)
            if (artist.isEmpty() || track.title.isEmpty()) return null
            val id = findArtistId(artist, track.title) ?: return null
            val now = System.currentTimeMillis()
            val raw = cache[id]?.takeIf { now - it.at < TTL } ?: fetch(id, artist).also {
                if (it.top.isNotEmpty() || it.similar.isNotEmpty()) {
                    trimMap(cache)
                    cache[id] = it
                }
            }
            val result = TrackSuggestions(
                artist, id,
                moreFrom(raw.top, track),
                similarTo(raw.similar, track, artist, id),
            )
            if (result.isEmpty) null else result
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
    }

    /** Id do artista no catálogo (cache por nome normalizado). Também usado pela rádio automática ([SmartRadio]). */
    suspend fun findArtistId(artist: String, title: String): Long? {
        val key = DiscText.normalize(artist)
        if (key.isEmpty()) return null
        artistIdCache[key]?.let { return it }
        // 1) a própria faixa: o resultado cujo artista E título batem dá o id certo mesmo com nomes repetidos.
        val cleanTitle = DiscText.searchTitle(title)
        val q = "artist:\"${artist.replace('"', ' ')}\" track:\"${cleanTitle.replace('"', ' ')}\""
        val obj = DiscNet.json("https://api.deezer.com/search?q=${DiscNet.enc(q)}&limit=5")
        val hits = obj["data"].objs()
        val hit = hits.firstOrNull { DiscText.artistMatches(it["artist"]["name"].str() ?: "", artist) && DiscText.titleMatches(it["title"].str() ?: "", title) }
            ?: hits.firstOrNull { DiscText.artistMatches(it["artist"]["name"].str() ?: "", artist) && DiscText.titleLooselyMatches(it["title"].str() ?: "", title) }
        hit?.get("artist")["id"].lng()?.let { trimMap(artistIdCache); artistIdCache[key] = it; return it }
        // 1b) busca livre (ajuda quando aspas estruturadas do Deezer falham por pontuação/subtítulo).
        val freeObj = DiscNet.json("https://api.deezer.com/search?q=${DiscNet.enc("$artist $cleanTitle")}&limit=8")
        val freeHits = freeObj["data"].objs()
        val freeHit = freeHits.firstOrNull { DiscText.artistMatches(it["artist"]["name"].str() ?: "", artist) && DiscText.titleMatches(it["title"].str() ?: "", title) }
            ?: freeHits.firstOrNull { DiscText.artistMatches(it["artist"]["name"].str() ?: "", artist) && DiscText.titleLooselyMatches(it["title"].str() ?: "", title) }
        freeHit?.get("artist")["id"].lng()?.let { trimMap(artistIdCache); artistIdCache[key] = it; return it }
        // 2) reserva: busca de artista, só nome IDÊNTICO (nada de aproximado, para não sugerir o artista errado).
        val byName = DiscNet.json("https://api.deezer.com/search/artist?q=${DiscNet.enc(artist)}&limit=5")
        val exact = byName["data"].objs().firstOrNull { DiscText.normalize(it["name"].str() ?: "") == key }
        exact?.get("id").lng()?.let { trimMap(artistIdCache); artistIdCache[key] = it; return it }
        return null
    }

    private suspend fun fetch(id: Long, artist: String): Raw = coroutineScope {
        val topT = async { DiscNet.json("https://api.deezer.com/artist/$id/top?limit=$MAX_MORE") }
        val radioT = async { DiscNet.json("https://api.deezer.com/artist/$id/radio?limit=40") }
        val top = parseTracks(topT.await(), artist)
        var similar = parseTracks(radioT.await(), artist)
        if (similar.count { it.artistId != id } < 4) {
            // O mix veio vazio: usa os artistas relacionados + 3 faixas de cada.
            val related = DiscNet.json("https://api.deezer.com/artist/$id/related?limit=6")["data"].objs()
                .mapNotNull { d -> d["id"].lng()?.let { rid -> rid to (d["name"].str() ?: "") } }
                .filter { it.first != id }.take(6)
            val extra = related.map { (rid, rname) ->
                async { parseTracks(DiscNet.json("https://api.deezer.com/artist/$rid/top?limit=3"), rname) }
            }.map { it.await() }
            similar = similar + extra.flatten()
        }
        Raw(top, similar, System.currentTimeMillis())
    }

    fun parseTracks(json: JsonElement?, fallbackArtist: String): List<RawTrack> =
        json["data"].objs().mapNotNull { d ->
            com.adriano.lumemusic.engine.DiscoveryService.deezerTrack(d, fallbackArtist)?.let { RawTrack(it, d["artist"]["id"].lng()) }
        }

    /** "Mais de <artista>": top do artista sem a faixa atual, sem repetidas (título normalizado). */
    fun moreFrom(top: List<RawTrack>, current: Track): List<Track> {
        val seen = HashSet<String>()
        val out = ArrayList<Track>()
        for (r in top) {
            val t = r.track
            if (DiscText.titleMatches(t.title, current.title)) continue
            if (!seen.add(DiscText.normalize(t.title))) continue
            out.add(t)
            if (out.size >= MAX_MORE) break
        }
        return out
    }

    /** "Parecidas": sem o próprio artista, sem a faixa atual, sem duplicadas e no máximo 2 por artista. */
    fun similarTo(radio: List<RawTrack>, current: Track, artist: String, artistId: Long): List<Track> {
        val seen = HashSet<String>()
        val perArtist = HashMap<String, Int>()
        val out = ArrayList<Track>()
        for (r in radio) {
            val t = r.track
            if (r.artistId == artistId || DiscText.artistMatches(t.artist, artist)) continue
            if (DiscText.titleMatches(t.title, current.title)) continue
            val artistKey = r.artistId?.toString() ?: DiscText.normalize(t.artist)
            if (!seen.add(DiscText.normalize(t.title) + "|" + artistKey)) continue
            val n = perArtist.getOrDefault(artistKey, 0)
            if (n >= MAX_PER_ARTIST) continue
            perArtist[artistKey] = n + 1
            out.add(t)
            if (out.size >= MAX_SIMILAR) break
        }
        return out
    }
}
