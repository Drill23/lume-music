package com.adriano.lumemusic.ui

import com.adriano.lumemusic.i18n.L
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.AppTab
import com.adriano.lumemusic.data.DownloadManager
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.screens.AlbumGridScreen
import com.adriano.lumemusic.ui.screens.AlbumScreen
import com.adriano.lumemusic.ui.screens.ArtistGridScreen
import com.adriano.lumemusic.ui.screens.ArtistScreen
import com.adriano.lumemusic.ui.screens.CountryChartScreen
import com.adriano.lumemusic.ui.screens.DownloadsScreen
import com.adriano.lumemusic.ui.screens.EqualizerScreen
import com.adriano.lumemusic.ui.screens.ExploreScreen
import com.adriano.lumemusic.ui.screens.GenreHubScreen
import com.adriano.lumemusic.ui.screens.HomeScreen
import com.adriano.lumemusic.ui.screens.ImportScreen
import com.adriano.lumemusic.ui.screens.LibraryScreen
import com.adriano.lumemusic.ui.screens.MixScreen
import com.adriano.lumemusic.ui.screens.MoodScreen
import com.adriano.lumemusic.ui.screens.NowPlayingScreen
import com.adriano.lumemusic.ui.screens.PlaylistScreen
import com.adriano.lumemusic.ui.screens.RemotePlaylistScreen
import com.adriano.lumemusic.ui.screens.ReleasesScreen
import com.adriano.lumemusic.ui.screens.ReplayScreen
import com.adriano.lumemusic.ui.screens.SearchScreen
import com.adriano.lumemusic.ui.screens.SettingsScreen
import com.adriano.lumemusic.ui.screens.TrackListScreen
import com.adriano.lumemusic.ui.theme.LocalHaze
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun RootScreen() {
    val haze = rememberHazeState()
    val scrollRegistry = remember { ScrollTopRegistry() }
    val mountedTabs = remember { androidx.compose.runtime.mutableStateListOf(AppTab.HOME) }
    val activeTab = AppModel.tab
    if (activeTab !in mountedTabs) mountedTabs.add(activeTab)
    val hasTrack = AudioPlayer.currentTrack != null
    // Espaço inferior central (dock = mini player + abas + navigationBars + folga); com o teclado aberto só sobra a folga,
    // porque o conteúdo já sobe acima do teclado (imePadding) e o dock some enquanto ele está aberto.
    val imeOpen = rememberImeVisible()
    val bottomInset = if (imeOpen) Chrome.breathing else Chrome.bottomInset(navigationBarBottomDp(), hasTrack)
    val density = LocalDensity.current
    val appCtx = androidx.compose.ui.platform.LocalContext.current
    var firstSetup by remember { androidx.compose.runtime.mutableStateOf(!com.adriano.lumemusic.ui.screens.Onboarding.isDone(appCtx)) }
    val onboarding = firstSetup || AppModel.replayOnboarding

    // Permissão de notificações (Android 13+): só depois do onboarding, na primeira vez que uma música começa a tocar.
    val notifLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(onboarding, AudioPlayer.isPlaying) {
        if (onboarding || !AudioPlayer.isPlaying || android.os.Build.VERSION.SDK_INT < 33) return@LaunchedEffect
        val prefs = appCtx.getSharedPreferences("lume_prefs", android.content.Context.MODE_PRIVATE)
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(appCtx, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted && !prefs.getBoolean("notifAsked", false)) {
            prefs.edit().putBoolean("notifAsked", true).apply()
            notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Trocar de aba ou abrir/fechar uma tela de detalhe nunca deixa o teclado aberto para trás.
    val closeKeyboard = rememberKeyboardCloser()
    LaunchedEffect(AppModel.tab, AppModel.currentStack.size) { if (AppModel.tab != AppTab.SEARCH || AppModel.currentStack.isNotEmpty()) closeKeyboard() }

    BackHandler(enabled = AppModel.showCarMode || AppModel.showCoverFlow || AppModel.showPlayer || AppModel.showQueue || AppModel.currentStack.isNotEmpty() || AppModel.tab != AppTab.HOME) {
        when {
            AppModel.showCarMode -> AppModel.showCarMode = false
            AppModel.showCoverFlow -> AppModel.showCoverFlow = false
            AppModel.showQueue -> AppModel.showQueue = false
            AppModel.showPlayer -> AppModel.showPlayer = false
            AppModel.pop() -> {}
            else -> AppModel.tab = AppTab.HOME
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalHaze provides haze, LocalScrollTopRegistry provides scrollRegistry) {
        Box(Modifier.fillMaxSize().background(Theme.canvas).keyboardDismissing()) {
            Box(Modifier.fillMaxSize().imePadding().hazeSource(haze)) {
                KeepAliveTabsLayout(
                    tabs = mountedTabs,
                    activeTab = activeTab,
                ) { tab ->
                    TabHost(tab, bottomInset)
                }
            }

            // Véu da barra de status (RootView do iOS): cobre a barra + 14dp, opaco → 0.92 → transparente; não captura toques.
            val statusH = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
            Box(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().height(statusH + 14.dp).background(
                    Brush.verticalGradient(0f to Theme.canvas, 0.55f to Theme.canvas.copy(0.92f), 1f to Theme.canvas.copy(0f)),
                ),
            )

            // Véu da base (6.4.0): degradê do fundo atrás do dock para o conteúdo rolado não brigar com ele (não captura toques).
            // O dock fica no pé da tela, não sobe com o teclado e some (fade + desce 28dp) enquanto ele está aberto.
            DockBackdrop(hasTrack, !imeOpen, Modifier.align(Alignment.BottomCenter))
            AnimatedVisibility(
                !imeOpen,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(tween(240)) + slideInVertically(tween(240)) { with(density) { 28.dp.roundToPx() } },
                exit = fadeOut(tween(240)) + slideOutVertically(tween(240)) { with(density) { 28.dp.roundToPx() } },
            ) { BottomBar() }

            AnimatedVisibility(
                AppModel.showPlayer,
                enter = slideInVertically(spring(0.9f, 380f)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(260)) { it } + fadeOut(tween(220)),
            ) { NowPlayingScreen() }

            SheetsHost()

            AnimatedVisibility(AppModel.showCoverFlow, enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) { com.adriano.lumemusic.ui.screens.CoverFlowScreen() }

            AnimatedVisibility(AppModel.showCarMode, enter = fadeIn(tween(240)), exit = fadeOut(tween(200))) { com.adriano.lumemusic.ui.screens.CarModeScreen() }

            Toast(Modifier.align(Alignment.TopCenter).zIndex(50f))

            if (onboarding) com.adriano.lumemusic.ui.screens.OnboardingScreen {
                firstSetup = false
                AppModel.replayOnboarding = false
            }
            else com.adriano.lumemusic.ui.screens.AccessGateScreen()

            // Pop-ups de boas-vindas, upgrade, pagamento, PIN, transferência e atualização (sempre por cima de tudo).
            com.adriano.lumemusic.ui.screens.UpgradeHost(onboarding)

            // Aviso legal da primeira abertura (uma única vez), por cima de tudo.
            com.adriano.lumemusic.ui.screens.TermsNoticeHost(onboarding)
        }
    }
}

@Composable
private fun KeepAliveTabsLayout(
    tabs: List<AppTab>,
    activeTab: AppTab,
    content: @Composable (AppTab) -> Unit,
) {
    androidx.compose.ui.layout.Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            for (t in tabs) {
                androidx.compose.runtime.key(t) {
                    Box(Modifier.fillMaxSize()) { content(t) }
                }
            }
        },
    ) { measurables, constraints ->
        val activeIdx = tabs.indexOf(activeTab)
        val placeable = if (activeIdx in measurables.indices) measurables[activeIdx].measure(constraints) else null
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable?.placeRelative(0, 0)
        }
    }
}

@Composable
private fun TabHost(tab: AppTab, bottomInset: androidx.compose.ui.unit.Dp) {
    val stack = AppModel.stacks.getValue(tab)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(bottom = 0.dp)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalScrollSlot provides ScrollSlot(tab, 0)) {
                when (tab) {
                    AppTab.HOME -> HomeScreen(bottomInset)
                    AppTab.EXPLORE -> ExploreScreen(bottomInset)
                    AppTab.LIBRARY -> LibraryScreen(bottomInset)
                    AppTab.SEARCH -> SearchScreen(bottomInset)
                }
            }
        }
        stack.forEachIndexed { i, route ->
            androidx.compose.runtime.key(i, route) {
                val state = remember { MutableTransitionState(false).apply { targetState = true } }
                AnimatedVisibility(
                    state,
                    enter = slideInHorizontally(spring(0.92f, 420f)) { (it * 0.28f).toInt() } + fadeIn(tween(200)),
                    exit = fadeOut(tween(120)),
                ) {
                    Box(Modifier.fillMaxSize().background(Theme.canvas).keyboardDismissing()) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalScrollSlot provides ScrollSlot(tab, i + 1)) { RouteHost(route, bottomInset) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteHost(route: LumeRoute, bottomInset: androidx.compose.ui.unit.Dp) {
    when (route) {
        is LumeRoute.Album -> AlbumScreen(route.album, bottomInset)
        is LumeRoute.Playlist -> PlaylistScreen(route.id, bottomInset)
        is LumeRoute.RemotePlaylistRoute -> RemotePlaylistScreen(route.playlist, bottomInset)
        is LumeRoute.Artist -> ArtistScreen(route.name, route.deezerId, bottomInset)
        LumeRoute.ImportHub -> ImportScreen(bottomInset)
        is LumeRoute.Mood -> MoodScreen(route.mood, bottomInset)
        is LumeRoute.Country -> CountryChartScreen(route.country, bottomInset)
        is LumeRoute.Genre -> GenreHubScreen(route.genre, bottomInset)
        is LumeRoute.Mix -> MixScreen(route.mix, bottomInset)
        LumeRoute.Releases -> ReleasesScreen(bottomInset)
        LumeRoute.GenresHub -> com.adriano.lumemusic.ui.screens.GenresHubScreen(bottomInset)
        LumeRoute.Downloads -> DownloadsScreen(bottomInset)
        LumeRoute.Replay -> ReplayScreen(bottomInset)
        LumeRoute.Equalizer -> EqualizerScreen(bottomInset)
        LumeRoute.Settings -> SettingsScreen(bottomInset)
        LumeRoute.Terms -> com.adriano.lumemusic.ui.screens.TermsScreen(bottomInset)
        LumeRoute.Language -> com.adriano.lumemusic.ui.screens.LanguageScreen(bottomInset)
        LumeRoute.Region -> com.adriano.lumemusic.ui.screens.RegionScreen(bottomInset)
        LumeRoute.WorldRadio -> com.adriano.lumemusic.ui.screens.WorldRadioScreen(bottomInset)
        LumeRoute.Podcasts -> com.adriano.lumemusic.ui.screens.PodcastsHubScreen(bottomInset)
        is LumeRoute.PodcastDetail -> com.adriano.lumemusic.ui.screens.PodcastDetailScreen(route.show, bottomInset)
        is LumeRoute.Tracks -> TrackListScreen(route.title, route.tracks, bottomInset, route.source)
        is LumeRoute.Albums -> AlbumGridScreen(route.title, route.albums, bottomInset)
        is LumeRoute.Artists -> ArtistGridScreen(route.title, route.artists, bottomInset)
    }
}

// ============================================================ Dock único (6.4.0)

/** Degradê do fundo atrás do dock (mesmas paradas do iOS: 0 → 0.72 em 45% → 0.96). */
@Composable
private fun DockBackdrop(hasTrack: Boolean, visible: Boolean, modifier: Modifier) {
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (visible) 1f else 0f, tween(240), label = "dockBackdrop")
    if (alpha <= 0f) return
    val h = navigationBarBottomDp() + Chrome.dockHeight(hasTrack) + 36.dp
    Box(
        modifier.fillMaxWidth().height(h).graphicsLayer { this.alpha = alpha }.background(
            Brush.verticalGradient(0f to Theme.canvas.copy(0f), 0.45f to Theme.canvas.copy(0.72f), 1f to Theme.canvas.copy(0.96f)),
        ),
    )
}

/** Mini player em cima + 4 abas embaixo, numa só peça de vidro (uma única camada de blur). */
@Composable
fun BottomBar() {
    val track = AudioPlayer.currentTrack
    val scrollRegistry = LocalScrollTopRegistry.current
    val tabScope = androidx.compose.runtime.rememberCoroutineScope()
    Column(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 12.dp).padding(bottom = Chrome.tabBarBottomPad)
            .glass(RoundedCornerShape(32.dp), blur = true, elevation = 8.dp)
            // Base densa mantém os títulos legíveis mesmo em aparelhos sem blur.
            .background(Theme.canvasRaised.copy(alpha = if (com.adriano.lumemusic.ui.theme.LocalSolid.current) 1f else .94f))
            .background(Brush.verticalGradient(0f to Color.White.copy(.07f), .5f to Color.Transparent)),
    ) {
        AnimatedVisibility(track != null, enter = fadeIn(tween(200)) + expandVertically(spring(0.86f, 420f)), exit = fadeOut(tween(150)) + shrinkVertically(tween(180))) {
            if (track != null) {
                Column {
                    MiniPlayer(track)
                    Box(Modifier.padding(horizontal = 18.dp).fillMaxWidth().height(0.7.dp).background(Theme.hairline))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            for (t in AppTab.entries) {
                val active = AppModel.tab == t
                val flex by androidx.compose.animation.core.animateFloatAsState(if (active) 2.55f else 1f, spring(.85f, 540f), label = "tabLens")
                val fg = if (active) Theme.text else Theme.tertiary
                val icon = if (active) sf(t.icon) else tabOutlineIcon(t)
                Box(Modifier.weight(flex).height(Chrome.tabRowHeight)
                    .pressable(0.92f) { if (t == AppTab.HOME && scrollRegistry != null) AppModel.homeTap(scrollRegistry, tabScope) else AppModel.select(t, scrollRegistry, tabScope) }
                    .semantics { contentDescription = L(t.title); selected = active },
                    contentAlignment = Alignment.Center
                ) {
                    Row(Modifier.fillMaxWidth().height(44.dp).clip(CircleShape)
                        .then(if (active) Modifier.background(Theme.glassLens).background(Brush.verticalGradient(0f to Color.White.copy(.16f), .5f to Color.Transparent)).border(0.8.dp, Theme.glassRim, CircleShape) else Modifier)
                        .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = fg, modifier = Modifier.size(21.dp))
                        if (active) Text(L(t.title), style = Theme.font(13f, FontWeight.SemiBold, fg), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Ícone vazado das abas inativas (no iOS a aba ativa é "fill" e a inativa sem preenchimento). */
private fun tabOutlineIcon(t: AppTab): androidx.compose.ui.graphics.vector.ImageVector = when (t) {
    AppTab.HOME -> Icons.Outlined.Home
    AppTab.EXPLORE -> Icons.Outlined.Explore
    AppTab.LIBRARY -> Icons.Outlined.LibraryMusic
    AppTab.SEARCH -> Icons.Outlined.Search
}

/** Linha do mini player dentro do dock (sem vidro próprio: o vidro é do dock). */
@Composable
fun MiniPlayer(track: com.adriano.lumemusic.data.Track) {
    var dragX by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier.fillMaxWidth().height(60.dp)
            .background(Brush.verticalGradient(listOf(Color.White.copy(.045f), Color.Transparent)), RoundedCornerShape(20.dp))
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val w = 60.dp.toPx()
                        if (dragX < -w) AudioPlayer.nextTrack() else if (dragX > w) AudioPlayer.previousTrack()
                        dragX = 0f
                    },
                    onDragCancel = { dragX = 0f },
                ) { _, d -> dragX += d }
            }
            .pressable(0.99f) { Haptics.light(); AppModel.openPlayer() },
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 9.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            ArtworkImage(AudioPlayer.currentArtwork.ifEmpty { track.artworkURL }, Modifier.size(46.dp).border(0.5.dp, Theme.hairline, RoundedCornerShape(13.dp)), 13.dp)
            Column(
                Modifier.weight(1f).offset { IntOffset((dragX * 0.4f).roundToInt(), 0) }.graphicsLayer { alpha = 1f - (minOf(abs(dragX), 300f) / 600f) },
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(track.title, style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text, letterSpacing = (-0.2f).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val liveSub = if (track.sourceService == "Radio") AudioPlayer.liveRadioNowPlaying else null
                if (!liveSub.isNullOrEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(Theme.rose))
                        Text(liveSub, style = Theme.font(12f, FontWeight.Medium, Theme.rose), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text(track.artist, style = Theme.font(12.5f, FontWeight.Medium, Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val fav = track.id in LibraryStore.favoriteIds
                    Box(Modifier.size(width = 34.dp, height = 48.dp).pressable(0.85f) { LibraryStore.toggleFavorite(track) }, contentAlignment = Alignment.Center) {
                        Icon(sf(if (fav) "heart.fill" else "heart"), if (fav) L("Remover das curtidas") else L("Curtir"), tint = if (fav) Theme.text else Theme.tertiary,
                            modifier = Modifier.size(20.dp))
                    }
                    Box(Modifier.size(width = 44.dp, height = 48.dp).pressable(0.85f) { AudioPlayer.togglePlayPause() }, contentAlignment = Alignment.Center) {
                        // 8.0.1 · play "tinted glass": face clara com brilho no topo e aro fino (antes: degradê roxo).
                        Box(Modifier.size(38.dp).shadow(5.dp, CircleShape).background(Theme.primaryFace, CircleShape)
                            .background(Brush.verticalGradient(0f to Color.White.copy(.35f), .5f to Color.Transparent), CircleShape)
                            .border(0.6.dp, Color.White.copy(.5f), CircleShape), contentAlignment = Alignment.Center) {
                            if (AudioPlayer.isLoading) CircularProgressIndicator(Modifier.size(20.dp), color = Theme.onPrimaryFace, strokeWidth = 2.dp)
                            else Icon(sf(if (AudioPlayer.isPlaying) "pause.fill" else "play.fill"), if (AudioPlayer.isPlaying) L("Pausar") else L("Tocar"), tint = Theme.onPrimaryFace, modifier = Modifier.size(18.dp))
                        }
                    }
                    Box(Modifier.size(width = 44.dp, height = 48.dp).pressable(0.85f) { AudioPlayer.nextTrack() }, contentAlignment = Alignment.Center) {
                        Icon(sf("forward.fill"), L("Próxima"), tint = Theme.text, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
        // Progresso fininho em degradê prisma na base da linha, começando depois da capa.
        MiniProgress(Modifier.align(Alignment.BottomCenter).padding(start = 62.dp, end = 16.dp).padding(bottom = 1.dp))
    }
}

@Composable
private fun MiniProgress(modifier: Modifier) {
    androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.fillMaxWidth().height(2.dp).clip(CircleShape).background(Theme.text.copy(0.09f))) {
            // Leitura do PlaybackClock dentro do graphicsLayer: só redesenha a barra no GPU sem recompor nem relayoutar o dock com blur!
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val d = PlaybackClock.duration
                        val frac = if (d > 0) (PlaybackClock.currentTime / d).toFloat().coerceIn(0f, 1f) else 0f
                        scaleX = frac
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                    }
                    .background(Theme.text.copy(0.78f)),
            )
        }
    }
}

@Composable
private fun Toast(modifier: Modifier) {
    val msg = AppModel.toast
    AnimatedVisibility(msg != null, modifier = modifier.statusBarsPadding().padding(top = 6.dp),
        enter = slideInVertically(spring(0.82f, 380f)) { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
        Text(msg ?: "", style = Theme.font(14f, FontWeight.SemiBold, Theme.text), textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp).glass(RoundedCornerShape(50), elevation = 8.dp).padding(horizontal = 18.dp, vertical = 12.dp))
    }
}

