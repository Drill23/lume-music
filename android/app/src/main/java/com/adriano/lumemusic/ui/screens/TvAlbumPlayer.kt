package com.adriano.lumemusic.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.*
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.theme.LocalDark
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf

@Immutable
private class AlbumStagePalette(
    val isDark: Boolean,
    val bg: Brush,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val glass: Color,
    val glassEdge: Color,
    val filledBg: Color,
    val onFilled: Color,
    val paneBg: Color,
    val scrim: Color,
    val shadow1: Color,
    val shadow2: Color,
    val vinylShadow: Color,
    val progressTrack: Color,
    val thumbCore: Color,
)

private val LightAlbumPalette = AlbumStagePalette(
    isDark = false,
    bg = Brush.linearGradient(listOf(Color(0xFFF7F8FF), Color(0xFFE1F0FA), Color(0xFFCCDFF1))),
    ink = Color(0xFF172E4D),
    muted = Color(0xFF455C71),
    accent = Color(0xFFB22E63),
    glass = Color(0x96FFFFFF),
    glassEdge = Color(0x18172E4D),
    filledBg = Color(0xFF172E4D),
    onFilled = Color.White,
    paneBg = Color(0xFFF4F8FF),
    scrim = Color(0x85172E4D),
    shadow1 = Color(0x16172E4D),
    shadow2 = Color(0x1E172E4D),
    vinylShadow = Color(0x30172E4D),
    progressTrack = Color(0x2E172E4D),
    thumbCore = Color.White,
)

private val DarkAlbumPalette = AlbumStagePalette(
    isDark = true,
    bg = Brush.linearGradient(listOf(Color(0xFF0B0F1A), Color(0xFF131C30), Color(0xFF090D16))),
    ink = Color(0xFFF4F7FC),
    muted = Color(0xFF9FB2C8),
    accent = Color(0xFFFF6BA0),
    glass = Color(0x1EFFFFFF),
    glassEdge = Color(0x28FFFFFF),
    filledBg = Color(0xFFF4F7FC),
    onFilled = Color(0xFF0B101B),
    paneBg = Color(0xFF131B2C),
    scrim = Color(0xA604070D),
    shadow1 = Color(0x4D000000),
    shadow2 = Color(0x66000000),
    vinylShadow = Color(0x70000000),
    progressTrack = Color(0x30FFFFFF),
    thumbCore = Color(0xFF0B101B),
)

private val LocalAlbumStagePalette = staticCompositionLocalOf { LightAlbumPalette }

@Composable
internal fun TvAlbumPlayer(
    track: Track, nav: TvNav, back: () -> Unit, artist: (String) -> Unit,
    studio: (openScenes: Boolean) -> Unit, classic: () -> Unit,
) {
    val stPal = if (LocalDark.current) DarkAlbumPalette else LightAlbumPalette
    CompositionLocalProvider(LocalAlbumStagePalette provides stPal) {
        TvAlbumPlayerBody(track, nav, back, artist, studio, classic)
    }
}

@Composable
private fun TvAlbumPlayerBody(
    track: Track, nav: TvNav, back: () -> Unit, artist: (String) -> Unit,
    studio: (openScenes: Boolean) -> Unit, classic: () -> Unit,
) {
    val p = LocalAlbumStagePalette.current
    val art = AudioPlayer.currentArtwork.ifBlank { track.artworkURL }
    val radio = track.sourceService == "Radio"
    val album = track.album.takeIf { name -> name.any { it.isLetterOrDigit() } }.orEmpty()
    var pane by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val fav by remember(track.id) { derivedStateOf { track.id in LibraryStore.favoriteIds } }
    LaunchedEffect(pane) {
        if (pane.isEmpty()) {
            withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
    }
    BackHandler(pane.isNotEmpty()) { pane = "" }
    Box(Modifier.fillMaxSize().background(p.bg)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 20.dp)
            .focusProperties { canFocus = pane.isEmpty() }) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RecordButton("chevron.down", L("Voltar"), action = back)
                Icon(sf("waveform"), null, tint = p.accent, modifier = Modifier.size(22.dp))
                TvText("Lume Music", 18f, FontWeight.Bold, p.ink, Modifier.weight(1f))
                RecordLoadingBadge()
                RecordButton(if (fav) "heart.fill" else "heart", L("Curtir"), active = fav) {
                    LibraryStore.toggleFavorite(track)
                }
                RecordButton("sparkles", L("Palcos"), caption = true) { studio(true) }
                if (!radio && album.isNotBlank()) {
                    RecordButton("compactdisc", L("Álbum"), caption = true) {
                        back()
                        nav.openDetail(TvDetail.Album(AlbumShowcase("now:" + track.id, track.album, track.artist, art)))
                    }
                }
                RecordButton("slider.horizontal.3", L("Ajustes")) {
                    back()
                    nav.goSection(TvSection.SETTINGS)
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TvText(album.ifBlank { AudioPlayer.contextLabel().ifBlank { "Lume Music" } }.uppercase(),
                        14f, FontWeight.Bold, p.muted, Modifier.fillMaxWidth())
                    TvText(track.title, if (track.title.length > 32) 36f else 46f, FontWeight.Bold,
                        p.ink, Modifier.fillMaxWidth(), maxLines = 2)
                    val st = rememberTvFocusState()
                    val link = if (radio || track.artist.isBlank()) Modifier else Modifier.tvFocusTarget(st) {
                        artist(LibraryStore.mainArtist(track.artist))
                    }
                    TvText(
                        track.artist, 23f, FontWeight.Medium, if (st.focused) p.onFilled else p.muted,
                        link
                            .background(if (st.focused) p.filledBg else Color.Transparent, CircleShape)
                            .padding(horizontal = if (st.focused) 10.dp else 0.dp, vertical = if (st.focused) 2.dp else 0.dp),
                    )
                    RecordLyrics(track, false)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    val side = minOf(maxWidth / 1.40f, maxHeight - 12.dp)
                    Box(Modifier.width(side * 1.40f).height(side)) {
                        // Pre-render the 30-groove vinyl + soft shadow once per size into a cached bitmap (1 GPU quad).
                        Spacer(
                            Modifier.size(side * .96f).align(Alignment.CenterEnd).drawWithCache {
                                val px = size.minDimension.toInt().coerceIn(64, 560)
                                val bmp = ImageBitmap(px, px)
                                val cv = androidx.compose.ui.graphics.Canvas(bmp)
                                CanvasDrawScope().draw(this, layoutDirection, cv, Size(px.toFloat(), px.toFloat())) {
                                    val c = Offset(px / 2f, px / 2f)
                                    val r = px * 0.465f
                                    drawCircle(
                                        Brush.radialGradient(listOf(p.vinylShadow, Color.Transparent), center = Offset(c.x + px * 0.01f, c.y + px * 0.018f), radius = px * 0.50f),
                                        radius = px * 0.50f, center = Offset(c.x + px * 0.01f, c.y + px * 0.018f),
                                    )
                                    val dark = Color(0xFF10131F)
                                    drawCircle(
                                        Brush.sweepGradient(listOf(dark, Color(0xFF555867), dark, Color.Black,
                                            Color(0xFF454A5A), dark, Color(0xFF666B7A), dark), center = c),
                                        radius = r, center = c,
                                    )
                                    val line = Stroke((px / 420f).coerceAtLeast(0.75f))
                                    for (i in 1..30) drawCircle(Color.White.copy(.12f), r * (1f - .022f * i), center = c, style = line)
                                    if (p.isDark) drawCircle(Color.White.copy(.20f), r, center = c, style = Stroke((px / 260f).coerceAtLeast(1f)))
                                    drawCircle(p.accent, r * .31f, center = c)
                                    drawCircle(Color.White, r * .035f, center = c)
                                }
                                onDrawBehind {
                                    drawImage(bmp, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium)
                                }
                            },
                        )
                        // Soft ambient shadow drawn directly without allocating a Skia Gaussian shadow RenderTarget.
                        Box(
                            Modifier.size(side).drawBehind {
                                val cr = CornerRadius(18.dp.toPx(), 18.dp.toPx())
                                drawRoundRect(p.shadow1, Offset(0f, 6.dp.toPx()), Size(size.width, size.height), cr)
                                drawRoundRect(p.shadow2, Offset(0f, 3.dp.toPx()), Size(size.width, size.height), cr)
                            },
                        ) {
                            ArtworkImage(art, Modifier.fillMaxSize(), 18.dp, sizePx = 480)
                        }
                    }
                }
            }
            RecordProgress(radio)
            Row(Modifier.fillMaxWidth().height(74.dp), verticalAlignment = Alignment.CenterVertically) {
                RecordNextUp(Modifier.weight(1f))
                RecordTransport(focus)
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    RecordButton("quote.bubble", L("Letra")) { pane = "lyrics" }
                    RecordButton("list.bullet", L("Fila")) { pane = "queue" }
                    RecordButton("ellipsis", L("Mais")) { pane = "more" }
                }
            }
        }
        if (pane.isNotEmpty()) {
            Box(Modifier.fillMaxSize().background(p.scrim).padding(24.dp), contentAlignment = Alignment.CenterEnd) {
                if (pane == "queue") TvQueuePanel { pane = "" }
                else {
                    val close = rememberInitialFocus(pane)
                    Column(Modifier.width(if (pane == "lyrics") 570.dp else 320.dp)
                        .background(p.paneBg, RoundedCornerShape(22.dp))
                        .border(1.dp, p.glassEdge, RoundedCornerShape(22.dp))
                        .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        RecordButton("chevron.down", L("Voltar"), caption = true, request = close) { pane = "" }
                        if (pane == "lyrics") RecordLyrics(track, true)
                        else {
                            RecordButton("sparkles", L("Palcos"), caption = true) { pane = ""; studio(true) }
                            RecordButton("compactdisc", L("Capa") + " · " + L("Vinil") + " · K7", caption = true) { pane = ""; classic() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordLoadingBadge() {
    if (AudioPlayer.isLoading) TvText(L("Carregando…"), 14f, FontWeight.Medium, LocalAlbumStagePalette.current.muted)
}

@Composable
private fun RecordNextUp(modifier: Modifier) {
    val p = LocalAlbumStagePalette.current
    val next = AudioPlayer.queue.getOrNull(AudioPlayer.currentIndex + 1)
    Row(modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (next != null) {
            ArtworkImage(next.artworkURL, Modifier.size(50.dp), 9.dp, sizePx = 110)
            Column(Modifier.weight(1f)) {
                TvText(L("A SEGUIR"), 12f, FontWeight.Bold, p.muted)
                TvText(next.title, 16f, FontWeight.SemiBold, p.ink, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun RecordTransport(playFocus: FocusRequester) {
    val playing = AudioPlayer.isPlaying
    val shuffle = AudioPlayer.shuffleEnabled
    val mode = AudioPlayer.repeatMode
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RecordButton("shuffle", L("Aleatório"), active = shuffle) {
            AudioPlayer.shuffleEnabled = !AudioPlayer.shuffleEnabled
        }
        RecordButton("backward.fill", L("Anterior")) { AudioPlayer.previousTrack() }
        RecordButton(if (playing) "pause.fill" else "play.fill", if (playing) L("Pausar") else L("Tocar"), primary = playFocus) {
            AudioPlayer.togglePlayPause()
        }
        RecordButton("forward.fill", L("Próxima")) { AudioPlayer.nextTrack() }
        RecordButton(if (mode == RepeatMode.ONE) "repeat.1" else "repeat", L("Repetir"), active = mode != RepeatMode.OFF) {
            AudioPlayer.repeatMode = mode.next
        }
    }
}

@Composable
private fun RecordButton(icon: String, label: String, active: Boolean = false, caption: Boolean = false,
                         primary: FocusRequester? = null, request: FocusRequester? = null, action: () -> Unit) {
    val p = LocalAlbumStagePalette.current
    val st = rememberTvFocusState()
    val filled = st.focused || primary != null
    val size = if (primary != null) 60.dp else 42.dp
    val tint = if (filled) p.onFilled else if (active) p.accent else p.ink
    val ringColor = when {
        st.focused && primary != null -> p.accent
        st.focused -> p.ink
        else -> Color.Transparent
    }
    Row(Modifier.height(size).then(if (caption) Modifier.widthIn(min = size) else Modifier.width(size))
        .tvFocusTarget(st, primary ?: request, action)
        .border(if (st.focused) 2.5.dp else 0.dp, ringColor, CircleShape)
        .padding(3.dp)
        .background(if (filled) p.filledBg else p.glass, CircleShape)
        .border(if (filled) 0.dp else 1.dp, if (filled) Color.Transparent else p.glassEdge, CircleShape)
        .then(if (caption) Modifier.padding(horizontal = 12.dp) else Modifier),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(sf(icon), label, tint = tint, modifier = Modifier.size(if (primary != null) 30.dp else 22.dp))
        if (caption) TvText(label, 16f, FontWeight.SemiBold, tint, Modifier.padding(start = 6.dp))
    }
}

// Isolated progress row: time labels recompose at 1 Hz; scrubber reads clock in Draw phase only (0 recompositions).
@Composable
private fun RecordProgress(radio: Boolean) {
    val p = LocalAlbumStagePalette.current
    val st = rememberTvFocusState()
    val seek = if (radio) Modifier else Modifier.onFocusChanged { st.focused = it.isFocused }
        .onKeyEvent { ev ->
            val delta = when (ev.key) {
                Key.DirectionLeft -> -10.0
                Key.DirectionRight -> 10.0
                else -> return@onKeyEvent false
            }
            val dur = PlaybackClock.duration
            if (ev.type == KeyEventType.KeyDown && dur > 0) AudioPlayer.seek((PlaybackClock.currentTime + delta).coerceIn(0.0, dur))
            true
        }.focusable()
    Row(Modifier.fillMaxWidth().height(36.dp).then(seek), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        RecordTimeLabel(remaining = false, radio = false)
        Canvas(Modifier.weight(1f).height(20.dp)) {
            val cur = PlaybackClock.currentTime
            val dur = PlaybackClock.duration
            val y = size.height / 2
            val x = if (dur > 0) size.width * (cur / dur).toFloat().coerceIn(0f, 1f) else 0f
            val tint = if (st.focused) p.accent else p.ink
            val point = Offset(x, y)
            drawLine(p.progressTrack, Offset(0f, y), Offset(size.width, y), 4.dp.toPx())
            drawLine(tint, Offset(0f, y), point, 4.dp.toPx())
            drawCircle(tint, (if (st.focused) 10.dp else 7.dp).toPx(), point)
            drawCircle(p.thumbCore, 4.dp.toPx(), point)
        }
        RecordTimeLabel(remaining = true, radio = radio)
    }
}

@Composable
private fun RecordTimeLabel(remaining: Boolean, radio: Boolean) {
    val p = LocalAlbumStagePalette.current
    if (remaining && radio) {
        TvText(L("Ao vivo"), 16f, FontWeight.Medium, p.muted)
        return
    }
    val text by remember(remaining) {
        derivedStateOf {
            val curSec = PlaybackClock.currentTime.toInt().coerceAtLeast(0)
            if (!remaining) Theme.formatTime(curSec.toDouble())
            else "-" + Theme.formatTime(maxOf(0, PlaybackClock.duration.toInt() - curSec).toDouble())
        }
    }
    TvText(text, 16f, FontWeight.Medium, p.muted)
}

private fun lyricIndexAt(lines: List<LyricLine>, t: Double): Int {
    var lo = 0
    var hi = lines.lastIndex
    var ans = 0
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (lines[mid].time <= t) { ans = mid; lo = mid + 1 } else hi = mid - 1
    }
    return ans
}

@Composable
private fun RecordLyrics(track: Track, expanded: Boolean) {
    val p = LocalAlbumStagePalette.current
    val lyrics = AudioPlayer.lyrics
    if (lyrics == null || lyrics.lines.isEmpty()) {
        if (expanded) TvText(if (AudioPlayer.isLoadingLyrics) L("Carregando…") else L("Letra indisponível"), 20f, FontWeight.Medium, p.muted)
        return
    }
    val offset = LibraryStore.lyricsOffset(track.id)
    val index by remember(lyrics, offset) {
        derivedStateOf {
            if (!lyrics.synced) 0 else lyricIndexAt(lyrics.lines, PlaybackClock.currentTime + offset + .25)
        }
    }
    Row(Modifier.fillMaxWidth().height(if (expanded) 230.dp else 56.dp)) {
        Spacer(Modifier.width(3.dp).fillMaxHeight().background(p.accent, CircleShape))
        Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val range = if (expanded) (index - 1)..(index + 2) else index..(index + 1)
            for (i in range) {
                val line = lyrics.lines.getOrNull(i) ?: continue
                val current = i == index
                TvText(
                    line.text.ifBlank { "♪" },
                    if (expanded) (if (current) 22f else 19f) else (if (current) 19f else 15f),
                    if (current) FontWeight.SemiBold else FontWeight.Normal,
                    if (current) p.ink else p.muted.copy(alpha = if (expanded) 0.85f else 0.72f),
                    maxLines = if (expanded) 2 else 1,
                )
            }
        }
    }
}
