package com.adriano.lumemusic.engine

import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

/** Artista permitido na rádio, com pontuação (semente = 3; +1 por semente que o relaciona). */
class RadioArtist(val id: Long?, val name: String, var score: Int)

enum class RadioSource { DEEZER_RADIO, DEEZER_TOP, MIX }

class RadioCandidate(val track: Track, val artistId: Long?, val source: RadioSource)

/**
 * Lógica PURA da rádio automática (filtro, exclusão, ordenação e intercalação). Sem rede: testada à parte.
 */
object RadioLogic {
    const val BATCH = 15
    const val MIN_IN_SET = 6
    const val MAX_PER_ARTIST = 2
    const val SEED_WINDOW = 4          // artista-semente: no máximo 1 a cada 4
    const val RESERVE_MIX_COUNT = 8    // sem artista no catálogo: só as 8 primeiras do mix

    private val unwanted = Regex("""karaok|playback|instrumental|8d\s*audio|slowed|sped\s*up|nightcore""", RegexOption.IGNORE_CASE)

    /** Versões que quebram o clima (karaokê, instrumental, slowed…), a menos que a semente também seja assim. */
    fun isUnwanted(title: String, seedTitle: String): Boolean = unwanted.containsMatchIn(title) && !unwanted.containsMatchIn(seedTitle)

    /** Maior pontuação entre os artistas permitidos que casam com o candidato (0 = fora do conjunto). */
    fun scoreOf(c: RadioCandidate, allowed: List<RadioArtist>): Int {
        var best = 0
        for (a in allowed) {
            if (a.score <= best) continue
            val sameId = c.artistId != null && a.id != null && c.artistId == a.id
            if (sameId || DiscText.artistMatches(c.track.artist, a.name)) best = a.score
        }
        return best
    }

    /**
     * Passos 4–6 da especificação: filtro por artistas permitidos (com o relaxamento do item (a) quando sobram poucas),
     * exclusões, ordem por pontuação (estável) e intercalação sem artista repetido em sequência.
     * [tailArtistKeys] = artistas das últimas faixas da fila (para não repetir na emenda entre lotes).
     */
    fun select(
        candidates: List<RadioCandidate>, allowed: List<RadioArtist>, seed: Track, exclude: Set<String>,
        tailArtistKeys: List<String> = emptyList(), limit: Int = BATCH, chartArtistKeys: Set<String> = emptySet(),
    ): List<Track> {
        val seedKey = QueueLogic.key(seed)
        val seen = HashSet<String>()
        val clean = ArrayList<RadioCandidate>()
        for (c in candidates) {
            val k = QueueLogic.key(c.track)
            if (k == seedKey || k in exclude) continue
            if (isUnwanted(c.track.title, seed.title)) continue
            if (!seen.add(k)) continue
            clean.add(c)
        }
        // desempate a favor de quem está na parada do país da pessoa (+1), sem sair do conjunto de estilo (só soma a quem já está nele)
        val scored = clean.map { c ->
            val sc = scoreOf(c, allowed)
            c to (if (sc > 0 && QueueLogic.primaryArtistKey(c.track.artist) in chartArtistKeys) sc + 1 else sc)
        }
        val inSet = scored.filter { it.second > 0 }.toMutableList()
        if (inSet.size < MIN_IN_SET) {
            // o "radio" do catálogo já é do mesmo estilo; o mix do YouTube fora do conjunto NUNCA entra.
            for (p in scored) if (p.second == 0 && p.first.source == RadioSource.DEEZER_RADIO) inSet.add(p)
        }
        val ordered = inSet.sortedByDescending { it.second }.map { it.first }   // sortedBy é estável: a ordem original desempata
        return interleave(ordered, seed, tailArtistKeys, limit).map { it.track }
    }

    /** Nunca o mesmo artista em sequência, no máximo 2 do mesmo artista por lote e o artista-semente no máximo 1 a cada 4. */
    fun interleave(sorted: List<RadioCandidate>, seed: Track, tailArtistKeys: List<String>, limit: Int): List<RadioCandidate> {
        val seedKey = QueueLogic.primaryArtistKey(seed.artist)
        val window = ArrayList<String>(tailArtistKeys)
        val counts = HashMap<String, Int>()
        val remaining = ArrayList(sorted)
        val out = ArrayList<RadioCandidate>()
        while (out.size < limit && remaining.isNotEmpty()) {
            val i = remaining.indexOfFirst { c ->
                val k = QueueLogic.primaryArtistKey(c.track.artist)
                val isSeed = k == seedKey || DiscText.artistMatches(c.track.artist, seed.artist)
                k != window.lastOrNull() &&
                    (counts[k] ?: 0) < MAX_PER_ARTIST &&
                    !(isSeed && window.takeLast(SEED_WINDOW - 1).any { it == seedKey })
            }
            if (i < 0) break
            val c = remaining.removeAt(i)
            val k = QueueLogic.primaryArtistKey(c.track.artist)
            counts[k] = (counts[k] ?: 0) + 1
            window.add(k)
            out.add(c)
        }
        return out
    }

    /** Passo 7: sem artista no catálogo → só as primeiras faixas do mix (as mais próximas da semente) com os mesmos filtros. */
    fun reserve(mix: List<Track>, seed: Track, exclude: Set<String>, tailArtistKeys: List<String> = emptyList(), limit: Int = BATCH): List<Track> {
        val first = mix.take(RESERVE_MIX_COUNT).map { RadioCandidate(it, null, RadioSource.MIX) }
        val seedKey = QueueLogic.key(seed)
        val seen = HashSet<String>()
        val clean = first.filter {
            val k = QueueLogic.key(it.track)
            k != seedKey && k !in exclude && !isUnwanted(it.track.title, seed.title) && seen.add(k)
        }
        return interleave(clean, seed, tailArtistKeys, limit).map { it.track }
    }

    /** Conjunto de artistas permitidos: sementes (3) + relacionados (+1 por semente que os relaciona). Ordenado por pontuação. */
    fun buildAllowed(seeds: List<RadioArtist>, relatedPerSeed: List<List<RadioArtist>>): List<RadioArtist> {
        val byKey = LinkedHashMap<String, RadioArtist>()
        fun keyOf(a: RadioArtist) = a.id?.let { "id$it" } ?: "n:" + DiscText.normalize(a.name)
        for (s in seeds) byKey.getOrPut(keyOf(s)) { RadioArtist(s.id, s.name, 0) }.score = 3
        for (rel in relatedPerSeed) for (r in rel) {
            val e = byKey.getOrPut(keyOf(r)) { RadioArtist(r.id, r.name, 0) }
            e.score += 1
        }
        return byKey.values.sortedByDescending { it.score }
    }
}

/**
 * Rádio automática coerente. O mix puro do YouTube vai mudando de gênero a cada faixa; aqui só entra música de artistas
 * parecidos com o que a pessoa está ouvindo (API pública de catálogo, a mesma das sugestões do Tocando agora).
 */
object SmartRadio {
    private const val RELATED_TTL = 6 * 3_600_000L
    private const val LIST_TTL = 20 * 60_000L

    private class Timed<T>(val value: T, val at: Long = System.currentTimeMillis())
    private val relatedCache = ConcurrentHashMap<Long, Timed<List<RadioArtist>>>()
    private val radioCache = ConcurrentHashMap<Long, Timed<List<SuggestionService.RawTrack>>>()
    private val topCache = ConcurrentHashMap<Long, Timed<List<SuggestionService.RawTrack>>>()

    private fun <T> ConcurrentHashMap<Long, Timed<T>>.fresh(k: Long, ttl: Long): T? =
        get(k)?.takeIf { System.currentTimeMillis() - it.at < ttl }?.value

    private fun <T> ConcurrentHashMap<Long, Timed<T>>.keep(k: Long, v: T) {
        if (size > 300) keys.take(60).forEach { remove(it) }
        put(k, Timed(v))
    }

    /**
     * Próximo lote (até 15 faixas) a partir de [seed], com [recent] (últimas tocadas, da mais nova para a mais antiga),
     * [exclude] (chaves já tocadas/na fila) e [tailArtistKeys] (artistas do fim da fila). [fetchMix] devolve o mix do YouTube.
     * Devolve vazio se nada serviu (o chamador decide o que fazer).
     */
    suspend fun nextBatch(
        seed: Track, recent: List<Track>, exclude: Set<String>, tailArtistKeys: List<String>,
        fetchMix: suspend () -> List<Track>, chartArtistKeys: Set<String> = emptySet(),
    ): List<Track> = coroutineScope {
        val mixD = async { try { fetchMix() } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() } }
        val seedName = CatalogExplorerService.primaryArtist(seed.artist)
        val seedId = try { if (seedName.isNotEmpty()) SuggestionService.findArtistId(seedName, seed.title) else null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (seedId == null) return@coroutineScope RadioLogic.reserve(mixD.await(), seed, exclude, tailArtistKeys)

        // artistas-semente: o da faixa atual + até 3 outros artistas distintos das últimas tocadas
        val seedKey = QueueLogic.primaryArtistKey(seed.artist)
        val others = ArrayList<Track>()
        val seenKeys = hashSetOf(seedKey)
        for (t in recent) { val k = QueueLogic.primaryArtistKey(t.artist); if (k.isNotEmpty() && seenKeys.add(k)) others.add(t); if (others.size >= 3) break }
        val otherIds = others.map { t ->
            async { try { SuggestionService.findArtistId(CatalogExplorerService.primaryArtist(t.artist), t.title)?.let { id -> RadioArtist(id, CatalogExplorerService.primaryArtist(t.artist), 3) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }
        }.awaitAll().filterNotNull().distinctBy { it.id }.filter { it.id != seedId }
        val seeds = listOf(RadioArtist(seedId, seedName, 3)) + otherIds

        val relatedLists = seeds.map { s -> async { related(s.id!!) } }.awaitAll()
        val allowed = RadioLogic.buildAllowed(seeds, relatedLists)

        val radioD = async { radio(seedId) }
        val topIds = allowed.filter { it.id != null && it.id != seedId }.take(8).map { it.id!! }
        val topDs = topIds.map { id -> async { id to top(id) } }

        val candidates = ArrayList<RadioCandidate>()
        for (r in radioD.await()) candidates.add(RadioCandidate(r.track, r.artistId, RadioSource.DEEZER_RADIO))
        for ((_, list) in topDs.awaitAll()) for (r in list) candidates.add(RadioCandidate(r.track, r.artistId, RadioSource.DEEZER_TOP))
        for (t in mixD.await()) candidates.add(RadioCandidate(t, null, RadioSource.MIX))

        val picked = RadioLogic.select(candidates, allowed, seed, exclude, tailArtistKeys, chartArtistKeys = chartArtistKeys)
        // Último recurso (evita silêncio): as primeiras do mix, as mais próximas da semente.
        picked.ifEmpty { RadioLogic.reserve(candidates.filter { it.source == RadioSource.MIX }.map { it.track }, seed, exclude, tailArtistKeys) }
    }

    private suspend fun related(id: Long): List<RadioArtist> {
        relatedCache.fresh(id, RELATED_TTL)?.let { return it }
        val json = try { DiscNet.json("https://api.deezer.com/artist/$id/related?limit=25") } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        val list = json["data"].objs().mapNotNull { d ->
            val rid = d["id"].lng() ?: return@mapNotNull null
            val name = d["name"].str() ?: return@mapNotNull null
            if (rid == id) null else RadioArtist(rid, name, 0)
        }
        if (list.isNotEmpty()) relatedCache.keep(id, list)
        return list
    }

    private suspend fun radio(id: Long): List<SuggestionService.RawTrack> {
        radioCache.fresh(id, LIST_TTL)?.let { return it }
        val json = try { DiscNet.json("https://api.deezer.com/artist/$id/radio?limit=50") } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        val list = SuggestionService.parseTracks(json, "")
        if (list.isNotEmpty()) radioCache.keep(id, list)
        return list
    }

    private suspend fun top(id: Long): List<SuggestionService.RawTrack> {
        topCache.fresh(id, LIST_TTL)?.let { return it }
        val json = try { DiscNet.json("https://api.deezer.com/artist/$id/top?limit=4") } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        val list = SuggestionService.parseTracks(json, "")
        if (list.isNotEmpty()) topCache.keep(id, list)
        return list
    }
}
