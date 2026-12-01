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

    fun normTrackKey(t: Track): String {
        val title = DiscText.normalize(DiscText.searchTitle(t.title))
        val artist = DiscText.normalize(CatalogExplorerService.primaryArtist(t.artist))
        return if (title.isEmpty()) "" else "$title|$artist"
    }

    /**
     * Recomendações no estilo Spotify ("Com base no que está nesta playlist"):
     * mistura faixas populares dos artistas presentes na playlist + artistas semelhantes,
     * removendo tudo o que já está na playlist.
     */
    suspend fun playlistRecommendations(
        tracks: List<Track>,
        playlistName: String,
        fallbackSeeds: List<Track> = emptyList(),
        excluding: Set<String> = emptySet(),
        seedOffset: Int = 0,
    ): List<Track> = coroutineScope {
        try {
            val excludedIds = tracks.map { it.id }.toHashSet()
            val excludedNorm = HashSet<String>(excluding)
            for (t in tracks) normTrackKey(t).takeIf { it.isNotEmpty() }?.let { excludedNorm.add(it) }

            val seen = HashSet<String>()
            fun accept(t: Track): Boolean {
                if (t.id in excludedIds) return false
                val k = normTrackKey(t)
                if (k.isEmpty() || k in excludedNorm) return false
                return seen.add(k)
            }

            if (tracks.isEmpty()) {
                val cleanName = playlistName.trim()
                val lowerName = DiscText.normalize(cleanName)
                val generic = setOf("", "playlist", "nova playlist", "minha playlist", "sem titulo", "favoritas", "musicas")
                if (cleanName.length >= 2 && lowerName !in generic) {
                    val found = parseTracks(DiscNet.json("https://api.deezer.com/search?q=${DiscNet.enc(cleanName)}&limit=28"), "")
                    var list = found.map { it.track }.filter { accept(it) }
                    if (list.size >= 4) {
                        if (seedOffset > 0 && list.size > 8) {
                            val shift = (seedOffset * 4) % list.size
                            list = list.drop(shift) + list.take(shift)
                        }
                        return@coroutineScope list.take(28)
                    }
                }
                if (fallbackSeeds.isEmpty()) {
                    val chart = parseTracks(DiscNet.json("https://api.deezer.com/chart/0/tracks?limit=28"), "")
                    var list = chart.map { it.track }.filter { accept(it) }
                    if (seedOffset > 0 && list.size > 8) {
                        val shift = (seedOffset * 4) % list.size
                        list = list.drop(shift) + list.take(shift)
                    }
                    return@coroutineScope list.take(28)
                }
            }

            val sourceTracks = if (tracks.isEmpty()) fallbackSeeds.take(12) else tracks
            data class ArtistGroup(val key: String, var count: Int, var latestIdx: Int, var sample: Track)
            val groups = LinkedHashMap<String, ArtistGroup>()
            sourceTracks.forEachIndexed { idx, t ->
                val main = CatalogExplorerService.primaryArtist(t.artist)
                val key = DiscText.normalize(main)
                if (key.isEmpty()) return@forEachIndexed
                val g = groups[key]
                if (g != null) {
                    g.count += 1; g.latestIdx = idx; g.sample = t
                } else {
                    groups[key] = ArtistGroup(key, 1, idx, t)
                }
            }
            var ordered = groups.values.sortedWith(compareByDescending<ArtistGroup> { it.count }.thenByDescending { it.latestIdx })
            if (ordered.size > 4 && seedOffset > 0) {
                val shift = (seedOffset * 2) % ordered.size
                ordered = ordered.drop(shift) + ordered.take(shift)
            }
            val seeds = ordered.take(4).map { it.sample }
            if (seeds.isEmpty()) return@coroutineScope emptyList()

            data class SeedRaw(val artistId: Long, val artistName: String, val raw: Raw)
            val now = System.currentTimeMillis()
            val fetched = seeds.map { seed ->
                async {
                    val artist = CatalogExplorerService.primaryArtist(seed.artist)
                    if (artist.isEmpty() || seed.title.isEmpty()) return@async null
                    val id = findArtistId(artist, seed.title) ?: return@async null
                    val raw = cache[id]?.takeIf { now - it.at < TTL } ?: fetch(id, artist).also {
                        if (it.top.isNotEmpty() || it.similar.isNotEmpty()) {
                            trimMap(cache); cache[id] = it
                        }
                    }
                    SeedRaw(id, artist, raw)
                }
            }.mapNotNull { it.await() }
            if (fetched.isEmpty()) return@coroutineScope emptyList()

            val seedArtistIds = fetched.map { it.artistId }.toHashSet()
            val seedArtistMains = fetched.map { it.artistName }
            val maxSamePerArtist = if (fetched.size == 1) 6 else 3

            val samePool = ArrayList<Track>()
            for (sr in fetched) {
                var added = 0
                var topTracks = sr.raw.top.map { it.track }
                if (seedOffset > 0 && topTracks.size > 4) {
                    val shift = (seedOffset * 2) % topTracks.size
                    topTracks = topTracks.drop(shift) + topTracks.take(shift)
                }
                for (tr in topTracks) {
                    if (!accept(tr)) continue
                    samePool.add(tr)
                    added += 1
                    if (added >= maxSamePerArtist) break
                }
            }

            val similarCounts = HashMap<String, Int>()
            val rawSimilar = ArrayList<RawTrack>()
            for (sr in fetched) {
                var items = sr.raw.similar
                if (seedOffset > 0 && items.size > 6) {
                    val shift = (seedOffset * 4) % items.size
                    items = items.drop(shift) + items.take(shift)
                }
                for (it in items) {
                    if (it.artistId != null && it.artistId in seedArtistIds) continue
                    if (seedArtistMains.any { m -> DiscText.artistMatches(it.track.artist, m) }) continue
                    val k = normTrackKey(it.track)
                    if (k.isNotEmpty()) similarCounts[k] = similarCounts.getOrDefault(k, 0) + 1
                    rawSimilar.add(it)
                }
            }
            val rankedSimilar = rawSimilar.sortedByDescending { similarCounts.getOrDefault(normTrackKey(it.track), 1) }
            val perArtist = HashMap<String, Int>()
            val similarPool = ArrayList<Track>()
            for (it in rankedSimilar) {
                val artistKey = it.artistId?.toString() ?: DiscText.normalize(it.track.artist)
                if (artistKey.isEmpty() || perArtist.getOrDefault(artistKey, 0) >= 2) continue
                if (!accept(it.track)) continue
                perArtist[artistKey] = perArtist.getOrDefault(artistKey, 0) + 1
                similarPool.add(it.track)
                if (similarPool.size >= 24) break
            }

            val result = ArrayList<Track>(30)
            var si = 0; var ri = 0
            while (result.size < 30 && (si < samePool.size || ri < similarPool.size)) {
                if (si < samePool.size) result.add(samePool[si++])
                if (ri < similarPool.size && result.size < 30) result.add(similarPool[ri++])
                if (ri < similarPool.size && result.size < 30) result.add(similarPool[ri++])
            }
            result
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
