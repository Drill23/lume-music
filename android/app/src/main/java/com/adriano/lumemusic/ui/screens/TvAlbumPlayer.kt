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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.*
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf

private val Ink = Color(0xFF172E4D)
private val Muted = Color(0xFF455C71)
private val Pink = Color(0xFFB22E63)
private val Glass = Color(0x80FFFFFF)

@Composable
internal fun TvAlbumPlayer(
    track: Track, nav: TvNav, back: () -> Unit, artist: (String) -> Unit,
    studio: () -> Unit, classic: () -> Unit,
) {
    val art = AudioPlayer.currentArtwork.ifBlank { track.artworkURL }
    val radio = track.sourceService == "Radio"
    val album = track.album.takeIf { name -> name.any { it.isLetterOrDigit() } }.orEmpty()
    var pane by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val fav = track.id in LibraryStore.favoriteIds
    LaunchedEffect(pane) {
        if (pane.isEmpty()) {
            withFrameNanos { }
            focus.requestFocus()
        }
    }
    BackHandler(pane.isNotEmpty()) { pane = "" }
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(
        Color(0xFFF7F8FF), Color(0xFFE1F0FA), Color(0xFFCCDFF1))))) {
        Column(Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 20.dp)
            .focusProperties { canFocus = pane.isEmpty() }) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RecordButton("chevron.down", L("Voltar"), action = back)
                Icon(sf("waveform"), null, tint = Pink, modifier = Modifier.size(22.dp))
                TvText("Lume Music", 18f, FontWeight.Bold, Ink, Modifier.weight(1f))
                if (AudioPlayer.isLoading) TvText(L("Carregando…"), 14f, FontWeight.Medium, Muted)
                RecordButton(if (fav) "heart.fill" else "heart", L("Curtir"), active = fav) {
                    LibraryStore.toggleFavorite(track)
                }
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
                        14f, FontWeight.Bold, Muted, Modifier.fillMaxWidth())
                    TvText(track.title, if (track.title.length > 32) 36f else 46f, FontWeight.Bold,
                        Ink, Modifier.fillMaxWidth(), maxLines = 2)
                    val st = rememberTvFocusState()
                    val link = if (radio || track.artist.isBlank()) Modifier else Modifier.tvFocusable(CircleShape, st) {
                        artist(LibraryStore.mainArtist(track.artist))
                    }
                    TvText(track.artist, 23f, FontWeight.Medium, if (st.focused) Color.White else Muted,
                        link.background(if (st.focused) Ink else Color.Transparent, CircleShape).padding(horizontal = 6.dp))
                    RecordLyrics(track, false)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    val side = minOf(maxWidth / 1.40f, maxHeight - 12.dp)
                    Box(Modifier.width(side * 1.40f).height(side)) {
                        Canvas(Modifier.size(side * .94f).align(Alignment.CenterEnd).shadow(7.dp, CircleShape)) {
                            val r = size.minDimension / 2
                            val dark = Color(0xFF10131F)
                            drawCircle(Brush.sweepGradient(listOf(dark, Color(0xFF555867), dark, Color.Black,
                                Color(0xFF454A5A), dark, Color(0xFF666B7A), dark)))
                            val line = Stroke(.65.dp.toPx())
                            for (i in 1..30) drawCircle(Color.White.copy(.12f), r * (1 - .022f * i), style = line)
                            drawCircle(Pink, r * .31f)
                            drawCircle(Color.White, r * .035f)
                        }
                        ArtworkImage(art, Modifier.size(side).shadow(10.dp, RoundedCornerShape(18.dp)), 18.dp, sizePx = 600)
                    }
                }
            }
            RecordProgress(radio)
            Row(Modifier.fillMaxWidth().height(74.dp), verticalAlignment = Alignment.CenterVertically) {
                val next = AudioPlayer.queue.getOrNull(AudioPlayer.currentIndex + 1)
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (next != null) {
                        ArtworkImage(next.artworkURL, Modifier.size(50.dp), 9.dp, sizePx = 110)
                        Column(Modifier.weight(1f).padding(end = 10.dp)) {
                            TvText(L("A SEGUIR"), 12f, FontWeight.Bold, Muted)
                            TvText(next.title, 16f, FontWeight.SemiBold, Ink)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RecordButton("shuffle", L("Aleatório"), active = AudioPlayer.shuffleEnabled) {
                        AudioPlayer.shuffleEnabled = !AudioPlayer.shuffleEnabled
                    }
                    RecordButton("backward.fill", L("Anterior")) { AudioPlayer.previousTrack() }
                    val playing = AudioPlayer.isPlaying
                    RecordButton(if (playing) "pause.fill" else "play.fill", if (playing) L("Pausar") else L("Tocar"), primary = focus) {
                        AudioPlayer.togglePlayPause()
                    }
                    RecordButton("forward.fill", L("Próxima")) { AudioPlayer.nextTrack() }
                    val mode = AudioPlayer.repeatMode
                    RecordButton(if (mode == RepeatMode.ONE) "repeat.1" else "repeat", L("Repetir"), active = mode != RepeatMode.OFF) {
                        AudioPlayer.repeatMode = mode.next
                    }
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    RecordButton("quote.bubble", L("Letra")) { pane = "lyrics" }
                    RecordButton("list.bullet", L("Fila")) { pane = "queue" }
                    RecordButton("ellipsis", L("Mais")) { pane = "more" }
                }
            }
        }
        if (pane.isNotEmpty()) {
            Box(Modifier.fillMaxSize().background(Ink.copy(.52f)).padding(24.dp), contentAlignment = Alignment.CenterEnd) {
                if (pane == "queue") TvQueuePanel { pane = "" }
                else {
                    val close = rememberInitialFocus(pane)
                    Column(Modifier.width(if (pane == "lyrics") 570.dp else 320.dp)
                        .background(Color(0xFFF4F8FF), RoundedCornerShape(22.dp)).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        RecordButton("chevron.down", L("Voltar"), caption = true, request = close) { pane = "" }
                        if (pane == "lyrics") RecordLyrics(track, true)
                        else {
                            RecordButton("waveform", L("Palcos"), caption = true) { pane = ""; studio() }
                            RecordButton("compactdisc", L("Capa") + " · " + L("Vinil") + " · K7", caption = true) { pane = ""; classic() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordButton(icon: String, label: String, active: Boolean = false, caption: Boolean = false,
                         primary: FocusRequester? = null, request: FocusRequester? = null, action: () -> Unit) {
    val st = rememberTvFocusState()
    val filled = st.focused || primary != null
    val size = if (primary != null) 60.dp else 42.dp
    val tint = if (filled) Color.White else if (active) Pink else Ink
    Row(Modifier.height(size).then(if (caption) Modifier.widthIn(min = size) else Modifier.width(size))
        .tvFocusable(CircleShape, st, primary ?: request, action)
        .border(if (st.focused) 2.dp else 0.dp, if (st.focused) Ink else Color.Transparent, CircleShape)
        .padding(3.dp).background(if (filled) Ink else Glass, CircleShape)
        .then(if (caption) Modifier.padding(horizontal = 12.dp) else Modifier),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(sf(icon), label, tint = tint, modifier = Modifier.size(if (primary != null) 30.dp else 22.dp))
        if (caption) TvText(label, 16f, FontWeight.SemiBold, tint, Modifier.padding(start = 6.dp))
    }
}

// Only this small row observes the continuously ticking playback clock.
@Composable
private fun RecordProgress(radio: Boolean) {
    val cur = PlaybackClock.currentTime
    val dur = PlaybackClock.duration
    val st = rememberTvFocusState()
    val seek = if (radio) Modifier else Modifier.onFocusChanged { st.focused = it.isFocused }
        .onKeyEvent { ev ->
            val delta = when (ev.key) {
                Key.DirectionLeft -> -10.0
                Key.DirectionRight -> 10.0
                else -> return@onKeyEvent false
            }
            if (ev.type == KeyEventType.KeyDown && dur > 0) AudioPlayer.seek((cur + delta).coerceIn(0.0, dur))
            true
        }.focusable()
    Row(Modifier.fillMaxWidth().height(36.dp).then(seek), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        TvText(Theme.formatTime(cur), 16f, FontWeight.Medium, Muted)
        Canvas(Modifier.weight(1f).height(20.dp)) {
            val y = size.height / 2
            val x = if (dur > 0) size.width * (cur / dur).toFloat().coerceIn(0f, 1f) else 0f
            val tint = if (st.focused) Pink else Ink
            val point = androidx.compose.ui.geometry.Offset(x, y)
            drawLine(Ink.copy(.18f), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 4.dp.toPx())
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, y), point, 4.dp.toPx())
            drawCircle(tint, (if (st.focused) 10.dp else 7.dp).toPx(), point)
            drawCircle(Color.White, 4.dp.toPx(), point)
        }
        TvText(if (radio) L("Ao vivo") else "-" + Theme.formatTime(maxOf(0.0, dur - cur)), 16f, FontWeight.Medium, Muted)
    }
}

@Composable
private fun RecordLyrics(track: Track, expanded: Boolean) {
    val lyrics = AudioPlayer.lyrics
    if (lyrics == null || lyrics.lines.isEmpty()) {
        if (expanded) TvText(if (AudioPlayer.isLoadingLyrics) L("Carregando…") else L("Letra indisponível"), 20f, FontWeight.Medium, Muted)
        return
    }
    val offset = LibraryStore.lyricsOffset(track.id)
    val index by remember(lyrics, offset) {
        derivedStateOf {
            if (!lyrics.synced) 0 else lyrics.lines.indexOfLast { it.time <= PlaybackClock.currentTime + offset + .25 }.coerceAtLeast(0)
        }
    }
    Row(Modifier.fillMaxWidth().height(if (expanded) 230.dp else 56.dp)) {
        Spacer(Modifier.width(3.dp).fillMaxHeight().background(Pink, CircleShape))
        Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (i in (if (expanded) index - 1..index + 2 else index..index)) {
                val line = lyrics.lines.getOrNull(i) ?: continue
                TvText(line.text.ifBlank { "♪" }, if (expanded) 22f else 19f,
                    if (i == index) FontWeight.SemiBold else FontWeight.Normal, if (i == index) Ink else Muted, maxLines = 2)
            }
        }
    }
}
