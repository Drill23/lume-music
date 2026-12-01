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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.newTrack
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.i18n.L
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

// MARK: - 6.0 · Rádios Ao Vivo (Mundial via radio-browser.info — 59.000+ emissoras open source)

data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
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
            .filter { it.isNotEmpty() && it.length <= 18 }
            .take(2)
            .joinToString(" · ")

    val displaySubtitle: String
        get() = listOf(
            if (state.isEmpty()) country else "$state, $country",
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
        artist = if (state.isEmpty()) country.ifEmpty { L("Rádio ao vivo") } else "$state · $country",
        album = "${L("Ao vivo")} · $badgeText",
        duration = 0.0,
        artworkURL = favicon,
        sourceService = "Radio",
    )
}

data class RadioCountryOption(val id: String, val flag: String, val name: String)
data class RadioGenreOption(val id: String, val label: String)

object RadioBrowserService {
    private val mirrors = listOf(
        "https://de1.api.radio-browser.info",
        "https://fi1.api.radio-browser.info",
        "https://at1.api.radio-browser.info",
    )
    @Volatile private var preferredIdx = 0
    @Volatile private var cachedStats: Pair<Int, Int>? = null

    val countries = listOf(
        RadioCountryOption("BR", "🇧🇷", "Brasil"),
        RadioCountryOption("WORLD", "🌍", "Top Mundial"),
        RadioCountryOption("US", "🇺🇸", "EUA"),
        RadioCountryOption("PT", "🇵🇹", "Portugal"),
        RadioCountryOption("GB", "🇬🇧", "Reino Unido"),
        RadioCountryOption("FR", "🇫🇷", "França"),
        RadioCountryOption("ES", "🇪🇸", "Espanha"),
        RadioCountryOption("AR", "🇦🇷", "Argentina"),
        RadioCountryOption("IT", "🇮🇹", "Itália"),
        RadioCountryOption("DE", "🇩🇪", "Alemanha"),
        RadioCountryOption("JP", "🇯🇵", "Japão"),
    )

    val genres = listOf(
        RadioGenreOption("", "Destaques"),
        RadioGenreOption("sertanejo", "Sertanejo"),
        RadioGenreOption("pop", "Pop"),
        RadioGenreOption("mpb", "MPB"),
        RadioGenreOption("rock", "Rock"),
        RadioGenreOption("electronic", "Eletrônica"),
        RadioGenreOption("lofi", "Lo-Fi"),
        RadioGenreOption("jazz", "Jazz"),
        RadioGenreOption("gospel", "Gospel"),
        RadioGenreOption("news", "Notícias"),
        RadioGenreOption("80s", "Anos 80"),
        RadioGenreOption("hiphop", "Hip-Hop"),
        RadioGenreOption("classical", "Clássica"),
    )

    private suspend fun fetchRaw(path: String): String? {
        for (offset in mirrors.indices) {
            val idx = (preferredIdx + offset) % mirrors.size
            val body = DiscNet.text(mirrors[idx] + path, 9, mapOf("User-Agent" to "LumeMusic/6.0 (Android)"))
            if (!body.isNullOrBlank()) {
                preferredIdx = idx
                return body
            }
        }
        return null
    }

    suspend fun stats(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        cachedStats?.let { return@withContext it }
        val raw = fetchRaw("/json/stats") ?: return@withContext (59000 to 226)
        runCatching {
            val obj = JSONObject(raw)
            val s = obj.optInt("stations", 59000).coerceAtLeast(50000)
            val c = obj.optInt("countries", 226).coerceAtLeast(200)
            (s to c).also { cachedStats = it }
        }.getOrDefault(59000 to 226)
    }

    suspend fun stations(countryCode: String, tag: String, query: String, limit: Int = 45): List<RadioStation> =
        withContext(Dispatchers.IO) {
            val params = mutableListOf(
                "limit=$limit",
                "order=clickcount",
                "reverse=true",
                "hidebroken=true",
                "is_https=true",
            )
            val q = query.trim()
            if (q.isNotEmpty()) params += "name=${URLEncoder.encode(q, "UTF-8")}"
            if (countryCode != "WORLD" && countryCode.isNotEmpty()) params += "countrycode=${URLEncoder.encode(countryCode, "UTF-8")}"
            if (tag.isNotEmpty()) params += "tag=${URLEncoder.encode(tag, "UTF-8")}"
            val raw = fetchRaw("/json/stations/search?${params.joinToString("&")}") ?: return@withContext emptyList()
            runCatching {
                val arr = JSONArray(raw)
                val seen = HashSet<String>()
                val out = mutableListOf<RadioStation>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val uuid = o.optString("stationuuid")
                    val name = o.optString("name").trim()
                    val url = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
                    if (uuid.isEmpty() || name.isEmpty() || !url.lowercase().startsWith("https://")) continue
                    val key = "${name.lowercase()}|${url.lowercase()}"
                    if (!seen.add(key)) continue
                    val fav = o.optString("favicon").trim().takeIf { it.lowercase().startsWith("https://") } ?: ""
                    out += RadioStation(
                        id = uuid,
                        name = name,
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

    suspend fun registerClick(uuid: String) = withContext(Dispatchers.IO) {
        if (uuid.isNotEmpty()) runCatching { fetchRaw("/json/url/$uuid") }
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
                L("Mais de 55.000 emissoras em 220+ países · Brasil e mundo"),
                style = Theme.font(12.5f, FontWeight.Medium, Theme.secondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(sf("chevron.right"), null, tint = Theme.tertiary, modifier = Modifier.size(16.dp))
    }
}

// MARK: - Tela Completa de Rádios Mundiais

@Composable
fun WorldRadioScreen(bottomInset: Dp) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedCountry by remember { mutableStateOf("BR") }
    var selectedGenre by remember { mutableStateOf("") }
    var searchText by remember { mutableStateOf("") }
    var stations by remember { mutableStateOf<List<RadioStation>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var totalStations by remember { mutableIntStateOf(59000) }
    var totalCountries by remember { mutableIntStateOf(226) }

    LaunchedEffect(Unit) {
        RadioFavoritesStore.ensureLoaded(ctx)
        val (s, c) = RadioBrowserService.stats()
        totalStations = s
        totalCountries = c
    }

    LaunchedEffect(selectedCountry, selectedGenre, searchText) {
        if (searchText.isNotEmpty()) delay(360)
        loading = true
        stations = RadioBrowserService.stations(selectedCountry, selectedGenre, searchText)
        loading = false
    }

    fun playStation(st: RadioStation, list: List<RadioStation>) {
        Haptics.medium()
        scope.launch { RadioBrowserService.registerClick(st.id) }
        val tracks = list.map { it.asTrack() }
        AudioPlayer.play(st.asTrack(), tracks, "Rádio · ${st.country.ifEmpty { L("Ao vivo") }}")
        if (!AppModel.showCarMode) AppModel.showPlayer = true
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

            // Países
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(RadioBrowserService.countries, key = { it.id }) { c ->
                        PrismChip("${c.flag} ${L(c.name)}", selectedCountry == c.id) { selectedCountry = c.id }
                    }
                }
            }

            // Gêneros / Estilos
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(RadioBrowserService.genres, key = { it.id }) { g ->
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
                            Text(L(g.label), style = Theme.font(13f, FontWeight.SemiBold, if (active) Theme.accent else Theme.secondary))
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
                            Text(st.displaySubtitle, style = Theme.font(12.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    L("Catálogo aberto via Radio Browser (radio-browser.info)"),
                    style = Theme.font(11.5f, color = Theme.tertiary),
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    textAlign = TextAlign.Center,
                )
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
