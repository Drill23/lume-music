package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.Chrome
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Airplay
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.DownloadManager
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.PlayerSurfaceTab
import com.adriano.lumemusic.data.RepeatMode
import com.adriano.lumemusic.data.SleepTimerOption
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.GlassIconButton
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.TrackArtwork
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.LocalDark
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun NowPlayingScreen() {
    val track = AudioPlayer.currentTrack ?: run { AppModel.showPlayer = false; return }
    val pal = AudioPlayer.palette
    var classic by remember(track.id, LibraryStore.stage) { mutableStateOf(false) }
    // Both players are dark: light system icons while either is open.
    PlayerSystemBars(false)
    if (!classic && AppModel.playerTab != PlayerSurfaceTab.LYRICS) {
        StudioPlayer(false, { AppModel.showPlayer=false }, { classic=true })
        return
    }
    val art = AudioPlayer.currentArtwork.ifEmpty { track.artworkURL }
    val dragOffset = remember { androidx.compose.animation.core.Animatable(0f) }
    val dragScope = androidx.compose.runtime.rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    LaunchedEffect(AppModel.showPlayer) {
        if (AppModel.showPlayer) dragOffset.snapTo(0f)
    }
    // Sugestões (mesmo artista / parecidas): só busca quando a faixa muda e fica parada ~600 ms (pular rápido não dispara rede).
    LaunchedEffect(track.id) { com.adriano.lumemusic.ui.SuggestionsModel.ensure(track, 600) }
    val q = pal.quadrants
    val c0 by animateColorAsState(q[0], tween(800), label = "q0")
    val c1 by animateColorAsState(q[1], tween(800), label = "q1")
    val c2 by animateColorAsState(q[2], tween(800), label = "q2")
    val c3 by animateColorAsState(q[3], tween(800), label = "q3")
    val mode = AppModel.playerTab
    val lyrics = mode == PlayerSurfaceTab.LYRICS

    val ctx = androidx.compose.ui.platform.LocalContext.current
    val bgReq = remember(art) {
        if (art.isEmpty()) null else coil3.request.ImageRequest.Builder(ctx).data(art).size(64).build()
    }

    // O Tocando agora tem sempre fundo escuro ambiente (igual ao iOS); forçar LocalDark=true faz o Liquid Glass
    // dos botões, StageSwitcher e menus de palco ficarem translúcidos escuros mesmo quando o aparelho está no modo claro.
    CompositionLocalProvider(LocalDark provides true) {
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .graphicsLayer {
                val dy = maxOf(0f, dragOffset.value)
                translationY = dy
                alpha = 1f - (dy / 1800f).coerceIn(0f, 0.35f)
            }
            .background(Color(0xFF09090B))
            .pointerInput(Unit) { detectTapGestures { /* absorve toques para nunca vazar para a tela de trás */ } }
            .pointerInput(dismissThresholdPx) {
                var lastDy = 0f
                detectDragGestures(
                    onDragEnd = {
                        if (dragOffset.value > dismissThresholdPx || lastDy > 28f) {
                            // NÃO zera dragOffset antes de fechar: evita o "pulo" de volta para o topo!
                            AppModel.showPlayer = false
                        } else {
                            dragScope.launch { dragOffset.animateTo(0f, spring(0.85f, 420f)) }
                        }
                        lastDy = 0f
                    },
                    onDragCancel = {
                        lastDy = 0f
                        dragScope.launch { dragOffset.animateTo(0f, spring(0.85f, 420f)) }
                    },
                ) { change, d ->
                    if (dragOffset.value > 0f || (d.y > 0f && abs(d.y) > abs(d.x))) {
                        lastDy = d.y
                        val next = (dragOffset.value + d.y).coerceAtLeast(0f)
                        dragScope.launch { dragOffset.snapTo(next) }
                        change.consume()
                    }
                }
            },
    ) {
        // Fundo ambiente: capa reduzida (64 px) + borrada + recortada nos limites + malha de cores + véu de legibilidade
        if (bgReq != null) AsyncImage(bgReq, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clipToBounds().graphicsLayer { scaleX = 1.8f; scaleY = 1.8f; alpha = 0.55f }.blur(28.dp))
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(c0.copy(0.75f), Color.Transparent), center = Offset(0f, 0f), radius = 1400f)))
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(c1.copy(0.65f), Color.Transparent), center = Offset(1200f, 100f), radius = 1300f)))
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(c2.copy(0.6f), Color.Transparent), center = Offset(0f, 2200f), radius = 1500f)))
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(c3.copy(0.6f), Color.Transparent), center = Offset(1200f, 2300f), radius = 1500f)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(0.10f), Color.Black.copy(0.30f), Color.Black.copy(0.66f)))))

        // Telas baixas (360×640, fonte grande): a tela inteira rola e o palco ganha altura fixa, para nenhum controle ficar escondido.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        val compact = maxHeight < 700.dp
        // iPhone SE / mini em modo compacto: espaços e botões menores, o rodapé nunca é cortado.
        val tight = maxHeight < 690.dp
        Column(Modifier.fillMaxSize().then(if (compact) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier)) {
            // Barra superior: alça + (fechar | de onde está tocando | opções)
            TopBar(track)

            // Palco + linha dos pontinhos (troca Capa · Vinil · K7)
            Column((if (compact) Modifier.height(if (lyrics) 330.dp else 330.dp) else Modifier.weight(1f)).fillMaxWidth().padding(top = 6.dp).zIndex(1f)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Crossfade(AppModel.playerTab, animationSpec = tween(260), label = "stage") { tab ->
                        PlayerStages.forTab(tab).Content(track, art, Modifier)
                    }
                }
                if (!lyrics) StylePager()
            }

            // Controles — sempre acima do palco.
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 6.dp, bottom = 8.dp).zIndex(10f), verticalArrangement = Arrangement.spacedBy(if (tight) 8.dp else if (lyrics) 14.dp else 18.dp)) {
                Metadata(track, lyrics)
                SeekBar(Modifier.fillMaxWidth())
                Transport(lyrics, tight)
                if (!lyrics) VolumeRow()
                BottomRow()
            }
        }
        }
    }
    }
}

// ---------------------------------------------------------------- barra superior ("TOCANDO DO ÁLBUM" + nome da origem)

private fun norm(s: String): String =
    java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase().trim()

/** De onde a música está tocando: legenda pequena + nome da origem (mesma dedução do iPhone, a partir do texto do contexto). */
private fun origin(track: Track): Pair<String, String> {
    val raw = AudioPlayer.contextTitle.trim()
    val display = AudioPlayer.contextLabel()
    if (raw.isNotEmpty()) {
        val n = norm(raw)
        if (raw.startsWith("Rádio · ")) return L("TOCANDO DA RÁDIO") to raw.removePrefix("Rádio · ")
        if (raw.startsWith("Parecidas com ")) return L("TOCANDO DA RÁDIO") to display
        if (raw.startsWith("Mix · ")) return L("TOCANDO DO MIX") to L(raw.removePrefix("Mix · "))
        if (n == norm("Curtidas") || n == norm(L("Curtidas"))) return L("TOCANDO DOS SEUS FAVORITOS") to display
        if (n == norm("Baixadas") || n == norm(L("Baixadas"))) return L("TOCANDO DAS BAIXADAS") to display
        if (LibraryStore.playlists.any { norm(it.name) == n }) return L("TOCANDO DA PLAYLIST") to raw
        if (track.album.isNotEmpty() && norm(track.album) == n) return L("TOCANDO DO ÁLBUM") to raw
        if (n == norm(LibraryStore.mainArtist(track.artist)) || n == norm(track.artist)) return L("TOCANDO DO ARTISTA") to raw
        if (track.sourceService == "Podcast") return L("TOCANDO DO PODCAST") to display
        if (raw.startsWith("Top ") || raw.startsWith("Em alta")) return L("TOCANDO DAS PARADAS") to display
        // Contexto desconhecido: mostra o nome dele, mas nunca repetindo o título da música.
        if (n != norm(track.title)) return L("TOCANDO AGORA") to display
    }
    // Sem contexto: o álbum só se for diferente do título da música; senão o artista.
    if (track.album.isNotEmpty() && norm(track.album) != norm(track.title)) return L("TOCANDO AGORA") to track.album
    return L("TOCANDO AGORA") to track.artist
}

@Composable
private fun TopBar(track: Track) {
    val o = origin(track)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(40.dp, 5.dp).clip(CircleShape).background(Color.White.copy(0.28f)))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 58.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(o.first, style = Theme.font(10.5f, FontWeight.SemiBold, Color.White.copy(0.62f), letterSpacing = TextUnit(1.2f, TextUnitType.Sp)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (o.second.isNotEmpty()) Text(o.second, style = Theme.font(14f, FontWeight.SemiBold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton("chevron.down", 42.dp, foreground = Color.White, desc = L("Fechar player")) { AppModel.showPlayer = false }
                Spacer(Modifier.weight(1f))
                GlassIconButton("ellipsis", 42.dp, foreground = Color.White, desc = L("Opções")) { AppModel.showTrackMenu(track, AudioPlayer.queue, com.adriano.lumemusic.audio.QueueLogic.QueueSource.EXISTING_QUEUE) }
            }
        }
    }
}

// ---------------------------------------------------------------- linha dos pontinhos (Capa · Vinil · K7)

private val swipeStyles = listOf(PlayerSurfaceTab.ARTWORK, PlayerSurfaceTab.VINYL, PlayerSurfaceTab.CASSETTE)

/**
 * O estilo troca pela linha dos pontinhos: toque num pontinho, toque no nome (avança) ou deslizar na própria linha.
 * O deslize horizontal sobre o palco continua sendo dos palcos (na Capa: próxima/anterior faixa).
 */
@Composable
private fun StylePager() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("lume_prefs", android.content.Context.MODE_PRIVATE) }
    // Dica "toque para trocar": só nas primeiras aberturas (decidida ao abrir, para não sumir no meio da tela).
    var showHint by remember { mutableStateOf(prefs.getInt("lume.playerSwipeHintCount", 0) < 4) }
    LaunchedEffect(Unit) { prefs.edit().putInt("lume.playerSwipeHintCount", prefs.getInt("lume.playerSwipeHintCount", 0) + 1).apply() }
    val current = AppModel.playerStyle
    val index = swipeStyles.indexOf(current).coerceAtLeast(0)
    fun select(s: PlayerSurfaceTab) {
        if (s == AppModel.playerStyle) return
        Haptics.selection()
        showHint = false
        prefs.edit().putInt("lume.playerSwipeHintCount", 99).apply()
        AppModel.playerStyle = s
    }
    val label = L(current.raw)
    val caption = if (showHint) L("{0} · toque para trocar", label) else label
    var dragX by remember { mutableFloatStateOf(0f) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(40.dp)
                .pointerInput(index) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragX = 0f },
                        onDragEnd = {
                            if (dragX < -40f && index < swipeStyles.lastIndex) select(swipeStyles[index + 1])
                            else if (dragX > 40f && index > 0) select(swipeStyles[index - 1])
                            dragX = 0f
                        },
                        onDragCancel = { dragX = 0f },
                    ) { change, d -> dragX += d; change.consume() }
                }
                .semantics { contentDescription = L("Estilo do Tocando agora") + ": " + label },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row {
                for (st in swipeStyles) {
                    val on = st == current
                    val wDp by animateDpAsState(if (on) 18.dp else 5.dp, spring(0.8f, 400f), label = "dotW")
                    Box(Modifier.defaultMinSize(28.dp, 40.dp).pressable(0.92f) { select(st) }.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        if (on) Box(Modifier.size(wDp, 5.dp).clip(CircleShape).background(Theme.prismDiagonal))
                        else Box(Modifier.size(5.dp).clip(CircleShape).background(Color.White.copy(0.3f)))
                    }
                }
            }
            // Toque no nome do estilo: avança para o próximo (volta ao primeiro depois do último).
            Box(Modifier.weight(1f).height(40.dp).pressable(0.98f) { select(swipeStyles[(index + 1) % swipeStyles.size]) }, contentAlignment = Alignment.CenterStart) {
                Text(caption, style = Theme.font(12.5f, FontWeight.Medium, Color.White.copy(0.62f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Metadata(track: Track, lyrics: Boolean) {
    val fav = track.id in LibraryStore.favoriteIds
    val liveRadio = if (track.sourceService == "Radio") AudioPlayer.liveRadioNowPlaying else null
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (lyrics) TrackArtwork(track, Modifier.size(48.dp), 8.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(track.title, style = Theme.font(if (lyrics) 17f else 25f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!liveRadio.isNullOrEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Theme.rose))
                    Text(
                        L("Tocando agora: {0}", liveRadio),
                        style = Theme.font(if (lyrics) 13.5f else 15f, FontWeight.SemiBold, Theme.rose),
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(),
                    )
                }
            } else if (track.sourceService == "Radio") {
                // Rádio ao vivo: o artista não tem página, então sem chevron nem toque.
                Text(track.artist, style = Theme.font(if (lyrics) 14f else 19f, color = Color.White.copy(0.62f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Row(
                    Modifier.pressable(0.97f) { AppModel.navigateFromPlayer(LumeRoute.Artist(LibraryStore.mainArtist(track.artist), null)) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(track.artist, style = Theme.font(if (lyrics) 14f else 19f, color = Color.White.copy(0.62f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Icon(sf("chevron.right"), null, tint = Color.White.copy(0.5f), modifier = Modifier.size(if (lyrics) 14.dp else 18.dp))
                }
            }
        }
        // curtir (sem círculo de vidro: só o coração, 25 pt, como no iPhone)
        Box(Modifier.size(Chrome.minTouch).pressable(0.86f) { LibraryStore.toggleFavorite(track) }, contentAlignment = Alignment.Center) {
            Icon(sf(if (fav) "heart.fill" else "heart"), if (fav) L("Remover das curtidas") else L("Curtir"), tint = if (fav) Theme.rose else Color.White, modifier = Modifier.size(if (lyrics) 22.dp else 28.dp))
        }
    }
}

@Composable
private fun Transport(lyrics: Boolean, tight: Boolean) {
    val playSize = if (tight) 66.dp else if (lyrics) 70.dp else 78.dp
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TransportIcon("shuffle", L("Aleatório"), 40.dp, 44.dp, 17.dp, if (AudioPlayer.shuffleEnabled) Theme.accent else Color.White.copy(0.34f)) { Haptics.selection(); AudioPlayer.shuffleEnabled = !AudioPlayer.shuffleEnabled }
            val isPodcast = AudioPlayer.currentTrack?.sourceService == "Podcast"
            TransportIcon(if (isPodcast) "gobackward.15" else "backward.fill", if (isPodcast) L("Voltar 15s") else L("Anterior"), 60.dp, 56.dp, if (isPodcast) 32.dp else 38.dp, Color.White, 0.82f) {
                if (isPodcast) {
                    Haptics.light()
                    AudioPlayer.seek((com.adriano.lumemusic.audio.PlaybackClock.currentTime - 15.0).coerceAtLeast(0.0))
                } else {
                    AudioPlayer.previousTrack()
                }
            }
            Box(
                Modifier.size(playSize).shadow(14.dp, CircleShape, ambientColor = Color.Black.copy(0.28f), spotColor = Color.Black.copy(0.28f)).clip(CircleShape).background(Color.White)
                    .pressable(0.92f) { AudioPlayer.togglePlayPause() },
                contentAlignment = Alignment.Center,
            ) {
                if (AudioPlayer.isLoading) CircularProgressIndicator(Modifier.size(32.dp), color = Theme.onPrism, strokeWidth = 3.dp)
                else Icon(
                    sf(if (AudioPlayer.isPlaying) "pause.fill" else "play.fill"),
                    if (AudioPlayer.isPlaying) L("Pausar") else L("Tocar"),
                    tint = Theme.onPrism,
                    modifier = Modifier.size(playSize * 0.50f).offset(x = if (AudioPlayer.isPlaying) 0.dp else 2.dp),
                )
            }
            TransportIcon(if (isPodcast) "goforward.30" else "forward.fill", if (isPodcast) L("Avançar 30s") else L("Próxima"), 60.dp, 56.dp, if (isPodcast) 32.dp else 38.dp, Color.White, 0.82f) {
                if (isPodcast) {
                    Haptics.light()
                    val dur = com.adriano.lumemusic.audio.PlaybackClock.duration
                    val target = com.adriano.lumemusic.audio.PlaybackClock.currentTime + 30.0
                    AudioPlayer.seek(if (dur > 0) target.coerceAtMost(dur) else target)
                } else {
                    AudioPlayer.nextTrack()
                }
            }
            TransportIcon(if (AudioPlayer.repeatMode == RepeatMode.ONE) "repeat.1" else "repeat", L("Repetir"), 40.dp, 44.dp, 17.dp, if (AudioPlayer.repeatMode != RepeatMode.OFF) Theme.accent else Color.White.copy(0.34f)) { Haptics.selection(); AudioPlayer.repeatMode = AudioPlayer.repeatMode.next }
        }
    }
}

@Composable
private fun TransportIcon(name: String, desc: String, boxW: Dp, boxH: Dp, icon: Dp, tint: Color, press: Float = 0.94f, onClick: () -> Unit) {
    Box(Modifier.size(boxW, boxH).pressable(press) { onClick() }, contentAlignment = Alignment.Center) { Icon(sf(name), desc, tint = tint, modifier = Modifier.size(icon)) }
}

/** Rodapé (Letra · Saída · Sugestões · Fila): ícone + rótulo, cada coisa num lugar só. */
@Composable
private fun BottomRow() {
    val lyricsOn = AppModel.playerTab == PlayerSurfaceTab.LYRICS
    val showSuggest = !com.adriano.lumemusic.ui.SuggestionsModel.unavailable(AudioPlayer.currentTrack)
    var showOutput by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            FooterItem(sf(if (lyricsOn) "quote.bubble.fill" else "quote.bubble"), L("Letra"), if (lyricsOn) Theme.accent else Color.White.copy(0.62f), Modifier.weight(1f)) {
                Haptics.selection(); AppModel.playerTab = if (lyricsOn) AppModel.playerStyle else PlayerSurfaceTab.LYRICS
            }
            FooterItem(Icons.Rounded.Airplay, L("Saída"), Color.White.copy(0.62f), Modifier.weight(1f)) { Haptics.selection(); showOutput = true }
            if (AudioPlayer.sleepRemainingSeconds > 0) {
                FooterItem(sf("moon.zzz.fill"), Theme.formatTime(AudioPlayer.sleepRemainingSeconds.toDouble()), Theme.accent, Modifier.weight(1f)) { Haptics.light(); AppModel.tabletSheet = "sleep" }
            }
            FooterItem(sf("sparkles"), L("Sugestões"), Color.White.copy(0.62f), Modifier.weight(1f).alpha(if (showSuggest) 1f else 0.4f), enabled = showSuggest) {
                Haptics.light(); AppModel.suggestionsTrack = null; AppModel.showSuggestions = true
            }
            FooterItem(sf("list.bullet"), L("Fila"), Color.White.copy(0.62f), Modifier.weight(1f)) { Haptics.light(); AppModel.showQueue = true }
        }
    }
    if (showOutput) OutputSheet { showOutput = false }
}

@Composable
private fun FooterItem(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, tint: Color, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        modifier.height(46.dp).pressable(0.92f) { if (enabled) onClick() },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.height(26.dp), contentAlignment = Alignment.Center) { Icon(icon, title, tint = tint, modifier = Modifier.size(23.dp)) }
        Spacer(Modifier.height(3.dp))
        Text(title, style = Theme.font(11f, FontWeight.Medium, tint), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }
}

/**
 * "Saída": no Android o seletor de saída do sistema (fones, Bluetooth, caixas) e, na mesma folha, os atalhos que antes ficavam
 * soltos na fileira de baixo (timer de dormir, velocidade e equalizador), para nada se perder no visual novo.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun OutputSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val state = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = state,
        containerColor = Color(0xFF17171C), contentColor = Color.White,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(L("Saída"), style = Theme.font(18f, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
            OutputRow("speaker.box", L("Saída de áudio")) { onDismiss(); openSystemOutputSwitcher(ctx) }
            val sleepOn = AudioPlayer.sleepTimerOption != SleepTimerOption.OFF
            OutputRow("moon.zzz", L("Timer de dormir"), if (AudioPlayer.sleepRemainingSeconds > 0) Theme.formatTime(AudioPlayer.sleepRemainingSeconds.toDouble()) else null, sleepOn) { onDismiss(); AppModel.tabletSheet = "sleep" }
            OutputRow("slider.vertical.3", L("Equalizador")) { onDismiss(); AppModel.navigateFromPlayer(LumeRoute.Equalizer) }
            Text(L("Velocidade"), style = Theme.font(12f, FontWeight.SemiBold, Color.White.copy(0.62f)), modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (sp in listOf(0.75f, 1f, 1.25f, 1.5f, 2f)) {
                    val on = abs(AudioPlayer.playbackRate - sp) < 0.01f
                    Box(
                        Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (on) Theme.prismDiagonal else androidx.compose.ui.graphics.SolidColor(Color.White.copy(0.08f)), RoundedCornerShape(14.dp))
                            .pressable(0.94f) { Haptics.selection(); AudioPlayer.setRate(sp) },
                        contentAlignment = Alignment.Center,
                    ) { Text(if (sp == 1f) "1×" else "${sp.toString().trimEnd('0').trimEnd('.')}×", style = Theme.font(14f, FontWeight.Bold, if (on) Theme.onPrism else Color.White), maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

@Composable
private fun OutputRow(icon: String, title: String, trailing: String? = null, active: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp)).pressable(0.98f) { onClick() }.padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(sf(icon), null, tint = if (active) Theme.accent else Color.White.copy(0.8f), modifier = Modifier.size(22.dp))
        Text(title, style = Theme.font(16f, FontWeight.Medium, Color.White), modifier = Modifier.weight(1f), maxLines = 1)
        if (trailing != null) Text(trailing, style = Theme.font(14f, FontWeight.SemiBold, Theme.accent))
    }
}

/** Abre o seletor de saída do sistema (Android 14+), o painel de mídia (11+) ou, no pior caso, os ajustes de Bluetooth. */
private fun openSystemOutputSwitcher(ctx: android.content.Context) {
    try {
        if (android.os.Build.VERSION.SDK_INT >= 34) { android.media.MediaRouter2.getInstance(ctx).showSystemOutputSwitcher(); return }
    } catch (_: Throwable) {}
    try {
        val i = android.content.Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
            .putExtra("com.android.settings.panel.extra.PACKAGE_NAME", ctx.packageName).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i); return
    } catch (_: Throwable) {}
    try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
}

/** Barra de progresso: 5 dp com bolinha de 13 dp; ao arrastar vira 9 dp / 20 dp. Só ela recompõe a cada tick do relógio. */
@Composable
private fun SeekBar(modifier: Modifier) {
    var dragging by remember { mutableStateOf(false) }
    var dragFrac by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    val dur = PlaybackClock.duration
    val frac = if (dragging) dragFrac else if (dur > 0) (PlaybackClock.currentTime / dur).toFloat().coerceIn(0f, 1f) else 0f
    val h by animateDpAsState(if (dragging) 9.dp else 5.dp, spring(0.8f, 600f), label = "seekH")
    val knob by animateDpAsState(if (dragging) 20.dp else 13.dp, spring(0.8f, 600f), label = "seekK")
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(
                Modifier.fillMaxWidth().height(28.dp).onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
                    .pointerInput(dur) { detectTapGestures { o -> if (dur > 0) AudioPlayer.seek(dur * (o.x / width).coerceIn(0f, 1f)) } }
                    .pointerInput(dur) {
                        detectDragGestures(
                            onDragStart = { o -> Haptics.light(); dragging = true; dragFrac = (o.x / width).coerceIn(0f, 1f) },
                            onDragEnd = { if (dur > 0) AudioPlayer.seek(dur * dragFrac); dragging = false },
                            onDragCancel = { dragging = false },
                        ) { change, _ -> dragFrac = (change.position.x / width).coerceIn(0f, 1f); change.consume() }
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.fillMaxWidth().height(h).clip(CircleShape).background(Color.White.copy(0.2f)))
                Box(Modifier.fillMaxWidth(frac).height(h).clip(CircleShape).background(Color.White.copy(if (dragging) 1f else 0.88f)))
                Box(
                    Modifier.offset { androidx.compose.ui.unit.IntOffset((((width * frac).coerceIn(knob.toPx() / 2f, (width - knob.toPx() / 2f).coerceAtLeast(knob.toPx() / 2f))) - knob.toPx() / 2f).toInt(), 0) }
                        .size(knob).shadow(3.dp, CircleShape).background(Color.White, CircleShape),
                )
            }
            val cur = if (dragging) dur * dragFrac else PlaybackClock.currentTime
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(Theme.formatTime(cur), style = Theme.font(12f, FontWeight.Medium, Color.White.copy(0.62f)), modifier = Modifier.widthIn(min = 48.dp))
                    Spacer(Modifier.weight(1f))
                    Text("-" + Theme.formatTime(maxOf(0.0, dur - cur)), style = Theme.font(12f, FontWeight.Medium, Color.White.copy(0.62f)), modifier = Modifier.widthIn(min = 48.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
                Text(AudioPlayer.currentBitrateLabel, style = Theme.font(10f, FontWeight.Bold, Color.White.copy(0.62f)), maxLines = 1, softWrap = false,
                    modifier = Modifier.widthIn(max = 160.dp).border(0.8.dp, Color.White.copy(0.55f * 0.62f + 0.1f), CircleShape).padding(horizontal = 6.dp, vertical = 1.5.dp))
            }
        }
    }
}

/** Volume do sistema (STREAM_MUSIC), com a linha de 4 dp (8 dp ao arrastar) e os botões laterais do iOS. */
@Composable
private fun VolumeRow() {
    val ctx = LocalContext.current
    val am = remember { ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }
    val maxV = remember { am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var level by remember { mutableFloatStateOf(am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / maxV.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    var width by remember { mutableFloatStateOf(1f) }
    val barH by animateDpAsState(if (dragging) 8.dp else 4.dp, spring(0.8f, 600f), label = "volH")
    LaunchedEffect(Unit) {
        while (true) {
            if (!dragging) level = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / maxV.toFloat()
            kotlinx.coroutines.delay(500)
        }
    }
    fun applyLevel(v: Float) {
        val c = v.coerceIn(0f, 1f)
        level = c
        am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(c * maxV), 0)
    }
    fun set(x: Float) = applyLevel(x / width)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(36.dp).pressable(0.88f) { Haptics.light(); applyLevel(level - 0.1f) }, contentAlignment = Alignment.Center) {
                Icon(sf("speaker.fill"), L("Diminuir volume"), tint = Color.White.copy(0.62f), modifier = Modifier.size(14.dp))
            }
            Box(
                Modifier.weight(1f).height(32.dp).onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
                    .pointerInput(Unit) { detectTapGestures { set(it.x) } }
                    .pointerInput(Unit) { detectDragGestures(onDragStart = { dragging = true; set(it.x) }, onDragEnd = { dragging = false }, onDragCancel = { dragging = false }) { c, _ -> set(c.position.x); c.consume() } },
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.fillMaxWidth().height(barH).clip(CircleShape).background(Color.White.copy(0.2f)))
                Box(Modifier.fillMaxWidth(level).height(barH).clip(CircleShape).background(Color.White.copy(if (dragging) 0.98f else 0.78f)))
            }
            Box(Modifier.size(36.dp).pressable(0.88f) { Haptics.light(); applyLevel(level + 0.1f) }, contentAlignment = Alignment.Center) {
                Icon(sf("speaker.wave.3.fill"), L("Aumentar volume"), tint = Color.White.copy(0.62f), modifier = Modifier.size(15.dp))
            }
        }
    }
}
