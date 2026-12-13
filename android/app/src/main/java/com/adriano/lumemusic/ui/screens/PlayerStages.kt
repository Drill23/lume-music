package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.Chrome
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.adriano.lumemusic.ui.pressable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.AudioSpectrum
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.PlayerSurfaceTab
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import com.adriano.lumemusic.ui.stage.CassetteStage
import com.adriano.lumemusic.ui.stage.VinylStage
import com.adriano.lumemusic.ui.stage.WavesStage
import kotlin.math.max

/**
 * Arquitetura de "palcos" do Tocando agora. Cada palco desenha a área central; a fase 2 troca os
 * placeholders de Vinil, K7 e Ondas pelos palcos finais (iguais aos do iOS) sem mexer no resto da tela.
 */
interface PlayerStage {
    val tab: PlayerSurfaceTab
    @Composable fun Content(track: Track, artwork: String, modifier: Modifier)
}

object PlayerStages {
    val all: List<PlayerStage> = listOf(ArtworkStage, VinylStage, CassetteStage, WavesStage, LyricsStage)
    fun forTab(t: PlayerSurfaceTab): PlayerStage = all.first { it.tab == t }
}

// ---------------------------------------------------------------- Capa

object ArtworkStage : PlayerStage {
    override val tab = PlayerSurfaceTab.ARTWORK

    @Composable
    override fun Content(track: Track, artwork: String, modifier: Modifier) {
        val playing = AudioPlayer.isPlaying
        val scale by animateFloatAsState(if (playing) 1f else 0.9f, spring(0.76f, Spring.StiffnessLow), label = "cover")
        // 6.4: a capa é a estrela — largura da tela menos 30 dp de cada lado, cantos 16, sombra forte.
        // Usa o menor lado entre largura e altura disponíveis, para nunca invadir a linha dos pontinhos nem o título.
        BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth - 60.dp, maxHeight - 8.dp, 560.dp).coerceAtLeast(48.dp)
            val shadowA = if (playing) 0.5f else 0.3f
            ArtworkImage(
                artwork.ifEmpty { track.artworkURL },
                Modifier.size(side).graphicsLayer { scaleX = scale; scaleY = scale }
                    .shadow((if (playing) 30.dp else 16.dp) * scale, RoundedCornerShape(16.dp), ambientColor = Color.Black.copy(shadowA), spotColor = Color.Black.copy(shadowA)),
                16.dp,
            )
        }
    }
}

// ---------------------------------------------------------------- Letra (karaokê sincronizado)

object LyricsStage : PlayerStage {
    override val tab = PlayerSurfaceTab.LYRICS

    @Composable
    override fun Content(track: Track, artwork: String, modifier: Modifier) {
        val bundle = AudioPlayer.lyrics
        val offset = com.adriano.lumemusic.data.LibraryStore.lyricsOffset(track.id)
        val karaokeOn = AudioPlayer.karaokeEnabled
        Column(modifier.fillMaxSize()) {
            // Barra superior do palco Letra: Karaokê 1 toque + ajuste fino de sincronia (-0.5s / +0.5s)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier
                        .height(32.dp)
                        .glass(RoundedCornerShape(50), if (karaokeOn) Theme.rose.copy(0.42f) else null)
                        .pressable(0.94f) {
                            AudioPlayer.toggleKaraoke()
                            com.adriano.lumemusic.ui.AppModel.showToast(
                                if (AudioPlayer.karaokeEnabled) L("Karaokê ligado · voz atenuada") else L("Karaokê desligado"),
                            )
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(sf("mic.slash.fill"), L("Karaokê"), tint = if (karaokeOn) Theme.rose else Color.White, modifier = Modifier.size(14.dp))
                    Text(L("Karaokê"), style = Theme.font(12f, FontWeight.SemiBold, Color.White), maxLines = 1)
                }

                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))

                if (bundle != null && bundle.synced && bundle.lines.isNotEmpty()) {
                    Row(
                        Modifier
                            .height(32.dp)
                            .glass(RoundedCornerShape(50))
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.height(28.dp).pressable(0.92f) {
                                com.adriano.lumemusic.platform.Haptics.selection()
                                com.adriano.lumemusic.data.LibraryStore.setLyricsOffset(track.id, offset - 0.5)
                            }.padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("-0.5s", style = Theme.font(11.5f, FontWeight.SemiBold, Color.White))
                        }
                        Box(
                            Modifier.height(28.dp).pressable(0.92f) {
                                if (kotlin.math.abs(offset) >= 0.05) {
                                    com.adriano.lumemusic.platform.Haptics.light()
                                    com.adriano.lumemusic.data.LibraryStore.setLyricsOffset(track.id, 0.0)
                                }
                            }.padding(horizontal = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val label = if (kotlin.math.abs(offset) < 0.05) "0.0s" else String.format(java.util.Locale.US, "%+.1fs", offset)
                            Text(label, style = Theme.font(11.5f, FontWeight.Bold, if (kotlin.math.abs(offset) >= 0.05) Theme.rose else Color.White.copy(0.75f)))
                        }
                        Box(
                            Modifier.height(28.dp).pressable(0.92f) {
                                com.adriano.lumemusic.platform.Haptics.selection()
                                com.adriano.lumemusic.data.LibraryStore.setLyricsOffset(track.id, offset + 0.5)
                            }.padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("+0.5s", style = Theme.font(11.5f, FontWeight.SemiBold, Color.White))
                        }
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    bundle == null && AudioPlayer.isLoadingLyrics -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Theme.rose)
                    bundle == null -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(sf("quote.bubble"), null, tint = Color.White.copy(0.6f), modifier = Modifier.size(40.dp))
                        Text(L("Letra não encontrada"), style = Theme.font(17f, FontWeight.SemiBold, Color.White))
                        Text(L("Não achamos a letra desta faixa."), style = Theme.font(14f, color = Color.White.copy(0.7f)), textAlign = TextAlign.Center)
                        Box(Modifier.padding(top = 6.dp).height(Chrome.minTouch).clip(RoundedCornerShape(50)).glass(RoundedCornerShape(50)).clickable { AudioPlayer.reloadLyrics() }.padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
                            Text(L("Tentar de novo"), style = Theme.font(15f, FontWeight.SemiBold, Color.White))
                        }
                    }
                    else -> {
                        LyricsList(bundle, offset)
                        val active = AudioPlayer.showTranslation
                        Row(
                            Modifier.align(Alignment.BottomEnd).padding(horizontal = 16.dp, vertical = 8.dp)
                                .height(Chrome.minTouch)
                                .glass(RoundedCornerShape(50), if (active) Theme.rose.copy(0.38f) else null)
                                .pressable(0.94f) { AudioPlayer.toggleTranslation() }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (AudioPlayer.isTranslatingLyrics) {
                                CircularProgressIndicator(Modifier.size(15.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Icon(sf("translate"), L("Traduzir"), tint = if (active) Theme.rose else Color.White, modifier = Modifier.size(16.dp))
                            }
                            Text(L("Traduzir"), style = Theme.font(13f, FontWeight.SemiBold, Color.White), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsList(bundle: com.adriano.lumemusic.data.LyricsBundle, syncOffset: Double) {
    val state = rememberLazyListState()
    val lines = bundle.lines
    val active by remember(bundle, syncOffset) {
        derivedStateOf {
            if (!bundle.synced) -1 else {
                val t = PlaybackClock.currentTime + 0.25 + syncOffset
                var idx = -1
                for (i in lines.indices) { if (lines[i].time <= t) idx = i else break }
                idx
            }
        }
    }
    val density = LocalDensity.current
    LaunchedEffect(active) {
        if (active >= 0) state.animateScrollToItem(active, scrollOffset = -with(density) { 120.dp.roundToPx() })
    }
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    LazyColumn(
        state = state,
        // Máscara de esmaecimento do iOS (LyricsStage): topo 0→8%, base 82%→100%; as linhas somem antes de tocar a pílula de palcos.
        modifier = Modifier.fillMaxSize().graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            drawRect(
                Brush.verticalGradient(0f to Color.Transparent, 0.08f to Color.Black, 0.82f to Color.Black, 1f to Color.Transparent),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
            )
        },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 28.dp, vertical = 80.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        items(lines.size, key = { it }) { i ->
            val l = lines[i]
            val isActive = i == active
            val a by animateFloatAsState(if (!bundle.synced) 0.92f else if (isActive) 1f else 0.68f, tween(160), label = "la")
            val ink = Color(0xFF94FFDF)
            Column(Modifier.fillMaxWidth()
                .clickable(remember { MutableInteractionSource() }, null) { if (bundle.synced) AudioPlayer.seek((l.time - syncOffset).coerceAtLeast(0.0)) }
                .graphicsLayer { alpha = a }
                .background(if (isActive) Color(0xFF103E40) else Color.Transparent, RoundedCornerShape(12.dp))
                .drawWithContent {
                    drawContent()
                    if (isActive) {
                        val x = if (isRtl) size.width - 6.dp.toPx() else 6.dp.toPx()
                        drawLine(ink, Offset(x, 9.dp.toPx()), Offset(x, size.height - 9.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
                    }
                }
                .padding(horizontal = 14.dp, vertical = 7.dp)) {
                Text(l.text, style = Theme.font(24f, FontWeight.Bold, if (isActive) ink else Color.White).copy(lineHeight = 31.sp))
                if (AudioPlayer.showTranslation && l.translated != null) Text(l.translated, style = Theme.font(15.5f, FontWeight.Medium, if (isActive) Color.White else Theme.peach), modifier = Modifier.padding(top = 3.dp))
            }
        }
        item { Text(if (bundle.synced) L("Letra sincronizada") else L("Letra"), style = Theme.font(12f, color = Color.White.copy(0.45f)), modifier = Modifier.padding(top = 24.dp)) }
    }
}

// ---------------------------------------------------------------- utilitários

@Composable
private fun rememberSpin(playing: Boolean, periodMs: Int): androidx.compose.runtime.State<Float> {
    val angle = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            angle.floatValue = (angle.floatValue + (now - last) / 1e6f * 360f / periodMs) % 360f
            last = now
        }
    }
    return angle
}
