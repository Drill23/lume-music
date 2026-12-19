package com.adriano.lumemusic.ui.screens

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.AudioRouteManager
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.SoundProfile
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.PrismChip
import com.adriano.lumemusic.ui.TrackArtwork
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * 6.0 · Modo Carro (Cockpit automotivo completo e responsivo — paridade total com o iOS).
 * Adapta botões, capa e tipografia dinamicamente de telas compactas (360 dp) até tablets (13").
 */
@Composable
fun CarModeScreen() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("studio8", 0) }
    val stages = remember { mapOf(0 to "Capa",13 to "Álbum",1 to "Vinil",3 to "Cassete",15 to "CD Prisma",16 to "CD Carpas",17 to "Espiral",18 to "Água-viva",19 to "Betta",20 to "Íris") }
    var carStage by remember(LibraryStore.stage) { mutableStateOf(LibraryStore.stage?.mode ?: prefs.getInt("car.stage.v1",0).takeIf { it in stages } ?: 0) }
    var chooseStage by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var nightSafe by remember { mutableStateOf(false) }
    var showDrawer by remember { mutableStateOf(false) }
    var drawerTab by remember { mutableStateOf("queue") }
    var showHint by remember { mutableStateOf(true) }
    var hudIcon by remember { mutableStateOf<String?>(null) }
    var hudLabel by remember { mutableStateOf<String?>(null) }
    var hudJob by remember { mutableStateOf<Job?>(null) }
    var clockStr by remember { mutableStateOf(formatClock()) }

    fun flashHud(icon: String, label: String) {
        hudJob?.cancel()
        hudIcon = icon
        hudLabel = label
        hudJob = scope.launch {
            delay(950)
            hudIcon = null
            hudLabel = null
        }
    }

    DisposableEffect(Unit) {
        val act = ctx as? Activity
        act?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        AudioRouteManager.refreshRoute(applyProfile = false)
        RadioFavoritesStore.ensureLoaded(ctx)
        onDispose {
            act?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            clockStr = formatClock()
            delay(15_000)
        }
    }

    LaunchedEffect(Unit) {
        delay(6000)
        showHint = false
    }

    val pal = AudioPlayer.palette
    val track = AudioPlayer.currentTrack

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF07080F)),
    ) {
        val w = maxWidth
        val h = maxHeight
        val landscape = w > h
        val isTablet = minOf(w, h) >= 600.dp
        val isCompactW = w < 390.dp
        val isCompactH = h < 720.dp

        if (!nightSafe) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                pal.vibrant.copy(0.46f),
                                pal.vibrant2.copy(0.26f),
                                Color(0xFF06060C),
                            ),
                        ),
                    ),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(if (nightSafe) 0.78f else 0.24f),
                            Color.Black.copy(if (nightSafe) 0.92f else 0.74f),
                        ),
                    ),
                ),
        )

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Barra superior automotiva
            val topBtn = if (isTablet) 50.dp else if (isCompactW) 40.dp else 44.dp
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (landscape) 24.dp else if (isCompactW) 16.dp else 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isCompactW) 8.dp else 10.dp),
            ) {
                Text(clockStr, style = Theme.font(if (isTablet) 30f else if (isCompactW) 22f else 25f, FontWeight.Bold, Color.White))

                Row(
                    Modifier
                        .weight(1f, fill = false)
                        .height(if (isTablet) 38.dp else 34.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(0.11f))
                        .border(1.dp, Color.White.copy(0.16f), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(sf(AudioRouteManager.currentDeviceIcon), null, tint = Theme.lavender, modifier = Modifier.size(14.dp))
                    Text(
                        AudioRouteManager.currentDeviceName,
                        style = Theme.font(if (isCompactW) 12f else 13.5f, FontWeight.SemiBold, Color.White.copy(0.92f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.weight(1f))
                Box {
                    androidx.compose.material3.IconButton(onClick = { chooseStage=true },modifier=Modifier.size(topBtn).clip(CircleShape).background(Color.White.copy(.11f))) {
                        Icon(sf("photo.on.rectangle.angled"),L("Palco"),tint=Color.White,modifier=Modifier.size(20.dp))
                    }
                    androidx.compose.material3.DropdownMenu(expanded=chooseStage,onDismissRequest={chooseStage=false}) {
                        stages.forEach { (id, label) ->
                            androidx.compose.material3.DropdownMenuItem(text={ Text((if(id==carStage) "✓  " else "")+L(label)) },onClick={
                                chooseStage=false; carStage=id; LibraryStore.selectStage(id); prefs.edit().putInt("car.stage.v1",id).apply()
                            })
                        }
                    }
                }

                Box(
                    Modifier
                        .size(topBtn)
                        .clip(CircleShape)
                        .background(if (nightSafe) Theme.lavender.copy(0.26f) else Color.White.copy(0.11f))
                        .border(1.dp, Color.White.copy(0.18f), CircleShape)
                        .pressable(0.92f) {
                            Haptics.selection()
                            nightSafe = !nightSafe
                            flashHud(if (nightSafe) "moon.stars.fill" else "sun.max.fill", if (nightSafe) L("Brilho reduzido") else L("Brilho padrão"))
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(sf("moon.stars.fill"), L("Brilho noturno"), tint = if (nightSafe) Theme.lavender else Color.White, modifier = Modifier.size(18.dp))
                }

                Box(
                    Modifier
                        .size(topBtn)
                        .clip(CircleShape)
                        .background(Color.White.copy(0.15f))
                        .border(1.dp, Color.White.copy(0.20f), CircleShape)
                        .pressable(0.92f) {
                            Haptics.light()
                            AppModel.showCarMode = false
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(sf("xmark"), L("Sair do Modo Carro"), tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }

            if (landscape) {
                val artSide = minOf(h * 0.54f, w * 0.30f, if (isTablet) 340.dp else 205.dp)
                val compactLand = h < 420.dp
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = if (isTablet) 28.dp else 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (isTablet) 30.dp else 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.fillMaxHeight().weight(0.38f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        CarArtworkGestureBox(
                            stage = carStage, onFallback = { carStage = 0 }, track = track,
                            side = artSide,
                            onNext = { AudioPlayer.nextTrack(); flashHud("forward.end.fill", L("Próxima")) },
                            onPrev = { AudioPlayer.previousTrack(); flashHud("backward.end.fill", L("Anterior")) },
                            onToggle = {
                                AudioPlayer.togglePlayPause()
                                flashHud(if (AudioPlayer.isPlaying) "play.fill" else "pause.fill", if (AudioPlayer.isPlaying) L("Tocando") else L("Pausado"))
                            },
                            onOpenDrawer = { showDrawer = true },
                        )
                        if (showHint) {
                            Text(
                                L("Deslize ←/→ · 2× pausa · ↑ Fila"),
                                style = Theme.font(11.5f, color = Color.White.copy(0.6f)),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }

                    Column(
                        Modifier.weight(0.62f),
                        verticalArrangement = Arrangement.spacedBy(if (compactLand) 8.dp else 12.dp),
                    ) {
                        CarTrackMeta(track, centered = false, isTablet = isTablet, compact = compactLand)
                        CarLiveLyricLine(compact = compactLand)
                        CarProgressBar(compact = compactLand)
                        CarTransportControls(isTablet = isTablet, compact = compactLand || isCompactW, onFlash = ::flashHud)
                        CarQuickStrip(compact = compactLand, isTablet = isTablet, onOpenDrawer = { showDrawer = true }, onFlash = ::flashHud)
                    }
                }
            } else {
                val hPad = if (isCompactW) 16.dp else 20.dp
                val colMax = if (isTablet) 600.dp else w
                val artSide = when {
                    isTablet -> minOf(colMax * 0.60f, h * 0.34f, 340.dp)
                    isCompactH -> minOf((w - hPad * 2) * 0.56f, maxOf(138.dp, h * 0.24f))
                    else -> minOf((w - hPad * 2) * 0.66f, maxOf(175.dp, h * 0.28f))
                }
                Column(
                    Modifier
                        .weight(1f)
                        .widthIn(max = colMax)
                        .fillMaxWidth()
                        .padding(horizontal = hPad, vertical = if (isCompactH) 4.dp else 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CarArtworkGestureBox(
                            stage = carStage, onFallback = { carStage = 0 }, track = track,
                            side = artSide,
                            onNext = { AudioPlayer.nextTrack(); flashHud("forward.end.fill", L("Próxima")) },
                            onPrev = { AudioPlayer.previousTrack(); flashHud("backward.end.fill", L("Anterior")) },
                            onToggle = {
                                AudioPlayer.togglePlayPause()
                                flashHud(if (AudioPlayer.isPlaying) "play.fill" else "pause.fill", if (AudioPlayer.isPlaying) L("Tocando") else L("Pausado"))
                            },
                            onOpenDrawer = { showDrawer = true },
                        )
                        if (showHint) {
                            Text(
                                if (isCompactW) L("Deslize capa · 2× pausa · ↑ Fila") else L("Deslize na capa para trocar · 2× toques pausa · ↑ Fila"),
                                style = Theme.font(12f, color = Color.White.copy(0.62f)),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (isCompactH) 7.dp else 10.dp)) {
                        CarTrackMeta(track, centered = true, isTablet = isTablet, compact = isCompactH)
                        CarLiveLyricLine(compact = isCompactH)
                        CarProgressBar(compact = isCompactH)
                    }

                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (isCompactH) 10.dp else 14.dp)) {
                        CarTransportControls(isTablet = isTablet, compact = isCompactW || isCompactH, onFlash = ::flashHud)
                        CarQuickStrip(compact = isCompactW || isCompactH, isTablet = isTablet, onOpenDrawer = { showDrawer = true }, onFlash = ::flashHud)
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = hudIcon != null && hudLabel != null,
            enter = fadeIn() + scaleIn(initialScale = 0.85f),
            exit = fadeOut() + scaleOut(targetScale = 0.88f),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                Modifier
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xD8141422))
                    .border(1.dp, Color.White.copy(0.24f), RoundedCornerShape(28.dp))
                    .padding(horizontal = 32.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                hudIcon?.let { Icon(sf(it), null, tint = Color.White, modifier = Modifier.size(44.dp)) }
                hudLabel?.let { Text(it, style = Theme.font(18f, FontWeight.Bold, Color.White)) }
            }
        }
    }

    if (showDrawer) {
        CarQuickDrawer(
            selectedTab = drawerTab,
            onSelectTab = { drawerTab = it },
            onDismiss = { showDrawer = false },
        )
    }
}

@Composable
private fun CarArtworkGestureBox(
    stage: Int, onFallback: () -> Unit,
    track: Track?,
    side: Dp,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onToggle: () -> Unit,
    onOpenDrawer: () -> Unit,
) {
    var totalDx by remember { mutableFloatStateOf(0f) }
    var totalDy by remember { mutableFloatStateOf(0f) }
    val shape = RoundedCornerShape(24.dp)

    Box(
        Modifier
            .size(side)
            .shadow(22.dp, shape)
            .clip(shape)
            .background(Color.White.copy(0.08f))
            .border(1.2.dp, Color.White.copy(0.24f), shape)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    Haptics.medium()
                    onToggle()
                })
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { totalDx = 0f; totalDy = 0f },
                    onDragEnd = {
                        if (abs(totalDx) > abs(totalDy) && abs(totalDx) > 90f) {
                            Haptics.medium()
                            if (totalDx < 0) onNext() else onPrev()
                        } else if (totalDy < -90f && abs(totalDy) > abs(totalDx)) {
                            Haptics.light()
                            onOpenDrawer()
                        }
                        totalDx = 0f; totalDy = 0f
                    },
                ) { change, dragAmount ->
                    change.consume()
                    totalDx += dragAmount.x
                    totalDy += dragAmount.y
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (track != null) {
            if (stage == 0) TrackArtwork(track, Modifier.fillMaxSize(), 24.dp)
            else {
                androidx.compose.runtime.key(stage) {
                    StudioPlayer(tv=false,close={},classic=onFallback,carStage=stage)
                }
                // Keep the native parent in charge of all swipes and double taps.
                Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } })
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(sf("car.fill"), null, tint = Theme.lavender, modifier = Modifier.size(42.dp))
                Text(L("Escolha um Mix abaixo"), style = Theme.font(14f, FontWeight.SemiBold, Color.White.copy(0.8f)))
            }
        }
    }
}

@Composable
private fun CarTrackMeta(track: Track?, centered: Boolean, isTablet: Boolean, compact: Boolean) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            track?.title ?: L("Modo Carro Lume"),
            style = Theme.font(if (isTablet) 32f else if (compact) 22f else 26f, FontWeight.Bold, Color.White),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val liveSub = if (track?.sourceService == "Radio") AudioPlayer.liveRadioNowPlaying else null
        if (!liveSub.isNullOrEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Theme.rose))
                Text(
                    L("Tocando agora: {0}", liveSub),
                    style = Theme.font(if (isTablet) 19f else if (compact) 14.5f else 17f, FontWeight.SemiBold, Theme.rose),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Text(
                track?.artist ?: L("Pronto para dirigir"),
                style = Theme.font(if (isTablet) 20f else if (compact) 15.5f else 18f, FontWeight.SemiBold, Color.White.copy(0.76f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CarLiveLyricLine(compact: Boolean) {
    val lyr = AudioPlayer.lyrics
    val trId = AudioPlayer.currentTrack?.id.orEmpty()
    if (lyr == null || !lyr.synced || lyr.lines.isEmpty()) return
    val off = LibraryStore.lyricsOffset(trId)
    val t = PlaybackClock.currentTime + 0.3 + off
    var best = -1
    for (i in lyr.lines.indices) {
        if (lyr.lines[i].time <= t) best = i else break
    }
    val line = lyr.lines.getOrNull(best)?.text?.trim().orEmpty()
    if (line.isEmpty() || line == "♪") return

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(0.09f))
            .border(1.dp, Color.White.copy(0.14f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(sf(if (AudioPlayer.karaokeEnabled) "mic.slash.fill" else "quote.bubble.fill"), null, tint = Theme.lavender, modifier = Modifier.size(14.dp))
        Text(line, style = Theme.font(if (compact) 13f else 14.5f, FontWeight.SemiBold, Color.White.copy(0.92f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CarProgressBar(compact: Boolean) {
    val isLive = AudioPlayer.currentTrack?.sourceService == "Radio"
    val dur = maxOf(1.0, PlaybackClock.duration)
    val cur = PlaybackClock.currentTime.coerceIn(0.0, dur)
    val frac = if (isLive) 1f else (cur / dur).toFloat().coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (compact) 22.dp else 26.dp)
                .pointerInput(dur, isLive) {
                    detectTapGestures { offset ->
                        if (isLive) return@detectTapGestures
                        val p = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        Haptics.light()
                        AudioPlayer.seek(p * dur)
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(if (compact) 8.dp else 10.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(0.18f)))
            Box(Modifier.fillMaxWidth(frac.coerceAtLeast(0.02f)).height(if (compact) 8.dp else 10.dp).clip(RoundedCornerShape(50)).background(Theme.prismDiagonal))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (isLive) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Theme.rose))
                    Text(L("RÁDIO AO VIVO"), style = Theme.font(12f, FontWeight.Bold, Theme.rose))
                }
                Spacer(Modifier.weight(1f))
                Text(AudioPlayer.currentBitrateLabel, style = Theme.font(12f, FontWeight.SemiBold, Color.White.copy(0.72f)))
            } else {
                Text(formatSec(cur), style = Theme.font(if (compact) 12f else 13f, FontWeight.SemiBold, Color.White.copy(0.72f)))
                Spacer(Modifier.weight(1f))
                Text("-${formatSec(maxOf(0.0, dur - cur))}", style = Theme.font(if (compact) 12f else 13f, FontWeight.SemiBold, Color.White.copy(0.72f)))
            }
        }
    }
}

@Composable
private fun CarTransportControls(isTablet: Boolean, compact: Boolean, onFlash: (String, String) -> Unit) {
    val playSize = if (isTablet) 94.dp else if (compact) 72.dp else 82.dp
    val skipSize = if (isTablet) 72.dp else if (compact) 54.dp else 62.dp
    val sideSize = if (isTablet) 56.dp else if (compact) 42.dp else 48.dp
    val track = AudioPlayer.currentTrack
    val fav = track != null && track.id in LibraryStore.favoriteIds

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            Modifier
                .size(sideSize)
                .clip(CircleShape)
                .background(if (fav) Theme.rose.copy(0.24f) else Color.White.copy(0.10f))
                .pressable(0.92f) {
                    if (track != null) {
                        Haptics.medium()
                        val added = !fav
                        LibraryStore.toggleFavorite(track)
                        onFlash(if (added) "heart.fill" else "heart.slash", if (added) L("Curtida") else L("Removida"))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(sf(if (fav) "heart.fill" else "heart"), L("Curtir"), tint = if (fav) Theme.rose else Color.White, modifier = Modifier.size(if (isTablet) 24.dp else 20.dp))
        }

        Box(
            Modifier
                .size(skipSize)
                .clip(CircleShape)
                .background(Color.White.copy(0.12f))
                .border(1.dp, Color.White.copy(0.18f), CircleShape)
                .pressable(0.92f) {
                    Haptics.medium()
                    AudioPlayer.previousTrack()
                    onFlash("backward.end.fill", L("Anterior"))
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(sf("backward.end.fill"), L("Anterior"), tint = Color.White, modifier = Modifier.size(if (isTablet) 30.dp else if (compact) 22.dp else 26.dp))
        }

        Box(
            Modifier
                .size(playSize)
                .shadow(18.dp, CircleShape, ambientColor = Theme.lavender, spotColor = Theme.lavender)
                .clip(CircleShape)
                .background(Theme.prismDiagonal)
                .pressable(0.93f) {
                    Haptics.medium()
                    if (AudioPlayer.currentTrack == null) {
                        MomentMixLauncher.launch(MomentMixKind.current(), openPlayer = false)
                    } else {
                        AudioPlayer.togglePlayPause()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (AudioPlayer.isLoading) {
                CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 3.dp)
            } else {
                Icon(
                    sf(if (AudioPlayer.isPlaying) "pause.fill" else "play.fill"),
                    L("Tocar ou pausar"),
                    tint = Theme.onPrism,
                    modifier = Modifier.size(if (isTablet) 40.dp else if (compact) 30.dp else 36.dp),
                )
            }
        }

        Box(
            Modifier
                .size(skipSize)
                .clip(CircleShape)
                .background(Color.White.copy(0.12f))
                .border(1.dp, Color.White.copy(0.18f), CircleShape)
                .pressable(0.92f) {
                    Haptics.medium()
                    AudioPlayer.nextTrack()
                    onFlash("forward.end.fill", L("Próxima"))
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(sf("forward.end.fill"), L("Próxima"), tint = Color.White, modifier = Modifier.size(if (isTablet) 30.dp else if (compact) 22.dp else 26.dp))
        }

        Box(
            Modifier
                .size(sideSize)
                .clip(CircleShape)
                .background(if (AudioPlayer.shuffleEnabled) Theme.lavender.copy(0.24f) else Color.White.copy(0.10f))
                .pressable(0.92f) {
                    Haptics.selection()
                    AudioPlayer.shuffleEnabled = !AudioPlayer.shuffleEnabled
                    onFlash("shuffle", if (AudioPlayer.shuffleEnabled) L("Aleatório ligado") else L("Aleatório desligado"))
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(sf("shuffle"), L("Aleatório"), tint = if (AudioPlayer.shuffleEnabled) Theme.lavender else Color.White, modifier = Modifier.size(if (isTablet) 24.dp else 19.dp))
        }
    }
}

@Composable
private fun CarQuickStrip(compact: Boolean, isTablet: Boolean, onOpenDrawer: () -> Unit, onFlash: (String, String) -> Unit) {
    val profile = LibraryStore.soundProfile
    val eqLabel = when (profile) {
        SoundProfile.NATURAL -> L("EQ")
        SoundProfile.BASS -> L("Grave+")
        SoundProfile.VOCAL -> L("Voz")
        SoundProfile.CINEMA -> L("3D")
        SoundProfile.NIGHT -> L("Noite")
        SoundProfile.CUSTOM -> L("Custom")
    }
    val pillH = if (isTablet) 68.dp else if (compact) 52.dp else 58.dp
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 9.dp)) {
        CarPill("list.bullet", L("Fila & Rádio"), false, pillH, isTablet, Modifier.weight(1f)) {
            Haptics.light()
            onOpenDrawer()
        }
        CarPill("slider.horizontal.3", eqLabel, profile != SoundProfile.NATURAL, pillH, isTablet, Modifier.weight(1f)) {
            val presets = listOf(SoundProfile.NATURAL, SoundProfile.BASS, SoundProfile.VOCAL, SoundProfile.CINEMA, SoundProfile.NIGHT)
            val idx = presets.indexOf(profile).takeIf { it >= 0 } ?: 0
            val next = presets[(idx + 1) % presets.size]
            AudioPlayer.applySoundProfile(next)
            onFlash("slider.horizontal.3", L(next.raw))
        }
        CarPill("mic.slash.fill", L("Karaokê"), AudioPlayer.karaokeEnabled, pillH, isTablet, Modifier.weight(1f)) {
            AudioPlayer.toggleKaraoke()
            onFlash("mic.slash.fill", if (AudioPlayer.karaokeEnabled) L("Karaokê ligado") else L("Karaokê desligado"))
        }
        CarPill("infinity", L("Rádio Auto"), AudioPlayer.autoplayRadio, pillH, isTablet, Modifier.weight(1f)) {
            Haptics.selection()
            AudioPlayer.autoplayRadio = !AudioPlayer.autoplayRadio
            onFlash("infinity", if (AudioPlayer.autoplayRadio) L("Rádio ligada") else L("Rádio desligada"))
        }
    }
}

@Composable
private fun CarPill(icon: String, label: String, active: Boolean, height: Dp, isTablet: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .height(height)
            .clip(shape)
            .then(if (active) Modifier.background(Theme.prismDiagonal) else Modifier.background(Color.White.copy(0.11f)))
            .border(1.dp, Color.White.copy(if (active) 0.35f else 0.16f), shape)
            .pressable(0.95f, onClick = onClick)
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(sf(icon), null, tint = if (active) Theme.onPrism else Color.White, modifier = Modifier.size(if (isTablet) 21.dp else 17.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, style = Theme.font(if (isTablet) 13f else 11f, FontWeight.Bold, if (active) Theme.onPrism else Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CarQuickDrawer(selectedTab: String, onSelectTab: (String) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var quickRadios by remember { mutableStateOf<List<RadioStation>>(emptyList()) }

    LaunchedEffect(selectedTab) {
        if (selectedTab == "radios" && quickRadios.isEmpty() && RadioFavoritesStore.favorites.isEmpty()) {
            quickRadios = RadioBrowserService.stations("BR", "", "", 15)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        containerColor = Color(0xFF0E0E18),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        contentColor = Color.White,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(L("Acesso Rápido"), style = Theme.font(20f, FontWeight.Bold, Color.White))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrismChip(L("Fila"), selectedTab == "queue") { onSelectTab("queue") }
                PrismChip(L("Mixes"), selectedTab == "mixes") { onSelectTab("mixes") }
                PrismChip(L("Rádios"), selectedTab == "radios") { onSelectTab("radios") }
                PrismChip(L("Curtidas"), selectedTab == "favorites") { onSelectTab("favorites") }
            }
            LazyColumn(Modifier.height(380.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (selectedTab) {
                    "queue" -> {
                        val start = (AudioPlayer.currentIndex + 1).coerceAtMost(AudioPlayer.queue.size)
                        val upNext = AudioPlayer.queue.drop(start)
                        if (upNext.isEmpty()) {
                            item { DrawerEmpty(L("Nenhuma música na fila a seguir")) }
                        } else {
                            itemsIndexed(upNext, key = { idx, tr -> "${tr.id}#$idx" }) { idx, tr ->
                                CarTrackRow(tr) {
                                    AudioPlayer.jumpToQueueIndex(start + idx)
                                    onDismiss()
                                }
                            }
                        }
                    }
                    "mixes" -> {
                        items(MomentMixKind.orderedForNow(), key = { it.name }) { kind ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.White.copy(0.08f))
                                    .pressable(0.97f) {
                                        onDismiss()
                                        MomentMixLauncher.launch(kind, openPlayer = false)
                                    }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(
                                    Modifier.size(50.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(kind.colors)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(sf(kind.icon), null, tint = Color.White, modifier = Modifier.size(24.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(L(kind.titleKey), style = Theme.font(17f, FontWeight.Bold, Color.White))
                                    Text(L(kind.subtitleKey), style = Theme.font(13f, color = Color.White.copy(0.7f)))
                                }
                                Icon(sf("play.fill"), null, tint = Theme.lavender, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    "radios" -> {
                        val list = if (RadioFavoritesStore.favorites.isNotEmpty()) RadioFavoritesStore.favorites.toList() else quickRadios
                        if (list.isEmpty()) {
                            item {
                                Box(Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.size(26.dp), color = Theme.rose, strokeWidth = 2.5.dp)
                                }
                            }
                        } else {
                            items(list, key = { it.id }) { st ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(Color.White.copy(0.08f))
                                        .pressable(0.97f) {
                                            Haptics.medium()
                                            scope.launch { RadioBrowserService.registerClick(st.id) }
                                            AudioPlayer.play(st.asTrack(), list.map { it.asTrack() }, "Rádio · ${st.country}")
                                            onDismiss()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        Modifier.size(50.dp).clip(RoundedCornerShape(14.dp)).background(Theme.prismDiagonal),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(sf("dot.radiowaves.left.and.right"), null, tint = Theme.onPrism, modifier = Modifier.size(22.dp))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(st.name, style = Theme.font(16.5f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(st.displaySubtitle, style = Theme.font(13.5f, color = Color.White.copy(0.72f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50)).background(Theme.rose.copy(0.22f)).padding(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(L("AO VIVO"), style = Theme.font(10f, FontWeight.ExtraBold, Theme.rose))
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val favs = LibraryStore.favoriteTracks.take(30)
                        if (favs.isEmpty()) item { DrawerEmpty(L("Você ainda não curtiu músicas")) }
                        else items(favs, key = { it.id }) { tr ->
                            CarTrackRow(tr) { AudioPlayer.play(tr, favs, L("Curtidas")); onDismiss() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CarTrackRow(track: Track, onClick: () -> Unit) {
    com.adriano.lumemusic.ui.SwipeSong(track) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White.copy(0.08f))
                .pressable(0.97f) { Haptics.medium(); onClick() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TrackArtwork(track, Modifier.size(50.dp), 12.dp)
            Column(Modifier.weight(1f)) {
                Text(track.title, style = Theme.font(16.5f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = Theme.font(13.5f, color = Color.White.copy(0.72f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(sf("play.fill"), null, tint = Theme.lavender, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DrawerEmpty(msg: String) {
    Text(msg, style = Theme.font(15f, color = Color.White.copy(0.6f)), modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp), textAlign = TextAlign.Center)
}

private fun formatClock(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

private fun formatSec(sec: Double): String {
    val s = sec.toInt().coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
