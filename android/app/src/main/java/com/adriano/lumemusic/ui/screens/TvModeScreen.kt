@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.ui.songRemote

import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.key
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.access.AccessState
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.DNADiscoveryItem
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.LocalGenres
import com.adriano.lumemusic.data.LumeDNAEngine
import com.adriano.lumemusic.data.MoodCategory
import com.adriano.lumemusic.data.MusicGenre
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.RegionService
import com.adriano.lumemusic.engine.guarded
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.link.LumeLink
import com.adriano.lumemusic.link.LumeLinkPayload
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.HomeStore
import com.adriano.lumemusic.ui.QrMatrix
import com.adriano.lumemusic.ui.theme.ArtworkPalette
import androidx.compose.foundation.isSystemInDarkTheme
import com.adriano.lumemusic.ui.theme.LocalDark
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.hex
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private enum class TvMode { PAIR, SHELL, NOW_PLAYING }

// O cálculo das prateleiras pode levar mais de um quadro. Mantenha as mesmas consultas
// em uma fila de trabalho e devolva só o resultado à interface, sem bloquear o controle.
private val tvDiscoveryDispatcher = Dispatchers.Default.limitedParallelism(1)

/** Cache leve entre visitas ao Início (a fileira "Feito para você" não recarrega a cada volta). */
private object TvCache {
    var dna: List<Track> = emptyList()
}

/**
 * Lume Music TV — interface de 10 pés para Fire TV Stick / Android TV, 100% navegável pelo D-pad.
 * Trilho lateral que expande no foco, início com herói + fileiras, Explorar, Buscar, Biblioteca, Rádios,
 * Tocando agora em tela cheia, Ajustes e pareamento por QR com o Lume Link.
 */
@Composable
fun TvRootScreen(onExitTvMode: (() -> Unit)? = null) {
    val dark = resolveTvDark(AppModel.tvAppearance, isSystemInDarkTheme())
    val palette = if (dark) TvPalette.Dark else TvPalette.Light
    CompositionLocalProvider(LocalDark provides dark, LocalTvPalette provides palette) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val metrics = remember(maxWidth) { tvMetrics(maxWidth) }
            val edge = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.toPx() }
            val scroll = remember(edge) { TvFocusScroll(edge) }
            val hasArt = AudioPlayer.currentArtwork.isNotBlank() || !AudioPlayer.currentTrack?.artworkURL.isNullOrBlank()
            val pal = if (hasArt) AudioPlayer.palette else ArtworkPalette.Fallback
            val accent = remember(pal) { TvAccent.from(pal) }
            CompositionLocalProvider(
                LocalTvAccent provides accent,
                LocalTvMetrics provides metrics,
                LocalBringIntoViewSpec provides scroll,
            ) { TvRootContent(onExitTvMode) }
        }
    }
}

@Composable
private fun TvRootContent(onExitTvMode: (() -> Unit)?) {
    val ctx = LocalContext.current
    val allowed0 = remember { LumeLink.tvAccessValid(ctx) }
    var mode by remember { mutableStateOf(if (allowed0) TvMode.SHELL else TvMode.PAIR) }
    var pairFirst by remember { mutableStateOf(!allowed0) }
    var section by remember { mutableStateOf(TvSection.HOME) }
    var detail by remember { mutableStateOf<TvDetail?>(null) }
    val search = remember(section, mode == TvMode.PAIR) { TvSearchState() }
    var launchPalcos by remember { mutableStateOf(false) }

    val nav = remember(onExitTvMode) {
        TvNav(
            openNowPlaying = {
                if (AudioPlayer.currentTrack != null) { launchPalcos = false; mode = TvMode.NOW_PLAYING }
                else AppModel.showToast(L("Escolha uma música para começar"))
            },
            openDetail = { detail = it },
            goSection = { section = it; detail = null },
            pair = { pairFirst = false; mode = TvMode.PAIR },
            disconnect = {
                if (AudioPlayer.isPlaying) AudioPlayer.togglePlayPause()
                LumeLink.disconnectTv(ctx)
                section = TvSection.HOME; detail = null
                pairFirst = true; mode = TvMode.PAIR
            },
            exitTv = onExitTvMode,
            openPalcos = {
                if (AudioPlayer.currentTrack != null) { launchPalcos = true; mode = TvMode.NOW_PLAYING }
                else AppModel.showToast(L("Escolha uma música para começar"))
            },
        )
    }
    // Músicas que começam sozinhas (mixes do momento) levam para o Tocando agora quando a primeira faixa chega.
    val pendingNp = remember { mutableStateOf(false) }
    val curId = AudioPlayer.currentTrack?.id
    LaunchedEffect(curId) {
        if (pendingNp.value && curId != null) { pendingNp.value = false; mode = TvMode.NOW_PLAYING }
    }

    // Portão: se o acesso deixar de valer (ex.: token de teste vencido), volta para o pareamento.
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            if (mode != TvMode.PAIR && !LumeLink.tvAccessValid(ctx)) {
                if (AudioPlayer.isPlaying) AudioPlayer.togglePlayPause()
                pairFirst = true; mode = TvMode.PAIR
            }
        }
    }

    BackHandler(enabled = mode == TvMode.SHELL && (detail != null || section != TvSection.HOME)) {
        if (detail != null) detail = null else section = TvSection.HOME
    }
    BackHandler(enabled = mode == TvMode.NOW_PLAYING) { mode = TvMode.SHELL }
    BackHandler(enabled = mode == TvMode.PAIR && !pairFirst) { mode = TvMode.SHELL }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent { if (mode == TvMode.PAIR && pairFirst) false else handleMediaKey(it) }) {
        if (mode != TvMode.NOW_PLAYING) TvAurora()
        // Dispose the previous surface immediately, including any Radar work.
        when (mode) {
                TvMode.PAIR -> TvPairScreen(
                    first = pairFirst,
                    onPaired = { p ->
                        pairFirst = false
                        section = TvSection.HOME
                        detail = null
                        mode = TvMode.SHELL
                        if (p.sourceDevice.isNotBlank()) ctx.getSharedPreferences("lume_link_tv", android.content.Context.MODE_PRIVATE).edit().putString("device", p.sourceDevice).apply()
                        val nm = p.userName.trim().substringBefore(" ")
                        val lifetime = p.access.isLifetime || Access.service.lifetimeCode() != null
                        AppModel.showToast(
                            when {
                                nm.isNotEmpty() && lifetime -> L("Bem-vindo, {0} · Vitalício ativo", nm)
                                nm.isNotEmpty() -> L("Bem-vindo, {0}", nm)
                                lifetime -> L("Bem-vindo · Vitalício ativo")
                                else -> L("Conta conectada")
                            },
                        )
                    },
                    onClose = { mode = TvMode.SHELL },
                )
                TvMode.SHELL -> TvShell(section, detail, nav, pendingNp, search,
                    onSection = { section = it; detail = null })
                TvMode.NOW_PLAYING -> TvNowPlayingScreen(
                    nav = nav,
                    onBack = { launchPalcos = false; mode = TvMode.SHELL },
                    onOpenArtist = { name -> launchPalcos = false; mode = TvMode.SHELL; detail = TvDetail.Artist(name, null) },
                    initialPalcos = launchPalcos,
                    onPalcosConsumed = { launchPalcos = false },
                )
        }
        com.adriano.lumemusic.ui.TvSongActions()
        TvToastHost(Modifier.align(Alignment.BottomCenter))
        TvUpdateDialog()
    }
}

/** Teclas de mídia do controle: tocar/pausar, próxima, anterior, avançar/voltar 10 s. */
private fun handleMediaKey(ev: KeyEvent): Boolean {
    val k = ev.key
    val media = k == Key.MediaPlayPause || k == Key.MediaPlay || k == Key.MediaPause || k == Key.MediaStop ||
        k == Key.MediaNext || k == Key.MediaPrevious || k == Key.MediaFastForward || k == Key.MediaRewind
    if (!media) return false
    if (ev.type == KeyEventType.KeyDown && AudioPlayer.currentTrack != null) {
        when (k) {
            Key.MediaPlayPause -> AudioPlayer.togglePlayPause()
            Key.MediaPlay -> if (!AudioPlayer.isPlaying) AudioPlayer.togglePlayPause()
            Key.MediaPause, Key.MediaStop -> if (AudioPlayer.isPlaying) AudioPlayer.togglePlayPause()
            Key.MediaNext -> AudioPlayer.nextTrack()
            Key.MediaPrevious -> AudioPlayer.previousTrack()
            Key.MediaFastForward -> AudioPlayer.seek(PlaybackClock.currentTime + 10.0)
            Key.MediaRewind -> AudioPlayer.seek((PlaybackClock.currentTime - 10.0).coerceAtLeast(0.0))
        }
    }
    return true
}

// ============================================================================================
//  Casca (trilho + páginas)
// ============================================================================================

@Composable
internal fun rememberAccessBadge(): Pair<String, Boolean> {
    val st by Access.service.state.collectAsState()
    return when (val s = st) {
        is AccessState.Active -> when {
            s.info.lifetime -> L("Vitalício") to true
            s.info.trial -> L("Teste grátis") to false
            else -> L("Acesso ativo") to false
        }
        else -> {
            // Na TV o acesso vem do celular pelo pareamento (Lume Link)
            val ctx = LocalContext.current
            val kind = remember(st) { ctx.getSharedPreferences("lume_link_tv", android.content.Context.MODE_PRIVATE).getString("access_kind", null) }
            when (kind) {
                "lifetime", "lifetime_grant" -> L("Vitalício") to true
                "token" -> L("Acesso ativo") to false
                else -> if (s is AccessState.Open) L("Teste grátis") to false else L("Conectar celular") to false
            }
        }
    }
}

@Composable
private fun TvRailScrim(open: androidx.compose.runtime.State<Boolean>) {
    val scrim = LocalTvPalette.current.scrim
    if (open.value) Box(Modifier.fillMaxSize().background(scrim))
}

@Composable
private fun TvShell(
    section: TvSection,
    detail: TvDetail?,
    nav: TvNav,
    pendingNp: androidx.compose.runtime.MutableState<Boolean>,
    search: TvSearchState,
    onSection: (TvSection) -> Unit,
) {
    val (badge, prism) = rememberAccessBadge()
    val contentFocus = remember { FocusRequester() }
    // Keep railOpen in a State object read ONLY by TvRailScrim so opening/closing the rail never recomposes the active page.
    val railOpen = remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        val page = TvPage(section, detail)
        Box(Modifier.fillMaxSize()
            .padding(start = TvDims.railCollapsed + TvDims.gap, end = TvDims.overscanH, top = TvDims.overscanV, bottom = TvDims.overscanV)
            .focusRequester(contentFocus)
            .focusGroup()) {
            when (val d = page.detail) {
                is TvDetail.Chart -> TvChartPage(d.code, nav)
                is TvDetail.Picker -> TvLocalePicker(d.language, nav)
                is TvDetail.Genre -> TvGenrePage(d.genre, nav)
                is TvDetail.Mood -> TvMoodPage(d.mood, nav)
                is TvDetail.Playlist -> TvPlaylistPage(d.id, nav)
                is TvDetail.CatalogPlaylist -> TvCatalogPlaylistPage(d.playlist, nav)
                is TvDetail.Album -> TvAlbumPage(d.album, nav)
                is TvDetail.Artist -> TvArtistPage(d.name, d.deezerId, nav)
                null -> when (page.section) {
                    TvSection.HOME -> TvHomePage(nav, pendingNp)
                    TvSection.FOR_YOU -> TvForYouPage(nav)
                    TvSection.EXPLORE -> TvExplorePage(nav)
                    TvSection.SEARCH -> TvSearchPage(nav, search)
                    TvSection.LIBRARY -> TvLibraryPage(nav)
                    TvSection.RADIO -> TvRadioPage(nav)
                    TvSection.SETTINGS -> TvSettingsPage(nav)
                }
            }
        }
        TvRailScrim(railOpen)
        TvRail(
            current = section,
            badgeText = badge,
            badgePrism = prism,
            onSection = onSection,
            onNowPlaying = nav.openNowPlaying,
            onPair = nav.pair,
            modifier = Modifier.align(Alignment.CenterStart),
            contentFocus = contentFocus,
            onOpenChange = { if (railOpen.value != it) railOpen.value = it },
        )
    }
}

// ============================================================================================
//  Pareamento por QR
// ============================================================================================

@Composable
private fun TvPairScreen(first: Boolean, onPaired: (LumeLinkPayload) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var session by remember { mutableStateOf<LumeLink.TvServerSession?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val paired by rememberUpdatedState(onPaired)
    var denied by remember { mutableStateOf(false) }

    // Inicia o receptor Lume Link em Dispatchers.IO e permite renovação manual/automática sem encerrar outros aparelhos conectados
    LaunchedEffect(refreshTick) {
        denied = false
        val s = withContext(Dispatchers.IO) {
            LumeLink.startTvReceiver(ctx) { payload -> if (LumeLink.payloadHasAccess(payload)) paired(payload) else denied = true }
        }
        session = s
    }
    DisposableEffect(Unit) {
        onDispose { LumeLink.stopTvReceiver() }
    }

    // Atualizador automático de rede/link: se o Wi-Fi reconectar ou o IP mudar, renova o QR automaticamente!
    LaunchedEffect(Unit) {
        while (true) {
            delay(8_000)
            val healthy = withContext(Dispatchers.IO) {
                LumeLink.isTvReceiverHealthy(ctx)
            }
            if (!healthy) {
                refreshTick++
            }
        }
    }
    val focus = rememberInitialFocus()

    // O anel só se movimenta na entrada do QR. A tela parada não mantém um relógio de animação.
    val acc = LocalTvAccent.current
    val sweep = remember(acc) { Brush.sweepGradient(listOf(acc.a, acc.glow, acc.b, Color.White, acc.a)) }
    val spin = remember { Animatable(0f) }
    LaunchedEffect(session?.qrUrl) {
        if (session != null) {
            spin.snapTo(0f)
            spin.animateTo(120f, tween(900))
        }
    }

    Row(
        Modifier.fillMaxSize().padding(horizontal = TvDims.overscanH, vertical = TvDims.overscanV),
        horizontalArrangement = Arrangement.spacedBy(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.clip(RoundedCornerShape(50)).background(acc.pill).padding(horizontal = 16.dp, vertical = 5.dp)) {
                TvText("LUME LINK · TV", 15f, FontWeight.ExtraBold, Theme.onPrism, letterSpacing = androidx.compose.ui.unit.TextUnit(1.2f, androidx.compose.ui.unit.TextUnitType.Sp))
            }
            // Já conectado? Mostra quem está ligado em vez de pedir conexão de novo.
            val linked = remember {
                val p = ctx.getSharedPreferences("lume_link_tv", android.content.Context.MODE_PRIVATE)
                val dev = p.getString("device", null)?.takeIf { it.isNotBlank() }
                val kind = p.getString("access_kind", null)
                if (dev == null && kind == null) null else Pair(dev ?: L("Seu celular"), kind)
            }
            val tv = LocalTvPalette.current
            TvText(if (linked != null && !first) L("Conectar outro aparelho") else if (linked != null) L("Reconecte o celular") else L("Sua música na TV"), 52f, FontWeight.ExtraBold, tv.ink, Modifier.fillMaxWidth())
            if (linked != null && !first) {
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(tv.statusOk.copy(alpha = 0.14f)).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(tv.statusOk))
                    val kindTxt = when (linked.second) { "lifetime", "lifetime_grant" -> " · " + L("Vitalício"); "token" -> " · " + L("Acesso ativo"); else -> "" }
                    TvText(L("Já conectado a") + " " + linked.first + kindTxt, 19f, FontWeight.SemiBold, tv.statusOk)
                }
            }
            val steps = listOf(
                L("Atualize o Lume Music no celular"),
                L("Vá em Ajustes › Conectar TV ou Windows"),
                L("Aponte a câmera para o QR ao lado"),
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                steps.forEachIndexed { i, t ->
                    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(tv.primaryBgLight ?: acc.pill), contentAlignment = Alignment.Center) {
                            TvText("${i + 1}", 20f, FontWeight.ExtraBold, tv.onPrimary, align = TextAlign.Center)
                        }
                        TvText(t, 21f, FontWeight.Medium, tv.ink, Modifier.weight(1f), maxLines = 2)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val noWifi = session?.host == "127.0.0.1"
                val tone = if (denied || noWifi) tv.statusWarn else tv.statusOk
                Box(Modifier.size(12.dp).clip(CircleShape).background(tone))
                TvText(
                    when {
                        denied -> L("Esse celular ainda não tem acesso liberado. Ative o Lume Music nele e leia de novo.")
                        noWifi -> L("Sem Wi-Fi detectado na TV. Conecte à mesma rede do celular — o QR atualiza sozinho.")
                        else -> if (linked != null && !first) L("Pronto para ler outro celular · Os aparelhos já conectados continuam funcionando") else L("Na mesma rede, leia o QR uma vez para ativar a sincronização.")
                    },
                    19f, FontWeight.SemiBold, tone, Modifier.weight(1f), maxLines = 2,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvButton(L("Atualizar QR"), icon = "arrow.clockwise", focusRequester = if (first) focus else null) {
                    refreshTick++
                }
                if (!first) TvButton(L("Voltar"), focusRequester = focus, onClick = onClose)
            }
        }

        // O gradiente se move por trás do cartão branco, sem mexer nos módulos do QR.
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(284.dp).clip(RoundedCornerShape(40.dp)), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = spin.value; scaleX = 1.6f; scaleY = 1.6f }.background(sweep))
                Box(Modifier.size(262.dp).clip(RoundedCornerShape(32.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                    val matrix = remember(session?.qrUrl) { session?.takeUnless { it.host == "127.0.0.1" }?.qrUrl?.let { QrMatrix.build(it) } }
                    if (matrix != null) {
                        Canvas(Modifier.fillMaxSize()) {
                            val rows = matrix.size
                            val cols = matrix.firstOrNull()?.size ?: 1
                            // Keep four clear modules around the code and align all edges to pixels.
                            val cell = minOf(size.width.toInt() / (cols + 8), size.height.toInt() / (rows + 8)).toFloat()
                            val left = ((size.width - cols * cell) / 2).toInt()
                            val top = ((size.height - rows * cell) / 2).toInt()
                            for (y in 0 until rows) for (x in 0 until cols) {
                                if (matrix[y][x]) drawRect(Color.Black, Offset(left + x * cell, top + y * cell), Size(cell, cell))
                            }
                        }
                    }
                }
            }
            session?.let {
                TvText(it.host, 15f, FontWeight.SemiBold, LocalTvPalette.current.inkSubtle, align = TextAlign.Center)
            }
        }
    }
}

// ============================================================================================
//  Início
// ============================================================================================

private fun releaseAlbums(): List<AlbumShowcase> {
    val feed = AppModel.feed
    val regional = if (feed == null) emptyList() else if (HomeStore.homePlace.id == "br") feed.brazilReleases + feed.newReleases else feed.newReleases + feed.brazilReleases
    return (AppModel.artistReleases + regional).distinctBy { it.id }.take(16)
}

@Composable
private fun TvHomePage(nav: TvNav, pendingNp: androidx.compose.runtime.MutableState<Boolean>) {
    LaunchedEffect(Unit) { guarded { HomeStore.start() } }
    val m = LocalTvMetrics.current
    val initial = rememberInitialFocus()

    val recents = remember(LibraryStore.recentIds, LibraryStore.tracksById) { LibraryStore.recentTracks.distinctBy { it.id }.take(16) }
    val favs = remember(LibraryStore.favoriteIds, LibraryStore.tracksById) { LibraryStore.favoriteTracks.distinctBy { it.id }.take(20) }
    val place = HomeStore.homePlace
    val feed = AppModel.feed
    val top = (HomeStore.homeList?.songs ?: (if (place.id == "br") feed?.topBrazil else feed?.topGlobal) ?: emptyList()).distinctBy { it.id }.take(20)
    val albums = remember(AppModel.feed, AppModel.artistReleases, place.id) { releaseAlbums() }

    var dna by remember { mutableStateOf(TvCache.dna) }
    LaunchedEffect(Unit) {
        if (TvCache.dna.isEmpty()) guarded {
            delay(1100)
            val list = withContext(tvDiscoveryDispatcher) {
                val chips = LumeDNAEngine.discoveryFilterChips()
                LumeDNAEngine.discoverForYou(chips.first(), 0, 16).map { it.track }.distinctBy { it.id }
            }
            TvCache.dna = list
            dna = list
        }
    }

    val heroTrack = AudioPlayer.currentTrack ?: recents.firstOrNull()
    val first = LibraryStore.userName.trim().substringBefore(" ")

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "hero") { TvHero(heroTrack, recents, top, nav, initial) }
        val others = recents.filter { it.id != heroTrack?.id }
        if (others.isNotEmpty()) item(key = "recent") {
            TvTrackShelf(L("Continuar ouvindo"), others, nav, m.cover)
        }
        if (favs.isNotEmpty()) item(key = "favs") { TvTrackShelf(L("Suas curtidas"), favs, nav, m.cover) }
        if (dna.isNotEmpty()) item(key = "dna") {
            TvTrackShelf(if (first.isNotEmpty()) L("Feito para {0}", first) else L("Feito para você"), dna, nav, m.cover, subtitle = "Lume DNA")
        }
        if (top.isNotEmpty()) item(key = "top") { TvTrackShelf(L("Top · {0}", L(place.name)), top, nav, m.cover) }
        if (albums.isNotEmpty()) item(key = "releases") {
            TvShelf(L("Lançamentos")) {
                items(albums, key = { it.id }) { a ->
                    TvPoster(a.artworkURL, a.title, a.artist, m.cover, onClick = { nav.openDetail(TvDetail.Album(a)) })
                }
            }
        }
        item(key = "moments") {
            TvShelf(L("Mixes do momento"), L("Trilha certa para cada hora do dia")) {
                val now = MomentMixKind.current()
                items(MomentMixKind.orderedForNow(), key = { it.name }) { kind ->
                    TvMixCard(kind, kind == now, m.cover) {
                        pendingNp.value = true
                        MomentMixLauncher.launch(kind, openPlayer = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun TvTrackShelf(title: String, tracks: List<Track>, nav: TvNav, cover: androidx.compose.ui.unit.Dp, subtitle: String? = null) {
    val cur = AudioPlayer.currentTrack?.id
    TvShelf(title, subtitle) {
        items(tracks, key = { it.id }) { tr ->
            TvPoster(tr.artworkURL, tr.title, tr.artist, cover, song = tr, playing = cur == tr.id, onClick = { nav.playSingle(tr, tracks, title) })
        }
    }
}

/** O cartão de mix e o de gênero compartilham a luz e o recorte. O foco é desenhado fora do recorte. */
@Composable
private fun TvTintedCard(
    modifier: Modifier, icon: String, watermarkSize: Dp, a: Color, b: Color,
    state: TvFocusState, focus: FocusRequester?, onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier
            .tvFocusable(shape, state, focus, onClick)
            .clip(shape)
            .background(Brush.linearGradient(listOf(a, b)))
            .background(Brush.linearGradient(listOf(Color.Black.copy(.48f), Color.Black.copy(.30f), Color.Black.copy(.57f))))
            .tvGlass(shape, fill = 0f, edge = 0.18f),
    ) {
        Icon(
            sf(icon), null, tint = Color.White.copy(0.10f),
            modifier = Modifier.align(Alignment.BottomEnd).size(watermarkSize).graphicsLayer {
                rotationZ = -12f
                translationX = size.width * 0.14f
                translationY = size.height * 0.14f
            },
        )
        content()
    }
}

@Composable
private fun TvCardIcon(icon: String, diameter: Dp) {
    Box(Modifier.size(diameter).tvGlass(CircleShape, fill = 0.16f), contentAlignment = Alignment.Center) {
        Icon(sf(icon), null, tint = Color.White, modifier = Modifier.size(diameter * 0.55f))
    }
}

@Composable
private fun TvMixCard(kind: MomentMixKind, isNow: Boolean, cover: Dp, onClick: () -> Unit) {
    val st = rememberTvFocusState()
    val dim = if (st.focused) 1f else 0.88f
    val dark = Color(0xFF111116)
    val a = lerp(kind.colors[0], dark, 0.55f)
    val b = lerp(kind.colors.getOrElse(1) { kind.colors[0] }, dark, 0.72f)
    TvTintedCard(Modifier.padding(8.dp).size(cover), kind.icon, cover * 0.62f, a, b, st, null, onClick) {
        Column(
            Modifier.fillMaxSize().padding(12.dp).graphicsLayer { alpha = dim },
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TvCardIcon(kind.icon, 34.dp)
                Spacer(Modifier.weight(1f))
                if (isNow) TvBadge(L("AGORA"), false, onDarkSurface = true)
            }
            Column {
                TvText(L(kind.titleKey), 20f, FontWeight.ExtraBold, Color.White, Modifier.fillMaxWidth())
                TvText(L(kind.subtitleKey), 15f, FontWeight.Medium, Color.White.copy(0.8f), Modifier.fillMaxWidth(), maxLines = 2)
            }
        }
    }
}

@Composable
private fun TvHero(track: Track?, recents: List<Track>, top: List<Track>, nav: TvNav, focus: FocusRequester) {
    val cur = AudioPlayer.currentTrack
    val isCur = track != null && cur?.id == track.id
    val playing = isCur && AudioPlayer.isPlaying
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val dark = tv.isDark
    val shape = RoundedCornerShape(32.dp)
    Box(
        Modifier.fillMaxWidth().height(232.dp).clip(shape)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val base = if (dark) {
                    val ink = Color(0xFF0B0C10)
                    Brush.horizontalGradient(listOf(ink, lerp(acc.deep, ink, 0.35f), lerp(acc.glow, acc.deep, 0.68f)))
                } else {
                    Brush.horizontalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF0F6FC), lerp(acc.a, Color(0xFFDCEBF8), 0.78f)))
                }
                val light = Brush.radialGradient(
                    listOf(acc.glow.copy(if (dark) 0.40f else 0.24f), acc.glow.copy(0f)), Offset(w * 0.84f, h * .25f), w * 0.42f,
                )
                val reflection = Brush.radialGradient(
                    listOf(acc.b.copy(if (dark) 0.22f else 0.16f), acc.b.copy(0f)), Offset(w * 0.53f, h), w * 0.34f,
                )
                val curves = Path().apply {
                    for (i in 0..13) {
                        moveTo(0.29f * w, h * (1.02f + i * 0.016f))
                        cubicTo(w * .55f, h * (.90f - i * .05f), w * .51f, h * (-.10f + i * .09f), w * 1.05f, h * (.41f - i * .046f))
                    }
                }
                val line = Stroke(width = 0.95.dp.toPx())
                val curveTint = if (dark) Color.White.copy(0.07f) else tv.ink.copy(0.055f)
                val edgeTint = Brush.horizontalGradient(listOf(if (dark) Color(0x80060709) else Color(0x45FFFFFF), Color.Transparent))
                val sheen = Brush.verticalGradient(0f to Color.White.copy(if (dark) 0.07f else 0.35f), 0.5f to Color.Transparent)
                onDrawBehind {
                    drawRect(base)
                    drawRect(light)
                    drawRect(reflection)
                    drawPath(curves, curveTint, style = line)
                    drawRect(edgeTint)
                    drawRect(sheen)
                }
            }
            .border(1.dp, if (dark) Brush.verticalGradient(listOf(Color.White.copy(0.22f), Color.White.copy(0.05f))) else Brush.verticalGradient(listOf(Color.White, tv.divider)), shape),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal=22.dp,vertical=16.dp),
            horizontalArrangement=Arrangement.spacedBy(14.dp),verticalAlignment=Alignment.CenterVertically) {
        if (track != null) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                TvText(
                    "LUME MUSIC    •    " + (if (playing) L("TOCANDO AGORA") else L("CONTINUAR OUVINDO")), 15f, FontWeight.Bold, tv.accentInkLight ?: acc.a,
                    Modifier.fillMaxWidth(), letterSpacing = androidx.compose.ui.unit.TextUnit(1.2f, androidx.compose.ui.unit.TextUnitType.Sp),
                )
                TvText(track.title, 42f, FontWeight.ExtraBold, tv.ink, Modifier.fillMaxWidth())
                TvText(track.artist.ifBlank { " " }, 22f, FontWeight.Medium, tv.inkMuted, Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvButton(
                        label = if (playing) L("Tocando agora") else if (isCur) L("Continuar") else L("Tocar"),
                        icon = if (playing) "waveform" else "play.fill",
                        primary = true,
                        focusRequester = focus,
                        horizontalPadding = 16.dp,
                    ) {
                        if (isCur) { if (!AudioPlayer.isPlaying) AudioPlayer.togglePlayPause(); nav.openNowPlaying() }
                        else nav.playSingle(track, recents.ifEmpty { listOf(track) }, L("Continuar ouvindo"))
                    }
                    if (recents.size > 1) TvButton(L("Aleatório"), icon = "shuffle", horizontalPadding = 16.dp) { nav.shuffle(recents, L("Continuar ouvindo")) }
                    TvButton(L("Palcos"), icon = "sparkles", horizontalPadding = 16.dp) {
                        if (!isCur) {
                            AudioPlayer.shuffleEnabled = false
                            AudioPlayer.playSingle(track.copy(radioGenre = null), recents.ifEmpty { listOf(track) }, L("Continuar ouvindo"))
                        } else if (!AudioPlayer.isPlaying) {
                            AudioPlayer.togglePlayPause()
                        }
                        nav.openPalcos()
                    }
                }
            }
            Box(Modifier.width(228.dp).height(172.dp)) {
                Spacer(Modifier.size(164.dp).align(Alignment.CenterEnd).drawWithCache {
                    val px = size.minDimension.toInt().coerceIn(64, 352)
                    val bmp = androidx.compose.ui.graphics.ImageBitmap(px, px)
                    val cv = androidx.compose.ui.graphics.Canvas(bmp)
                    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(this, layoutDirection, cv, androidx.compose.ui.geometry.Size(px.toFloat(), px.toFloat())) {
                        val r = px / 2f
                        val c = Offset(r, r)
                        drawCircle(Brush.sweepGradient(listOf(Color(0xFF101017), Color(0xFF514F57), Color(0xFF101014),
                            Color.Black, Color(0xFF343339), Color(0xFF09090F), Color(0xFF403E43), Color(0xFF101017)), center = c), radius = r, center = c)
                        val groove = Stroke(width = (px / 290f).coerceAtLeast(0.75f))
                        for (i in 1..23) drawCircle(Color.White.copy(.11f), radius = r * (1f - .026f * i), center = c, style = groove)
                        drawCircle(acc.glow, radius = r * 0.34f, center = c)
                        drawCircle(acc.deep, radius = r * 0.26f, center = c, style = groove)
                    }
                    onDrawBehind {
                        drawImage(bmp, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
                    }
                })
                ArtworkImage(if (isCur) AudioPlayer.currentArtwork.ifBlank { track.artworkURL } else track.artworkURL,
                    Modifier.size(172.dp),
                    21.dp, sizePx = 420)
            }
        } else {
            Column(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp), verticalArrangement = Arrangement.Center) {
                TvText(L("BEM-VINDO"), 17f, FontWeight.Bold, tv.accentInkLight ?: acc.a, Modifier.fillMaxWidth(), letterSpacing = androidx.compose.ui.unit.TextUnit(1.2f, androidx.compose.ui.unit.TextUnitType.Sp))
                TvText(L("Lume Music na sua TV"), 40f, FontWeight.ExtraBold, tv.ink, Modifier.fillMaxWidth())
                TvText(L("Conecte o celular para trazer sua conta ou comece pelas paradas."), 20f, FontWeight.Medium, tv.inkMuted, Modifier.fillMaxWidth(), maxLines = 2)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton(L("Tocar o Top"), icon = "play.fill", primary = true, focusRequester = focus) {
                        if (top.isNotEmpty()) nav.play(top.first(), top, L("Top")) else AppModel.showToast(L("Carregando as paradas… tente de novo em instantes"))
                    }
                    TvButton(L("Conectar celular"), icon = "qrcode", onClick = nav.pair)
                }
            }
        }
        }
    }
}

// ============================================================================================
//  Feito para você (Lume DNA)
// ============================================================================================

@Composable
private fun TvForYouPage(nav: TvNav) {
    val m = LocalTvMetrics.current
    val chips by androidx.compose.runtime.produceState(initialValue = emptyList<com.adriano.lumemusic.data.DNAFilterChip>()) {
        value = withContext(tvDiscoveryDispatcher) { LumeDNAEngine.discoveryFilterChips() }
    }
    if (chips.isEmpty()) { TvLoading(L("Buscando músicas inéditas para você…")); return }
    var selectedId by remember { mutableStateOf(chips.first().id) }
    val seeds = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
    val seed = seeds[selectedId] ?: 0
    var retryTick by remember { mutableIntStateOf(0) }
    var items by remember(selectedId) { mutableStateOf<List<DNADiscoveryItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val chip = chips.firstOrNull { it.id == selectedId } ?: chips.first()
    LaunchedEffect(selectedId, seed, retryTick) {
        loading = true
        val round = seed
        val reqChip = chip
        var fetched: List<DNADiscoveryItem> = emptyList()
        guarded {
            fetched = withContext(tvDiscoveryDispatcher) {
                LumeDNAEngine.discoverForYou(reqChip, round, 25).distinctBy { it.track.id }
            }
        }
        if (selectedId == reqChip.id) {
            items = fetched
            loading = false
        }
    }
    val focus = rememberInitialFocus()
    val nm = LibraryStore.userName.trim().substringBefore(" ")
    val tracks = remember(items) { items.map { it.track } }
    val cur = AudioPlayer.currentTrack?.id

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
                    TvPageHeader(
                        if (nm.isNotEmpty()) L("Feito para {0}", nm) else L("Feito para você"),
                        if (chip.id == "all") L("Mix personalizado · mistura os estilos que você ouve (só inéditas)")
                        else L("Trava de estilo ativa · só {0} inédito na sua conta", chip.title),
                        Modifier.weight(1f), icon = "sparkles",
                    )
                    TvButton(L("Tocar inéditas"), icon = "play.fill", primary = true, focusRequester = focus) {
                        if (tracks.isNotEmpty()) nav.play(tracks.first(), tracks, L("Lume DNA"))
                        else if (loading) AppModel.showToast(L("Buscando músicas inéditas para você…"))
                        else retryTick++
                    }
                    TvButton(L("Girar radar"), icon = "arrow.clockwise") {
                        if (!loading) { LumeDNAEngine.markShownInRound(tracks); items = emptyList(); seeds[selectedId] = seed + 1 }
                    }
                }
                TvChipRow(chips, key = { it.id }) { c -> TvChip(c.title, c.id == selectedId, icon = c.icon) { selectedId = c.id } }
            }
        }
        if (loading && items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "load") { TvLoading(L("Buscando músicas inéditas para você…")) }
        else if (items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
            TvEmpty("sparkles", L("Não foi possível buscar inéditas agora"), L("Confira a conexão ou gire o radar para tentar de novo."), buttonLabel = L("Tentar de novo")) {
                retryTick++
            }
        }
        items(items, key = { it.track.id }) { it0 ->
            TvPoster(it0.track.artworkURL, it0.track.title, it0.track.artist, m.gridCover, song = it0.track, playing = cur == it0.track.id, onClick = {
                nav.playSingle(it0.track, tracks, if (chip.id == "all") L("Feito para você") else chip.title)
            })
        }
    }
}

// ============================================================================================
//  Explorar (gêneros e climas → listas)
// ============================================================================================

@Composable
private fun TvExplorePage(nav: TvNav) {
    val region = RegionService.current
    val lang = com.adriano.lumemusic.i18n.Lang.resolved
    val genres = remember(region, lang) { (LocalGenres.forRegion(region) + MusicGenre.shown).distinctBy { it.id } }
    val moods = remember(region) { MoodCategory.presetsFor(region) }
    val places = remember(region) { com.adriano.lumemusic.engine.ChartPlace.chips(region).take(4) }
    val focus = rememberInitialFocus()
    LazyVerticalGrid(
        GridCells.Fixed(4),
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(TvDims.gridGap + 4.dp),
        verticalArrangement = Arrangement.spacedBy(TvDims.gridGap + 4.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "head") { TvPageHeader(L("Explorar"), L("Escolha um gênero ou um clima"), icon = "safari") }
        items(places.size, key = { "top_" + places[it].id }) { i ->
            val place = places[i]
            val name = if (place.isGlobal) L("Global") else RegionService.countryName(place.id)
            TvGenreCard(name, L("Top 50"), "globe.americas.fill", place.hexA, place.hexB, if (i == 0) focus else null) {
                nav.openDetail(TvDetail.Chart(place.id))
            }
        }
        items(genres.size, key = { "g_" + genres[it].id }) { i ->
            val g = genres[i]
            TvGenreCard(L(g.title), L(g.subtitle), g.icon, g.hexA, g.hexB, null) { nav.openDetail(TvDetail.Genre(g)) }
        }
        item(span = { GridItemSpan(maxLineSpan) }, key = "moods_head") {
            Row(Modifier.padding(start = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvShelfMarker()
                TvText(L("Climas e momentos"), 24f, FontWeight.ExtraBold, LocalTvPalette.current.ink, Modifier.weight(1f))
            }
        }
        items(moods.size, key = { "m_" + moods[it].id }) { i ->
            val md = moods[i]
            TvGenreCard(L(md.title), "", md.icon, md.hexA, md.hexB, null) { nav.openDetail(TvDetail.Mood(md)) }
        }
    }
}

/** Cartão de gênero: gradiente suave da cor do gênero misturada com o escuro do Prisma (sem saturação pura). */
@Composable
private fun TvGenreCard(title: String, subtitle: String, icon: String, hexA: Long, hexB: Long, focus: FocusRequester?, onClick: () -> Unit) {
    val st = rememberTvFocusState()
    val dim = if (st.focused) 1f else 0.88f
    val dark = Color(0xFF101014)
    val a = lerp(hex(hexA), dark, 0.58f)
    val b = lerp(hex(hexB), dark, 0.74f)
    TvTintedCard(Modifier.fillMaxWidth().height(88.dp), icon, 76.dp, a, b, st, focus, onClick) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TvCardIcon(icon, 40.dp)
            Column(Modifier.weight(1f).graphicsLayer { alpha = dim }, verticalArrangement = Arrangement.Center) {
                TvText(title, if (title.length > 12) 17f else 20f, FontWeight.ExtraBold, Color.White, Modifier.fillMaxWidth(), maxLines = 2)
                if (subtitle.isNotBlank() && title.length <= 12) TvText(subtitle, 15f, FontWeight.Medium, Color.White.copy(0.78f), Modifier.fillMaxWidth())
            }
        }
    }
}

// ============================================================================================
//  Buscar
// ============================================================================================

/** A seleção vive apenas nesta visita à busca, inclusive ao voltar de um detalhe ou do player. */
internal class TvSearchState {
    var query by mutableStateOf("")
        private set
    var scope by mutableStateOf("Tudo")
        private set
    var results by mutableStateOf(CatalogResults())
        private set
    var complete by mutableStateOf(false)
        private set
    private var version = 0

    fun update(text: String, filter: String = scope) {
        if (query.trim() != text.trim() || scope != filter || (complete && results.empty)) {
            results = CatalogResults()
            complete = false
            version++
        }
        query = text
        scope = filter
    }

    suspend fun load(search: CatalogSearch = catalogSearch) {
        val q = query.trim()
        if (q.length < 2 || complete) return
        val start = version
        search.run(q, scope, 30, initial = results) { if (start == version) results = it }
        if (start == version) {
            complete = true
            if (!results.empty && LibraryStore.searchHistory.firstOrNull() != q) LibraryStore.addSearchTerm(q)
        }
    }
}

@Composable
internal fun TvSearchPage(nav: TvNav, state: TvSearchState) {
    val q = state.query.trim()
    val scope = state.scope
    val field = remember { FocusRequester() }
    val selectedChip = remember { FocusRequester() }
    val kb = LocalSoftwareKeyboardController.current
    val cur = AudioPlayer.currentTrack?.id
    val cover = LocalTvMetrics.current.gridCover
    val tv = LocalTvPalette.current

    LaunchedEffect(Unit) {
        delay(32)
        runCatching { if (q.isEmpty()) field.requestFocus() else selectedChip.requestFocus() }
    }
    LaunchedEffect(q, scope, state.complete) {
        if (q.length < 2 || state.complete) return@LaunchedEffect
        delay(350)
        state.load()
    }

    Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
        TvPageHeader(L("Buscar"), L("Músicas, artistas e álbuns · aperte OK no campo para abrir o teclado"), icon = "magnifyingglass")
        Spacer(Modifier.height(8.dp))
        TvSearchField(state.query, { state.update(it) }, field, selectedChip, scope == "Letras")
        // Seis itens sempre compostos: voltar ao selecionado funciona até em traduções largas.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            searchScopes.forEach { label ->
                val active = label == scope
                TvChip(L(label), active,
                    modifier = Modifier.focusProperties { up = field }.semantics { selected = active },
                    focusRequester = if (active) selectedChip else null, shape = RoundedCornerShape(50),
                ) {
                    kb?.hide()
                    state.update(state.query, label)
                    if (q.isEmpty()) runCatching { field.requestFocus() }
                }
            }
        }
        if (q.isEmpty()) {
            val hist = LibraryStore.searchHistory.distinct().take(8)
            if (hist.isNotEmpty()) TvChipRow(hist, key = { it }) { h ->
                TvChip(h, false, icon = "clock.fill") { state.update(h); runCatching { selectedChip.requestFocus() } }
            }
        } else if (q.length >= 2) {
            key(q, scope) {
                val r = state.results
                val all = scope == "Tudo"
                val songs = r.songs.distinctBy { it.id }
                val hits = r.lyrics.distinctBy { it.track.id }
                val firstSection = when {
                    songs.isNotEmpty() -> "Músicas"
                    r.artists.isNotEmpty() -> "Artistas"
                    r.albums.isNotEmpty() -> "Álbuns"
                    r.playlists.isNotEmpty() -> "Playlists"
                    else -> "Letras"
                }
                fun tile(label: String, index: Int) =
                    if (label == firstSection && index < 5) Modifier.focusProperties { up = selectedChip } else Modifier
                LazyVerticalGrid(
                    GridCells.Fixed(5), Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(TvDims.gridGap),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    fun heading(label: String) {
                        if (all) item(span = { GridItemSpan(maxLineSpan) }, key = "head:$label") {
                            TvText(L(label), 20f, FontWeight.Bold, tv.ink, Modifier.padding(start = 8.dp))
                        }
                    }
                    if (songs.isNotEmpty()) heading("Músicas")
                    itemsIndexed(if (all) songs.take(5) else songs, key = { _, t -> "song:${t.id}" }) { i, t ->
                        TvPoster(t.artworkURL, t.title, t.artist, cover, tile("Músicas", i), song = t, playing = cur == t.id) {
                            nav.playSingle(t, songs, q)
                        }
                    }
                    if (r.artists.isNotEmpty()) heading("Artistas")
                    itemsIndexed(r.artists.distinctBy { it.id }.take(if (all) 5 else Int.MAX_VALUE), key = { _, a -> "artist:${a.id}" }) { i, a ->
                        TvPoster(a.pictureURL, a.name, L("Artista"), cover, tile("Artistas", i)) {
                            nav.openDetail(TvDetail.Artist(a.name, a.deezerId))
                        }
                    }
                    if (r.albums.isNotEmpty()) heading("Álbuns")
                    itemsIndexed(r.albums.distinctBy { it.id }.take(if (all) 5 else Int.MAX_VALUE), key = { _, a -> "album:${a.id}" }) { i, a ->
                        TvPoster(a.artworkURL, a.title, a.artist, cover, tile("Álbuns", i)) {
                            nav.openDetail(TvDetail.Album(a))
                        }
                    }
                    if (r.playlists.isNotEmpty()) heading("Playlists")
                    itemsIndexed(r.playlists.distinctBy { it.id }.take(if (all) 5 else Int.MAX_VALUE), key = { _, p -> "playlist:${p.id}" }) { i, p ->
                        TvPoster(p.artworkURL, p.title, p.subtitle, cover, tile("Playlists", i)) {
                            nav.openDetail(TvDetail.CatalogPlaylist(p))
                        }
                    }
                    if (hits.isNotEmpty()) heading("Trechos de letras")
                    itemsIndexed(if (all) hits.take(3) else hits, key = { _, h -> "lyrics:${h.id}" },
                        span = { _, _ -> GridItemSpan(maxLineSpan) }) { i, h ->
                        TvTrackRow(h.track, { nav.playSingle(h.track, hits.map { it.track }, q) },
                            modifier = if (i == 0) tile("Letras", i) else Modifier,
                            playing = cur == h.id, snippet = h.snippet)
                    }
                    if (!state.complete) item(span = { GridItemSpan(maxLineSpan) }) { TvLoading(L("Buscando…")) }
                    else if (r.empty) item(span = { GridItemSpan(maxLineSpan) }) {
                        TvEmpty("magnifyingglass", L("Nada encontrado"), if (scope == "Letras")
                            L("Digite algumas palavras exatas de um verso da música.") else L("Tente outro nome de música ou artista."))
                    }
                }
            }
        }
    }
}

@Composable
private fun TvSearchField(query: String, onQuery: (String) -> Unit, focus: FocusRequester, chip: FocusRequester, lyrics: Boolean) {
    val st = rememberTvFocusState()
    val kb = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(50)
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    BasicTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        textStyle = Theme.font(24f, FontWeight.SemiBold, tv.ink),
        cursorBrush = SolidColor(tv.accentInkLight ?: acc.glow),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { kb?.hide(); runCatching { chip.requestFocus() } }),
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .tvFocusVisual(shape, st)
            .focusRequester(focus)
            .onFocusChanged { st.focused = it.isFocused }
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) {
                    kb?.hide()
                    runCatching { chip.requestFocus() }
                    true
                } else false
            }
            .onKeyEvent { ev ->
                // OK/Enter no controle abre o teclado do Fire TV.
                if (ev.type == KeyEventType.KeyUp && (ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter)) kb?.show()
                false
            }
            .clip(shape)
            .tvGlass(shape, if (st.focused) 0.14f else 0.08f)
            .padding(horizontal = 22.dp),
        decorationBox = { inner ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(sf("magnifyingglass"), null, tint = tv.accentInkLight ?: acc.a, modifier = Modifier.size(28.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) TvText(if (lyrics) L("Digite um verso da música…") else L("Digite música, cantor ou álbum…"), 24f, FontWeight.Medium, tv.inkSubtle, Modifier.fillMaxWidth())
                    inner()
                }
            }
        },
    )
}
