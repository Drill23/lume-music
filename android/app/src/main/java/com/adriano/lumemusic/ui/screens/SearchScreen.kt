package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.ArtistInfo
import com.adriano.lumemusic.data.ArtworkStore
import kotlinx.coroutines.launch
import com.adriano.lumemusic.data.ChartCountry
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.LyricSearchHit
import com.adriano.lumemusic.data.MoodCategory
import com.adriano.lumemusic.data.MusicGenre
import com.adriano.lumemusic.data.RemotePlaylist
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.engine.SearchService
import com.adriano.lumemusic.ui.AlbumTile
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.engine.safely
import com.adriano.lumemusic.ui.Chrome
import com.adriano.lumemusic.ui.rememberKeyboardCloser
import com.adriano.lumemusic.ui.ArtistBubble
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.EmptyState
import com.adriano.lumemusic.ui.GradientCard
import com.adriano.lumemusic.ui.HRow
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.PrismChip
import com.adriano.lumemusic.ui.SectionHeader
import com.adriano.lumemusic.ui.TrackArtwork
import com.adriano.lumemusic.ui.TrackRow
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.ArtistAvatar
import com.adriano.lumemusic.ui.WrapRow

private val scopes = listOf(N("Tudo"), N("Músicas"), N("Artistas"), N("Álbuns"), N("Playlists"), N("Letras"))
private val browseTabs = listOf(N("Gêneros"), N("Climas"), N("Países"), N("Décadas"))

private data class Results(
    val songs: List<Track> = emptyList(), val artists: List<ArtistInfo> = emptyList(), val albums: List<AlbumShowcase> = emptyList(),
    val playlists: List<RemotePlaylist> = emptyList(), val lyrics: List<LyricSearchHit> = emptyList(),
)

@Composable
fun SearchScreen(bottomInset: Dp) {
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf("Tudo") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var results by remember { mutableStateOf<Results?>(null) }
    var loading by remember { mutableStateOf(false) }
    var searchNonce by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var browse by remember { mutableStateOf("Gêneros") }
    var focused by remember { mutableStateOf(false) }
    var showAllRecents by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    RecentSearchStore.ensure(ctx)
    val focus = remember { FocusRequester() }
    val fm = LocalFocusManager.current

    LaunchedEffect(AppModel.searchFocusToken) { if (AppModel.searchFocusToken > 0) runCatching { focus.requestFocus() } }
    LaunchedEffect(AppModel.searchLyricsToken) { if (AppModel.searchLyricsToken > 0) scope = "Letras" }
    LaunchedEffect(query) {
        val clean = query.trim()
        if (clean.length < 2) { suggestions = emptyList(); if (query.isBlank()) { submitted = ""; results = null }; return@LaunchedEffect }
        delay(120)
        // Efeito reiniciado a cada letra: a sugestão anterior é cancelada e nunca sobrescreve a nova.
        val found = safely(emptyList<String>()) { SearchService.suggestions(clean) }
        if (query.trim() == clean && (found.isNotEmpty() || suggestions.isEmpty())) suggestions = found
    }
    LaunchedEffect(submitted, scope, searchNonce) {
        val q = submitted
        if (q.isBlank()) { loading = false; return@LaunchedEffect }
        loading = true
        results = null
        var acc = Results(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        // A busca anterior é cancelada automaticamente quando `submitted`/`scope` mudam; cada etapa é isolada
        // (uma fonte fora do ar não derruba as outras nem o app).
        try {
            coroutineScope {
                if (scope in listOf("Tudo", "Músicas")) launch {
                    val found = safely(emptyList<Track>()) { MusicEngine.searchSongs(q, 25) }
                    acc = acc.copy(songs = found); results = acc
                }
                if (scope in listOf("Tudo", "Artistas")) launch {
                    val found = safely(emptyList<ArtistInfo>()) { SearchService.artists(q) }
                    safely(Unit) { ArtworkStore.register(found) }
                    acc = acc.copy(artists = found); results = acc
                }
                if (scope in listOf("Tudo", "Álbuns")) launch {
                    val found = safely(emptyList<AlbumShowcase>()) { SearchService.albums(q) }
                    acc = acc.copy(albums = found); results = acc
                }
                if (scope in listOf("Tudo", "Playlists")) launch {
                    val found = safely(emptyList<RemotePlaylist>()) { SearchService.playlists(q) }
                    acc = acc.copy(playlists = found); results = acc
                }
                if (scope in listOf("Tudo", "Letras")) launch {
                    val found = safely(emptyList<LyricSearchHit>()) { SearchService.searchByLyrics(q) }
                    acc = acc.copy(lyrics = found); results = acc
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e   // busca substituída por outra: quem a substituiu cuida do `loading`
        } catch (_: Throwable) {}
        results = acc
        loading = false
    }
    val closeKeyboard = rememberKeyboardCloser()
    fun submit(q: String) {
        query = q; submitted = q.trim(); searchNonce++; suggestions = emptyList(); LibraryStore.addSearchTerm(q)
        if (q.isNotBlank()) RecentSearchStore.add(RecentSearchItem.query(q.trim(), scope == "Letras"))
        closeKeyboard()
    }
    /** Algo foi aberto/tocado a partir da busca. */
    fun remember(item: RecentSearchItem) { RecentSearchStore.add(item); if (submitted.isNotBlank()) LibraryStore.addSearchTerm(submitted) }
    fun cancelSearch() { query = ""; submitted = ""; results = null; loading = false; suggestions = emptyList(); scope = "Tudo"; fm.clearFocus(); closeKeyboard() }
    fun setScope(s: String) { scope = s; if (query.isNotBlank() && submitted != query.trim()) submit(query) }
    LaunchedEffect(AppModel.searchPrefillToken) { if (AppModel.searchPrefillToken > 0 && AppModel.searchPrefill.isNotBlank()) submit(AppModel.searchPrefill) }


    fun openRecent(item: RecentSearchItem) {
        Haptics.light()
        when (item.kind) {
            "artist" -> { fm.clearFocus(); AppModel.openArtist(item.title, item.deezerId, alreadySingle = true) }
            "track" -> { fm.clearFocus(); item.track?.let { AudioPlayer.playSingle(it, listOf(it)) } }
            "album" -> { fm.clearFocus(); item.album?.let { AppModel.push(LumeRoute.Album(it)) } }
            "playlist" -> { fm.clearFocus(); item.playlist?.let { AppModel.push(LumeRoute.RemotePlaylistRoute(it)) } }
            else -> { scope = if (item.kind == "lyrics") "Letras" else "Tudo"; submit(item.title) }
        }
        RecentSearchStore.add(item)
    }

    val trimmed = query.trim()
    val visibleSuggestions = suggestions.distinct().filter { !it.trim().equals(query.trim(), ignoreCase = true) }.take(6)
    LazyColumn(
        Modifier.fillMaxSize(), state = com.adriano.lumemusic.ui.rememberTopLazyListState(),
        contentPadding = PaddingValues(top = 10.dp, bottom = bottomInset + 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        // Campo de busca (+ "Cancelar" rosa quando focado) e, abaixo, "Buscar por letra" ou as pílulas de escopo
        item {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val fieldShape = RoundedCornerShape(50)
                    Row(
                        Modifier.weight(1f).height(50.dp).glass(fieldShape).then(if (focused) Modifier.border(1.2.dp, Theme.accent.copy(alpha = 0.9f), fieldShape) else Modifier)
                            .padding(start = 18.dp, end = if (query.isEmpty()) 18.dp else 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(sf(if (scope == "Letras") "quote.bubble.fill" else "magnifyingglass"), null, tint = if (scope == "Letras") Theme.accent else Theme.secondary, modifier = Modifier.size(19.dp))
                        Box(Modifier.weight(1f)) {
                            if (query.isEmpty()) Text(if (scope == "Letras") L("Digite um verso da música…") else L("Música, artista ou letra"), style = Theme.font(16f, color = Theme.tertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicTextField(query, { query = it }, singleLine = true, textStyle = Theme.font(16f, color = Theme.text), cursorBrush = SolidColor(Theme.rose),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { if (query.isBlank()) closeKeyboard() else submit(query) }),
                                modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused })
                        }
                        if (query.isNotEmpty()) Box(Modifier.size(40.dp).pressable(0.85f) { query = ""; submitted = ""; results = null; loading = false; suggestions = emptyList(); runCatching { focus.requestFocus() } }, contentAlignment = Alignment.Center) {
                            Icon(sf("xmark.circle.fill"), L("Limpar busca"), tint = Theme.tertiary, modifier = Modifier.size(19.dp))
                        }
                    }
                    if (focused) Box(Modifier.heightIn(min = 44.dp).pressable(0.95f) { Haptics.light(); cancelSearch() }, contentAlignment = Alignment.Center) {
                        Text(L("Cancelar"), style = Theme.font(16f, color = Theme.accent), maxLines = 1)
                    }
                }
                if (trimmed.isEmpty()) {
                    Row { PrismChip(L("Buscar por letra"), scope == "Letras", icon = "quote.bubble.fill") {
                        scope = if (scope == "Letras") "Tudo" else "Letras"
                        runCatching { focus.requestFocus() }
                    } }
                } else {
                    HRow(spacing = 8.dp, contentPadding = PaddingValues(vertical = 4.dp)) { items(scopes) { s -> PrismChip(L(s), scope == s) { setScope(s) } } }
                }
            }
        }

        if (trimmed.isNotEmpty() && visibleSuggestions.isNotEmpty() && submitted != trimmed) item {
            // Sugestões ao vivo: cartão de vidro com divisórias
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).glass(RoundedCornerShape(20.dp))) {
                visibleSuggestions.forEachIndexed { idx, s ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).heightIn(min = 46.dp).pressable(0.99f) { Haptics.light(); submit(s) }.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) { Icon(sf("magnifyingglass"), null, tint = Theme.secondary, modifier = Modifier.size(16.dp)) }
                            Text(s, style = Theme.font(15.5f, color = Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                        Box(Modifier.size(width = 44.dp, height = 46.dp).pressable(0.9f) { Haptics.light(); query = "$s "; runCatching { focus.requestFocus() } }.semantics { contentDescription = L("Completar busca com {0}", s) }, contentAlignment = Alignment.Center) {
                            Icon(sf("arrow.up.left"), null, tint = Theme.tertiary, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (idx < visibleSuggestions.size - 1) HorizontalDivider(Modifier.padding(start = 50.dp), color = Theme.hairline)
                }
            }
        }

        if (trimmed.isEmpty()) {
            // ---------- Buscas recentes ----------
            if (RecentSearchStore.items.isNotEmpty()) item {
                val all = RecentSearchStore.items.toList()
                val shown = if (showAllRecents) all else all.take(5)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(L("Buscas recentes"), style = Theme.font(20f, FontWeight.Bold, Theme.text), modifier = Modifier.weight(1f))
                        Box(Modifier.heightIn(min = 32.dp).pressable(0.94f) { Haptics.light(); RecentSearchStore.clear(); LibraryStore.clearSearchHistory() }, contentAlignment = Alignment.Center) {
                            Text(L("Limpar"), style = Theme.font(14f, FontWeight.Medium, Theme.secondary))
                        }
                    }
                    shown.forEach { item ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).pressable(0.99f) { openRecent(item) }.padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            RecentThumb(item)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(item.title, style = Theme.font(16f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(recentSubtitle(item), style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Box(Modifier.size(44.dp).pressable(0.85f) { Haptics.light(); RecentSearchStore.remove(item) }.semantics { contentDescription = L("Remover {0}", item.title) }, contentAlignment = Alignment.Center) {
                                Icon(sf("xmark"), null, tint = Theme.tertiary, modifier = Modifier.size(14.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                    if (all.size > 5 && !showAllRecents) Box(Modifier.heightIn(min = 36.dp).pressable(0.95f) { Haptics.light(); showAllRecents = true }.padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
                        Text(L("Ver tudo"), style = Theme.font(14f, FontWeight.Medium, Theme.secondary))
                    }
                }
            }
            // ---------- Em alta nas buscas ----------
            val feed = AppModel.feed
            if (feed != null && feed.topBrazil.isNotEmpty()) item {
                val seen = HashSet<String>()
                val hot = feed.topBrazil.take(10).distinctBy { it.id }.mapNotNull { tr ->
                    val short = shortSearchName(tr.title)
                    if (seen.add(short.lowercase())) tr.title to short else null
                }.take(8)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(L("Em alta nas buscas"))
                    WrapRow(Modifier.padding(horizontal = 20.dp), spacing = 8.dp, lineSpacing = 10.dp) {
                        hot.forEach { (full, short) -> HotSearchChip(short) { submit(full) } }
                    }
                }
            }
            // ---------- Navegar por categorias ----------
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SectionHeader(L("Navegar por categorias"))
                    HRow(spacing = 8.dp) { items(browseTabs) { b -> PrismChip(L(b), browse == b) { browse = b } } }
                    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val cards: List<CatCard> = when (browse) {
                            "Gêneros" -> (com.adriano.lumemusic.data.LocalGenres.forRegion(com.adriano.lumemusic.engine.RegionService.current, regionLabel()).filter { it.group == MusicGenre.Group.LOCAL } + MusicGenre.shown).map { g ->
                                CatCard(L(g.title), L(g.subtitle), g.icon, null, g.hexA, g.hexB, 98.dp, 16f) { AppModel.push(LumeRoute.Genre(g)) }
                            }
                            "Climas" -> (MoodCategory.presetsFor(com.adriano.lumemusic.engine.RegionService.current) + MoodCategory.activities).map { mc ->
                                CatCard(L(mc.title), null, mc.icon, null, mc.hexA, mc.hexB, 100.dp, 17f) { AppModel.push(LumeRoute.Mood(mc)) }
                            }
                            "Décadas" -> MoodCategory.decades.map { mc ->
                                CatCard(L(mc.title), null, mc.icon, null, mc.hexA, mc.hexB, 100.dp, 17f) { AppModel.push(LumeRoute.Mood(mc)) }
                            }
                            else -> com.adriano.lumemusic.engine.ChartPlace.chips().filter { !it.isGlobal }.map { it.chartCountry }.map { c ->
                                CatCard(L(c.name), L("Top 50"), null, c.flag, c.hexA, c.hexB, 112.dp, 15.5f) { AppModel.push(LumeRoute.Country(c)) }
                            }
                        }
                        cards.chunked(2).forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                pair.forEach { c -> SearchCategoryCard(c.title, c.subtitle, c.icon, c.emoji, c.hexA, c.hexB, c.height, c.titleSize, Modifier.weight(1f), c.onClick) }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        } else if (submitted.isNotBlank()) {
            // ---------- Resultados ----------
            val r = results
            if (loading && r == null) item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Theme.rose) } }
            if (r != null) {
                val empty = r.songs.isEmpty() && r.artists.isEmpty() && r.albums.isEmpty() && r.playlists.isEmpty() && r.lyrics.isEmpty()
                if (empty && !loading) item { EmptyState("magnifyingglass", L("Nada encontrado"), L("Não achamos resultados para “{0}”. Confira a grafia ou tente outro termo.", submitted)) }
                if (!empty) when (scope) {
                    "Músicas" -> item {
                        Column(Modifier.padding(horizontal = 20.dp)) { r.songs.distinctBy { it.id }.forEach { tr -> TrackRow(tr, queue = r.songs, onPlay = { remember(RecentSearchItem.track(tr)); AudioPlayer.playSingle(tr, r.songs) }) } }
                    }
                    "Artistas" -> item {
                        if (r.artists.isEmpty()) EmptyState("music.mic", L("Nenhum artista"), L("Não encontramos artistas para essa busca."))
                        else Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                            r.artists.distinctBy { it.id }.chunked(3).forEach { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    row.forEach { a -> Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { ArtistBubble(a, 90.dp) { remember(RecentSearchItem.artist(a)); AppModel.openArtist(a.name, a.deezerId, alreadySingle = true) } } }
                                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                    "Álbuns" -> item {
                        if (r.albums.isEmpty()) EmptyState("square.stack", L("Nenhum álbum"), L("Não encontramos álbuns para essa busca."))
                        else Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            r.albums.distinctBy { it.id }.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    pair.forEach { a -> BoxWithConstraints(Modifier.weight(1f)) { AlbumTile(a, maxWidth) { remember(RecentSearchItem.album(a)); AppModel.push(LumeRoute.Album(a)) } } }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    "Playlists" -> item {
                        if (r.playlists.isEmpty()) EmptyState("music.note.list", L("Nenhuma playlist"), L("Não encontramos playlists para essa busca."))
                        else Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            r.playlists.distinctBy { it.id }.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    pair.forEach { p -> Box(Modifier.weight(1f)) { RemotePlaylistTile(p) { remember(RecentSearchItem.playlist(p)); AppModel.push(LumeRoute.RemotePlaylistRoute(p)) } } }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    "Letras" -> item {
                        if (r.lyrics.isEmpty() && !loading) EmptyState("quote.bubble", L("Nenhuma letra encontrada"), L("Digite algumas palavras exatas de um verso da música."))
                        else Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            r.lyrics.distinctBy { it.track.id }.forEach { h -> LyricHitCard(h) { RecentSearchStore.add(RecentSearchItem.query(submitted, true)); LibraryStore.addSearchTerm(submitted); AudioPlayer.playSingle(h.track, r.lyrics.map { it.track }) } }
                        }
                    }
                    else -> {
                        // Tudo
                        val best: Any? = r.artists.firstOrNull()?.takeIf { similarName(it.name, submitted) } ?: r.songs.firstOrNull() ?: r.artists.firstOrNull()
                        if (best != null) item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionHeader(L("Melhor resultado"))
                                if (best is ArtistInfo) BestArtistCard(best) { remember(RecentSearchItem.artist(best)); fm.clearFocus(); AppModel.openArtist(best.name, best.deezerId, alreadySingle = true) }
                                else if (best is Track) BestSongCard(best) { remember(RecentSearchItem.track(best)); fm.clearFocus(); AudioPlayer.playSingle(best, r.songs) }
                            }
                        }
                        if (r.songs.isNotEmpty()) item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SectionHeader(L("Músicas"), actionLabel = if (r.songs.size > 6) L("Ver tudo") else null, onAction = if (r.songs.size > 6) ({ setScope("Músicas") }) else null)
                                Column(Modifier.padding(horizontal = 20.dp)) { r.songs.distinctBy { it.id }.take(6).forEach { tr -> TrackRow(tr, queue = r.songs, onPlay = { remember(RecentSearchItem.track(tr)); AudioPlayer.playSingle(tr, r.songs) }) } }
                            }
                        }
                        if (r.artists.isNotEmpty()) item {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SectionHeader(L("Artistas"), actionLabel = if (r.artists.size > 3) L("Ver tudo") else null, onAction = if (r.artists.size > 3) ({ setScope("Artistas") }) else null)
                                HRow(spacing = 16.dp) { items(r.artists.distinctBy { it.id }, key = { it.id }) { a -> ArtistBubble(a) { remember(RecentSearchItem.artist(a)); AppModel.openArtist(a.name, a.deezerId, alreadySingle = true) } } }
                            }
                        }
                        if (r.albums.isNotEmpty()) item {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SectionHeader(L("Álbuns"), actionLabel = if (r.albums.size > 2) L("Ver tudo") else null, onAction = if (r.albums.size > 2) ({ setScope("Álbuns") }) else null)
                                HRow { items(r.albums.distinctBy { it.id }, key = { it.id }) { a -> AlbumTile(a) { remember(RecentSearchItem.album(a)); AppModel.push(LumeRoute.Album(a)) } } }
                            }
                        }
                        if (r.playlists.isNotEmpty()) item {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SectionHeader(L("Playlists"), actionLabel = if (r.playlists.size > 2) L("Ver tudo") else null, onAction = if (r.playlists.size > 2) ({ setScope("Playlists") }) else null)
                                HRow { items(r.playlists.distinctBy { it.id }, key = { it.id }) { p -> Box(Modifier.width(152.dp)) { RemotePlaylistTile(p) { remember(RecentSearchItem.playlist(p)); AppModel.push(LumeRoute.RemotePlaylistRoute(p)) } } } }
                            }
                        }
                        if (r.lyrics.isNotEmpty()) item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionHeader(L("Trechos de letras"), actionLabel = if (r.lyrics.size > 3) L("Ver tudo") else null, onAction = if (r.lyrics.size > 3) ({ setScope("Letras") }) else null)
                                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    r.lyrics.distinctBy { it.track.id }.take(3).forEach { h -> LyricHitCard(h) { RecentSearchStore.add(RecentSearchItem.query(submitted, true)); LibraryStore.addSearchTerm(submitted); AudioPlayer.playSingle(h.track, r.lyrics.map { it.track }) } }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private class CatCard(val title: String, val subtitle: String?, val icon: String?, val emoji: String?, val hexA: Long, val hexB: Long, val height: androidx.compose.ui.unit.Dp, val titleSize: Float, val onClick: () -> Unit)

private fun foldName(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim().lowercase()

private fun similarName(name: String, q: String): Boolean {
    val n = foldName(name); val s = foldName(q)
    if (n.isEmpty() || s.isEmpty()) return false
    if (n == s) return true
    return s.length >= 3 && (n.startsWith(s) || s.startsWith(n))
}

private fun recentSubtitle(item: RecentSearchItem): String = when (item.kind) {
    "artist" -> L("Artista")
    "track" -> if (item.subtitle.isEmpty()) L("Música") else L("Música · {0}", item.subtitle)
    "album" -> if (item.subtitle.isEmpty()) L("Álbum") else L("Álbum · {0}", item.subtitle)
    "playlist" -> L("Playlist")
    "lyrics" -> L("Busca por letra")
    else -> L("Busca")
}

@Composable
private fun RecentThumb(item: RecentSearchItem) {
    val s = 46.dp
    when (item.kind) {
        "artist" -> Box(Modifier.size(s).clip(CircleShape).border(0.5.dp, Theme.hairline, CircleShape)) {
            if (item.imageURL.isEmpty()) ArtistAvatar(item.title, s) else ArtworkImage(item.imageURL, Modifier.fillMaxSize(), shape = CircleShape, icon = "person.fill")
        }
        "track" -> if (item.track != null) TrackArtwork(item.track, Modifier.size(s), 8.dp) else ArtworkImage(item.imageURL, Modifier.size(s), 8.dp)
        "album", "playlist" -> ArtworkImage(item.imageURL, Modifier.size(s), 8.dp, icon = if (item.kind == "album") "square.stack.fill" else "music.note.list")
        else -> Box(Modifier.size(s).clip(RoundedCornerShape(8.dp)).background(Theme.fillStrong), contentAlignment = Alignment.Center) {
            Icon(sf(if (item.kind == "lyrics") "quote.bubble.fill" else "magnifyingglass"), null, tint = if (item.kind == "lyrics") Theme.accent else Theme.secondary, modifier = Modifier.size(19.dp))
        }
    }
}

/** Playlist de fora (Deezer): capa quadrada + título + subtítulo. */
@Composable
private fun RemotePlaylistTile(p: RemotePlaylist, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().pressable(0.96f) { Haptics.light(); onClick() }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ArtworkImage(p.artworkURL, Modifier.fillMaxWidth().aspectRatio(1f).shadow(8.dp, shape, ambientColor = Theme.shadow, spotColor = Theme.shadow).border(0.5.dp, Theme.hairline, shape), 14.dp, icon = "music.note.list")
        Text(p.title, style = Theme.font(14f, FontWeight.Medium, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(p.subtitle, style = Theme.font(12f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BestArtistCard(a: ArtistInfo, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).pressable(0.98f) { Haptics.light(); onClick() }.glass(RoundedCornerShape(24.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(84.dp).clip(CircleShape).border(0.5.dp, Theme.hairline, CircleShape)) {
            if (a.pictureURL.isEmpty()) ArtistAvatar(a.name, 84.dp) else ArtworkImage(a.pictureURL, Modifier.fillMaxSize(), shape = CircleShape, icon = "person.fill")
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(a.name, style = Theme.font(20f, FontWeight.Bold, Theme.text), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(L("Artista"), style = Theme.font(14f, color = Theme.secondary))
        }
        Icon(sf("chevron.right"), null, tint = Theme.tertiary, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun BestSongCard(t: Track, onClick: () -> Unit) {
    val art = RoundedCornerShape(14.dp)
    com.adriano.lumemusic.ui.SwipeSong(t) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).pressable(0.98f) { Haptics.medium(); onClick() }.glass(RoundedCornerShape(24.dp)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TrackArtwork(t, Modifier.size(84.dp).shadow(8.dp, art, ambientColor = Theme.shadow, spotColor = Theme.shadow), 14.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(t.title, style = Theme.font(19f, FontWeight.Bold, Theme.text), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(L("Música · {0}", t.artist), style = Theme.font(14f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(46.dp).clip(CircleShape).background(Theme.prismDiagonal).border(0.8.dp, Color.White.copy(0.5f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(sf("play.fill"), L("Tocar"), tint = Theme.onPrism, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun LyricHitCard(h: LyricSearchHit, onClick: () -> Unit) {
    com.adriano.lumemusic.ui.SwipeSong(h.track) {
        Row(
            Modifier.fillMaxWidth().pressable(0.98f) { Haptics.medium(); onClick() }.glass(RoundedCornerShape(20.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TrackArtwork(h.track, Modifier.size(54.dp), 10.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(h.track.title, style = Theme.font(15.5f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(h.track.artist, style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (h.snippet.isNotEmpty()) Text("“${h.snippet}”", style = Theme.font(12.5f, FontWeight.Medium, Theme.accent), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(34.dp).glass(CircleShape), contentAlignment = Alignment.Center) {
                Icon(sf("play.fill"), null, tint = Theme.text, modifier = Modifier.size(14.dp))
            }
        }
    }
}
