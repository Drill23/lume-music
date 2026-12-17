package com.adriano.lumemusic.engine

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.HomeFeed
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.newTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

/** Descoberta, busca, paradas, resolução de stream (InnerTube) e capas animadas. */
object MusicEngine {
    data class ResolvedStream(val url: String, val headers: Map<String, String>, val bitrate: Int, val expiresAt: Long, val itag: Int,
                              /** playerConfig.audioConfig.loudnessDb (dB relativo à referência do YouTube); null se não veio. */
                              val loudnessDb: Double? = null)

    private val streamCache = ConcurrentHashMap<String, ResolvedStream>()
    private val videoIdCache = ConcurrentHashMap<String, String>()
    private val animatedCache = ConcurrentHashMap<String, String>()
    @Volatile private var animatedLoaded = false

    private fun <K, V> trimMap(m: ConcurrentHashMap<K, V>, maxSize: Int = 400) {
        if (m.size > maxSize) m.keys.take(m.size - maxSize + 50).forEach { m.remove(it) }
    }

    private val animatedFile get() = DiscNet.caches("lume_music_animated_art.json")
    private val feedFile get() = DiscNet.caches("lume_music_home_feed.json")

    private fun loadAnimatedIfNeeded() {
        if (animatedLoaded) return
        animatedLoaded = true
        try {
            if (animatedFile.exists()) {
                val m = LumeJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), animatedFile.readText())
                animatedCache.putAll(m)
            }
        } catch (_: Exception) {}
    }

    private fun saveAnimated() {
        try {
            animatedFile.writeText(LumeJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), animatedCache.toMap()))
        } catch (_: Exception) {}
    }

    // ---------------- Home feed (iTunes + Deezer) ----------------

    fun cachedHomeFeed(): HomeFeed? = try {
        if (feedFile.exists()) LumeJson.decodeFromString(HomeFeed.serializer(), feedFile.readText()).takeIf { it.topBrazil.isNotEmpty() } else null
    } catch (_: Exception) { null }

    suspend fun fetchHomeFeed(): HomeFeed = coroutineScope {
        val s = async { fetchITunesTopSongsBR() }
        val a = async { fetchITunesNewAlbumsBR() }
        val da = async { fetchDeezerTopAlbums() }
        val d = async { fetchDeezerTopTracks() }
        val songs = s.await(); val albums = a.await(); val dzAlbums = da.await(); val dz = d.await()
        val merged = albums.toMutableList()
        val seen = albums.map { it.title.lowercase() }.toMutableSet()
        for (item in dzAlbums) if (seen.add(item.title.lowercase())) merged.add(item)
        val feed = HomeFeed(
            topBrazil = songs.ifEmpty { dz },
            newAlbums = merged,
            globalHits = dz.ifEmpty { songs },
        )
        if (feed.topBrazil.isNotEmpty()) {
            try { feedFile.writeText(LumeJson.encodeToString(HomeFeed.serializer(), feed)) } catch (_: Exception) {}
        }
        feed
    }

    private suspend fun fetchITunesTopSongsBR(): List<Track> {
        val root = DiscNet.json("https://rss.marketingtools.apple.com/api/v2/br/music/most-played/25/songs.json") ?: return emptyList()
        return root["feed"]["results"].objs().mapNotNull { item ->
            val name = item["name"].str() ?: return@mapNotNull null
            val artist = item["artistName"].str() ?: return@mapNotNull null
            val art = (item["artworkUrl100"].str() ?: "").replace("100x100bb", "1400x1400bb")
            val explicit = item["contentAdvisoryRating"].str()?.lowercase()?.contains("expl") == true
            newTrack(title = name, artist = artist, artworkURL = art, sourceService = "Top Brasil", isExplicit = explicit)
        }
    }

    private suspend fun fetchITunesNewAlbumsBR(): List<AlbumShowcase> {
        val root = DiscNet.json("https://rss.marketingtools.apple.com/api/v2/br/music/most-played/15/albums.json") ?: return emptyList()
        return root["feed"]["results"].objs().mapNotNull { item ->
            val name = item["name"].str() ?: return@mapNotNull null
            val artist = item["artistName"].str() ?: return@mapNotNull null
            val idStr = item["id"].strLoose() ?: Track.stableId(name, artist)
            val art = (item["artworkUrl100"].str() ?: "").replace("100x100bb", "1400x1400bb")
            val release = (item["releaseDate"].str() ?: "").take(4)
            val genre = item["genres"].objs().firstOrNull()?.get("name").str() ?: N("Lançamento")
            AlbumShowcase(id = "alb_$idStr", title = name, artist = artist, artworkURL = art, year = release, genre = genre)
        }
    }

    private suspend fun fetchDeezerTopAlbums(): List<AlbumShowcase> {
        val root = DiscNet.json("https://api.deezer.com/chart/0/albums?limit=14") ?: return emptyList()
        return root["data"].objs().mapNotNull { it ->
            val title = it["title"].str() ?: return@mapNotNull null
            val artist = it["artist"]["name"].str() ?: return@mapNotNull null
            val idStr = it["id"].lng()?.toString() ?: Track.stableId(title, artist)
            val art = it["cover_xl"].str() ?: it["cover_big"].str() ?: ""
            AlbumShowcase(id = "dzalb_$idStr", title = title, artist = artist, artworkURL = art, year = "2026", genre = N("Em Alta"))
        }
    }

    private suspend fun fetchDeezerTopTracks(): List<Track> {
        val root = DiscNet.json("https://api.deezer.com/chart/0/tracks?limit=25") ?: return emptyList()
        return root["data"].objs().mapNotNull { it ->
            val title = it["title"].str() ?: return@mapNotNull null
            val artist = it["artist"]["name"].str() ?: return@mapNotNull null
            val album = it["album"]
            newTrack(
                title = title, artist = artist, album = album["title"].str() ?: "",
                artworkURL = album["cover_xl"].str() ?: album["cover_big"].str() ?: "",
                duration = it["duration"].dbl() ?: 0.0, sourceService = "Chart",
                isExplicit = it["explicit_lyrics"].bool() ?: false,
            )
        }
    }

    suspend fun fetchAlbumTracks(albumTitle: String, artist: String, fallbackArtwork: String): List<Track> {
        val q = DiscNet.enc("$albumTitle $artist")
        val (store, search) = Itunes.query { c -> "https://itunes.apple.com/search?term=$q&entity=album&country=$c&limit=1" }
        val cid = search["results"].objs().firstOrNull()?.get("collectionId").lng()
            ?: return searchSongs("$albumTitle $artist", 12)
        val lookup = DiscNet.json("https://itunes.apple.com/lookup?id=$cid&entity=song&country=$store")
            ?: return searchSongs("$albumTitle $artist", 12)
        val songs = lookup["results"].objs().mapNotNull { it ->
            if (it["wrapperType"].str() != "track") return@mapNotNull null
            val name = it["trackName"].str() ?: return@mapNotNull null
            val artName = it["artistName"].str() ?: return@mapNotNull null
            val ms = it["trackTimeMillis"].dbl() ?: 0.0
            val art = (it["artworkUrl100"].str() ?: fallbackArtwork).replace("100x100bb", "1400x1400bb")
            newTrack(title = name, artist = artName, album = it["collectionName"].str() ?: albumTitle,
                duration = ms / 1000.0, artworkURL = art, sourceService = "Álbum")
        }
        return songs.ifEmpty { searchSongs("$albumTitle $artist", 12) }
    }

    // ---------------- YouTube Music (InnerTube) ----------------

    private fun ytBody(vararg extra: Pair<String, Any?>): JsonObject =
        jsonObjectOf("context" to InnerTube.webContext, *extra)

    private suspend fun ytPost(path: String, body: JsonObject): kotlinx.serialization.json.JsonElement? =
        DiscNet.postJson(
            "https://music.youtube.com/youtubei/v1/$path?prettyPrint=false", body, 8,
            mapOf("User-Agent" to InnerTube.WEB_UA, "Origin" to "https://music.youtube.com"),
        )

    suspend fun searchSongs(query: String, limit: Int = 20): List<Track> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val json = ytPost("search", ytBody("query" to q, "params" to InnerTube.SONGS_FILTER))
        if (json != null) {
            val parsed = InnerTube.extractResponsiveListTracks(json, "YouTube Music")
            if (parsed.isNotEmpty()) return parsed.take(limit)
        }
        val broad = ytPost("search", ytBody("query" to q)) ?: return emptyList()
        return InnerTube.extractResponsiveListTracks(broad, "YouTube Music").take(limit)
    }

    suspend fun fetchRadioQueue(videoId: String, limit: Int = 20): List<Track> {
        val json = ytPost("next", ytBody("videoId" to videoId, "playlistId" to "RDAMVM$videoId", "isAudioOnly" to true)) ?: return emptyList()
        return InnerTube.extractPanelVideoTracks(json).filter { it.videoId != videoId }.take(limit)
    }

    suspend fun fetchYTMPlaylist(listId: String, onProgress: ((String) -> Unit)? = null): Pair<String, List<Track>> {
        val browseId = if (listId.startsWith("VL")) listId else "VL$listId"
        val firstJson = ytPost("browse", ytBody("browseId" to browseId)) ?: return "YouTube Music" to emptyList()
        val title = InnerTube.extractFirstTitle(firstJson) ?: L("Playlist Importada")
        val tracks = mutableListOf<Track>()
        val seenVideoIds = HashSet<String>()
        fun appendUnique(list: List<Track>): Int {
            var added = 0
            for (t in list) {
                val key = t.videoId ?: t.id
                if (seenVideoIds.add(key)) {
                    tracks.add(t)
                    added++
                }
            }
            return added
        }
        appendUnique(InnerTube.extractResponsiveListTracks(firstJson, "YouTube Music"))
        onProgress?.invoke(L("{0} · {1} músicas", title, tracks.size))

        var nextToken = InnerTube.extractPlaylistContinuation(firstJson)
        val seenTokens = HashSet<String>()
        var pages = 1
        while (!nextToken.isNullOrEmpty() && seenTokens.add(nextToken) && pages < 200) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            var contJson = ytPost("browse", ytBody("continuation" to nextToken))
            if (contJson == null) {
                kotlinx.coroutines.delay(350)
                contJson = ytPost("browse", ytBody("continuation" to nextToken))
            }
            if (contJson == null) break
            val added = appendUnique(InnerTube.extractResponsiveListTracks(contJson, "YouTube Music"))
            onProgress?.invoke(L("{0} · {1} músicas", title, tracks.size))
            nextToken = InnerTube.extractPlaylistContinuation(contJson)
            pages++
            if (added == 0 && nextToken == null) break
        }
        return title to tracks
    }

    // ---------------- VideoId + stream ----------------

    suspend fun resolveVideoId(track: Track): String? {
        if (track.deviceAudio) return null
        track.videoId?.takeIf { it.length == 11 }?.let { return it }
        videoIdCache[track.id]?.let { return it }
        val hits = searchSongs(track.searchQuery, 12)
        var best = matchingVideoId(track, hits)
        if (best == null) {
            val query = (DiscText.searchTitle(track.title) + " " + com.adriano.lumemusic.data.LibraryStore.mainArtist(track.artist)).trim()
            if (query.isNotEmpty() && query != track.searchQuery) best = matchingVideoId(track, searchSongs(query, 12))
        }
        if (best == null && (track.artist.isEmpty() || track.sourceService in listOf("Lista", "Arquivo"))) {
            best = hits.firstOrNull()?.videoId
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (best != null) { trimMap(videoIdCache); videoIdCache[track.id] = best }
        return best
    }

    // Mesma proteção do iPhone 8.0.3. Mantém números no título, inclusive Resenha 011 e 062.
    internal fun matchingVideoId(track: Track, hits: List<Track>): String? {
        val title = com.adriano.lumemusic.audio.QueueLogic.baseTitle(track.title)
        var winner: String? = null
        var score = -1
        for (hit in hits) {
            val vid = hit.videoId?.takeIf { it.length == 11 } ?: continue
            val exact = track.title.equals(hit.title, ignoreCase = true)
            if (!exact && (title.isEmpty() || title != com.adriano.lumemusic.audio.QueueLogic.baseTitle(hit.title))) continue
            val artist = DiscText.artistMatches(track.artist, hit.artist)
            val length = track.duration > 0 && hit.duration > 0 && kotlin.math.abs(track.duration - hit.duration) <= 4
            if (!artist && track.artist.isNotEmpty() && !length) continue
            val candidate = (if (artist) 4 else 0) + (if (length) 2 else 0) + (if (exact) 1 else 0)
            if (candidate > score) { score = candidate; winner = vid }
        }
        return winner
    }

    fun invalidateStream(videoId: String) { streamCache.remove(videoId) }

    data class StreamClientProfile(
        val id: String,
        val clientName: String,
        val clientVersion: String,
        val userAgent: String,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val osName: String? = null,
        val osVersion: String? = null,
        val androidSdkVersion: Int? = null,
    ) {
        fun clientPayload(): Map<String, Any> {
            val m = LinkedHashMap<String, Any>()
            m["clientName"] = clientName
            m["clientVersion"] = clientVersion
            m["hl"] = YTContext.hl()
            m["gl"] = YTContext.gl()
            deviceMake?.takeIf { it.isNotEmpty() }?.let { m["deviceMake"] = it }
            deviceModel?.takeIf { it.isNotEmpty() }?.let { m["deviceModel"] = it }
            osName?.takeIf { it.isNotEmpty() }?.let { m["osName"] = it }
            osVersion?.takeIf { it.isNotEmpty() }?.let { m["osVersion"] = it }
            androidSdkVersion?.let { m["androidSdkVersion"] = it }
            return m
        }
    }

    private val defaultStreamClients: List<StreamClientProfile> = listOf(
    StreamClientProfile(
      id = "ios_producer", clientName = "IOS_PRODUCER", clientVersion = "0.147.945",
      userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
      deviceMake = "Apple", deviceModel = "iPhone16,2", osName = "iPhone", osVersion = "18.3.2.22D82"
    ),
        StreamClientProfile(
            id = "android_20_08",
            clientName = "ANDROID",
            clientVersion = "20.08.41",
            userAgent = "com.google.android.youtube/20.08.41 (Linux; U; Android 13; en_US) gzip",
            osName = "Android",
            osVersion = "13",
            androidSdkVersion = 33,
        ),
        StreamClientProfile(
            id = "android_20_05",
            clientName = "ANDROID",
            clientVersion = "20.05.46",
            userAgent = "com.google.android.youtube/20.05.46 (Linux; U; Android 14; en_US) gzip",
            osName = "Android",
            osVersion = "14",
            androidSdkVersion = 34,
        ),
        StreamClientProfile(
            id = "android_v2",
            clientName = "ANDROID",
            clientVersion = "20.10.38",
            userAgent = InnerTube.ANDROID_UA,
            osName = "Android",
            osVersion = "14",
            androidSdkVersion = 34,
        ),
        StreamClientProfile(
            id = "android_20_03",
            clientName = "ANDROID",
            clientVersion = "20.03.35",
            userAgent = "com.google.android.youtube/20.03.35 (Linux; U; Android 14; en_US) gzip",
            osName = "Android",
            osVersion = "14",
            androidSdkVersion = 34,
        ),
        StreamClientProfile(
            id = "android",
            clientName = "ANDROID",
            clientVersion = "21.26.364",
            userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
            osName = "Android",
            osVersion = "11",
            androidSdkVersion = 30,
        ),
        StreamClientProfile(
            id = "ios",
            clientName = "IOS",
            clientVersion = "21.02.3",
            userAgent = InnerTube.IOS_UA,
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.3.2.22D82",
        ),
    )

    private val streamConfigUrls = listOf(
        "https://raw.githubusercontent.com/Drill23/lume-music/main/docs/stream-config.json",
        "https://lume-music-enq.pages.dev/stream-config.json",
        "https://drill23.github.io/lume-music/stream-config.json",
    )

    @Volatile private var streamClients: List<StreamClientProfile> = defaultStreamClients
    @Volatile private var streamConfigLoaded = false
    @Volatile private var streamConfigFetchedAt = 0L
    @Volatile private var streamConfigTtlMs = 6 * 3600_000L
    @Volatile private var lastForceRefreshAt = 0L
    @Volatile private var preferredClientId: String? = null

    private val streamConfigFile get() = DiscNet.caches("lume_stream_config_v3.json")
    private val streamWinnerFile get() = DiscNet.caches("lume_stream_winner_v3.txt")
    private val streamClientByVideoId = ConcurrentHashMap<String, String>()
    private val demotedUntil = ConcurrentHashMap<String, Long>()

    fun parseStreamConfig(rawJson: String): Pair<List<StreamClientProfile>, Long>? {
        return try {
            val root = LumeJson.parseToJsonElement(rawJson)
            val ttlMin = root["ttlMinutes"].int()?.coerceAtLeast(30) ?: 360
            val list = root["clients"].objs().mapNotNull { o ->
                val id = o["id"].str()?.trim().orEmpty()
                val name = o["clientName"].str()?.trim().orEmpty()
                val ver = o["clientVersion"].str()?.trim().orEmpty()
                val ua = o["userAgent"].str()?.trim().orEmpty()
                if (id.isEmpty() || name.isEmpty() || ver.isEmpty() || ua.isEmpty()) return@mapNotNull null
                StreamClientProfile(
                    id = id,
                    clientName = name,
                    clientVersion = ver,
                    userAgent = ua,
                    deviceMake = o["deviceMake"].str(),
                    deviceModel = o["deviceModel"].str(),
                    osName = o["osName"].str(),
                    osVersion = o["osVersion"].str(),
                    androidSdkVersion = o["androidSdkVersion"].int(),
                )
            }
            if (list.isEmpty()) null else list to (ttlMin * 60_000L)
        } catch (_: Throwable) { null }
    }

    @Synchronized
    private fun ensureStreamConfigLoaded() {
        if (streamConfigLoaded) return
        streamConfigLoaded = true
        // Only resolution hints are disposable. Never touch downloaded media or account state.
        runCatching { PlaybackCache.refresh(DiscNet.cacheDir, com.adriano.lumemusic.BuildConfig.VERSION_CODE) }
        runCatching {
            if (streamWinnerFile.exists()) {
                preferredClientId = streamWinnerFile.readText().trim().ifEmpty { null }
            }
        }
        runCatching {
            if (streamConfigFile.exists()) {
                val parsed = parseStreamConfig(streamConfigFile.readText())
                if (parsed != null) {
                    streamClients = parsed.first
                    streamConfigTtlMs = parsed.second
                    streamConfigFetchedAt = streamConfigFile.lastModified()
                }
            }
        }
    }

    suspend fun refreshRemoteStreamConfig(force: Boolean): Boolean {
        ensureStreamConfigLoaded()
        val now = System.currentTimeMillis()
        if (force) {
            if (now - lastForceRefreshAt < 120_000L) return false
            lastForceRefreshAt = now
        } else if (now - streamConfigFetchedAt < streamConfigTtlMs) {
            return false
        }
        for (url in streamConfigUrls) {
            val raw = DiscNet.text(url, 6, mapOf("User-Agent" to "LumeMusic/6.1 (Android)")) ?: continue
            val parsed = parseStreamConfig(raw) ?: continue
            val changed = parsed.first != streamClients
            streamClients = parsed.first
            streamConfigTtlMs = parsed.second
            streamConfigFetchedAt = System.currentTimeMillis()
            withContext(Dispatchers.IO) { runCatching { streamConfigFile.writeText(raw) } }
            return changed || force
        }
        return false
    }

    private fun isKnownBrokenClient(p: StreamClientProfile): Boolean {
        if (p.clientName == "ANDROID_MUSIC" && p.clientVersion == "8.10.52") return true
        if (p.clientName == "IOS" && p.clientVersion == "21.26.4") return true
        if (p.clientName == "ANDROID_VR" && (p.clientVersion == "1.65.10" || p.clientVersion == "1.61.48")) return true
        return false
    }

    fun orderedClients(): List<StreamClientProfile> {
        ensureStreamConfigLoaded()
        val seen = HashSet<String>()
        val merged = ArrayList<StreamClientProfile>()
        for (p in listOf(defaultStreamClients.first()) + streamClients + defaultStreamClients) {
            if (isKnownBrokenClient(p)) continue
            if (seen.add("${p.clientName}|${p.clientVersion}")) merged.add(p)
        }
        val base = merged.ifEmpty { defaultStreamClients }
        val now = System.currentTimeMillis()
        val active = base.filter { (demotedUntil[it.id] ?: 0L) <= now }
        val demoted = base.filter { (demotedUntil[it.id] ?: 0L) > now }
        val list = active + demoted
        val winner = preferredClientId ?: return list
        if ((demotedUntil[winner] ?: 0L) > now) return list
        val idx = list.indexOfFirst { it.id == winner }
        if (idx <= 0) return list
        return listOf(list[idx]) + list.filterIndexed { i, _ -> i != idx }
    }

    fun recordWinnerClient(id: String) {
        demotedUntil.remove(id)
        if (preferredClientId == id) return
        preferredClientId = id
        runCatching { streamWinnerFile.writeText(id) }
    }

    /** Chamado quando o ExoPlayer falha ao abrir/tocar o stream (ex.: HTTP 403): rebaixa esse cliente por 2 min. */
    fun reportStreamFailed(videoId: String) {
        streamCache.remove(videoId)
        val cid = streamClientByVideoId.remove(videoId) ?: return
        demotedUntil[cid] = System.currentTimeMillis() + 2 * 60_000L
        if (preferredClientId == cid) {
            preferredClientId = null
            runCatching { if (streamWinnerFile.exists()) streamWinnerFile.delete() }
        }
    }

    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun resolveStream(videoId: String): ResolvedStream? {
        streamCache[videoId]?.let { if (it.expiresAt > System.currentTimeMillis() + 60_000) return it }
        ensureStreamConfigLoaded()
        if (System.currentTimeMillis() - streamConfigFetchedAt >= streamConfigTtlMs) {
            // Atualiza silenciosamente em background sem atrasar o play atual
            bgScope.launch { runCatching { refreshRemoteStreamConfig(false) } }
        }

        val profiles = orderedClients()
        val match = withTimeoutOrNull(if (com.adriano.lumemusic.BuildConfig.TV_EDITION) 11_000L else 9_000L) {
            coroutineScope {
                val results = Channel<Pair<StreamClientProfile, ResolvedStream>>(1)
                // At most two outstanding attempts. Give the last working source a head start.
                val workers = (0..1).map { lane ->
                    launch(Dispatchers.IO) {
                        if (lane == 1) delay(500)
                        for (i in lane until profiles.size step 2) {
                            ensureActive()
                            val profile = profiles[i]
                            val stream = requestPlayerStream(videoId, profile.clientPayload(), profile.userAgent) ?: continue
                            results.trySend(profile to stream)
                            break
                        }
                    }
                }
                val closer = launch { workers.forEach { it.join() }; results.close() }
                val hit = results.receiveCatching().getOrNull()
                workers.forEach { it.cancel() }
                closer.cancel()
                hit
            }
        }
        if (match == null) {
            bgScope.launch { runCatching { refreshRemoteStreamConfig(true) } }
            return null
        }
        val (profile, stream) = match
        streamClientByVideoId[videoId] = profile.id
        recordWinnerClient(profile.id)
        trimMap(streamCache)
        streamCache[videoId] = stream
        return stream
    }

    // Keep the progressive candidate available when an audio-only URL fails validation.
    fun pickProgressive(playerJson: kotlinx.serialization.json.JsonElement): Triple<String, Int, Int>? {
        val sd = playerJson["streamingData"] ?: return null
        val combined = sd["formats"].objs()
        val adaptive = sd["adaptiveFormats"].objs()
        fun url(f: JsonObject) = f["url"].str()
        val v18 = combined.firstOrNull { it["itag"].int() == 18 && url(it) != null }
            ?: combined.firstOrNull { (it["mimeType"].str() ?: "").contains("mp4") && url(it) != null }
        if (v18 != null) return Triple(url(v18)!!, maxOf(96000, v18["bitrate"].int() ?: 128000), v18["itag"].int() ?: 18)
        val audio140 = adaptive.firstOrNull { it["itag"].int() == 140 && url(it) != null }
        if (audio140 != null) return Triple(url(audio140)!!, maxOf(96000, audio140["bitrate"].int() ?: 128000), 140)
        val anyAudio = adaptive.firstOrNull {
            val m = it["mimeType"].str() ?: ""
            m.startsWith("audio/mp4") && m.contains("mp4a.40.2") && url(it) != null
        } ?: adaptive.firstOrNull { (it["mimeType"].str() ?: "").startsWith("audio/mp4") && url(it) != null }
        if (anyAudio != null) return Triple(url(anyAudio)!!, anyAudio["bitrate"].int() ?: 128000, anyAudio["itag"].int() ?: 0)
        return null
    }

    /** Sonoridade da faixa (`playerConfig.audioConfig.loudnessDb`). Valor ausente ou absurdo → null (ganho 0 dB). */
    fun parseLoudnessDb(playerJson: kotlinx.serialization.json.JsonElement): Double? {
        val v = playerJson["playerConfig"]["audioConfig"]["loudnessDb"].dbl() ?: return null
        return v.takeIf { it.isFinite() && it > -60.0 && it < 60.0 }
    }

    private enum class ProbeResult { ACCESSIBLE, BLOCKED, NETWORK_ERROR }

    private val probeClient by lazy {
        DiscNet.streamClient.newBuilder()
            .connectTimeout(3500, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(3500, java.util.concurrent.TimeUnit.MILLISECONDS)
            .callTimeout(4000, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
    }

    private suspend fun probeStream(url: String, userAgent: String): ProbeResult = withContext(Dispatchers.IO) {
        try {
            // Testa além de 1 MB: sem PO token, o itag 140 libera o byte 0 mas devolve 403 após ~1 MB.
            // 416 significa faixa curta (< 1 MB) acessível; 401/403/404/410 significa bloqueado.
            val req = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=1100000-1101023")
                .build()
            DiscNet.read(probeClient.newCall(req)) { resp ->
                when (resp.code) {
                    200, 206 -> if (resp.header("Content-Type").orEmpty().let { it.startsWith("text/") || it.contains("json") } || resp.body?.source()?.request(1L) != true) ProbeResult.BLOCKED else ProbeResult.ACCESSIBLE
                    416 -> ProbeResult.ACCESSIBLE
                    401, 403, 404, 410 -> ProbeResult.BLOCKED
                    else -> ProbeResult.NETWORK_ERROR
                }
            } ?: ProbeResult.NETWORK_ERROR
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { ProbeResult.NETWORK_ERROR }
    }

    private suspend fun requestPlayerStream(videoId: String, client: Map<String, Any>, userAgent: String): ResolvedStream? {
        val body = jsonObjectOf(
            "videoId" to videoId, "context" to mapOf("client" to client),
            "contentCheckOk" to true, "racyCheckOk" to true,
        )
        val json = DiscNet.postStreamJson(
            "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false", body, 7,
            mapOf("User-Agent" to userAgent),
        ) ?: return null
        if (json["videoDetails"]["videoId"].str()?.let { it != videoId } == true) return null
        val progressive = pickProgressive(json)
        val audio = json["streamingData"]["adaptiveFormats"].objs().firstOrNull {
            it["itag"].int() == 140 && it["url"].str() != null
        }?.let { Triple(it["url"].str()!!, it["bitrate"].int() ?: 128000, 140) }
        for (picked in listOfNotNull(audio, progressive).distinctBy { it.first }) {
            if (probeStream(picked.first, userAgent) != ProbeResult.ACCESSIBLE) continue
            return ResolvedStream(picked.first, mapOf("User-Agent" to userAgent), picked.second,
                System.currentTimeMillis() + 40 * 60_000L, picked.third, parseLoudnessDb(json))
        }
        return null
    }

    // ---------------- Capa animada (Apple Music .m3u8) ----------------

    suspend fun fetchAnimatedArtwork(title: String, artist: String, album: String): String? {
        withContext(Dispatchers.IO) { loadAnimatedIfNeeded() }
        val key = Track.stableId(album.ifEmpty { title }, artist)
        animatedCache[key]?.let { return it.ifEmpty { null } }
        val term = DiscNet.enc(if (album.isEmpty()) "$title $artist" else "$album $artist")
        val search = Itunes.query { c -> "https://itunes.apple.com/search?term=$term&entity=album&country=$c&limit=1" }.second
        val page = search["results"].objs().firstOrNull()?.get("collectionViewUrl").str()
        if (page == null) {
            trimMap(animatedCache)
            animatedCache[key] = ""
            withContext(Dispatchers.IO) { saveAnimated() }
            return null
        }
        val html = DiscNet.text(page, 7, mapOf("User-Agent" to InnerTube.WEB_UA)) ?: return null
        val matches = Regex("""https://mvod\.itunes\.apple\.com/[^"'\\<>]+\.m3u8""").findAll(html).map { it.value }.toList()
        val best = matches.firstOrNull { it.contains("default.m3u8") } ?: matches.firstOrNull()
        trimMap(animatedCache)
        animatedCache[key] = best ?: ""
        withContext(Dispatchers.IO) { saveAnimated() }
        return best
    }
}
