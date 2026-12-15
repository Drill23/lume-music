package com.adriano.lumemusic.engine

import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.MusicStyle
import com.adriano.lumemusic.data.MusicGenre
import com.adriano.lumemusic.data.SertanejoSubgenre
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

    private val unwanted = Regex("""karaok|playback|instrumental|8d\s*audio|slowed|sped[\s-]up|nightcore|par[oó]dia|reaction|\breact\b|tutorial|aula\s+de|backing\s+track|reverb""", RegexOption.IGNORE_CASE)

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
        anchor: Track? = null,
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
        return interleave(ordered, seed, tailArtistKeys, limit, anchor).map { it.track }
    }

    /** Nunca o mesmo artista em sequência, no máximo 2 do mesmo artista por lote e o artista-semente no máximo 1 a cada 4. */
    fun interleave(sorted: List<RadioCandidate>, seed: Track, tailArtistKeys: List<String>, limit: Int, anchor: Track? = null): List<RadioCandidate> {
        val seedKey = QueueLogic.primaryArtistKey(seed.artist)
        val anchorKey = anchor?.let { QueueLogic.primaryArtistKey(it.artist) }
        val window = ArrayList<String>(tailArtistKeys)
        val counts = HashMap<String, Int>()
        val remaining = ArrayList(sorted)
        val out = ArrayList<RadioCandidate>()
        while (out.size < limit && remaining.isNotEmpty()) {
            val i = remaining.indexOfFirst { c ->
                val k = QueueLogic.primaryArtistKey(c.track.artist)
                // a âncora (a música que a pessoa escolheu) é tão "semente" quanto a atual: no máximo 1 a cada 4
                val isSeed = k == seedKey || DiscText.artistMatches(c.track.artist, seed.artist) || (anchorKey != null && k == anchorKey)
                k != window.lastOrNull() &&
                    (counts[k] ?: 0) < MAX_PER_ARTIST &&
                    !(isSeed && window.takeLast(SEED_WINDOW - 1).any { it == seedKey || it == anchorKey })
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

    const val W_CURRENT = 5
    const val W_ANCHOR = 4
    const val W_HISTORY = 2

    private fun sameArtist(a: RadioArtist, b: RadioArtist): Boolean =
        (a.id != null && a.id == b.id) || DiscText.artistMatches(a.name, b.name)

    /** Sementes principais: a faixa ATUAL pesa 5 e a âncora (a música escolhida para começar) 4; se for o mesmo artista, só uma semente (5). */
    fun primarySeeds(current: RadioArtist, anchor: RadioArtist?): List<RadioArtist> {
        val cur = RadioArtist(current.id, current.name, W_CURRENT)
        if (anchor == null || sameArtist(cur, anchor)) return listOf(cur)
        return listOf(cur, RadioArtist(anchor.id, anchor.name, W_ANCHOR))
    }

    /**
     * Artistas do HISTÓRICO só viram semente (2 pontos) se estiverem na lista de RELACIONADOS da faixa atual ou da âncora
     * (ou forem o mesmo artista). Sem relação: ignorados — sertanejo de manhã não puxa sertanejo depois do pop.
     */
    fun coherentHistory(history: List<RadioArtist>, primary: List<RadioArtist>, relatedOfPrimary: List<List<RadioArtist>>): List<RadioArtist> {
        val related = relatedOfPrimary.flatten()
        val out = ArrayList<RadioArtist>()
        for (h in history) {
            if (primary.any { sameArtist(h, it) }) continue
            if (out.any { sameArtist(h, it) }) continue
            if (related.any { sameArtist(h, it) }) out.add(RadioArtist(h.id, h.name, W_HISTORY))
        }
        return out
    }

    /** Conjunto permitido: sementes + relacionados da atual/âncora (+1 por ligação).
     *  Relacionados do histórico SÓ reforçam artistas já presentes no núcleo (evita deriva de gênero em 2 saltos). */
    fun buildAllowed(seeds: List<RadioArtist>, relatedPerSeed: List<List<RadioArtist>>, primaryRelatedCount: Int = relatedPerSeed.size): List<RadioArtist> {
        val byKey = LinkedHashMap<String, RadioArtist>()
        fun keyOf(a: RadioArtist) = a.id?.let { "id$it" } ?: "n:" + DiscText.normalize(a.name)
        val coreKeys = HashSet<String>()
        for (s in seeds) {
            val k = keyOf(s)
            coreKeys.add(k)
            byKey.getOrPut(k) { RadioArtist(s.id, s.name, 0) }.let { it.score = maxOf(it.score, s.score) }
        }
        relatedPerSeed.forEachIndexed { idx, rel ->
            val isPrimary = idx < primaryRelatedCount
            val seen = HashSet<String>()
            for (r in rel) {
                val k = keyOf(r)
                if (!seen.add(k)) continue
                if (isPrimary) {
                    coreKeys.add(k)
                    val e = byKey.getOrPut(k) { RadioArtist(r.id, r.name, 0) }
                    e.score += 1
                } else if (k in coreKeys) {
                    byKey[k]?.let { it.score += 1 }
                }
            }
        }
        return byKey.values.sortedByDescending { it.score }
    }
}

/**
 * Rádio automática coerente. O mix puro do YouTube vai mudando de gênero a cada faixa; aqui só entra música de artistas
 * parecidos com o que a pessoa está ouvindo (API pública de catálogo, a mesma das sugestões do Tocando agora).
 */
object SmartRadio {
    // Direct taps start a station. Explicit play-all keeps the original chart order.
    fun opening(seed: Track, chart: List<Track>): List<Track> {
        val style = seed.radioGenre ?: return listOf(seed)
        val artists = hashSetOf(MusicStyle.key(seed.artist))
        val audio = listOfNotNull(seed.videoId).toMutableSet()
        val out = mutableListOf(seed)
        for (t in chart.shuffled()) {
            if (t.radioGenre != style || t.id == seed.id || (t.videoId != null && t.videoId in audio)) continue
            if (!artists.add(MusicStyle.key(t.artist))) continue
            t.videoId?.let { audio.add(it) }
            out.add(t)
            if (out.size == 9) break
        }
        return out
    }

    private val cursor = mutableMapOf<String, Int>()

    suspend fun stationBatch(style: String, anchor: Track, queue: List<Track>, index: Int, recent: List<Track>): List<Track> = coroutineScope {
        val artists = synchronized(cursor) {
            val offset = cursor[style] ?: kotlin.random.Random.nextInt(1000)
            MusicStyle.artists(style, offset).also { cursor[style] = offset + it.size }
        }
        val hits = artists.map { artist -> async { MusicEngine.searchSongs(artist, 20) } }.awaitAll().flatten()
        val id = if (style.startsWith("sertanejo_")) "sertanejo" else style
        val genre = MusicGenre.all.firstOrNull { it.id == id }
        val chart = if (genre == null) emptyList() else {
            val cached = ChartsService.cachedGenreSongs(genre).orEmpty()
            if (cached.isEmpty() && hits.isEmpty()) ChartsService.genreSongs(genre) else cached
        }
        val matches = chart.mapNotNull { MusicStyle.chartTrack(it, id, SertanejoSubgenre.ALL) }.filter { it.radioGenre == style }
        stationPage(style, anchor, (hits + matches).shuffled(), queue, index, recent)
    }

    fun freshAudio(queue: List<Track>, extra: List<Track>): List<Track> {
        val audio = queue.mapNotNullTo(hashSetOf()) { it.videoId }
        return QueueLogic.freshOnly(queue, extra.filterNot(MusicStyle::hidden)).filter { it.videoId == null || audio.add(it.videoId) }
    }

    fun stationPage(style: String, anchor: Track, hits: List<Track>, queue: List<Track>, index: Int, recent: List<Track>): List<Track> {
        val clean = hits.filter {
            it.title.isNotBlank() && it.artist.isNotBlank() && MusicStyle.station(it) == style &&
                !RadioLogic.isUnwanted(it.title, anchor.title)
        }
        val pool = freshAudio(queue + recent, clean).ifEmpty { freshAudio(queue, clean) }.ifEmpty {
            // Recycle only verified, played tracks if all new results were exhausted.
            val past = queue.take(index.coerceAtLeast(0)).filter { MusicStyle.station(it) == style }
            freshAudio(queue.drop(index.coerceAtLeast(0)), past.take(30))
        }
        val tail = queue.takeLast(3).map { QueueLogic.primaryArtistKey(it.artist) }
        return RadioLogic.interleave(pool.map { RadioCandidate(it, null, RadioSource.MIX) }, anchor, tail, RadioLogic.BATCH)
            .map { it.track }.ifEmpty { pool.take(1) }
    }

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
    private fun coherentMix(
        mix: List<Track>, seed: Track, anchor: Track?, exclude: Set<String>, tailArtistKeys: List<String>, limit: Int = RadioLogic.BATCH
    ): List<Track> {
        val ref = anchor ?: seed
        val seedKey = QueueLogic.key(seed)
        val seen = HashSet<String>()
        val filtered = MusicStyle.followCoherent(ref, mix).filter { t ->
            val k = QueueLogic.key(t)
            k.isNotEmpty() && k != seedKey && k !in exclude && !RadioLogic.isUnwanted(t.title, seed.title) && seen.add(k)
        }
        return RadioLogic.interleave(filtered.map { RadioCandidate(it, null, RadioSource.MIX) }, seed, tailArtistKeys, limit, anchor).map { it.track }
    }

    suspend fun nextBatch(
        seed: Track, anchor: Track?, recent: List<Track>, exclude: Set<String>, tailArtistKeys: List<String>,
        fetchMix: suspend () -> List<Track>, chartArtistKeys: Set<String> = emptySet(),
    ): List<Track> = coroutineScope {
        val ref = anchor ?: seed
        val seedSub = MusicStyle.substyle(ref)
        val mixD = async { try { fetchMix() } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() } }

        // Sub-ritmos de nicho/pista (ex.: Funk Automotivo / Mandelão / MTG / DJs):
        // O grafo de co-escuta por faixa (YouTube Music RDAMVM) acerta exatamente o mesmo ritmo e os mesmos DJs,
        // enquanto o Deezer /related costuma devolver funk pop genérico (Anitta/Ludmilla/Pedro Sampaio).
        if (seedSub == "funk_automotivo") {
            val fromMix = coherentMix(mixD.await(), seed, anchor, exclude, tailArtistKeys)
            if (fromMix.size >= 4) return@coroutineScope fromMix
        }

        suspend fun lookup(t: Track): RadioArtist? {
            val name = CatalogExplorerService.primaryArtist(t.artist)
            if (name.isEmpty()) return null
            // findArtistId tenta a própria faixa, a busca livre e, por último, a busca de ARTISTA pelo nome idêntico
            val id = try { SuggestionService.findArtistId(name, t.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            return id?.let { RadioArtist(it, name, 0) }
        }
        val seedKey = QueueLogic.primaryArtistKey(seed.artist)
        val anchorT = anchor?.takeIf { QueueLogic.primaryArtistKey(it.artist) != seedKey }
        val curD = async { lookup(seed) }
        val ancD = async { anchorT?.let { lookup(it) } }
        val cur = curD.await(); val anc = ancD.await()
        // a faixa atual sem artista no catálogo: a âncora segura o estilo; sem nenhum dos dois, co-escuta filtrada por estilo
        if (cur == null && anc == null) {
            val mixTracks = mixD.await()
            val coherent = coherentMix(mixTracks, seed, anchor, exclude, tailArtistKeys)
            return@coroutineScope coherent.ifEmpty { RadioLogic.reserve(mixTracks, seed, exclude, tailArtistKeys) }
        }
        val primary = RadioLogic.primarySeeds(cur ?: anc!!, if (cur != null) anc else null)
        val seedId = primary.first().id!!

        // relacionados da atual e da âncora (base da coerência)
        val relPrimary = primary.map { s -> async { related(s.id!!) } }.awaitAll()
        val mixTracks = mixD.await()
        if (relPrimary.sumOf { it.size } < 4) {
            val coherent = coherentMix(mixTracks, seed, anchor, exclude, tailArtistKeys)
            if (coherent.size >= 4) return@coroutineScope coherent
        }

        // histórico recente: só entra como semente se for relacionado da atual/âncora
        val seenKeys = hashSetOf(seedKey)
        anchorT?.let { seenKeys.add(QueueLogic.primaryArtistKey(it.artist)) }
        val others = ArrayList<Track>()
        for (t in recent) { val k = QueueLogic.primaryArtistKey(t.artist); if (k.isNotEmpty() && seenKeys.add(k)) others.add(t); if (others.size >= 6) break }
        val hist = others.map { t -> async { lookup(t) } }.awaitAll().filterNotNull().distinctBy { it.id }
        val coherent = RadioLogic.coherentHistory(hist, primary, relPrimary)
        val relHist = coherent.map { s -> async { related(s.id!!) } }.awaitAll()

        val seeds = primary + coherent
        val allowed = RadioLogic.buildAllowed(seeds, relPrimary + relHist, primaryRelatedCount = relPrimary.size)

        val radioD = async { radio(seedId) }
        val primaryTopD = async { top(seedId, limit = 6) }
        val radioAncD = async { primary.getOrNull(1)?.let { radio(it.id!!) } ?: emptyList() }
        val topIds = allowed.filter { it.id != null && it.id != seedId }.take(8).map { it.id!! }
        val topDs = topIds.map { id -> async { id to top(id, limit = 4) } }

        val candidates = ArrayList<RadioCandidate>()
        for (r in radioD.await()) candidates.add(RadioCandidate(r.track, r.artistId, RadioSource.DEEZER_RADIO))
        for (r in primaryTopD.await()) candidates.add(RadioCandidate(r.track, r.artistId, RadioSource.DEEZER_TOP))
        for (r in radioAncD.await()) candidates.add(RadioCandidate(r.track, r.artistId, RadioSource.DEEZER_RADIO))
        for ((_, list) in topDs.awaitAll()) for (r in list) candidates.add(RadioCandidate(r.track, r.artistId, RadioSource.DEEZER_TOP))
        for (t in mixTracks) candidates.add(RadioCandidate(t, null, RadioSource.MIX))

        val deezerPicked = MusicStyle.followCoherent(ref, RadioLogic.select(candidates, allowed, seed, exclude, tailArtistKeys, chartArtistKeys = chartArtistKeys, anchor = anchor))
        val mixPicked = coherentMix(mixTracks, seed, anchor, exclude, tailArtistKeys)
        // Combina a co-escuta exata da faixa (RDAMVM) com os artistas relacionados do Deezer, tudo sob a trava de estilo/sub-ritmo.
        val combined = ArrayList<Track>(RadioLogic.BATCH * 2)
        val seenOut = HashSet<String>()
        for (t in mixPicked) if (seenOut.add(QueueLogic.key(t))) combined.add(t)
        for (t in deezerPicked) if (seenOut.add(QueueLogic.key(t))) combined.add(t)
        if (combined.isNotEmpty()) {
            RadioLogic.interleave(combined.map { RadioCandidate(it, null, RadioSource.MIX) }, seed, tailArtistKeys, RadioLogic.BATCH, anchor).map { it.track }
        } else {
            RadioLogic.reserve(mixTracks, seed, exclude, tailArtistKeys)
        }
    }

    private suspend fun related(id: Long): List<RadioArtist> {
        relatedCache.fresh(id, RELATED_TTL)?.let { return it }
        val json = try { DiscNet.json("https://api.deezer.com/artist/$id/related?limit=20") } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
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

    private suspend fun top(id: Long, limit: Int = 4): List<SuggestionService.RawTrack> {
        topCache.fresh(id, LIST_TTL)?.takeIf { it.size >= limit }?.let { return it.take(limit) }
        val fetchLimit = maxOf(limit, 6)
        val json = try { DiscNet.json("https://api.deezer.com/artist/$id/top?limit=$fetchLimit") } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        val list = SuggestionService.parseTracks(json, "")
        if (list.isNotEmpty()) topCache.keep(id, list)
        return list.take(limit)
    }
}
