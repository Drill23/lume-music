@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.ui.songRemote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.adriano.lumemusic.data.MusicStyle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import com.adriano.lumemusic.ui.stage.LocalStageChrome
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.BuildConfig
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.ArtistDetail
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.MoodCategory
import com.adriano.lumemusic.data.MusicGenre
import com.adriano.lumemusic.data.PlayerSurfaceTab
import com.adriano.lumemusic.data.RepeatMode
import com.adriano.lumemusic.data.SoundProfile
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.ChartsService
import com.adriano.lumemusic.engine.DiscoveryService
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.engine.RegionService
import com.adriano.lumemusic.engine.guarded
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.Lang
import com.adriano.lumemusic.engine.ChartPlace
import com.adriano.lumemusic.link.LumeLink
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.hex
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val WIDE = TextUnit(1.2f, TextUnitType.Sp)

// ============================================================================================
//  Lista de faixas (gênero, clima, playlist, álbum, artista): capa/título à esquerda, faixas à direita
// ============================================================================================

@Composable
private fun rememberTracks(key: Any, initial: List<Track> = emptyList(), interval: Long = 0L, loader: suspend () -> List<Track>): Pair<List<Track>, Boolean> {
    var tracks by remember(key) { mutableStateOf(initial) }
    var loading by remember(key) { mutableStateOf(initial.isEmpty()) }
    val pulse = refreshPulse(interval)
    LaunchedEffect(key, pulse) {
        loading = tracks.isEmpty()
        guarded { val r = loader(); if (r.isNotEmpty()) tracks = r.distinctBy { it.id } }
        loading = false
    }
    return tracks to loading
}

@Composable
private fun TvTrackListPage(
    title: String,
    subtitle: String,
    artUrl: String,
    icon: String,
    tint: Pair<Color, Color>?,
    tracks: List<Track>,
    loading: Boolean,
    context: String,
    nav: TvNav,
    emptyText: String,
    coverKey: String? = null,
    artist: String? = null,
    styleChange: (() -> Unit)? = null,
    singleTap: Boolean = false,
) {
    val focus = rememberInitialFocus(tracks.isNotEmpty())
    val cur = AudioPlayer.currentTrack?.id
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.width(232.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val artShape = RoundedCornerShape(24.dp)
            val selectedArt = if (coverKey != null) cover(coverKey,artUrl) else artUrl
            if (selectedArt.isNotBlank()) {
                ArtworkImage(
                    selectedArt,
                    Modifier.size(150.dp).graphicsLayer { shadowElevation = 18.dp.toPx(); shape = artShape },
                    24.dp, sizePx = 420,
                )
            } else {
                val a = tint?.first ?: Color(0xFF2A2634)
                val b = tint?.second ?: Color(0xFF16141C)
                Box(
                    Modifier.size(150.dp).clip(artShape).background(Brush.linearGradient(listOf(a, b)))
                        .tvGlass(artShape, fill = 0f, edge = 0.22f),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(sf(icon), null, tint = Color.White.copy(0.92f), modifier = Modifier.size(60.dp))
                }
            }
            val tv = LocalTvPalette.current
            TvText(title, 28f, FontWeight.ExtraBold, tv.ink, Modifier.fillMaxWidth(), maxLines = 2)
            TvText(subtitle.ifBlank { " " }, 17f, FontWeight.Medium, tv.inkMuted, Modifier.fillMaxWidth(), maxLines = 2)
            TvButton(L("Tocar"), Modifier.fillMaxWidth(), icon = "play.fill", primary = true, focusRequester = focus) {
                if (tracks.isNotEmpty()) nav.play(tracks.first(), tracks, context)
            }
            TvButton(L("Aleatório"), Modifier.fillMaxWidth(), icon = "shuffle") { nav.shuffle(tracks, context) }
            if(coverKey?.startsWith("playlist:")==true)
                TvButton(L("Compartilhar"),Modifier.fillMaxWidth(),icon="square.and.arrow.up") { PlaylistDialogs.share(coverKey.removePrefix("playlist:")) }
            if (styleChange != null) TvButton(L("Trocar estilo"), Modifier.fillMaxWidth()) { styleChange() }
            if (coverKey != null) Personalize(coverKey, artist, true, tracks.map { it.artworkURL })
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when {
                loading && tracks.isEmpty() -> TvLoading(L("Carregando…"), Modifier.align(Alignment.Center))
                tracks.isEmpty() -> TvEmpty("music.note", emptyText, L("Volte e escolha outra opção."), Modifier.align(Alignment.Center))
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(tracks, key = { i, t -> "$i-${t.id}" }) { i, t ->
                        TvTrackRow(t, onClick = { if (singleTap) nav.playSingle(t, tracks, context) else nav.play(t, tracks, context) }, index = i + 1, playing = cur == t.id)
                    }
                }
            }
        }
    }
}

@Composable
internal fun TvGenrePage(g: MusicGenre, nav: TvNav) {
    val (tracks, loading) = rememberTracks(com.adriano.lumemusic.engine.GenreSources.cacheKey(g), interval = ChartsService.GENRE_FRESH_MS) { ChartsService.genreSongs(g) }
    val dark = Color(0xFF101014)
    var sub by remember(g.id) { mutableStateOf(com.adriano.lumemusic.data.SertanejoSubgenre.ALL) }
    val isSert = g.id == "sertanejo"
    val filtered by remember(tracks, sub) { androidx.compose.runtime.derivedStateOf { tracks.mapNotNull { MusicStyle.chartTrack(it, g.id, sub) } } }
    val caption = if (loading) L(g.subtitle) else L("{0} músicas", filtered.size) + " · " + (if (isSert) sub.label() else L(g.subtitle))
    TvTrackListPage(L(g.title), caption, "", g.icon, lerp(hex(g.hexA), dark, 0.5f) to lerp(hex(g.hexB), dark, 0.7f), filtered, loading, L(g.title), nav, L("Sem músicas por aqui"),
        styleChange = if (isSert) ({ val types = com.adriano.lumemusic.data.SertanejoSubgenre.entries; sub = types[(sub.ordinal+1)%types.size] }) else null,
        singleTap = true)
}

@Composable
internal fun TvMoodPage(mood: MoodCategory, nav: TvNav) {
    val (tracks, loading) = rememberTracks(mood.id, interval = ChartsService.GENRE_FRESH_MS) { MusicEngine.searchSongs(mood.regionalQuery, 80).filterNot { MusicStyle.hidden(it) } }
    val dark = Color(0xFF101014)
    TvTrackListPage(L(mood.title), L("Climas e momentos"), "", mood.icon, lerp(hex(mood.hexA), dark, 0.5f) to lerp(hex(mood.hexB), dark, 0.7f), tracks, loading, L(mood.title), nav, L("Sem músicas por aqui"))
}

@Composable
internal fun TvPlaylistPage(id: String, nav: TvNav) {
    val pl = LibraryStore.playlists.firstOrNull { it.id == id }
    val tracks = remember(pl, LibraryStore.tracksById) { if (pl == null) emptyList() else LibraryStore.tracks(pl).distinctBy { it.id } }
    TvTrackListPage(
        pl?.name ?: L("Playlist"),
        L("{0} músicas", tracks.size),
        pl?.artworkURL?.ifBlank { tracks.firstOrNull()?.artworkURL ?: "" } ?: "",
        "music.note.list", null, tracks, false, pl?.name ?: L("Playlist"), nav, L("Playlist vazia"), "playlist:"+id,
    )
}

@Composable
internal fun TvCatalogPlaylistPage(playlist: com.adriano.lumemusic.data.RemotePlaylist, nav: TvNav) {
    val (tracks, loading) = rememberTracks(playlist.id) {
        com.adriano.lumemusic.engine.CatalogExplorerService.playlistTracks(playlist.deezerId)
    }
    TvTrackListPage(playlist.title, playlist.subtitle, playlist.artworkURL, "music.note.list", null,
        tracks, loading, playlist.title, nav, L("Não foi possível carregar as faixas"))
}

@Composable
internal fun TvAlbumPage(album: AlbumShowcase, nav: TvNav) {
    val (tracks, loading) = rememberTracks(album.id, album.tracks) {
        DiscoveryService.albumTracks(album).ifEmpty { MusicEngine.fetchAlbumTracks(album.title, album.artist, album.artworkURL) }
    }
    val sub = listOf(album.artist, album.year).filter { it.isNotBlank() }.joinToString(" · ")
    TvTrackListPage(album.title, sub, album.artworkURL, "square.stack.fill", null, tracks, loading, album.title, nav, L("Não foi possível carregar as faixas"))
}

@Composable
internal fun TvArtistPage(name: String, deezerId: Long?, nav: TvNav) {
    var detail by remember(name) { mutableStateOf<ArtistDetail?>(null) }
    var loading by remember(name) { mutableStateOf(true) }
    LaunchedEffect(name, deezerId) {
        loading = true
        guarded { detail = DiscoveryService.artistDetail(name, deezerId) }
        loading = false
    }
    val d = detail
    TvTrackListPage(
        d?.artist?.name ?: name, L("Mais tocadas"), d?.artist?.pictureURL ?: "", "person.fill", null,
        d?.topTracks?.distinctBy { it.id } ?: emptyList(), loading, d?.artist?.name ?: name, nav, L("Sem músicas deste artista"), artistKey(name), name,
    )
}

// ============================================================================================
//  Biblioteca
// ============================================================================================

private enum class LibTab(val title: String, val icon: String) {
    LIKES("Curtidas", "heart.fill"),
    PLAYLISTS("Playlists", "music.note.list"),
    RECENTS("Recentes", "clock.fill"),
    DOWNLOADS("Baixadas", "arrow.down.circle"),
}

@Composable
internal fun TvLibraryPage(nav: TvNav) {
    val m = LocalTvMetrics.current
    var tab by remember { mutableStateOf(LibTab.LIKES) }
    val favs = remember(LibraryStore.favoriteIds, LibraryStore.tracksById) { LibraryStore.favoriteTracks.distinctBy { it.id } }
    val recents = remember(LibraryStore.recentIds, LibraryStore.tracksById) { LibraryStore.recentTracks.distinctBy { it.id } }
    val downloads = remember(LibraryStore.downloadedIds, LibraryStore.tracksById) { LibraryStore.downloadedTracks.distinctBy { it.id } }
    val playlists = LibraryStore.playlists
    val tracks = when (tab) { LibTab.LIKES -> favs; LibTab.RECENTS -> recents; LibTab.DOWNLOADS -> downloads; LibTab.PLAYLISTS -> emptyList() }
    val focus = rememberInitialFocus()
    val cur = AudioPlayer.currentTrack?.id
    val ctxTitle = L(tab.title)

    LazyVerticalGrid(
        GridCells.Fixed(5),
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(TvDims.gridGap),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "head") {
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvPageHeader(L("Sua biblioteca"), L("{0} curtidas · {1} playlists", favs.size, playlists.size), Modifier.weight(1f), icon = "square.stack.fill")
                    if(tab==LibTab.PLAYLISTS)TvButton(L("Importar por link"),icon="link") { PlaylistDialogs.paste() }
                    if (tracks.isNotEmpty()) {
                        TvButton(L("Tocar tudo"), icon = "play.fill", primary = true) { nav.play(tracks.first(), tracks, ctxTitle) }
                        TvButton(L("Aleatório"), icon = "shuffle") { nav.shuffle(tracks, ctxTitle) }
                    }
                }
                TvChipRow(LibTab.entries.toList(), key = { it.name }) { t ->
                    TvChip(L(t.title), tab == t, icon = t.icon, focusRequester = if (t == LibTab.LIKES) focus else null) { tab = t }
                }
            }
        }
        if (tab == LibTab.PLAYLISTS) {
            if (playlists.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "nopl") {
                TvEmpty("music.note.list", L("Nenhuma playlist ainda"), L("Suas playlists aparecem aqui depois de conectar o celular."))
            }
            items(playlists, key = { it.id }) { pl ->
                val art = cover("playlist:"+pl.id, pl.artworkURL).ifBlank { LibraryStore.tracks(pl).firstOrNull()?.artworkURL ?: "" }
                TvPoster(art, pl.name, L("{0} músicas", pl.trackIds.size), m.gridCover, onClick = { nav.openDetail(TvDetail.Playlist(pl.id)) })
            }
        } else {
            if (tracks.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                when (tab) {
                    LibTab.LIKES -> TvEmpty("heart.fill", L("Nenhuma curtida ainda"), L("Curta músicas no Tocando agora para vê-las aqui."))
                    LibTab.RECENTS -> TvEmpty("clock.fill", L("Nada tocado ainda"), L("O que você ouvir aparece aqui."))
                    else -> TvEmpty("arrow.down.circle", L("Nenhuma música baixada"), L("As baixadas no celular não vêm para a TV."))
                }
            }
            items(tracks, key = { it.id }) { tr ->
                TvPoster(tr.artworkURL, tr.title, tr.artist, m.gridCover, song = tr, playing = cur == tr.id, onClick = {
                    if (tab == LibTab.LIKES || tab == LibTab.RECENTS) nav.playSingle(tr, tracks, ctxTitle)
                    else nav.play(tr, tracks, ctxTitle)
                })
            }
        }
    }
}

// ============================================================================================
//  Rádios ao vivo
// ============================================================================================

@Composable
internal fun TvRadioPage(nav: TvNav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val m = LocalTvMetrics.current
    LaunchedEffect(Unit) { RadioFavoritesStore.ensureLoaded(ctx) }
    val favorites = RadioFavoritesStore.favorites
    val countries = RadioBrowserService.countries
    var country by remember {
        val cc = RegionService.current.uppercase()
        mutableStateOf(if (countries.any { it.id == cc }) cc else "BR")
    }
    var genre by remember { mutableStateOf("") }
    var favOnly by remember { mutableStateOf(false) }
    var stations by remember { mutableStateOf<List<RadioStation>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val focus = rememberInitialFocus()

    LaunchedEffect(country, genre, favOnly) {
        if (favOnly) { stations = favorites.toList(); loading = false; return@LaunchedEffect }
        loading = true
        guarded { stations = RadioBrowserService.stations(country, genre, "", 60).distinctBy { it.id } }
        loading = false
    }
    val cur = AudioPlayer.currentTrack
    val shown = if (favOnly) favorites.toList() else stations
    val playingStation = cur?.takeIf { it.sourceService == "Radio" }?.let { t -> shown.firstOrNull { "radio_" + it.id == t.id } }

    LazyVerticalGrid(
        GridCells.Fixed(5),
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(TvDims.gridGap),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "head") {
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvPageHeader(L("Rádios ao vivo"), L("Emissoras do mundo inteiro, sem anúncios do app"), Modifier.weight(1f), icon = "dot.radiowaves.left.and.right")
                    if (playingStation != null) {
                        val isFav = RadioFavoritesStore.isFavorite(playingStation)
                        TvButton(if (isFav) L("Remover das favoritas") else L("Favoritar rádio"), icon = "heart.fill") { RadioFavoritesStore.toggle(ctx, playingStation) }
                    }
                }
                TvChipRow(listOf(null) + countries, key = { it?.id ?: "fav" }) { c ->
                    if (c == null) {
                        if (favorites.isNotEmpty()) TvChip(L("Favoritas"), favOnly, icon = "heart.fill", focusRequester = focus) { favOnly = !favOnly }
                    } else {
                        TvChip("${c.flag} ${L(c.name)}", !favOnly && country == c.id, focusRequester = if (favorites.isEmpty() && c == countries.first()) focus else null) {
                            favOnly = false; country = c.id; genre = ""
                        }
                    }
                }
                if (!favOnly) {
                    val genres = remember(country) { RadioBrowserService.baseGenres(country).distinctBy { it.id } }
                    TvChipRow(genres, key = { it.id.ifEmpty { "all" } }) { g -> TvChip(L(g.label), genre == g.id) { genre = g.id } }
                }
            }
        }
        if (loading && shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "load") { TvLoading(L("Sintonizando…")) }
        else if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "none") {
            TvEmpty("dot.radiowaves.left.and.right", L("Nenhuma rádio encontrada"), L("Tente outro país ou gênero."))
        }
        items(shown, key = { it.id }) { st ->
            TvPoster(st.favicon, st.name, st.displaySubtitle, m.gridCover, playing = cur?.id == "radio_" + st.id, onClick = {
                scope.launch { RadioBrowserService.registerClick(st.id) }
                nav.play(st.asTrack(), shown.map { it.asTrack() }, "Rádio · ${st.country.ifEmpty { L("Ao vivo") }}")
            })
        }
    }
}

// ============================================================================================
//  Ajustes
// ============================================================================================

@Composable
private fun SettingsCard(title: String, icon: String, content: @Composable ColumnScope.() -> Unit) {
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val shape = RoundedCornerShape(21.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.verticalGradient(listOf(tv.cardTop, tv.cardBottom)))
            .border(
                1.dp,
                if (tv.isDark) Brush.verticalGradient(listOf(Color.White.copy(0.14f), Color.White.copy(0.04f)))
                else Brush.verticalGradient(listOf(tv.divider, tv.divider)),
                shape,
            )
            .padding(horizontal = 22.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(34.dp).background(
                    if (tv.isDark) acc.glow.copy(0.12f) else tv.ink.copy(0.08f),
                    RoundedCornerShape(10.dp),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(sf(icon), null, tint = tv.accentInkLight ?: acc.a, modifier = Modifier.size(20.dp))
            }
            TvText(title, 22f, FontWeight.SemiBold, tv.ink, Modifier.weight(1f))
        }
        content()
    }
}

@Composable
internal fun TvSettingsPage(nav: TvNav) {
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val ctx = LocalContext.current
    val focus = rememberInitialFocus()
    val device = remember { ctx.getSharedPreferences("lume_link_tv", android.content.Context.MODE_PRIVATE).getString("device", null) }
    val user = LibraryStore.userName.trim()
    val paired = remember { LumeLink.isTvPaired(ctx) }
    val (badge, prism) = rememberAccessBadge()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "head") { TvPageHeader(L("Ajustes"), L("Aparência, conta, som e jeito de tocar"), icon = "gearshape.fill") }

        item(key = "appearance") {
            SettingsCard(L("Aparência"), if (tv.isDark) "moon.fill" else "sun.max.fill") {
                TvText(
                    L("Escolha modo claro ou escuro para a TV. Capas, animações e Palcos mantêm suas cores."),
                    17f, FontWeight.Normal, tv.inkMuted, Modifier.fillMaxWidth(), maxLines = 2,
                )
                val modes = listOf(
                    Triple("light", L("Claro"), "sun.max.fill"),
                    Triple("dark", L("Escuro"), "moon.fill"),
                    Triple("auto", L("Automático"), "circle.lefthalf.filled"),
                )
                TvChipRow(modes, key = { it.first }) { (code, label, ic) ->
                    TvChip(label, AppModel.tvAppearance == code, icon = ic, focusRequester = if (code == "light") focus else null) {
                        AppModel.setTvAppearance(ctx, code)
                    }
                }
            }
        }

        item(key = "updates") {
            SettingsCard(L("Atualizações"), "arrow.clockwise") {
                TvUpdateButton()
            }
        }
        item(key = "locale") {
            SettingsCard(L("País da música"), "globe.americas.fill") {
                val cc = RegionService.current
                val name = if (cc == "world") L("Global") else RegionService.countryName(cc)
                TvButton(L("País da música") + " · " + name, Modifier.fillMaxWidth()) { nav.openDetail(TvDetail.Picker(false)) }
                val lang = Lang.languages.firstOrNull { it.code == Lang.resolved }?.name ?: Lang.resolved
                TvButton(L("Idioma") + " · " + lang, Modifier.fillMaxWidth()) { nav.openDetail(TvDetail.Picker(true)) }
            }
        }
        item(key = "account") {
            SettingsCard(L("Conta e acesso"), "person.fill") {
                Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(acc.pill), contentAlignment = Alignment.Center) {
                        TvText(user.ifEmpty { "L" }.take(1).uppercase(), 24f, FontWeight.ExtraBold, Theme.onPrism, align = TextAlign.Center)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        TvText(user.ifEmpty { L("Lume Music TV") }, 22f, FontWeight.Bold, tv.ink, Modifier.fillMaxWidth())
                        TvBadge(badge, prism)
                    }
                    TvButton(L("Trocar vínculo (QR)"), icon = "qrcode", primary = true, onClick = nav.pair)
                }
                if(paired) TvText(com.adriano.lumemusic.link.CloudLibrary.status,17f,FontWeight.Medium,tv.inkMuted,Modifier.fillMaxWidth())
                TvText(
                    if (paired && device != null) L("Celular pareado: {0}", device) else if (paired) L("Celular pareado") else L("Nenhum celular pareado ainda"),
                    18f, FontWeight.Medium, tv.inkMuted, Modifier.fillMaxWidth(),
                )
                var confirm by remember { mutableStateOf(false) }
                val cancelFocus = remember { FocusRequester() }
                LaunchedEffect(confirm) { if (confirm) { delay(100); try { cancelFocus.requestFocus() } catch (_: Throwable) {} } }
                if (!confirm) {
                    Row { TvButton(L("Desconectar esta TV"), icon = "xmark") { confirm = true } }
                } else {
                    TvText(L("Desconectar esta TV? O acesso e a conta saem daqui e você volta ao QR."), 18f, FontWeight.SemiBold, tv.statusWarn, Modifier.fillMaxWidth(), maxLines = 2)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvButton(L("Cancelar"), focusRequester = cancelFocus) { confirm = false }
                        TvButton(L("Sim, desconectar"), icon = "xmark", primary = true, onClick = nav.disconnect)
                    }
                }
            }
        }

        item(key = "sound") {
            SettingsCard(L("Som"), "slider.vertical.3") {
                TvText(L("Perfil de som"), 18f, FontWeight.SemiBold, tv.inkMuted, Modifier.fillMaxWidth())
                TvChipRow(SoundProfile.entries.filter { it != SoundProfile.CUSTOM || LibraryStore.soundProfile == SoundProfile.CUSTOM }, key = { it.name }) { p ->
                    TvChip(L(p.raw), LibraryStore.soundProfile == p) { AudioPlayer.applySoundProfile(p) }
                }
                TvText(L(LibraryStore.soundProfile.subtitle), 17f, FontWeight.Normal, tv.inkSubtle, Modifier.fillMaxWidth())
                TvText(L("Transição entre músicas"), 18f, FontWeight.SemiBold, tv.inkMuted, Modifier.fillMaxWidth())
                val options = listOf(0.0 to L("Desligada"), -1.0 to L("Inteligente"), 3.0 to "3 s", 6.0 to "6 s", 9.0 to "9 s")
                TvChipRow(options, key = { it.first.toString() }) { (v, label) ->
                    TvChip(label, LibraryStore.crossfadeSeconds == v) {
                        LibraryStore.crossfadeSeconds = v
                        AudioPlayer.refreshAudioPrefs()
                    }
                }
                TvText(L("Ajustes inteligentes"), 18f, FontWeight.SemiBold, tv.inkMuted, Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvChip(
                        L("Pular silêncio"),
                        com.adriano.lumemusic.audio.AudioPrefs.skipSilence,
                        icon = "forward.end.alt",
                    ) { AudioPlayer.setSkipSilence(!com.adriano.lumemusic.audio.AudioPrefs.skipSilence) }
                    TvChip(
                        L("Volume igual"),
                        com.adriano.lumemusic.audio.AudioPrefs.normalize,
                        icon = "waveform",
                    ) { AudioPlayer.setNormalizeVolume(!com.adriano.lumemusic.audio.AudioPrefs.normalize) }
                }
            }
        }

        item(key = "player") {
            SettingsCard(L("Tocando agora"), "compactdisc") {
                TvText(L("Estilo padrão do palco"), 18f, FontWeight.SemiBold, tv.inkMuted, Modifier.fillMaxWidth())
                TvChipRow(LibraryStore.stages.toList(), key = { it.first.toString() }) { (mode,label) ->
                    TvChip(L(label), (LibraryStore.stage?.mode ?: 13) == mode) { LibraryStore.selectStage(mode) }
                }
                TvText(L("Letras"), 18f, FontWeight.SemiBold, tv.inkMuted, Modifier.fillMaxWidth())
                TvChipRow(listOf(true, false), key = { it.toString() }) { on ->
                    TvChip(if (on) L("Traduzir sozinho") else L("Só o original"), LibraryStore.autoTranslateLyrics == on, icon = "translate") { LibraryStore.autoTranslateLyrics = on }
                }
            }
        }

        item(key = "about") {
            SettingsCard(L("Sobre"), "info.circle") {
                TvText("Lume Music TV · ${BuildConfig.VERSION_NAME}", 20f, FontWeight.Bold, tv.ink, Modifier.fillMaxWidth())
                TvText(Theme.credit, 17f, FontWeight.Normal, tv.inkSubtle, Modifier.fillMaxWidth())
                if (nav.exitTv != null) {
                    Row(Modifier.padding(top = 4.dp)) { TvButton(L("Voltar ao modo celular"), icon = "chevron.left", onClick = nav.exitTv) }
                }
            }
        }
    }
}

// ============================================================================================
//  Tocando agora (tela cheia)
// ============================================================================================

@Composable
internal fun TvNowPlayingScreen(
    nav: TvNav,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    initialPalcos: Boolean = false,
    onPalcosConsumed: () -> Unit = {},
) {
    val tr = AudioPlayer.currentTrack
    if (tr == null) {
        val f = rememberInitialFocus()
        Box(Modifier.fillMaxSize().padding(horizontal = TvDims.overscanH, vertical = TvDims.overscanV), contentAlignment = Alignment.Center) {
            TvEmpty("compactdisc", L("Nada tocando"), L("Escolha uma música para começar."), buttonLabel = L("Voltar"), focusRequester = f, onButton = onBack)
        }
        return
    }
    // Native modes should not pay for a WebView launch or display a different
    // cover while it loads. The Palcos button still opens the full Studio.
    val choice = LibraryStore.stage
    val route = tvPlayerRoute(choice?.mode)
    var studio by remember(choice) { mutableStateOf(initialPalcos || route == TvPlayerRoute.STUDIO) }
    var openScenes by remember(choice) { mutableStateOf(initialPalcos) }
    var classic by remember(choice) { mutableStateOf(route == TvPlayerRoute.NATIVE) }
    LaunchedEffect(initialPalcos) {
        if (initialPalcos) {
            studio = true
            openScenes = true
            classic = false
            onPalcosConsumed()
        }
    }
    if (studio) {
        StudioPlayer(true, {
            if (route == TvPlayerRoute.STUDIO) onBack()
            else { studio = false; openScenes = false; classic = route == TvPlayerRoute.NATIVE }
        }, { studio = false; openScenes = false; classic = true }, openScenes = openScenes)
        return
    }
    if (!classic) {
        TvAlbumPlayer(tr, nav, onBack, onOpenArtist, { showScenes -> openScenes = showScenes; studio = true }, { classic = true })
        return
    }
    BackHandler { if (route != TvPlayerRoute.ALBUM) onBack() else classic = false }
    val art = AudioPlayer.currentArtwork.ifBlank { tr.artworkURL }
    var stage by remember(choice,tr.id) { mutableStateOf(choice?.classic() ?: AppModel.playerStyle) }
    var showQueue by remember { mutableStateOf(false) }
    var queueSeen by remember { mutableStateOf(false) }
    val playFocus = rememberInitialFocus()
    val queueFocus = remember { FocusRequester() }
    val fav = tr.id in LibraryStore.favoriteIds
    val isRadio = tr.sourceService == "Radio"
    LaunchedEffect(showQueue) {
        if (showQueue) queueSeen = true
        else if (queueSeen) { delay(140); try { queueFocus.requestFocus() } catch (_: Throwable) {} }
    }

    val tv = LocalTvPalette.current
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tv.bgTop, tv.bg))).padding(horizontal = TvDims.overscanH, vertical = TvDims.overscanV)) {
        Row(
            Modifier.fillMaxSize().focusProperties { canFocus = !showQueue },
            horizontalArrangement = Arrangement.spacedBy(36.dp),
        ) {
            // Palco: ocupa a altura toda da tela (sem os botões do celular, que o controle remoto não alcança)
            Column(Modifier.weight(0.96f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                    CompositionLocalProvider(LocalStageChrome provides false) {
                        Crossfade(stage, animationSpec = tween(260), label = "tvStage") { s ->
                            PlayerStages.forTab(s).Content(tr, art, Modifier.fillMaxSize())
                        }
                    }
                }
                // Letra / A seguir embaixo do palco: aproveita o espaço que sobra no vinil e na fita
                TvLyricsPane(tr, Modifier.fillMaxWidth().height(112.dp).padding(horizontal = 8.dp))
            }

            Column(Modifier.weight(1.04f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(tv.ink.copy(0.10f)).padding(horizontal = 12.dp, vertical = 4.dp)) {
                        TvText(L("TOCANDO AGORA"), 13f, FontWeight.ExtraBold, tv.inkMuted, letterSpacing = WIDE)
                    }
                    TvText(AudioPlayer.contextLabel().ifBlank { "Lume Music" }.uppercase(), 15f, FontWeight.Bold, Theme.accent, Modifier.weight(1f), letterSpacing = WIDE)
                }
                TvText(tr.title, 42f, FontWeight.ExtraBold, tv.ink, Modifier.fillMaxWidth(), maxLines = 2)
                if (isRadio) {
                    TvText(tr.artist.ifBlank { L("Rádio ao vivo") }, 24f, FontWeight.Medium, tv.inkMuted, Modifier.fillMaxWidth())
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val st = rememberTvFocusState()
                        val shape = RoundedCornerShape(50)
                        Row(
                            Modifier
                                .height(40.dp)
                                .tvFocusable(shape, st, null) { onOpenArtist(LibraryStore.mainArtist(tr.artist)) }
                                .clip(shape)
                                .background(tv.ink.copy(0.08f))
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TvText(tr.artist.ifBlank { " " }, 22f, FontWeight.SemiBold, tv.ink, Modifier.widthIn(max = 300.dp))
                            Icon(sf("chevron.right"), null, tint = tv.inkSubtle, modifier = Modifier.size(16.dp))
                        }
                        if (tr.album.isNotBlank() && tr.album != tr.title) TvText(tr.album, 17f, FontWeight.Medium, tv.inkSubtle, Modifier.weight(1f))
                    }
                }
                TvProgress()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    TvControl("shuffle", L("Aleatório"), active = AudioPlayer.shuffleEnabled) { AudioPlayer.shuffleEnabled = !AudioPlayer.shuffleEnabled }
                    TvControl("backward.fill", L("Anterior")) { AudioPlayer.previousTrack() }
                    TvControl(if (AudioPlayer.isPlaying) "pause.fill" else "play.fill", if (AudioPlayer.isPlaying) L("Pausar") else L("Tocar"), primary = true, focusRequester = playFocus) { AudioPlayer.togglePlayPause() }
                    TvControl("forward.fill", L("Próxima")) { AudioPlayer.nextTrack() }
                    TvControl(if (AudioPlayer.repeatMode == RepeatMode.ONE) "repeat.1" else "repeat", L("Repetir"), active = AudioPlayer.repeatMode != RepeatMode.OFF) { AudioPlayer.repeatMode = AudioPlayer.repeatMode.next }
                    TvControl("heart.fill", if (fav) L("Curtida") else L("Curtir"), active = fav) { LibraryStore.toggleFavorite(tr) }
                    TvControl("list.bullet", L("Fila"), focusRequester = queueFocus) { showQueue = true }
                }
                Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (t in listOf(PlayerSurfaceTab.ARTWORK, PlayerSurfaceTab.VINYL, PlayerSurfaceTab.CASSETTE)) {
                        TvChip(L(t.raw), stage == t) { stage = t; AppModel.playerStyle = t }
                    }
                    TvChip(L("Palcos"), false, icon = "sparkles") { classic = false; openScenes = true; studio = true }
                }

            }
        }

        AnimatedVisibility(
            visible = showQueue,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(tween(260)) { it / 2 } + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(200)) { it / 2 } + fadeOut(tween(160)),
        ) {
            TvQueuePanel(onClose = { showQueue = false })
        }
    }
}

/** Botão do player da TV: círculo + nome embaixo (sempre visível), para ninguém precisar adivinhar o ícone. */
@Composable
private fun TvControl(
    icon: String,
    label: String,
    primary: Boolean = false,
    active: Boolean = false,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val st = rememberTvFocusState()
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val size = if (primary) 64.dp else 50.dp
    val primaryBg = tv.primaryBgLight ?: acc.pill
    Column(Modifier.width(if (primary) 74.dp else 58.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.height(64.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(size)
                    .tvFocusable(CircleShape, st, focusRequester, onClick)
                    .clip(CircleShape)
                    .background(
                        when {
                            primary -> primaryBg
                            st.focused -> if (tv.isDark) Brush.linearGradient(listOf(Color.White, Color.White)) else primaryBg
                            else -> Brush.linearGradient(listOf(tv.ink.copy(0.10f), tv.ink.copy(0.10f)))
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val tint = when {
                    primary -> tv.onPrimary
                    st.focused -> if (tv.isDark) Color(0xFF111114) else Color.White
                    active -> tv.accentInkLight ?: acc.glow
                    else -> tv.ink
                }
                Icon(sf(icon), label, tint = tint, modifier = Modifier.size(if (primary) 32.dp else 24.dp))
            }
        }
        TvText(
            label, 13f, if (st.focused) FontWeight.Bold else FontWeight.Medium,
            if (st.focused) tv.ink else if (active) (tv.accentInkLight ?: acc.glow) else tv.inkSubtle,
            align = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun TvProgress() {
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val st = rememberTvFocusState()
    val dur = PlaybackClock.duration
    val cur = PlaybackClock.currentTime
    val frac = if (dur > 0) (cur / dur).toFloat().coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .tvFocusVisual(RoundedCornerShape(12.dp), st)
                .onFocusChanged { st.focused = it.isFocused }
                .onKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && (ev.key == Key.DirectionLeft || ev.key == Key.DirectionRight)) {
                        // ◀ ▶ na barra: volta/avança 10 s
                        if (PlaybackClock.duration > 0) {
                            val d = if (ev.key == Key.DirectionLeft) -10.0 else 10.0
                            AudioPlayer.seek((PlaybackClock.currentTime + d).coerceIn(0.0, PlaybackClock.duration))
                        }
                        true
                    } else false
                }
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(tv.ink.copy(0.16f))) {
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(CircleShape).background(tv.primaryBgLight ?: acc.pill))
            }
        }
        Row(Modifier.fillMaxWidth().height(22.dp)) {
            TvText(Theme.formatTime(cur), 16f, FontWeight.Medium, tv.inkSubtle, Modifier.weight(1f))
            TvText("-" + Theme.formatTime(maxOf(0.0, dur - cur)), 16f, FontWeight.Medium, tv.inkSubtle, Modifier.weight(1f), align = TextAlign.End)
        }
    }
}

/** Letra sincronizada (3 linhas: anterior, atual, próxima) ou, sem letra, "A seguir" da fila. */
@Composable
private fun TvLyricsPane(tr: Track, modifier: Modifier) {
    val tv = LocalTvPalette.current
    val bundle = AudioPlayer.lyrics
    if (bundle == null || bundle.lines.isEmpty()) { TvNextUp(modifier); return }
    val lines = bundle.lines
    val offset = LibraryStore.lyricsOffset(tr.id)
    val active by remember(bundle, offset) {
        derivedStateOf {
            if (!bundle.synced) -1 else {
                val t = PlaybackClock.currentTime + 0.25 + offset
                var idx = -1
                for (i in lines.indices) { if (lines[i].time <= t) idx = i else break }
                idx
            }
        }
    }
    Box(modifier.clipToBounds()) {
        Crossfade(active, animationSpec = tween(320), label = "tvLyrics") { a ->
            val c = a.coerceAtLeast(0)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in (c - 1)..(c + 1)) {
                    val l = lines.getOrNull(i) ?: continue
                    val isCur = bundle.synced && i == a
                    TvText(
                        l.text.ifBlank { "♪" }, if (isCur) 26f else 20f, if (isCur) FontWeight.ExtraBold else FontWeight.SemiBold,
                        if (isCur) tv.ink else tv.inkMuted,
                        Modifier.fillMaxWidth().background(if (isCur) tv.ink.copy(0.075f) else Color.Transparent, RoundedCornerShape(10.dp)).padding(horizontal = 9.dp),
                        maxLines = if (isCur) 2 else 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun TvNextUp(modifier: Modifier) {
    val tv = LocalTvPalette.current
    val next = AudioPlayer.queue.drop(AudioPlayer.currentIndex + 1).take(2)
    Column(modifier.clipToBounds(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (next.isNotEmpty()) {
            TvText(L("A SEGUIR"), 15f, FontWeight.Bold, tv.inkSubtle, Modifier.fillMaxWidth(), letterSpacing = WIDE)
            for (t in next) {
                Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ArtworkImage(t.artworkURL, Modifier.size(38.dp), 8.dp, sizePx = 114)
                    Column(Modifier.weight(1f)) {
                        TvText(t.title, 18f, FontWeight.SemiBold, tv.ink, Modifier.fillMaxWidth())
                        TvText(t.artist.ifBlank { " " }, 14f, FontWeight.Normal, tv.inkSubtle, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** Fila de reprodução: painel à direita, fundo opaco com sombra; foco começa na faixa atual; Voltar fecha. */
@Composable
internal fun TvQueuePanel(onClose: () -> Unit) {
    val tv = LocalTvPalette.current
    val queue = AudioPlayer.queue
    val cur = AudioPlayer.currentIndex
    val state = rememberLazyListState()
    val fr = remember { FocusRequester() }
    BackHandler { onClose() }
    LaunchedEffect(Unit) {
        state.scrollToItem((cur - 2).coerceAtLeast(0))
        delay(160)
        try { fr.requestFocus() } catch (_: Throwable) {}
    }
    val shape = RoundedCornerShape(26.dp)
    Column(
        Modifier
            .fillMaxHeight()
            .width(372.dp)
            .shadow(30.dp, shape)
            .clip(shape)
            .background(tv.surface)
            .border(1.dp, tv.divider, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            TvText(L("Fila"), 28f, FontWeight.ExtraBold, tv.ink, Modifier.weight(1f))
            TvText(L("{0} músicas", queue.size), 16f, FontWeight.Medium, tv.inkSubtle)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = state, contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(queue, key = { i, _ -> "q$i" }) { i, t ->
                TvTrackRow(t, onClick = { AudioPlayer.jumpToQueueIndex(i) }, index = i + 1, playing = i == cur, showDuration = false, focusRequester = if (i == cur) fr else null)
            }
        }
    }
}

@Composable
internal fun TvChartPage(code: String, nav: TvNav) {
    val place = ChartPlace.forCountry(code)
    val (tracks, loading) = rememberTracks(code, interval = ChartsService.FRESH_FOR_MS) {
        ChartsService.load(place)?.songs.orEmpty()
    }
    val title = if (place.isGlobal) L("Top 50 Global") else L("Top 50 · {0}", RegionService.countryName(code))
    val list = tracks.filterNot { MusicStyle.hidden(it) }
    TvTrackListPage(title, L("{0} músicas", list.size), "", "globe.americas.fill",
        hex(place.hexA) to hex(place.hexB), list, loading, title, nav, L("Parada indisponível"))
}

@Composable
internal fun TvLocalePicker(language: Boolean, nav: TvNav) {
    val selected = if (language) Lang.preference else RegionService.manual ?: "auto"
    val choices = remember(language, Lang.resolved) {
        listOf("auto" to L("Automático")) + if (language) Lang.languages.map { it.code to it.name }
        else listOf("world" to L("Global")) + RegionService.allCountries()
    }
    val focus = rememberInitialFocus()
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { TvPageHeader(if (language) L("Idioma") else L("País da música"), L("Ajustes"), icon = "globe.americas.fill") }
        itemsIndexed(choices, key = { _, item -> item.first }) { i, (code, label) ->
            TvButton(label, Modifier.fillMaxWidth(), primary = selected == code, focusRequester = if (i == 0) focus else null) {
                if (language) Lang.set(code) else RegionService.chooseManual(code)
                nav.goSection(TvSection.SETTINGS)
            }
        }
    }
}
