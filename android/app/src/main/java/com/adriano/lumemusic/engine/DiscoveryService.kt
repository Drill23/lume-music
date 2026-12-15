package com.adriano.lumemusic.engine

import com.adriano.lumemusic.i18n.N
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.ArtistDetail
import com.adriano.lumemusic.data.ArtistInfo
import com.adriano.lumemusic.data.ArtistAliases
import com.adriano.lumemusic.data.DiscoverFeed
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.newTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Motor de descoberta: lançamentos, paradas, artistas (Deezer + Apple + YouTube Music), com cache em disco. */
object DiscoveryService {
    // Playlist oficial "Deezer Charts" Top Worldwide (a do país vem do [ChartPlace] da região da pessoa).
    private const val DEEZER_TOP_WORLDWIDE = 3155776842L

    private val albumsMemo = ConcurrentHashMap<Long, List<AlbumShowcase>>()
    @Volatile private var memoryFeed: DiscoverFeed? = null
    @Volatile private var memoryFeedRegion: String? = null
    @Volatile var isTv: Boolean = false
    @Volatile private var deezerQuotaUntilMs: Long = 0L

    /** O feed é por país: cada região tem o seu arquivo (trocar de país nunca mostra o feed do país antigo). Os nomes dos campos
     *  antigos (topBrazil, brazilReleases…) foram mantidos por compatibilidade; hoje significam "do país da pessoa". */
    private fun feedFile(cc: String) = DiscNet.caches("lume_discover_feed_v3_$cc.json")

    fun cachedFeed(): DiscoverFeed? {
        val cc = RegionService.current
        if (memoryFeedRegion == cc) memoryFeed?.let { return it }
        return try {
            val f = feedFile(cc)
            if (!f.exists()) null
            else LumeJson.decodeFromString(DiscoverFeed.serializer(), f.readText()).also { memoryFeed = it; memoryFeedRegion = cc }
        } catch (_: Exception) { null }
    }

    /** O país mudou: esquece o feed da região antiga na memória (o arquivo dela fica guardado para uma volta). */
    fun regionChanged() { memoryFeed = null; memoryFeedRegion = null; albumsMemo.clear() }

    suspend fun feed(maxAgeMs: Long = 3 * 3600_000L): DiscoverFeed {
        cachedFeed()?.let { if (System.currentTimeMillis() - it.updatedAt < maxAgeMs) return it }
        return refresh()
    }

    /** Chamado a cada etapa da atualização (Home/Explorar reagem sem esperar tudo terminar). */
    @Volatile var onPublish: ((DiscoverFeed) -> Unit)? = null

    private val refreshLock = Mutex()
    private var refreshTask: Deferred<DiscoverFeed>? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.adriano.lumemusic.engine.LumeCoroutineHandler)

    /** Atualização coalescida: chamadas simultâneas (Home, Explorar, RootScreen) compartilham a mesma busca. */
    suspend fun refresh(): DiscoverFeed {
        val task = refreshLock.withLock {
            refreshTask ?: scope.async {
                try { runRefresh() } finally { refreshLock.withLock { refreshTask = null } }
            }.also { refreshTask = it }
        }
        return task.await()
    }

    private fun publish(feed: DiscoverFeed, regionAtStart: String) {
        val anyData = !(feed.newReleases.isEmpty() && feed.brazilReleases.isEmpty() && feed.topBrazil.isEmpty() &&
            feed.topGlobal.isEmpty() && feed.topArtists.isEmpty() && feed.trending.isEmpty())
        if (!anyData) return
        if (regionAtStart != RegionService.current) return   // a pessoa trocou de país no meio da busca: esta carga é da região antiga
        memoryFeed = feed; memoryFeedRegion = regionAtStart
        try { feedFile(regionAtStart).writeText(LumeJson.encodeToString(DiscoverFeed.serializer(), feed)) } catch (_: Exception) {}
        onPublish?.invoke(feed)
    }

    private suspend fun runRefresh(): DiscoverFeed = coroutineScope {
        albumsMemo.clear()
        val cc = RegionService.current
        val place = ChartPlace.forCountry(cc)
        val apple = RegionService.appleCountry(cc)
        val old = cachedFeed()

        // ETAPA 1 (rápida, tudo em paralelo): paradas, artistas e álbuns mais ouvidos DO PAÍS da pessoa (e do mundo).
        val localPL = async { place.deezerPlaylist?.let { ChartParsers.deezerPlaylistTracks(it) } }
        val wwPL = async { ChartParsers.deezerPlaylistTracks(DEEZER_TOP_WORLDWIDE) }
        val tlApple = async { if (cc == RegionService.WORLD) emptyList() else appleTracks(apple) }
        val alLocal = async { if (cc == RegionService.WORLD) emptyList() else appleAlbums(apple) }
        val aus = async { appleAlbums("us") }
        val agb = async { appleAlbums("gb") }
        val local = localPL.await(); val ww = wwPL.await(); val topLocalApple = tlApple.await()
        val albLocal = alLocal.await(); val albUS = aus.await(); val albGB = agb.await()

        // "Top do país" = parada da Apple Music do país; reserva = playlist do país no Deezer (se houver); no Global = Top Worldwide.
        // (Reserva 2, o YouTube Music do país, entra na etapa 2.)
        val topLocal = topLocalApple.ifEmpty { local?.tracks ?: emptyList() }.ifEmpty { if (cc == RegionService.WORLD) ww?.tracks ?: emptyList() else emptyList() }
        val topG = ww?.tracks ?: emptyList()
        // Artistas: da parada do país (e não do /chart/0 do Deezer, que muda conforme o país do IP).
        var localArtists = (local?.artists ?: emptyList()).take(30)
        if (localArtists.isEmpty() && cc == RegionService.WORLD) localArtists = (ww?.artists ?: emptyList()).take(30)
        if (localArtists.isEmpty() && topLocal.isNotEmpty()) localArtists = CatalogExplorerService.resolveArtists(topLocal.map { CatalogExplorerService.primaryArtist(it.artist) }, 24)
        if (localArtists.isEmpty()) localArtists = fetchTopArtistsFallback()
        val worldArtists = (ww?.artists ?: emptyList()).take(30)

        var feed = DiscoverFeed(
            updatedAt = System.currentTimeMillis(),
            newReleases = old?.newReleases ?: emptyList(),
            brazilReleases = old?.brazilReleases ?: emptyList(),
            topBrazil = topLocal.ifEmpty { old?.topBrazil ?: emptyList() },
            topGlobal = topG.ifEmpty { old?.topGlobal ?: emptyList() },
            topArtists = localArtists.ifEmpty { old?.topArtists ?: emptyList() },
            trending = old?.trending ?: emptyList(),
            topAlbumsBrazil = if (albLocal.isEmpty()) old?.topAlbumsBrazil else albLocal.take(25),
            topAlbumsGlobal = if (albUS.isEmpty()) old?.topAlbumsGlobal else albUS.take(25),
            globalTopArtists = worldArtists.ifEmpty { old?.globalTopArtists },
            brazilianHits = if (local?.tracks.isNullOrEmpty()) old?.brazilianHits else local?.tracks,
        )
        publish(feed, cc)

        // ETAPA 2 (mais lenta: dezenas de consultas ao Deezer): lançamentos do mundo e do país + "em alta" do país.
        val nr = async { buildNewReleases(worldArtists, albUS + albGB) }
        val brr = async { buildLocalReleases(localArtists, albLocal, cc) }
        val tr = async { fetchTrending(cc) }
        val newR = nr.await(); val brR = brr.await(); val trend = tr.await()
        feed = feed.copy(
            trending = trend.ifEmpty { feed.trending },
            // reserva 2: sem Apple nem Deezer para o país, as "em alta" do YouTube Music viram a lista do país
            topBrazil = feed.topBrazil.ifEmpty { trend.take(50) },
            newReleases = newR.ifEmpty { feed.newReleases },
            brazilReleases = brR.ifEmpty { feed.brazilReleases },
            updatedAt = System.currentTimeMillis(),
        )
        publish(feed, cc)
        feed
    }

    // ---------------- Artista ----------------

    suspend fun artistDetail(name: String, deezerId: Long?): ArtistDetail? = coroutineScope {
        var info: ArtistInfo? = null
        if (deezerId != null) {
            DiscNet.json("https://api.deezer.com/artist/$deezerId")?.obj()?.let { info = artistInfo(it) }
        }
        if (info == null) info = resolveArtist(name)
        val artist = info ?: return@coroutineScope null
        val id = artist.deezerId ?: return@coroutineScope null
        val ids = ArtistAliases.members(id)
        val top = ids.map { member -> async { DiscNet.json("https://api.deezer.com/artist/$member/top?limit=20") } }
        val alb = ids.map { member -> async { artistAlbums(member, artist.name, 50) } }
        val rel = async { DiscNet.json("https://api.deezer.com/artist/$id/related?limit=12") }
        val seen = HashSet<Long>()
        val topTracks = top.flatMap { it.await()["data"].objs() }.filter { it["id"].lng()?.let(seen::add) != false }.mapNotNull { deezerTrack(it, artist.name) }
        val albums = alb.flatMap { it.await() }.distinctBy { it.id }
        val related = rel.await()["data"].objs().mapNotNull { artistInfo(it) }
        val today = dayString(0)
        val sorted = albums.filter { (it.releaseDate ?: "") <= today }.sortedByDescending { it.releaseDate ?: "" }
        ArtistDetail(artist, topTracks, sorted, ArtistAliases.unique(related.filterNot { it.deezerId in ids }))
    }

    suspend fun newReleases(forArtists: List<String>, withinDays: Int = 45): List<AlbumShowcase> = coroutineScope {
        val seen = HashSet<String>()
        val unique = mutableListOf<String>()
        for (n in forArtists) {
            val k = DiscText.normalize(n)
            if (k.isEmpty() || !seen.add(k)) continue
            unique.add(n)
            if (unique.size >= 12) break
        }
        val cutoff = dayString(withinDays)
        val today = dayString(0)
        val lists = unique.map { n ->
            async {
                val a = resolveArtist(n) ?: return@async emptyList()
                val id = a.deezerId ?: return@async emptyList()
                recentAlbums(id, a.name).filter { (it.releaseDate ?: "") >= cutoff && (it.releaseDate ?: "") <= today }
            }
        }.awaitAll()
        dedupe(lists.flatten()).sortedByDescending { it.releaseDate ?: "" }
    }

    // ---------------- Faixas de álbum ----------------

    suspend fun albumTracks(album: AlbumShowcase): List<Track> {
        fun finish(tracks: List<Track>) = tracks.map { t ->
            t.copy(artworkURL = if (album.artworkURL.isEmpty()) t.artworkURL else album.artworkURL, album = album.title)
        }
        if (album.deezerId != null) {
            val tracks = deezerAlbumTracks(album.deezerId, album)
            if (tracks.isNotEmpty()) return finish(tracks)
        }
        var itunesId = album.itunesId
        if (itunesId == null && album.id.startsWith("alb_")) itunesId = album.id.drop(4).toLongOrNull()
        if (itunesId == null) {
            val term = DiscNet.enc("${album.title} ${album.artist}")
            val obj = Itunes.query { c -> "https://itunes.apple.com/search?term=$term&entity=album&country=$c&limit=8" }.second
            val hit = obj["results"].objs().firstOrNull {
                DiscText.artistMatches(it["artistName"].str() ?: "", album.artist) &&
                    DiscText.titleLooselyMatches(it["collectionName"].str() ?: "", album.title)
            }
            itunesId = hit?.get("collectionId").lng()
        }
        if (itunesId != null) {
            for (country in listOf(RegionService.appleCountry(), "us").distinct()) {
                val obj = DiscNet.json("https://itunes.apple.com/lookup?id=$itunesId&entity=song&country=$country&limit=200") ?: continue
                val tracks = obj["results"].objs().mapNotNull { r ->
                    if (r["wrapperType"].str() != "track") return@mapNotNull null
                    val title = r["trackName"].str() ?: return@mapNotNull null
                    newTrack(title = title, artist = r["artistName"].str() ?: album.artist, album = album.title,
                        duration = (r["trackTimeMillis"].dbl() ?: 0.0) / 1000, artworkURL = album.artworkURL,
                        sourceService = "Apple", isExplicit = r["trackExplicitness"].str() == "explicit")
                }
                if (tracks.isNotEmpty()) return finish(tracks)
            }
        }
        if (album.deezerId == null) {
            val q = DiscNet.enc("${album.title} ${album.artist}")
            val obj = DiscNet.json("https://api.deezer.com/search/album?q=$q&limit=5")
            val hit = obj["data"].objs().firstOrNull {
                DiscText.titleLooselyMatches(it["title"].str() ?: "", album.title) &&
                    DiscText.artistMatches(it["artist"]["name"].str() ?: "", album.artist)
            }
            val id = hit?.get("id").lng()
            if (id != null) return finish(deezerAlbumTracks(id, album))
        }
        return emptyList()
    }

    private suspend fun deezerAlbumTracks(id: Long, album: AlbumShowcase): List<Track> {
        val obj = DiscNet.json("https://api.deezer.com/album/$id/tracks?limit=200") ?: return emptyList()
        return obj["data"].objs().mapNotNull { d ->
            deezerTrack(d, album.artist)?.copy(album = album.title, artworkURL = album.artworkURL)
        }
    }

    // ---------------- Listas ----------------

    private suspend fun appleTracks(country: String): List<Track> =
        ChartParsers.appleSongs(ChartParsers.appleChart(country, "songs", 50), "Apple")

    /** Reserva: ranking de artistas do Deezer (varia com o país do IP; só usado se a playlist Top Brasil falhar). */
    private suspend fun fetchTopArtistsFallback(): List<ArtistInfo> {
        val obj = DiscNet.json("https://api.deezer.com/chart/0/artists?limit=30") ?: return emptyList()
        return obj["data"].objs().mapIndexedNotNull { i, d -> artistInfo(d)?.copy(rank = i + 1) }
    }

    private suspend fun fetchTrending(cc: String): List<Track> = coroutineScope {
        // Sem reserva de outro país, para o rótulo do país ser verdadeiro.
        val tracks = fetchYTMTrending(cc)
        if (tracks.isEmpty()) return@coroutineScope emptyList()
        val mutable = tracks.toMutableList()
        val pending = tracks.mapIndexedNotNull { i, t -> if (ArtworkResolver.needsUpgrade(t.artworkURL)) i to t else null }
        for (slice in pending.chunked(4)) {
            val upgrades = slice.map { (i, t) -> async { i to ArtworkResolver.albumCover(t.title, t.artist, t.album) } }.awaitAll()
            for ((i, url) in upgrades) if (url != null) mutable[i] = mutable[i].copy(artworkURL = url)
        }
        mutable
    }

    private suspend fun fetchYTMTrending(cc: String): List<Track> {
        // A playlist fixa "Brasil: 20 vídeos em alta" só vale quando o país é o Brasil; nos outros, só a lista achada nas paradas do país.
        var playlistId: String? = if (cc == "br") "VLOLAK5uy_nxSJNrV0WQ9XbKv_4R9Y98EYwJnZBgkfg" else null
        val ytm = if (cc == RegionService.WORLD) "ZZ" else cc.uppercase()
        val chartBody = jsonObjectOf(
            "context" to jsonObjectOf("client" to YTContext.chartsClient(ytm)), "browseId" to "FEmusic_charts",
            "formData" to mapOf("selectedValues" to listOf(ytm)),
        )
        DiscNet.postJson("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", chartBody, headers = InnerTube.ytHeaders)?.let { charts ->
            var found: String? = null
            charts.walk { d ->
                val r = d["musicTwoRowItemRenderer"].obj()
                if (r != null) {
                    val text = InnerTube.runsArray(r["title"]).firstOrNull()
                    val bid = r["navigationEndpoint"]["browseEndpoint"]["browseId"].str()
                    if (text != null && (text.lowercase().contains("em alta") || CatalogExplorerService.isTrendingTitle(text)) && bid != null) { found = bid; return@walk true }
                }
                false
            }
            found?.let { playlistId = it }
        }
        val pid = playlistId ?: return emptyList()
        val body = jsonObjectOf("context" to jsonObjectOf("client" to YTContext.chartsClient(ytm)), "browseId" to pid)
        val obj = DiscNet.postJson("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", body, headers = InnerTube.ytHeaders)
            ?: return emptyList()
        val tracks = mutableListOf<Track>()
        obj.walk { d ->
            val r = d["musicResponsiveListItemRenderer"].obj()
            if (r != null) {
                val t = InnerTube.ytmChartTrack(r)
                if (t != null) tracks.add(t)
            }
            false
        }
        val seen = HashSet<String>()
        return tracks.filter { seen.add(it.id) }
    }

    /** Lançamentos do mundo: álbuns recentes dos maiores artistas da parada global + álbuns novos mais ouvidos nos EUA/Reino Unido. */
    private suspend fun buildNewReleases(worldArtists: List<ArtistInfo>, apple: List<AlbumShowcase>): List<AlbumShowcase> {
        val cutoff = dayString(120)
        val today = dayString(0)
        val pairs = worldArtists.take(if (isTv) 6 else 14).mapNotNull { a -> a.deezerId?.let { it to a.name } }
        val deezer = recentForArtists(pairs)
        val recent = (deezer + apple).filter { (it.releaseDate ?: "") >= cutoff && (it.releaseDate ?: "") <= today }
        return dedupe(recent).sortedByDescending { it.releaseDate ?: "" }.take(40)
    }

    /**
     * Lançamentos do PAÍS. Brasil: só entra o que for de artista da parada brasileira ou de gênero tipicamente brasileiro.
     * Outros países: álbuns recentes dos artistas da parada local + os álbuns mais ouvidos na loja do país.
     */
    private suspend fun buildLocalReleases(brazilArtists: List<ArtistInfo>, apple: List<AlbumShowcase>, cc: String): List<AlbumShowcase> {
        val pairs = brazilArtists.take(if (isTv) 8 else 16).mapNotNull { a -> a.deezerId?.let { it to a.name } }
        val deezer = recentForArtists(pairs)
        val cutoffDz = dayString(150)
        val cutoffAp = dayString(90)
        val today = dayString(0)
        val dzRecent = deezer.filter { (it.releaseDate ?: "") >= cutoffDz && (it.releaseDate ?: "") <= today }
        val brNames = brazilArtists.map { DiscText.normalize(it.name) }.toSet()
        val brGenres = listOf("sertanej", "mpb", "pagode", "samba", "funk", "forro", "axe", "brasil", "piseiro", "arrocha",
            "bossa", "tropicalia", "choro", "frevo")
        fun isBrazilian(a: AlbumShowcase): Boolean {
            val g = DiscText.normalize(a.genre)
            if (brGenres.any { g.contains(it) }) return true
            return DiscText.splitArtists(a.artist).any { it in brNames }
        }
        val apRecent = apple.filter { (it.releaseDate ?: "") >= cutoffAp && (it.releaseDate ?: "") <= today && (cc != "br" || isBrazilian(it)) }
        return dedupe(dzRecent + apRecent).sortedByDescending { it.releaseDate ?: "" }.take(40)
    }

    private suspend fun appleAlbums(country: String): List<AlbumShowcase> =
        ChartParsers.appleAlbums(ChartParsers.appleChart(country, "albums", 50), 1000)

    private suspend fun recentForArtists(artists: List<Pair<Long, String>>): List<AlbumShowcase> = coroutineScope {
        val result = mutableListOf<AlbumShowcase>()
        for (slice in artists.chunked(3)) {
            if (System.currentTimeMillis() < deezerQuotaUntilMs) break
            result += slice.map { (id, name) -> async { recentAlbums(id, name) } }.awaitAll().flatten()
            kotlinx.coroutines.delay(120L)
        }
        result
    }

    private suspend fun recentAlbums(artistId: Long, artistName: String): List<AlbumShowcase> {
        albumsMemo[artistId]?.let { return it }
        val r = artistAlbums(artistId, artistName, 40)
        if (r.isNotEmpty()) albumsMemo[artistId] = r
        return r
    }

    private suspend fun artistAlbums(id: Long, artistName: String, limit: Int): List<AlbumShowcase> {
        if (System.currentTimeMillis() < deezerQuotaUntilMs) return emptyList()
        val obj = DiscNet.json("https://api.deezer.com/artist/$id/albums?limit=$limit") ?: return emptyList()
        if (DiscNet.isDeezerRateLimited(obj)) {
            deezerQuotaUntilMs = System.currentTimeMillis() + 15_000L
            return emptyList()
        }
        return obj["data"].objs().mapNotNull { deezerAlbum(it, artistName) }
    }

    suspend fun resolveArtist(name: String): ArtistInfo? {
        val clean = DiscText.searchArtist(name)
        val obj = DiscNet.json("https://api.deezer.com/search/artist?q=${DiscNet.enc(clean)}&limit=5") ?: return null
        val target = DiscText.normalize(clean)
        val data = obj["data"].objs()
        val hit = data.firstOrNull { DiscText.normalize(it["name"].str() ?: "") == target }
            ?: data.firstOrNull { DiscText.artistMatches(it["name"].str() ?: "", clean) }
        return hit?.let { artistInfo(it) }
    }

    // ---------------- Parsers ----------------

    fun artistInfo(d: JsonObject): ArtistInfo? {
        val id = d["id"].lng() ?: return null
        val name = d["name"].str() ?: return null
        var pic = d["picture_xl"].str() ?: d["picture_big"].str() ?: ""
        if (pic.contains("/images/artist//")) pic = ""
        return ArtistInfo("dz_$id", name, pic, id, d["nb_fan"].lng(), null)
    }

    fun deezerTrack(d: JsonElement, fallbackArtist: String): Track? {
        val title = d["title"].str()?.takeIf { it.isNotEmpty() } ?: return null
        val artistName = d["artist"]["name"].str() ?: fallbackArtist
        val album = d["album"]
        var cover = album["cover_xl"].str() ?: album["cover_big"].str() ?: ""
        if (cover.contains("/cover//")) cover = ""
        return newTrack(title = title, artist = artistName, album = album["title"].str() ?: "",
            duration = (d["duration"].int() ?: 0).toDouble(), artworkURL = cover, sourceService = "Deezer",
            isExplicit = d["explicit_lyrics"].bool() ?: false)
    }

    fun deezerAlbum(d: JsonElement, artist: String): AlbumShowcase? {
        val id = d["id"].lng() ?: return null
        val title = d["title"].str() ?: return null
        val date = d["release_date"].str()
        val kind = when (d["record_type"].str()?.lowercase()) { "single" -> N("Single"); "ep" -> "EP"; else -> N("Álbum") }
        val cover = d["cover_xl"].str() ?: d["cover_big"].str() ?: ""
        return AlbumShowcase(id = "dzalb_$id", title = title, artist = artist, artworkURL = cover,
            year = DiscText.year(date), genre = "", releaseDate = date, kind = kind, deezerId = id)
    }

    fun appleSongs(results: List<JsonObject>): List<Track> = results.mapNotNull { r ->
        val title = r["name"].str() ?: return@mapNotNull null
        newTrack(title = title, artist = r["artistName"].str() ?: "",
            artworkURL = DiscText.upscaleApple(r["artworkUrl100"].str() ?: ""), sourceService = "Apple",
            isExplicit = (r["contentAdvisoryRating"].str() ?: "").lowercase().startsWith("explic"))
    }

    fun dedupe(albums: List<AlbumShowcase>): List<AlbumShowcase> {
        val index = HashMap<String, Int>()
        val out = mutableListOf<AlbumShowcase>()
        for (a in albums) {
            val key = DiscText.normalize(a.title) + "|" + DiscText.normalize(DiscText.splitArtists(a.artist).firstOrNull() ?: a.artist)
            val i = index[key]
            if (i != null) {
                var cur = out[i]
                if (cur.deezerId == null) cur = cur.copy(deezerId = a.deezerId)
                if (cur.itunesId == null) cur = cur.copy(itunesId = a.itunesId)
                if (cur.genre.isEmpty()) cur = cur.copy(genre = a.genre)
                if (a.deezerId != null && cur.deezerId == a.deezerId && a.id.startsWith("dzalb_")) cur = cur.copy(id = a.id)
                out[i] = cur
            } else {
                index[key] = out.size
                out.add(a)
            }
        }
        return out
    }

    fun dayString(daysAgo: Int): String {
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return f.format(Date(System.currentTimeMillis() - daysAgo * 86_400_000L))
    }
}
