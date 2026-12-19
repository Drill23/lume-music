package com.adriano.lumemusic.ui.screens

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.newTrack
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.Lang
import com.adriano.lumemusic.i18n.N
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.DetailHeader
import com.adriano.lumemusic.ui.EmptyState
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.PrismChip
import com.adriano.lumemusic.ui.SectionHeader
import com.adriano.lumemusic.ui.Skeleton
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.Charset
import java.text.Normalizer
import java.util.Locale

// MARK: - 6.2 · Rádios Ao Vivo (Mundial via Radio Browser + TuneIn OPML + ICY/ID3 Ao Vivo)

@kotlinx.serialization.Serializable
data class RadioStation(
    val id: String,
    val name: String,
    @kotlinx.serialization.SerialName("streamURL") val streamUrl: String,
    val favicon: String,
    val country: String,
    val countryCode: String,
    val state: String,
    val tags: String,
    val codec: String,
    val bitrate: Int,
) {
    val firstTags: String
        get() = tags.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= 20 }
            .take(3)
            .joinToString(" · ")

    val displaySubtitle: String
        get() = listOf(
            when {
                state.isEmpty() -> country
                country.isEmpty() -> state
                else -> "$state, $country"
            },
            firstTags,
        ).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { L("Rádio ao vivo") }

    val badgeText: String
        get() {
            val c = codec.ifEmpty { "STREAM" }.uppercase()
            return if (bitrate > 0) "$c · ${bitrate}k" else c
        }

    fun asTrack(): Track = newTrack(
        id = "radio_$id",
        videoId = "radio:$streamUrl",
        title = name,
        artist = when {
            state.isEmpty() -> country.ifEmpty { L("Rádio ao vivo") }
            country.isEmpty() -> state
            else -> "$state · $country"
        },
        album = "${L("Ao vivo")} · $badgeText",
        duration = 0.0,
        artworkURL = favicon,
        sourceService = "Radio",
    )
}

data class RadioCountryOption(val id: String, val flag: String, val name: String, val stationCount: Int = 0)
data class RadioGenreOption(val id: String, val label: String, val isLocalizedKey: Boolean = true)

// MARK: - Leitor leve de metadados ICY / ID3 (StreamTitle) para rádios ao vivo

object IcyMetadataReader {
    private val streamTitleRe = Regex("""StreamTitle='(.*?)';""")
    private val streamTitleAltRe = Regex("""StreamTitle='([^']+)'""")

    fun sanitize(raw: String?, stationName: String = ""): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.replace("\u0000", "").replace('\r', ' ').replace('\n', ' ').trim()
        if (trimmed.length < 2) return null
        val low = trimmed.lowercase()
        if (low == "-" || low == " - " || low == "unknown" || low == "unknown - unknown") return null
        if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("www.")) return null
        val nt = foldText(trimmed).replace(" ", "")
        val ns = foldText(stationName).replace(" ", "")
        if (ns.isNotEmpty() && nt == ns) return null
        return trimmed
    }

    /** Lê apenas o cabeçalho + 1 bloco de metadados ICY (~16 KB) e fecha a conexão imediatamente. */
    suspend fun fetchStreamTitle(url: String, stationName: String = ""): String? = withContext(Dispatchers.IO) {
        if (!url.lowercase().startsWith("http://") && !url.lowercase().startsWith("https://")) return@withContext null
        val client = DiscNet.client.newBuilder()
            .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(9, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Icy-MetaData", "1")
            .header("User-Agent", "LumeMusic/6.2 (Android)")
            .build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val metaint = resp.header("icy-metaint")?.trim()?.toIntOrNull() ?: 0
                if (metaint <= 0 || metaint > 262_144) return@use null
                val body = resp.body ?: return@use null
                val input = body.byteStream()
                var remaining = metaint
                val skipBuf = ByteArray(4096)
                while (remaining > 0) {
                    val n = input.read(skipBuf, 0, minOf(skipBuf.size, remaining))
                    if (n <= 0) return@use null
                    remaining -= n
                }
                val lenByte = input.read()
                if (lenByte <= 0) return@use null
                val metaLen = lenByte * 16
                val metaBytes = ByteArray(metaLen)
                var read = 0
                while (read < metaLen) {
                    val n = input.read(metaBytes, read, metaLen - read)
                    if (n <= 0) break
                    read += n
                }
                val utf8 = String(metaBytes, 0, read, Charsets.UTF_8)
                val metaStr = if (utf8.contains('\uFFFD')) {
                    String(metaBytes, 0, read, Charset.forName("ISO-8859-1"))
                } else utf8
                val rawTitle = streamTitleRe.find(metaStr)?.groupValues?.getOrNull(1)
                    ?: streamTitleAltRe.find(metaStr)?.groupValues?.getOrNull(1)
                sanitize(rawTitle, stationName)
            }
        }.getOrNull()
    }
}

private fun foldText(s: String): String {
    val norm = Normalizer.normalize(s, Normalizer.Form.NFD)
    return norm.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").lowercase().trim()
}

object RadioBrowserService {
    private val mirrors = listOf(
        "https://de1.api.radio-browser.info",
        "https://fi1.api.radio-browser.info",
        "https://at1.api.radio-browser.info",
    )
    @Volatile private var preferredIdx = 0
    @Volatile private var cachedStats: Pair<Int, Int>? = null
    @Volatile private var cachedAllCountries: List<RadioCountryOption>? = null
    private val cachedCountryGenres = HashMap<String, List<RadioGenreOption>>()

    /** Emissoras curadas (inclui emissoras regionais pedidas que não constam no índice padrão). */
    private var potiguar = emptyList<RadioStation>()
    internal fun loadRegional(json: String) {
        potiguar = com.adriano.lumemusic.engine.LumeJson.decodeFromString<List<RadioStation>>(json)
    }

    private fun regionalFilter(raw: String): List<RadioStation> {
        fun normalize(s: String) = foldText(s).replace(',', '.').replace("’", "").replace("'", "")
        val words = normalize(raw).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return potiguar
        return potiguar.filter { st ->
            val alias = when(st.id) {
                "curated_rn_natal_959" -> "95.0"
                "curated_rn_natal_979" -> "97.0"
                else -> ""
            }
            val hay = normalize("${st.name} ${st.state} ${st.country} ${st.tags} Rio Grande do Norte RN rádio $alias")
            words.all { it in hay }
        }
    }

    val curatedStations = listOf(
        RadioStation(
            id = "curated_98fm_prudente",
            name = "98 FM Presidente Prudente (98.1 FM)",
            streamUrl = "https://stream03.dghost.com.br:8390/stream",
            favicon = "https://fm98fm.com.br/wp-content/uploads/2016/06/cropped-favicon-192x192.png",
            country = "Brazil",
            countryCode = "BR",
            state = "Presidente Prudente, SP",
            tags = "pop, hits, rock, dance, 98.1, presidente prudente",
            codec = "AAC",
            bitrate = 128,
        ),
        RadioStation(
            id = "curated_1fm_altrock",
            name = "1.FM - Alternative Rock X Hits Radio",
            streamUrl = "http://strm112.1.fm/x_mobile_mp3",
            favicon = "",
            country = "Switzerland",
            countryCode = "CH",
            state = "",
            tags = "alternative, alternative rock, rock, hits",
            codec = "MP3",
            bitrate = 256,
        ),
        RadioStation(
            id = "curated_1fm_loveclassics",
            name = "1.FM - Love Classics Radio",
            streamUrl = "https://strmreg.1.fm/loveclassics_mobile_mp3",
            favicon = "",
            country = "Switzerland",
            countryCode = "CH",
            state = "",
            tags = "love, love songs, flashback, romantic, classics",
            codec = "MP3",
            bitrate = 256,
        ),
    )

    val countries = listOf(
        RadioCountryOption("ALL", "🌍", N("Todos os países")),
        RadioCountryOption("BR", "🇧🇷", N("Brasil")),
        RadioCountryOption("US", "🇺🇸", N("EUA")),
        RadioCountryOption("PT", "🇵🇹", N("Portugal")),
        RadioCountryOption("CH", "🇨🇭", N("Suíça")),
        RadioCountryOption("GB", "🇬🇧", N("Reino Unido")),
        RadioCountryOption("AR", "🇦🇷", N("Argentina")),
        RadioCountryOption("MX", "🇲🇽", N("México")),
        RadioCountryOption("ES", "🇪🇸", N("Espanha")),
        RadioCountryOption("FR", "🇫🇷", N("França")),
        RadioCountryOption("DE", "🇩🇪", N("Alemanha")),
        RadioCountryOption("IT", "🇮🇹", N("Itália")),
        RadioCountryOption("JP", "🇯🇵", N("Japão")),
        RadioCountryOption("CA", "🇨🇦", N("Canadá")),
        RadioCountryOption("CO", "🇨🇴", N("Colômbia")),
        RadioCountryOption("AU", "🇦🇺", N("Austrália")),
    )

    val brazilGenres = listOf(
        RadioGenreOption("", N("Todos os gêneros")),
        RadioGenreOption("br-rn", "Rio Grande do Norte (RN)", false),
        RadioGenreOption("pop", N("Pop")),
        RadioGenreOption("rock", N("Rock")),
        RadioGenreOption("sertanejo", N("Sertanejo")),
        RadioGenreOption("pagode", N("Pagode")),
        RadioGenreOption("gospel", N("Gospel")),
        RadioGenreOption("mpb", N("MPB")),
        RadioGenreOption("forro", N("Forró")),
        RadioGenreOption("samba", N("Samba")),
        RadioGenreOption("funk", N("Funk")),
        RadioGenreOption("flashback", N("Flashback")),
        RadioGenreOption("love", N("Romântica")),
        RadioGenreOption("80s", N("Anos 80")),
        RadioGenreOption("90s", N("Anos 90")),
        RadioGenreOption("alternative", N("Alternativo")),
        RadioGenreOption("electronic", N("Eletrônica")),
        RadioGenreOption("hiphop", N("Hip-Hop")),
        RadioGenreOption("jazz", N("Jazz")),
        RadioGenreOption("lofi", N("Lo-Fi")),
        RadioGenreOption("classical", N("Clássica")),
        RadioGenreOption("reggae", N("Reggae")),
        RadioGenreOption("metal", N("Metal")),
        RadioGenreOption("news", N("Notícias")),
        RadioGenreOption("sport", N("Esportes")),
    )

    val globalGenres = listOf(
        RadioGenreOption("", N("Todos os gêneros")),
        RadioGenreOption("pop", N("Pop")),
        RadioGenreOption("rock", N("Rock")),
        RadioGenreOption("alternative", N("Alternativo")),
        RadioGenreOption("hits", N("Hits")),
        RadioGenreOption("80s", N("Anos 80")),
        RadioGenreOption("90s", N("Anos 90")),
        RadioGenreOption("flashback", N("Flashback")),
        RadioGenreOption("love", N("Romântica")),
        RadioGenreOption("electronic", N("Eletrônica")),
        RadioGenreOption("hiphop", N("Hip-Hop")),
        RadioGenreOption("jazz", N("Jazz")),
        RadioGenreOption("country", N("Country")),
        RadioGenreOption("gospel", N("Gospel")),
        RadioGenreOption("lofi", N("Lo-Fi")),
        RadioGenreOption("classical", N("Clássica")),
        RadioGenreOption("reggae", N("Reggae")),
        RadioGenreOption("metal", N("Metal")),
        RadioGenreOption("latin", N("Latina")),
        RadioGenreOption("sertanejo", N("Sertanejo")),
        RadioGenreOption("pagode", N("Pagode")),
        RadioGenreOption("mpb", N("MPB")),
        RadioGenreOption("news", N("Notícias")),
        RadioGenreOption("sport", N("Esportes")),
    )

    fun baseGenres(countryCode: String): List<RadioGenreOption> =
        if (countryCode == "BR") brazilGenres else globalGenres

    fun isoToFlag(code: String): String {
        val up = code.uppercase()
        if (up.length != 2 || up[0] !in 'A'..'Z' || up[1] !in 'A'..'Z') return "🌍"
        val first = Character.toChars(0x1F1E6 + (up[0] - 'A'))
        val second = Character.toChars(0x1F1E6 + (up[1] - 'A'))
        return String(first) + String(second)
    }

    private suspend fun fetchRaw(path: String): String? {
        for (offset in mirrors.indices) {
            val idx = (preferredIdx + offset) % mirrors.size
            val body = DiscNet.text(mirrors[idx] + path, 9, mapOf("User-Agent" to "LumeMusic/6.2 (Android)"))
            if (!body.isNullOrBlank()) {
                preferredIdx = idx
                return body
            }
        }
        return null
    }

    suspend fun stats(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        cachedStats?.let { return@withContext it }
        val raw = fetchRaw("/json/stats") ?: return@withContext (66000 to 230)
        runCatching {
            val obj = JSONObject(raw)
            val s = obj.optInt("stations", 66000).coerceAtLeast(50000)
            val c = obj.optInt("countries", 230).coerceAtLeast(200)
            (s to c).also { cachedStats = it }
        }.getOrDefault(66000 to 230)
    }

    /** Lista completa de 200+ países disponíveis no Radio Browser. */
    suspend fun allCountries(): List<RadioCountryOption> = withContext(Dispatchers.IO) {
        cachedAllCountries?.let { return@withContext it }
        val raw = fetchRaw("/json/countries?order=stationcount&reverse=true&hidebroken=true") ?: return@withContext countries
        runCatching {
            val arr = JSONArray(raw)
            val out = mutableListOf(RadioCountryOption("ALL", "🌍", N("Todos os países"), 0))
            val seen = HashSet<String>(listOf("ALL"))
            val known = countries.associate { it.id to it.name }
            val appLocale = Lang.locale()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val code = o.optString("iso_3166_1").trim().uppercase()
                val rawName = o.optString("name").trim()
                val count = o.optInt("stationcount", 0)
                if (code.length != 2 || rawName.isEmpty() || count <= 0 || !seen.add(code)) continue
                val locName = known[code]
                    ?: Locale("", code).getDisplayCountry(appLocale).takeIf { it.isNotBlank() && !it.equals(code, true) }
                    ?: rawName
                out += RadioCountryOption(code, isoToFlag(code), locName, count)
            }
            out.also { cachedAllCountries = it }
        }.getOrDefault(countries)
    }

    /** Descobre dinamicamente os gêneros mais tocados no país selecionado + gêneros base. */
    fun genresForCountry(countryCode: String, sampleStations: List<RadioStation>): List<RadioGenreOption> {
        val base = baseGenres(countryCode)
        if (sampleStations.isEmpty()) return cachedCountryGenres[countryCode] ?: base
        val counts = HashMap<String, Int>()
        val baseIds = base.map { it.id.lowercase() }.toSet()
        val blocked = setOf("music", "radio", "fm", "am", "online", "live", "web", "brazil", "brasil", "usa", "streaming", "misc", "other", "entertainment")
        for (st in sampleStations) {
            for (raw in st.tags.split(",")) {
                val tag = raw.trim().lowercase()
                if (tag.length !in 3..18 || tag in blocked || tag in baseIds || tag.contains("http") || tag.all { it.isDigit() }) continue
                counts[tag] = (counts[tag] ?: 0) + 1
            }
        }
        val dynamic = counts.entries
            .filter { it.value >= 2 }
            .sortedByDescending { it.value }
            .take(8)
            .map { (k, _) ->
                val pretty = k.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
                RadioGenreOption(k, pretty, isLocalizedKey = false)
            }
        val merged = base.take(10) + dynamic + base.drop(10)
        cachedCountryGenres[countryCode] = merged
        return merged
    }

    private fun matchingCurated(countryCode: String, tag: String, query: String): List<RadioStation> {
        val normQ = foldText(query)
        val normTag = foldText(tag)
        return curatedStations.filter { st ->
            val ccOk = countryCode.isEmpty() || st.countryCode.equals(countryCode, ignoreCase = true)
            val tagOk = normTag.isEmpty() || foldText(st.tags).contains(normTag)
            if (normQ.isNotEmpty()) {
                val hay = foldText("${st.name} ${st.state} ${st.country} ${st.tags}")
                val words = normQ.split(Regex("\\s+")).filter { it.isNotEmpty() }
                words.all { hay.contains(it) }
            } else {
                ccOk && tagOk
            }
        }
    }

    private suspend fun queryRadioBrowser(
        countryCode: String,
        tag: String,
        name: String,
        extraTag: String? = null,
        state: String? = null,
        limit: Int = 100,
        hideBroken: Boolean = true,
    ): List<RadioStation> {
        val params = mutableListOf(
            "limit=$limit",
            "order=clickcount",
            "reverse=true",
            "hidebroken=$hideBroken",
        )
        if (name.isNotEmpty()) params += "name=${URLEncoder.encode(name, "UTF-8")}"
        if (countryCode.isNotEmpty()) params += "countrycode=${URLEncoder.encode(countryCode, "UTF-8")}"
        if (tag.isNotEmpty()) params += "tag=${URLEncoder.encode(tag, "UTF-8")}"
        else if (!extraTag.isNullOrEmpty()) params += "tag=${URLEncoder.encode(extraTag, "UTF-8")}"
        if (!state.isNullOrEmpty()) params += "state=${URLEncoder.encode(state, "UTF-8")}"
        val raw = fetchRaw("/json/stations/search?${params.joinToString("&")}") ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = mutableListOf<RadioStation>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val uuid = o.optString("stationuuid")
                val stName = o.optString("name").trim()
                val url = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
                val lowUrl = url.lowercase()
                if (uuid.isEmpty() || stName.isEmpty() || (!lowUrl.startsWith("https://") && !lowUrl.startsWith("http://"))) continue
                val rawFav = o.optString("favicon").trim()
                val lowFav = rawFav.lowercase()
                val fav = if (lowFav.startsWith("https://") || lowFav.startsWith("http://")) rawFav else ""
                out += RadioStation(
                    id = uuid,
                    name = stName,
                    streamUrl = url,
                    favicon = fav,
                    country = o.optString("country"),
                    countryCode = o.optString("countrycode"),
                    state = o.optString("state"),
                    tags = o.optString("tags"),
                    codec = o.optString("codec"),
                    bitrate = o.optInt("bitrate", 0),
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private suspend fun searchTuneIn(query: String): List<RadioStation> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val raw = DiscNet.text("https://opml.radiotime.com/Search.ashx?query=$encoded&render=json", 7, mapOf("User-Agent" to "LumeMusic/6.2 (Android)"))
            ?: return emptyList()
        return runCatching {
            val body = JSONObject(raw).optJSONArray("body") ?: return@runCatching emptyList()
            val out = mutableListOf<RadioStation>()
            for (i in 0 until body.length()) {
                val o = body.optJSONObject(i) ?: continue
                if (o.optString("type") != "audio") continue
                val preset = o.optString("preset_id")
                if (!preset.startsWith("s")) continue
                val name = o.optString("text").trim()
                if (name.isEmpty()) continue
                val sub = o.optString("subtext").trim()
                val img = o.optString("image").trim().takeIf { it.lowercase().startsWith("http") } ?: ""
                val br = o.optString("bitrate").toIntOrNull() ?: o.optInt("bitrate", 0)
                val fmt = o.optString("formats").uppercase().ifEmpty { "STREAM" }
                out += RadioStation(
                    id = "tunein_$preset",
                    name = name,
                    streamUrl = "tunein:$preset",
                    favicon = img,
                    country = "",
                    countryCode = "",
                    state = sub,
                    tags = "",
                    codec = fmt,
                    bitrate = br,
                )
                if (out.size >= 25) break
            }
            out
        }.getOrDefault(emptyList())
    }

    /** Resolve uma rádio do TuneIn (tunein:sXXXXX) para a URL direta de áudio (.mp3/.aac/.m3u8). */
    suspend fun resolveTuneIn(id: String): String? = withContext(Dispatchers.IO) {
        val clean = id.removePrefix("tunein:").trim()
        if (clean.isEmpty()) return@withContext null
        val raw = DiscNet.text("https://opml.radiotime.com/Tune.ashx?id=${URLEncoder.encode(clean, "UTF-8")}&render=json", 8, mapOf("User-Agent" to "LumeMusic/6.2 (Android)"))
            ?: return@withContext null
        val body = runCatching { JSONObject(raw).optJSONArray("body") }.getOrNull() ?: return@withContext null
        for (i in 0 until body.length()) {
            val u = body.optJSONObject(i)?.optString("url")?.trim().orEmpty()
            if (u.isEmpty()) continue
            val low = u.lowercase()
            if (low.endsWith(".pls") || (low.endsWith(".m3u") && !low.endsWith(".m3u8"))) {
                val unpacked = unwrapPlaylist(u)
                if (!unpacked.isNullOrEmpty()) return@withContext unpacked
            }
            return@withContext u
        }
        null
    }

    private suspend fun unwrapPlaylist(url: String): String? {
        val text = DiscNet.text(url, 6, mapOf("User-Agent" to "LumeMusic/6.2 (Android)")) ?: return null
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.lowercase().startsWith("file") && t.contains("=")) {
                val cand = t.substringAfter("=").trim()
                if (cand.lowercase().startsWith("http://") || cand.lowercase().startsWith("https://")) return cand
            } else if (t.lowercase().startsWith("http://") || t.lowercase().startsWith("https://")) {
                return t
            }
        }
        return null
    }

    suspend fun stations(countryCode: String, tag: String, query: String, limit: Int = 100): List<RadioStation> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val q = query.trim()
                val isAll = countryCode.isEmpty() || countryCode == "ALL" || countryCode == "WORLD"
                val cc = if (isAll) "" else countryCode

                if (tag == "br-rn" || foldText(q) in listOf("rn","rio grande do norte")) {
                    return@coroutineScope regionalFilter(q)
                }
                val curated = matchingCurated(cc, tag, q)
                val primaryDef = async { queryRadioBrowser(cc, tag, q, limit = limit, hideBroken = true) }
                val tuneInDef = async { if (q.length >= 2) searchTuneIn(q) else emptyList() }

                val collected = mutableListOf<RadioStation>()
                collected += curated
                collected += primaryDef.await()

                if (q.isNotEmpty()) {
                    if (!isAll && collected.size < 8) {
                        collected += queryRadioBrowser("", tag, q, limit = limit, hideBroken = true)
                    }
                    if (collected.size < 15) {
                        val byStateDef = async { queryRadioBrowser(cc, "", "", state = q, limit = 40, hideBroken = true) }
                        val byTagDef = async { queryRadioBrowser(cc, "", "", extraTag = q.lowercase(), limit = 40, hideBroken = true) }
                        collected += byStateDef.await()
                        collected += byTagDef.await()
                    }
                    if (collected.size < 5) {
                        collected += queryRadioBrowser("", "", q, limit = 40, hideBroken = false)
                    }
                    collected += tuneInDef.await()
                }

                when {
                    q.isNotEmpty() -> deduplicate(regionalFilter(q) + collected)
                    cc == "BR" && tag.isEmpty() -> deduplicate(collected + potiguar)
                    else -> deduplicate(collected)
                }
            }
        }

    private fun deduplicate(list: List<RadioStation>): List<RadioStation> {
        val seenUrl = HashSet<String>()
        val seenName = HashSet<String>()
        val out = mutableListOf<RadioStation>()
        for (st in list) {
            val u = st.streamUrl.lowercase()
            val n = foldText(st.name)
            if (!seenUrl.add(u)) continue
            if (st.streamUrl.startsWith("tunein:") && n in seenName) continue
            seenName.add(n)
            out += st
        }
        return out
    }

    suspend fun registerClick(uuid: String) = withContext(Dispatchers.IO) {
        if (uuid.isNotEmpty() && !uuid.startsWith("tunein_") && !uuid.startsWith("curated_")) {
            runCatching { fetchRaw("/json/url/$uuid") }
        }
    }
}

object RadioFavoritesStore {
    private const val PREFS = "lume_world_radio"
    private const val KEY = "favorites_v1"

    val favorites = mutableStateListOf<RadioStation>()
    private var loaded = false

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            favorites.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                favorites += RadioStation(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    streamUrl = o.optString("streamUrl"),
                    favicon = o.optString("favicon"),
                    country = o.optString("country"),
                    countryCode = o.optString("countryCode"),
                    state = o.optString("state"),
                    tags = o.optString("tags"),
                    codec = o.optString("codec"),
                    bitrate = o.optInt("bitrate"),
                )
            }
        }
    }

    fun isFavorite(st: RadioStation): Boolean = favorites.any { it.id == st.id }

    fun toggle(ctx: Context, st: RadioStation) {
        ensureLoaded(ctx)
        Haptics.selection()
        val idx = favorites.indexOfFirst { it.id == st.id }
        if (idx >= 0) favorites.removeAt(idx) else favorites.add(0, st)
        val arr = JSONArray()
        for (f in favorites) {
            arr.put(JSONObject().apply {
                put("id", f.id); put("name", f.name); put("streamUrl", f.streamUrl)
                put("favicon", f.favicon); put("country", f.country); put("countryCode", f.countryCode)
                put("state", f.state); put("tags", f.tags); put("codec", f.codec); put("bitrate", f.bitrate)
            })
        }
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}

// MARK: - Cartão elegante no Início (Liquid Glass)

@Composable
fun WorldRadioHomeBanner() {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .glass(shape)
            .pressable(0.97f) {
                Haptics.medium()
                AppModel.push(LumeRoute.WorldRadio)
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(50.dp).clip(CircleShape).background(Theme.prismDiagonal),
            contentAlignment = Alignment.Center,
        ) {
            Icon(sf("dot.radiowaves.left.and.right"), null, tint = Theme.onPrism, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(L("Rádios Ao Vivo"), style = Theme.font(16.5f, FontWeight.Bold, Theme.text))
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(Theme.rose.copy(0.16f)).padding(horizontal = 7.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Theme.rose))
                    Text(L("AO VIVO"), style = Theme.font(9.5f, FontWeight.ExtraBold, Theme.rose))
                }
            }
            Text(
                L("Mais de 100.000 emissoras em 220+ países · Brasil e mundo"),
                style = Theme.font(12.5f, FontWeight.Medium, Theme.secondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(sf("chevron.right"), null, tint = Theme.tertiary, modifier = Modifier.size(16.dp))
    }
}

// MARK: - Tela Completa de Rádios Mundiais

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WorldRadioScreen(bottomInset: Dp) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedCountry by remember { mutableStateOf("BR") }
    var selectedCountryCustom by remember { mutableStateOf<RadioCountryOption?>(null) }
    var selectedGenre by remember { mutableStateOf("") }
    var searchText by remember { mutableStateOf("") }
    var stations by remember { mutableStateOf<List<RadioStation>>(emptyList()) }
    var availableGenres by remember { mutableStateOf(RadioBrowserService.brazilGenres) }
    var allCountries by remember { mutableStateOf(RadioBrowserService.countries) }
    var showCountryPicker by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var totalStations by remember { mutableIntStateOf(66000) }
    var totalCountries by remember { mutableIntStateOf(230) }

    val quickCountries = remember(selectedCountry, selectedCountryCustom) {
        val base = RadioBrowserService.countries.toMutableList()
        val custom = selectedCountryCustom
        if (custom != null && base.none { it.id == custom.id }) {
            base.add(1, custom)
        }
        base
    }

    LaunchedEffect(Unit) {
        RadioFavoritesStore.ensureLoaded(ctx)
        val (s, c) = RadioBrowserService.stats()
        totalStations = s
        totalCountries = c
        allCountries = RadioBrowserService.allCountries()
    }

    LaunchedEffect(selectedCountry, selectedGenre, searchText) {
        if (searchText.isNotEmpty()) delay(360)
        loading = true
        val list = RadioBrowserService.stations(selectedCountry, selectedGenre, searchText)
        stations = list
        if (selectedGenre.isEmpty() && searchText.isEmpty()) {
            availableGenres = RadioBrowserService.genresForCountry(selectedCountry, list)
        }
        loading = false
    }

    fun playStation(st: RadioStation, list: List<RadioStation>) {
        Haptics.medium()
        scope.launch { RadioBrowserService.registerClick(st.id) }
        val tracks = list.map { it.asTrack() }
        AudioPlayer.play(st.asTrack(), tracks, "Rádio · ${st.country.ifEmpty { L("Ao vivo") }}")
        if (!AppModel.showCarMode) AppModel.showPlayer = true
    }

    if (showCountryPicker) {
        RadioCountryPickerDialog(
            countries = allCountries,
            selectedId = selectedCountry,
            onDismiss = { showCountryPicker = false },
            onSelect = { chosen ->
                selectedCountry = chosen.id
                selectedCountryCustom = if (RadioBrowserService.countries.none { it.id == chosen.id }) chosen else null
                selectedGenre = ""
                availableGenres = RadioBrowserService.baseGenres(chosen.id)
                showCountryPicker = false
            },
        )
    }

    Column(Modifier.fillMaxSize().background(Theme.canvas)) {
        DetailHeader(L("Rádios Ao Vivo"))

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 6.dp, bottom = bottomInset),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Estatísticas ao vivo
            item {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(Theme.rose.copy(0.16f)).padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(Theme.rose))
                            Text(L("AO VIVO"), style = Theme.font(11f, FontWeight.ExtraBold, Theme.rose))
                        }
                        val rounded = (totalStations / 1000) * 1000
                        Text(
                            L("{0}+ rádios · {1} países", "%,d".format(rounded).replace(',', '.'), totalCountries),
                            style = Theme.font(12f, FontWeight.SemiBold, Theme.secondary),
                        )
                    }
                    Text(
                        L("Ouça emissoras FM e digitais do Brasil e do mundo inteiro, em tempo real."),
                        style = Theme.font(14f, color = Theme.secondary),
                    )
                }
            }

            // Campo de busca
            item {
                Row(
                    Modifier
                        .padding(horizontal = 20.dp)
                        .fillMaxWidth()
                        .height(46.dp)
                        .glass(RoundedCornerShape(50))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(sf("magnifyingglass"), null, tint = Theme.secondary, modifier = Modifier.size(18.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchText.isEmpty()) {
                            Text(L("Buscar rádio, cidade ou estilo…"), style = Theme.font(15f, color = Theme.secondary))
                        }
                        BasicTextField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            singleLine = true,
                            textStyle = Theme.font(15f, color = Theme.text),
                            cursorBrush = SolidColor(Theme.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (searchText.isNotEmpty()) {
                        Box(Modifier.size(30.dp).pressable(0.9f) { searchText = "" }, contentAlignment = Alignment.Center) {
                            Icon(sf("xmark.circle.fill"), null, tint = Theme.secondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Países + seletor de 200+ países
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(quickCountries, key = { it.id }) { c ->
                        PrismChip("${c.flag} ${L(c.name)}", selectedCountry == c.id) {
                            selectedCountry = c.id
                            selectedCountryCustom = null
                            selectedGenre = ""
                            availableGenres = RadioBrowserService.baseGenres(c.id)
                        }
                    }
                    item(key = "__more_countries") {
                        Row(
                            Modifier
                                .height(36.dp)
                                .glass(RoundedCornerShape(50))
                                .pressable(0.94f) { Haptics.selection(); showCountryPicker = true }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(sf("globe"), null, tint = Theme.accent, modifier = Modifier.size(14.dp))
                            Text(L("Mais países…"), style = Theme.font(13.5f, FontWeight.SemiBold, Theme.accent))
                        }
                    }
                }
            }

            // Gêneros / Estilos dinâmicos por país
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(availableGenres, key = { it.id }) { g ->
                        val active = selectedGenre == g.id
                        Box(
                            Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Theme.accent.copy(0.18f) else Theme.fill)
                                .border(0.8.dp, if (active) Theme.accent.copy(0.45f) else Theme.hairline, RoundedCornerShape(50))
                                .pressable(0.94f) { Haptics.selection(); selectedGenre = g.id }
                                .padding(horizontal = 13.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (g.isLocalizedKey) L(g.label) else g.label,
                                style = Theme.font(13f, FontWeight.SemiBold, if (active) Theme.accent else Theme.secondary),
                            )
                        }
                    }
                }
            }

            // Rádios favoritas
            if (RadioFavoritesStore.favorites.isNotEmpty() && searchText.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader(L("Suas rádios favoritas"))
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(RadioFavoritesStore.favorites, key = { it.id }) { st ->
                                Column(
                                    Modifier
                                        .width(98.dp)
                                        .glass(RoundedCornerShape(20.dp))
                                        .pressable(0.96f) { playStation(st, RadioFavoritesStore.favorites.toList()) }
                                        .padding(horizontal = 8.dp, vertical = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    RadioLogoView(st.favicon, 56.dp)
                                    Text(st.name, style = Theme.font(12.5f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            item {
                SectionHeader(
                    if (searchText.isEmpty()) L("Emissoras ao vivo") else L("Resultados da busca"),
                    if (loading) L("Sintonizando…") else L("{0} estações prontas para tocar", stations.size),
                )
            }

            if (loading) {
                items(6) {
                    Skeleton(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(72.dp), RoundedCornerShape(20.dp))
                }
            } else if (stations.isEmpty()) {
                item {
                    EmptyState("dot.radiowaves.left.and.right", L("Nenhuma emissora encontrada"), L("Tente outro nome, país ou estilo musical."))
                }
            } else {
                items(stations, key = { it.id }) { st ->
                    val isCurrent = AudioPlayer.currentTrack?.id == "radio_${st.id}"
                    val isFav = RadioFavoritesStore.isFavorite(st)
                    val liveTitle = if (isCurrent) AudioPlayer.liveRadioNowPlaying else null
                    val shape = RoundedCornerShape(20.dp)
                    Row(
                        Modifier
                            .padding(horizontal = 20.dp)
                            .fillMaxWidth()
                            .glass(shape)
                            .then(if (isCurrent) Modifier.border(1.2.dp, Theme.accent.copy(0.6f), shape) else Modifier)
                            .pressable(0.98f) { playStation(st, stations) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioLogoView(st.favicon, 50.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    st.name,
                                    style = Theme.font(15.5f, FontWeight.Bold, if (isCurrent) Theme.accent else Theme.text),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (isCurrent) {
                                    Icon(sf("waveform"), null, tint = Theme.accent, modifier = Modifier.size(15.dp))
                                }
                            }
                            if (!liveTitle.isNullOrEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(Theme.rose))
                                    Text(
                                        L("Tocando agora: {0}", liveTitle),
                                        style = Theme.font(12.5f, FontWeight.SemiBold, Theme.rose),
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee(),
                                    )
                                }
                            } else {
                                Text(st.displaySubtitle, style = Theme.font(12.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(st.badgeText, style = Theme.font(10.5f, FontWeight.SemiBold, Theme.tertiary))
                        }
                        Box(
                            Modifier.size(40.dp).pressable(0.9f) { RadioFavoritesStore.toggle(ctx, st) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                sf(if (isFav) "heart.fill" else "heart"),
                                L("Favoritar rádio"),
                                tint = if (isFav) Theme.rose else Theme.secondary,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    L("Catálogo aberto via Radio Browser e diretórios públicos"),
                    style = Theme.font(11.5f, color = Theme.tertiary),
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun RadioCountryPickerDialog(
    countries: List<RadioCountryOption>,
    selectedId: String,
    onDismiss: () -> Unit,
    onSelect: (RadioCountryOption) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(countries, query) {
        val q = foldText(query)
        if (q.isEmpty()) countries
        else countries.filter { foldText(L(it.name)).contains(q) || it.id.lowercase().contains(q) }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.78f)
                .clip(RoundedCornerShape(28.dp))
                .background(Theme.canvas)
                .border(1.dp, Theme.hairline, RoundedCornerShape(28.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(L("Escolher país"), style = Theme.font(18f, FontWeight.Bold, Theme.text), modifier = Modifier.weight(1f))
                Text(
                    L("Fechar"),
                    style = Theme.font(14.5f, FontWeight.SemiBold, Theme.accent),
                    modifier = Modifier.pressable(0.94f) { onDismiss() }.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .glass(RoundedCornerShape(50))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(sf("magnifyingglass"), null, tint = Theme.secondary, modifier = Modifier.size(16.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(L("Buscar país…"), style = Theme.font(14.5f, color = Theme.secondary))
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = Theme.font(14.5f, color = Theme.text),
                        cursorBrush = SolidColor(Theme.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    Icon(sf("xmark.circle.fill"), null, tint = Theme.secondary, modifier = Modifier.size(16.dp).pressable(0.9f) { query = "" })
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(filtered, key = { it.id }) { c ->
                    val selected = c.id == selectedId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) Theme.accent.copy(0.14f) else Theme.fill)
                            .pressable(0.97f) { Haptics.selection(); onSelect(c) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(c.flag, style = Theme.font(20f))
                        Text(L(c.name), style = Theme.font(15f, FontWeight.SemiBold, Theme.text), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (c.stationCount > 0) {
                            Text("${c.stationCount}", style = Theme.font(12f, FontWeight.Medium, Theme.secondary))
                        }
                        if (selected) {
                            Icon(sf("checkmark"), null, tint = Theme.accent, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RadioLogoView(url: String, size: Dp) {
    val shape = RoundedCornerShape(12.dp)
    if (url.isNotEmpty()) {
        ArtworkImage(url, Modifier.size(size), 12.dp)
    } else {
        Box(
            Modifier.size(size).clip(shape).background(Theme.prismDiagonal),
            contentAlignment = Alignment.Center,
        ) {
            Icon(sf("dot.radiowaves.left.and.right"), null, tint = Theme.onPrism, modifier = Modifier.size(size * 0.45f))
        }
    }
}
