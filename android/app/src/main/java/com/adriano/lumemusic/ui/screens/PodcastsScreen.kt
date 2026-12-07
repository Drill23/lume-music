package com.adriano.lumemusic.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.DownloadManager
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.ChartParsers
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.engine.RegionService
import com.adriano.lumemusic.engine.get
import com.adriano.lumemusic.engine.int
import com.adriano.lumemusic.engine.lng
import com.adriano.lumemusic.engine.objs
import com.adriano.lumemusic.engine.str
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.DetailHeader
import com.adriano.lumemusic.ui.EmptyState
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.SectionHeader
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.SAXParserFactory

// MARK: - 6.1 · Podcasts Mundiais por Idioma + RSS Aberto

data class PodcastShow(
    val id: String,
    val title: String,
    val author: String,
    val artworkUrl: String,
    val feedUrl: String = "",
    val genre: String = "",
    val summary: String = "",
    val episodeCount: Int = 0,
)

data class PodcastEpisode(
    val id: String,
    val showId: String,
    val title: String,
    val summary: String,
    val audioUrl: String,
    val artworkUrl: String,
    val duration: Double,
    val pubDateText: String,
    val pubTimestamp: Long = 0L,
    val episodeNumber: Int? = null,
    val seasonNumber: Int? = null,
) {
    fun asTrack(show: PodcastShow): Track = Track(
        id = id,
        videoId = "podcast:$audioUrl",
        title = title,
        artist = show.title.ifEmpty { show.author },
        album = show.title,
        duration = duration,
        artworkURL = artworkUrl.ifEmpty { show.artworkUrl },
        sourceService = "Podcast",
    )
}

data class PodcastProgress(
    val position: Double,
    val duration: Double,
    val played: Boolean,
    val updatedAt: Long,
)

data class PodcastLangOption(val id: String, val flag: String, val name: String)
data class PodcastCategoryOption(val id: String, val title: String)

// MARK: - Parser RSS Nativo (SAXParser — roda no Android e em testes JVM sem dependências externas)

object PodcastRssParser {
    data class ParsedFeed(
        val title: String,
        val author: String,
        val summary: String,
        val artworkUrl: String,
        val episodes: List<PodcastEpisode>,
        val isSerial: Boolean = false,
    )

    private val reStyleScript = Regex("""(?is)<(style|script)\b[^>]*>.*?</\1>""")
    private val reHtmlTags = Regex("""<[^>]+>""")
    private val reMultiSpace = Regex("""\s+""")

    fun parse(bytes: ByteArray, showId: String, maxEpisodes: Int = 150): ParsedFeed {
        var channelTitle = ""
        var channelAuthor = ""
        var channelSummary = ""
        var channelArtwork = ""
        var channelSerial = false
        val episodes = ArrayList<PodcastEpisode>()

        runCatching {
            val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = false }
            val parser = factory.newSAXParser()
            parser.parse(ByteArrayInputStream(bytes), object : DefaultHandler() {
                private var inItem = false
                private val buf = StringBuilder()

                private var epTitle = ""
                private var epSummary = ""
                private var epAudioUrl = ""
                private var epArtwork = ""
                private var epDuration = 0.0
                private var epPubDate = ""
                private var epGuid = ""
                private var epNumber: Int? = null
                private var epSeason: Int? = null

                override fun startElement(uri: String?, localName: String?, qName: String?, attrs: Attributes?) {
                    val el = (qName ?: localName ?: "").lowercase()
                    buf.setLength(0)
                    if (el == "item") {
                        inItem = true
                        epTitle = ""; epSummary = ""; epAudioUrl = ""; epArtwork = ""; epDuration = 0.0; epPubDate = ""; epGuid = ""; epNumber = null; epSeason = null
                        return
                    }
                    if (el == "enclosure" && inItem && attrs != null) {
                        val url = (attrs.getValue("url") ?: "").trim()
                        val type = (attrs.getValue("type") ?: "").lowercase()
                        if (url.isNotEmpty() && (type.isEmpty() || type.contains("audio") || url.lowercase().contains(".mp3") || url.lowercase().contains(".m4a"))) {
                            epAudioUrl = url
                        }
                    } else if ((el == "itunes:image" || el == "media:thumbnail") && attrs != null) {
                        val href = (attrs.getValue("href") ?: attrs.getValue("url") ?: "").trim()
                        if (href.isNotEmpty()) {
                            if (inItem) { if (epArtwork.isEmpty()) epArtwork = href }
                            else { if (channelArtwork.isEmpty()) channelArtwork = href }
                        }
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    buf.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val el = (qName ?: localName ?: "").lowercase()
                    val value = buf.toString().trim()
                    if (!inItem) {
                        when (el) {
                            "title" -> if (channelTitle.isEmpty()) channelTitle = value
                            "itunes:author", "author" -> if (channelAuthor.isEmpty()) channelAuthor = value
                            "itunes:summary", "description" -> if (channelSummary.isEmpty()) channelSummary = value
                            "itunes:type" -> if (value.equals("serial", ignoreCase = true)) channelSerial = true
                            "url" -> if (channelArtwork.isEmpty() && value.startsWith("http")) channelArtwork = value
                        }
                    } else {
                        when (el) {
                            "title" -> if (epTitle.isEmpty()) epTitle = value
                            "itunes:summary", "description", "content:encoded" ->
                                if (epSummary.isEmpty() || el == "itunes:summary") epSummary = value
                            "pubdate" -> if (epPubDate.isEmpty()) epPubDate = value
                            "itunes:duration" -> if (epDuration == 0.0) epDuration = parseDuration(value)
                            "itunes:episode" -> if (epNumber == null) epNumber = value.toIntOrNull()?.takeIf { it > 0 }
                            "itunes:season" -> if (epSeason == null) epSeason = value.toIntOrNull()?.takeIf { it > 0 }
                            "guid" -> if (epGuid.isEmpty()) epGuid = value
                            "item" -> {
                                inItem = false
                                if (epAudioUrl.isNotEmpty() && epTitle.isNotEmpty() && episodes.size < maxEpisodes) {
                                    val rawId = if (epGuid.isEmpty()) "$showId|$epAudioUrl" else "$showId|$epGuid"
                                    val stable = Track.stableId(rawId, showId)
                                    val (ts, dateTxt) = parsePubDate(epPubDate)
                                    episodes += PodcastEpisode(
                                        id = "pod_$stable",
                                        showId = showId,
                                        title = epTitle,
                                        summary = cleanHtml(epSummary),
                                        audioUrl = epAudioUrl,
                                        artworkUrl = epArtwork,
                                        duration = epDuration,
                                        pubDateText = dateTxt,
                                        pubTimestamp = ts,
                                        episodeNumber = epNumber,
                                        seasonNumber = epSeason,
                                    )
                                }
                            }
                        }
                    }
                    buf.setLength(0)
                }
            })
        }

        return ParsedFeed(channelTitle, channelAuthor, cleanHtml(channelSummary), channelArtwork, episodes, channelSerial)
    }

    fun parseDuration(raw: String): Double {
        val clean = raw.trim()
        clean.toDoubleOrNull()?.let { if (it > 0) return it }
        val parts = clean.split(":").mapNotNull { it.trim().toDoubleOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            else -> 0.0
        }
    }

    fun cleanHtml(raw: String): String {
        var s = raw
            .replace(reStyleScript, "")
            .replace(reHtmlTags, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace(reMultiSpace, " ")
            .trim()
        if (s.length > 240) s = s.take(237) + "…"
        return s
    }

    fun parsePubDate(raw: String): Pair<Long, String> {
        if (raw.isBlank()) return 0L to ""
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ssZ",
        )
        for (p in patterns) {
            runCatching {
                val parsed: Date = SimpleDateFormat(p, Locale.US).parse(raw) ?: return@runCatching
                return parsed.time to SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(parsed)
            }
        }
        return 0L to raw.take(16)
    }

    fun formatPubDate(raw: String): String = parsePubDate(raw).second

    private val reChapter1 = Regex("""(?:cap[ií]tulo|cap\.?|epis[oó]dio|episode|ep\.?|part[e]?)\s*#?\s*(\d{1,4})\b""", RegexOption.IGNORE_CASE)
    private val reChapter2 = Regex("""^\s*#?\s*(\d{1,4})\s*[.\-:)\]]""")

    fun extractChapterNumber(title: String): Int? {
        reChapter1.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        reChapter2.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        return null
    }

    /** Ordena episódios do mais antigo para o mais novo (Cap 1 → Cap 2 → Cap 3) para avançar sempre ao próximo capítulo. */
    fun chronologicalEpisodes(list: List<PodcastEpisode>, serialFeed: Boolean = false): List<PodcastEpisode> {
        if (list.size <= 1) return list
        data class Entry(val idx: Int, val ep: PodcastEpisode, val titleNum: Int?)
        val indexed = list.mapIndexed { i, ep -> Entry(i, ep, extractChapterNumber(ep.title)) }
        val withEpNum = indexed.count { it.ep.episodeNumber != null }
        if (withEpNum >= (indexed.size + 1) / 2) {
            return indexed.sortedWith(
                compareBy<Entry>(
                    { it.ep.seasonNumber ?: 0 },
                    { it.ep.episodeNumber ?: it.titleNum ?: Int.MAX_VALUE },
                    { it.ep.pubTimestamp },
                    { -it.idx },
                ),
            ).map { it.ep }
        }
        val distinctTs = indexed.map { it.ep.pubTimestamp }.filter { it > 0L }.toSet()
        if (distinctTs.size >= 2) {
            return indexed.sortedWith(
                Comparator { a, b ->
                    if (a.ep.pubTimestamp > 0L && b.ep.pubTimestamp > 0L && a.ep.pubTimestamp != b.ep.pubTimestamp) {
                        return@Comparator a.ep.pubTimestamp.compareTo(b.ep.pubTimestamp)
                    }
                    if (a.titleNum != null && b.titleNum != null && a.titleNum != b.titleNum) {
                        return@Comparator a.titleNum.compareTo(b.titleNum)
                    }
                    b.idx.compareTo(a.idx)
                },
            ).map { it.ep }
        }
        val withTitleNum = indexed.count { it.titleNum != null }
        if (withTitleNum >= 2) {
            return indexed.sortedWith(compareBy<Entry>({ it.titleNum ?: Int.MAX_VALUE }, { -it.idx })).map { it.ep }
        }
        return if (serialFeed) list else list.reversed()
    }
}

// MARK: - Serviço Global de Podcasts

object PodcastsService {
    val languages = listOf(
        PodcastLangOption("br", "🇧🇷", N("Português (BR)")),
        PodcastLangOption("pt", "🇵🇹", N("Português (PT)")),
        PodcastLangOption("us", "🇺🇸", N("Inglês (US)")),
        PodcastLangOption("gb", "🇬🇧", N("Inglês (UK)")),
        PodcastLangOption("mx", "🇲🇽", N("Espanhol (MX)")),
        PodcastLangOption("es", "🇪🇸", N("Espanhol (ES)")),
        PodcastLangOption("ar", "🇦🇷", N("Espanhol (AR)")),
        PodcastLangOption("fr", "🇫🇷", N("Francês")),
        PodcastLangOption("it", "🇮🇹", N("Italiano")),
        PodcastLangOption("de", "🇩🇪", N("Alemão")),
        PodcastLangOption("jp", "🇯🇵", N("Japonês")),
        PodcastLangOption("kr", "🇰🇷", N("Coreano")),
    )

    val categories = listOf(
        PodcastCategoryOption("", N("Top")),
        PodcastCategoryOption("1303", N("Comédia")),
        PodcastCategoryOption("1489", N("Notícias")),
        PodcastCategoryOption("1324", N("Sociedade")),
        PodcastCategoryOption("1488", N("Crimes Reais")),
        PodcastCategoryOption("1318", N("Tecnologia")),
        PodcastCategoryOption("1545", N("Esportes")),
        PodcastCategoryOption("1321", N("Negócios")),
        PodcastCategoryOption("1304", N("Educação")),
        PodcastCategoryOption("1512", N("Saúde")),
    )

    private class ListHit(val items: List<PodcastShow>, val at: Long)
    private class FeedHit(val show: PodcastShow, val episodes: List<PodcastEpisode>, val at: Long)

    private val listCache = ConcurrentHashMap<String, ListHit>()
    private val feedCache = ConcurrentHashMap<String, FeedHit>()
    private val lookupFeedCache = ConcurrentHashMap<String, String>()

    suspend fun shows(country: String, genreId: String, query: String): List<PodcastShow> {
        val cc = country.lowercase()
        val q = query.trim()
        val key = "$cc|$genreId|${q.lowercase()}"
        val now = System.currentTimeMillis()
        listCache[key]?.takeIf { now - it.at < 15 * 60_000L }?.let { return it.items }

        val items = when {
            q.isNotEmpty() -> searchPodcasts(cc, q)
            genreId.isNotEmpty() -> fetchGenreTop(cc, genreId)
            else -> fetchCountryTop(cc)
        }
        if (items.isNotEmpty()) listCache[key] = ListHit(items, now)
        return items
    }

    private suspend fun fetchCountryTop(country: String): List<PodcastShow> {
        val obj = DiscNet.json("https://rss.marketingtools.apple.com/api/v2/$country/podcasts/top/30/podcasts.json", 8, retries = 1)
        val results = obj["feed"]["results"].objs()
        if (results.isEmpty()) return fetchGenreTop(country, "1303")
        return results.mapNotNull { r ->
            val id = r["id"].str() ?: return@mapNotNull null
            val name = r["name"].str() ?: return@mapNotNull null
            val art = ChartParsers.upscaleApple(r["artworkUrl100"].str() ?: "", 600)
            val genre = r["genres"].objs().mapNotNull { it["name"].str() }.firstOrNull { it != "Podcasts" } ?: ""
            PodcastShow(
                id = id,
                title = name,
                author = r["artistName"].str() ?: "",
                artworkUrl = art,
                feedUrl = lookupFeedCache[id] ?: "",
                genre = genre,
            )
        }
    }

    private suspend fun fetchGenreTop(country: String, genreId: String): List<PodcastShow> {
        val obj = DiscNet.json("https://itunes.apple.com/$country/rss/toppodcasts/limit=30/genre=$genreId/json", 8, retries = 1)
        val entries = obj["feed"]["entry"].objs()
        return entries.mapNotNull { e ->
            val id = e["id"]["attributes"]["im:id"].str() ?: return@mapNotNull null
            val title = e["im:name"]["label"].str() ?: return@mapNotNull null
            val author = e["im:artist"]["label"].str() ?: ""
            val imgs = e["im:image"].objs()
            val art = ChartParsers.upscaleApple(imgs.lastOrNull()?.get("label").str() ?: "", 600)
            val summary = PodcastRssParser.cleanHtml(e["summary"]["label"].str() ?: "")
            val cat = e["category"]["attributes"]["label"].str() ?: ""
            PodcastShow(id, title, author, art, lookupFeedCache[id] ?: "", cat, summary)
        }
    }

    private suspend fun searchPodcasts(country: String, query: String): List<PodcastShow> {
        val url = "https://itunes.apple.com/search?media=podcast&entity=podcast&country=$country&term=${DiscNet.enc(query)}&limit=30"
        val obj = DiscNet.json(url, 8, retries = 1)
        return obj["results"].objs().mapNotNull { r ->
            val title = r["collectionName"].str() ?: r["trackName"].str() ?: return@mapNotNull null
            val author = r["artistName"].str() ?: ""
            val cid = r["collectionId"].lng()?.toString() ?: Track.stableId(title, author)
            val feedUrl = r["feedUrl"].str() ?: ""
            if (feedUrl.isNotEmpty()) lookupFeedCache[cid] = feedUrl
            val art = r["artworkUrl600"].str() ?: ChartParsers.upscaleApple(r["artworkUrl100"].str() ?: "", 600)
            PodcastShow(cid, title, author, art, feedUrl, r["primaryGenreName"].str() ?: "", "", r["trackCount"].int() ?: 0)
        }
    }

    suspend fun loadEpisodes(show: PodcastShow, force: Boolean = false): Pair<PodcastShow, List<PodcastEpisode>>? {
        val now = System.currentTimeMillis()
        if (!force) {
            feedCache[show.id]?.takeIf { now - it.at < 15 * 60_000L }?.let { return it.show to it.episodes }
        }
        var working = show
        if (working.feedUrl.isEmpty()) {
            val cached = lookupFeedCache[show.id]
            if (cached != null) {
                working = working.copy(feedUrl = cached)
            } else {
                val obj = DiscNet.json("https://itunes.apple.com/lookup?id=${show.id}&entity=podcast", 8, retries = 1)
                val first = obj["results"].objs().firstOrNull()
                val f = first?.get("feedUrl").str() ?: ""
                if (f.isNotEmpty()) {
                    lookupFeedCache[show.id] = f
                    working = working.copy(
                        feedUrl = f,
                        artworkUrl = working.artworkUrl.ifEmpty { first?.get("artworkUrl600").str() ?: "" },
                        episodeCount = first?.get("trackCount").int() ?: working.episodeCount,
                    )
                }
            }
        }
        if (working.feedUrl.isEmpty()) return null

        val bytes = withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(working.feedUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 12_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "LumeMusic/6.1 (Android)")
                }
                try {
                    if (conn.responseCode in 200..399) conn.inputStream.use { it.readBytes() } else null
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        } ?: return null

        val parsed = withContext(Dispatchers.Default) { PodcastRssParser.parse(bytes, working.id) }
        working = working.copy(
            title = working.title.ifEmpty { parsed.title },
            author = working.author.ifEmpty { parsed.author },
            summary = working.summary.ifEmpty { parsed.summary },
            artworkUrl = working.artworkUrl.ifEmpty { parsed.artworkUrl },
            episodeCount = maxOf(working.episodeCount, parsed.episodes.size),
        )
        feedCache[working.id] = FeedHit(working, parsed.episodes, now)
        return working to parsed.episodes
    }

    suspend fun importCustomRss(rawUrl: String): Pair<PodcastShow, List<PodcastEpisode>>? {
        val trimmed = rawUrl.trim()
        if (!trimmed.lowercase().startsWith("http://") && !trimmed.lowercase().startsWith("https://")) return null
        val sid = "rss_${Track.stableId(trimmed, "rss")}"
        val stub = PodcastShow(sid, "", "", "", trimmed, "RSS")
        return loadEpisodes(stub, force = true)
    }
}

// MARK: - Persistência de Podcasts Seguidos e Progresso

object PodcastStore {
    private const val PREFS = "lume_podcasts"
    private const val KEY_FOLLOW = "followed_v1"
    private const val KEY_PROGRESS = "progress_v1"

    val followed = mutableStateListOf<PodcastShow>()
    val progressById = mutableStateMapOf<String, PodcastProgress>()

    private var loaded = false
    private var appCtx: Context? = null
    private var lastDiskSave = 0L

    fun ensureLoaded(ctx: Context) {
        if (appCtx == null) appCtx = ctx.applicationContext
        if (loaded) return
        loaded = true
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_FOLLOW, null)?.let { raw ->
            runCatching {
                val arr = JSONArray(raw)
                followed.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    followed += PodcastShow(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        author = o.optString("author"),
                        artworkUrl = o.optString("artworkUrl"),
                        feedUrl = o.optString("feedUrl"),
                        genre = o.optString("genre"),
                        summary = o.optString("summary"),
                        episodeCount = o.optInt("episodeCount"),
                    )
                }
            }
        }
        prefs.getString(KEY_PROGRESS, null)?.let { raw ->
            runCatching {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = obj.optJSONObject(k) ?: continue
                    progressById[k] = PodcastProgress(
                        position = o.optDouble("position", 0.0),
                        duration = o.optDouble("duration", 0.0),
                        played = o.optBoolean("played", false),
                        updatedAt = o.optLong("updatedAt", 0L),
                    )
                }
            }
        }
    }

    fun isFollowing(showId: String): Boolean = followed.any { it.id == showId }

    fun toggleFollow(ctx: Context, show: PodcastShow) {
        ensureLoaded(ctx)
        Haptics.selection()
        val idx = followed.indexOfFirst { it.id == show.id }
        if (idx >= 0) followed.removeAt(idx) else followed.add(0, show)
        val arr = JSONArray()
        for (s in followed) {
            arr.put(JSONObject().apply {
                put("id", s.id); put("title", s.title); put("author", s.author)
                put("artworkUrl", s.artworkUrl); put("feedUrl", s.feedUrl)
                put("genre", s.genre); put("summary", s.summary); put("episodeCount", s.episodeCount)
            })
        }
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_FOLLOW, arr.toString()).apply()
    }

    fun savedPositionMs(episodeId: String): Long {
        val p = progressById[episodeId] ?: return 0L
        if (p.played || p.position <= 5.0) return 0L
        return (p.position * 1000.0).toLong()
    }

    fun recordProgress(episodeId: String, positionSec: Double, durationSec: Double, forceSave: Boolean = false) {
        if (!positionSec.isFinite() || !durationSec.isFinite() || durationSec <= 15.0) return
        val played = positionSec >= durationSec * 0.92
        val existing = progressById[episodeId]
        if (!forceSave && existing != null && kotlin.math.abs(existing.position - positionSec) < 4.5 && existing.played == played) return
        val now = System.currentTimeMillis()
        progressById[episodeId] = PodcastProgress(
            position = if (played) durationSec else positionSec,
            duration = durationSec,
            played = played,
            updatedAt = now,
        )
        if (progressById.size > 400) {
            progressById.entries.sortedBy { it.value.updatedAt }.take(80).forEach { progressById.remove(it.key) }
        }
        val ctx = appCtx ?: return
        if (forceSave || now - lastDiskSave >= 5000L) {
            lastDiskSave = now
            val root = JSONObject()
            for ((k, v) in progressById) {
                root.put(k, JSONObject().apply {
                    put("position", v.position); put("duration", v.duration)
                    put("played", v.played); put("updatedAt", v.updatedAt)
                })
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PROGRESS, root.toString()).apply()
        }
    }
}

// MARK: - Dupla de Cartões Liquid Glass no Início (Rádios Ao Vivo | Podcasts)

@Composable
fun RadioAndPodcastsHomeRow() {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            Modifier
                .weight(1f)
                .glass(shape)
                .pressable(0.97f) {
                    Haptics.medium()
                    AppModel.push(LumeRoute.WorldRadio)
                }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(Theme.prismDiagonal), contentAlignment = Alignment.Center) {
                    Icon(sf("dot.radiowaves.left.and.right"), null, tint = Theme.onPrism, modifier = Modifier.size(18.dp))
                }
                Row(
                    Modifier.clip(CircleShape).background(Theme.rose.copy(0.16f)).padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Theme.rose))
                    Text(L("AO VIVO"), style = Theme.font(9f, FontWeight.ExtraBold, Theme.rose))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(L("Rádios Ao Vivo"), style = Theme.font(15.5f, FontWeight.Bold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(L("100.000+ emissoras"), style = Theme.font(12f, FontWeight.Medium, Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Column(
            Modifier
                .weight(1f)
                .glass(shape)
                .pressable(0.97f) {
                    Haptics.medium()
                    AppModel.push(LumeRoute.Podcasts)
                }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Theme.lavender, Theme.rose))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(sf("mic.fill"), null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Box(
                    Modifier.clip(CircleShape).background(Theme.lavender.copy(0.16f)).padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(L("MUNDIAIS"), style = Theme.font(9f, FontWeight.ExtraBold, Theme.lavender))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(L("Podcasts"), style = Theme.font(15.5f, FontWeight.Bold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(L("Milhões por idioma"), style = Theme.font(12f, FontWeight.Medium, Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// MARK: - Tela Principal de Podcasts

@Composable
fun PodcastsHubScreen(bottomInset: Dp) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { PodcastStore.ensureLoaded(ctx) }

    val defaultLang = remember {
        val cur = RegionService.appleCountry().lowercase()
        if (PodcastsService.languages.any { it.id == cur }) cur else "br"
    }
    var selectedLang by remember { mutableStateOf(defaultLang) }
    var selectedCategory by remember { mutableStateOf("") }
    var searchText by remember { mutableStateOf("") }
    var shows by remember { mutableStateOf<List<PodcastShow>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var showRssDialog by remember { mutableStateOf(false) }
    var rssInput by remember { mutableStateOf("") }

    LaunchedEffect(selectedLang, selectedCategory, searchText) {
        if (searchText.isNotEmpty()) delay(360)
        loading = true
        shows = PodcastsService.shows(selectedLang, selectedCategory, searchText)
        loading = false
    }

    Column(Modifier.fillMaxSize().background(Theme.canvas)) {
        DetailHeader(L("Podcasts")) {
            Box(
                Modifier.size(42.dp).glass(CircleShape).pressable(0.92f) { Haptics.light(); rssInput = ""; showRssDialog = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(sf("link.badge.plus"), L("Adicionar por link RSS"), tint = Theme.text, modifier = Modifier.size(19.dp))
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 6.dp, bottom = bottomInset + 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Campo de busca
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .height(46.dp)
                        .glass(RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(sf("magnifyingglass"), null, tint = Theme.secondary, modifier = Modifier.size(17.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchText.isEmpty()) {
                            Text(L("Buscar podcasts no mundo todo…"), style = Theme.font(15f, color = Theme.tertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        BasicTextField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            singleLine = true,
                            textStyle = Theme.font(15f, color = Theme.text),
                            cursorBrush = SolidColor(Theme.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {}),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (searchText.isNotEmpty()) {
                        Box(Modifier.size(28.dp).pressable(0.9f) { searchText = "" }, contentAlignment = Alignment.Center) {
                            Icon(sf("xmark.circle.fill"), null, tint = Theme.tertiary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Seletor de Idioma
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(L("Idioma"), style = Theme.font(12f, FontWeight.SemiBold, Theme.secondary), modifier = Modifier.padding(horizontal = 20.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(PodcastsService.languages, key = { it.id }) { lang ->
                            val active = selectedLang == lang.id
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .then(if (active) Modifier.background(Theme.prismDiagonal) else Modifier.background(Theme.fill).border(1.dp, Theme.hairline, CircleShape))
                                    .pressable(0.95f) { Haptics.selection(); selectedLang = lang.id }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(lang.flag, style = Theme.font(13.5f))
                                Text(L(lang.name), style = Theme.font(13f, if (active) FontWeight.Bold else FontWeight.Medium, if (active) Theme.onPrism else Theme.text))
                            }
                        }
                    }
                }
            }

            // Categorias
            if (searchText.isBlank()) {
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(PodcastsService.categories, key = { it.id }) { cat ->
                            val active = selectedCategory == cat.id
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(if (active) Theme.accent.copy(0.15f) else Theme.fill)
                                    .border(1.dp, if (active) Theme.accent.copy(0.45f) else Theme.hairline, CircleShape)
                                    .pressable(0.95f) { Haptics.selection(); selectedCategory = cat.id }
                                    .padding(horizontal = 13.dp, vertical = 7.dp),
                            ) {
                                Text(L(cat.title), style = Theme.font(13f, if (active) FontWeight.Bold else FontWeight.Medium, if (active) Theme.accent else Theme.secondary))
                            }
                        }
                    }
                }
            }

            // Meus Podcasts (Seguindo)
            if (PodcastStore.followed.isNotEmpty() && searchText.isBlank()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader(L("Meus Podcasts"), L("Programas que você segue"))
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(PodcastStore.followed, key = { "fol_${it.id}" }) { show ->
                                Column(
                                    Modifier.width(118.dp).pressable(0.96f) { Haptics.light(); AppModel.push(LumeRoute.PodcastDetail(show)) },
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ArtworkImage(show.artworkUrl, Modifier.size(118.dp), 16.dp, icon = "mic.fill")
                                    Text(show.title, style = Theme.font(13.5f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(show.author, style = Theme.font(11.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            // Cabeçalho da grade
            item {
                val langTitle = PodcastsService.languages.firstOrNull { it.id == selectedLang }?.name ?: ""
                val catTitle = PodcastsService.categories.firstOrNull { it.id == selectedCategory }?.title ?: "Top"
                SectionHeader(
                    if (searchText.isBlank()) (if (selectedCategory.isEmpty()) L("Top Podcasts") else L(catTitle)) else L("Resultados"),
                    if (searchText.isBlank()) L(langTitle) else searchText,
                )
            }

            if (loading && shows.isEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Theme.accent)
                        Spacer(Modifier.width(10.dp))
                        Text(L("Carregando podcasts…"), style = Theme.font(14f, color = Theme.secondary))
                    }
                }
            } else if (shows.isEmpty()) {
                item { EmptyState("mic.slash", L("Nenhum podcast encontrado"), L("Tente outro termo ou mude o idioma acima.")) }
            } else {
                val rows = shows.chunked(2)
                itemsIndexed(rows, key = { idx, pair -> "podrow_${idx}_${pair.first().id}" }) { _, pair ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        for (show in pair) {
                            PodcastGridCard(show, Modifier.weight(1f))
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            item {
                Text(
                    L("Diretório aberto de Podcasts & RSS públicos · Milhões de programas no mundo"),
                    style = Theme.font(11.5f, color = Theme.tertiary),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
                )
            }
        }
    }

    if (showRssDialog) {
        AlertDialog(
            onDismissRequest = { showRssDialog = false },
            containerColor = Theme.canvasRaised,
            title = { Text(L("Adicionar podcast por RSS"), color = Theme.text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(L("Cole o endereço do feed RSS público do podcast."), style = Theme.font(13.5f, color = Theme.secondary))
                    OutlinedTextField(
                        value = rssInput,
                        onValueChange = { rssInput = it },
                        singleLine = true,
                        placeholder = { Text("https://exemplo.com/feed.xml") },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val url = rssInput
                    showRssDialog = false
                    scope.launch {
                        val res = PodcastsService.importCustomRss(url)
                        if (res != null) {
                            PodcastStore.toggleFollow(ctx, res.first)
                            AppModel.showToast(L("Podcast adicionado"))
                            AppModel.push(LumeRoute.PodcastDetail(res.first))
                        } else {
                            AppModel.showToast(L("Não foi possível ler este link RSS"))
                        }
                    }
                }) { Text(L("Adicionar"), color = Theme.accent) }
            },
            dismissButton = {
                TextButton(onClick = { showRssDialog = false }) { Text(L("Cancelar"), color = Theme.secondary) }
            },
        )
    }
}

@Composable
private fun PodcastGridCard(show: PodcastShow, modifier: Modifier = Modifier) {
    val following = PodcastStore.isFollowing(show.id)
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .glass(shape)
            .pressable(0.97f) { Haptics.light(); AppModel.push(LumeRoute.PodcastDetail(show)) }
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            ArtworkImage(show.artworkUrl, Modifier.fillMaxSize(), 16.dp, icon = "mic.fill")
            if (following) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(CircleShape).background(Theme.canvas),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(sf("checkmark.circle.fill"), null, tint = Theme.accent, modifier = Modifier.size(18.dp))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(show.title, style = Theme.font(14.5f, FontWeight.Bold, Theme.text), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(show.author.ifEmpty { show.genre }, style = Theme.font(12f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// MARK: - Tela de Detalhe do Podcast (Episódios · Progresso · Offline)

@Composable
fun PodcastDetailScreen(initialShow: PodcastShow, bottomInset: Dp) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { PodcastStore.ensureLoaded(ctx) }

    var show by remember(initialShow.id) { mutableStateOf(initialShow) }
    var episodes by remember(initialShow.id) { mutableStateOf<List<PodcastEpisode>>(emptyList()) }
    var oldestFirst by remember(initialShow.id) { mutableStateOf(false) }
    var loading by remember(initialShow.id) { mutableStateOf(true) }
    var failed by remember(initialShow.id) { mutableStateOf(false) }

    val chronoEpisodes = remember(episodes) { PodcastRssParser.chronologicalEpisodes(episodes) }
    val displayedEpisodes = remember(chronoEpisodes, oldestFirst) { if (oldestFirst) chronoEpisodes else chronoEpisodes.reversed() }

    LaunchedEffect(initialShow.id) {
        loading = true
        val res = PodcastsService.loadEpisodes(initialShow)
        if (res != null) {
            show = res.first
            episodes = res.second
            failed = res.second.isEmpty()
        } else {
            failed = true
        }
        loading = false
    }

    fun playEpisode(ep: PodcastEpisode) {
        Haptics.medium()
        val tr = ep.asTrack(show)
        if (AudioPlayer.currentTrack?.id == tr.id) {
            AudioPlayer.togglePlayPause()
            return
        }
        // Fila SEMPRE em ordem cronológica (Cap 1 → Cap 2 → Cap 3): terminar o Cap 2 sempre avança para o Cap 3!
        val queue = chronoEpisodes.map { it.asTrack(show) }
        AudioPlayer.play(tr, queue, show.title)
        if (!AppModel.showCarMode) AppModel.showPlayer = true
    }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    Column(Modifier.fillMaxSize().background(Theme.canvas)) {
        DetailHeader(show.title, listState, 220.dp)
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(bottom = bottomInset + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val coverShape = RoundedCornerShape(22.dp)
                    ArtworkImage(
                        show.artworkUrl,
                        Modifier.size(200.dp).shadow(18.dp, coverShape, ambientColor = Theme.shadow, spotColor = Theme.shadow),
                        22.dp,
                        icon = "mic.fill",
                    )
                    Text(show.title, style = Theme.font(23f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
                    if (show.author.isNotEmpty()) {
                        Text(show.author, style = Theme.font(14.5f, FontWeight.Medium, Theme.secondary))
                    }
                    val meta = listOfNotNull(show.genre.ifEmpty { null }, if (episodes.isNotEmpty()) L("{0} episódios", episodes.size) else null).joinToString(" · ")
                    if (meta.isNotEmpty()) Text(meta, style = Theme.font(12.5f, color = Theme.tertiary))

                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(CircleShape)
                                .background(Theme.prismDiagonal)
                                .pressable(0.97f) { displayedEpisodes.firstOrNull()?.let { playEpisode(it) } },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(sf("play.fill"), null, tint = Theme.onPrism, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(if (oldestFirst) L("Ouvir 1º episódio") else L("Ouvir último"), style = Theme.font(15f, FontWeight.Bold, Theme.onPrism))
                        }

                        val following = PodcastStore.isFollowing(show.id)
                        Row(
                            Modifier
                                .height(48.dp)
                                .glass(CircleShape)
                                .pressable(0.96f) {
                                    PodcastStore.toggleFollow(ctx, show)
                                    AppModel.showToast(if (following) L("Deixou de seguir") else L("Seguindo podcast"))
                                }
                                .padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(sf(if (following) "checkmark" else "plus"), null, tint = if (following) Theme.accent else Theme.text, modifier = Modifier.size(16.dp))
                            Text(if (following) L("Seguindo") else L("Seguir"), style = Theme.font(14.5f, FontWeight.SemiBold, if (following) Theme.accent else Theme.text))
                        }
                    }

                    if (show.summary.isNotEmpty()) {
                        Text(
                            show.summary,
                            style = Theme.font(13.5f, color = Theme.secondary),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        )
                    }
                }
            }

            item {
                Row(
                    Modifier.fillMaxWidth().padding(end = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { SectionHeader(L("Episódios")) }
                    if (episodes.size > 1) {
                        Row(
                            Modifier
                                .glass(CircleShape)
                                .pressable(0.95f) { Haptics.selection(); oldestFirst = !oldestFirst }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(sf("arrow.up.arrow.down"), null, tint = Theme.accent, modifier = Modifier.size(13.dp))
                            Text(if (oldestFirst) L("Do 1º episódio") else L("Mais novos"), style = Theme.font(12f, FontWeight.SemiBold, Theme.accent))
                        }
                    }
                }
            }

            if (loading) {
                item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Theme.accent)
                        Spacer(Modifier.width(10.dp))
                        Text(L("Carregando episódios do feed RSS…"), style = Theme.font(14f, color = Theme.secondary))
                    }
                }
            } else if (failed || episodes.isEmpty()) {
                item { EmptyState("wifi.exclamationmark", L("Feed indisponível"), L("Não foi possível carregar os episódios deste podcast agora.")) }
            } else {
                itemsIndexed(displayedEpisodes, key = { _, ep -> ep.id }) { idx, ep ->
                    val active = AudioPlayer.currentTrack?.id == ep.id
                    val prog = PodcastStore.progressById[ep.id]
                    val isDownloaded = LibraryStore.isDownloaded(ep.id)
                    val dlState = DownloadManager.statesById[ep.id]

                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(
                                Modifier.weight(1f).pressable(0.98f) { playEpisode(ep) },
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (ep.pubDateText.isNotEmpty()) {
                                        Text(ep.pubDateText, style = Theme.font(11.5f, FontWeight.Medium, Theme.tertiary))
                                    }
                                    if (ep.duration > 0) {
                                        Text("· ${formatPodDuration(ep.duration)}", style = Theme.font(11.5f, FontWeight.Medium, Theme.tertiary))
                                    }
                                    if (prog?.played == true) {
                                        Text("✓ ${L("Ouvido")}", style = Theme.font(11f, FontWeight.SemiBold, Color(0xFF34C759)))
                                    }
                                }
                                Text(ep.title, style = Theme.font(15.5f, FontWeight.Bold, if (active) Theme.accent else Theme.text), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (ep.summary.isNotEmpty()) {
                                    Text(ep.summary, style = Theme.font(13f, color = Theme.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(38.dp).pressable(0.9f) { playEpisode(ep) }, contentAlignment = Alignment.Center) {
                                    Icon(
                                        sf(if (active && AudioPlayer.isPlaying) "pause.circle.fill" else "play.circle.fill"),
                                        null,
                                        tint = if (active) Theme.accent else Theme.text,
                                        modifier = Modifier.size(32.dp),
                                    )
                                }
                                Box(
                                    Modifier.size(32.dp).pressable(0.9f) {
                                        Haptics.light()
                                        if (isDownloaded) {
                                            LibraryStore.removeDownload(ep.id)
                                            AppModel.showToast(L("Download removido"))
                                        } else if (dlState?.isActive == true) {
                                            DownloadManager.cancel(ep.id)
                                        } else {
                                            DownloadManager.download(ep.asTrack(show))
                                            AppModel.showToast(L("Baixando episódio…"))
                                        }
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (dlState?.isActive == true) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Theme.accent)
                                    } else {
                                        Icon(
                                            sf(if (isDownloaded) "checkmark.circle.fill" else "arrow.down.circle"),
                                            null,
                                            tint = if (isDownloaded) Theme.accent else Theme.secondary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }

                        if (prog != null && !prog.played && prog.position > 5.0 && prog.duration > 15.0) {
                            val frac = (prog.position / prog.duration).coerceIn(0.0, 1.0).toFloat()
                            val rem = (prog.duration - prog.position).coerceAtLeast(0.0)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(Theme.fill)) {
                                    Box(Modifier.fillMaxWidth(frac).height(4.dp).clip(CircleShape).background(Theme.accent))
                                }
                                Text(L("Faltam {0}", formatPodDuration(rem)), style = Theme.font(11f, FontWeight.Medium, Theme.accent))
                            }
                        }
                        if (idx < displayedEpisodes.lastIndex) {
                            HorizontalDivider(Modifier.padding(top = 6.dp), color = Theme.hairline)
                        }
                    }
                }
            }
        }
    }
}

private fun formatPodDuration(secs: Double): String {
    val total = secs.toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    return if (h > 0) "${h}h ${m}min" else "${maxOf(1, m)} min"
}
