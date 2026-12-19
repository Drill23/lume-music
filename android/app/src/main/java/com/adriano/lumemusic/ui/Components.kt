package com.adriano.lumemusic.ui

import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.i18n.L
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.animation.core.tween
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.ArtistInfo
import com.adriano.lumemusic.data.ArtworkStore
import com.adriano.lumemusic.data.DownloadManager
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.theme.LocalDark
import com.adriano.lumemusic.ui.theme.LocalFlatGlass
import com.adriano.lumemusic.ui.theme.LocalHaze
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.hex
import com.adriano.lumemusic.ui.theme.sf
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

// ============================================================ Liquid Glass

val SquircleLarge = RoundedCornerShape(28.dp)
val SquircleMedium = RoundedCornerShape(22.dp)

/**
 * Vidro "Liquid Glass". Com [blur]=true usa blur real do Haze (RenderEffect, API 31+) sobre o conteúdo
 * marcado como fonte; em APIs antigas cai para um véu translúcido. Sem blur: preenchimento translúcido
 * + brilho superior + borda em gradiente (barato para botões dentro de listas).
 */
@Composable
fun Modifier.glass(
    shape: Shape = SquircleMedium,
    tint: Color? = null,
    blur: Boolean = false,
    elevation: Dp = 0.dp,
): Modifier {
    val dark = LocalDark.current
    val haze = LocalHaze.current
    if (com.adriano.lumemusic.ui.theme.LocalSolid.current) {
        return this.clip(shape).background(Theme.canvasRaised).border(1.dp, Theme.secondary, shape)
    }
    if (com.adriano.lumemusic.ui.theme.LocalEconomy.current || (LocalFlatGlass.current && !blur)) {
        // Superfície leve: 1 preenchimento + 1 borda sólida (sem shaders de degradê nem sombra a cada quadro).
        val flatFill = if (blur) Theme.canvasRaised else Theme.fillStrong
        val flatStroke = if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.06f)
        var f = this.clip(shape).background(flatFill)
        if (tint != null) f = f.background(tint.copy(alpha = 0.18f))
        return f.border(0.8.dp, flatStroke, shape)
    }
    val fill = if (dark) Color.White.copy(alpha = if (blur) 0.035f else 0.072f) else Color.White.copy(alpha = if (blur) 0.42f else 0.64f)
    // 8.0.1 · aro neutro (sem o eco azul-céu que deixava a borda "plástica").
    val strokeBrush = if (dark) Theme.glassRim
    else Brush.linearGradient(listOf(Color.White.copy(0.95f), Color.Black.copy(0.035f), Color.Black.copy(0.07f)))
    var m = this
    if (elevation > 0.dp) m = m.shadow(elevation, shape, ambientColor = Theme.shadow, spotColor = Theme.shadow)
    m = m.clip(shape)
    if (blur && haze != null) {
        val base = if (dark) hex(0x091B2E, 0.76f) else hex(0xEFF9FF, 0.8f)
        m = m.hazeEffect(haze, HazeStyle(
            backgroundColor = base, tint = HazeTint(base), blurRadius = 20.dp, noiseFactor = 0f,
            fallbackTint = HazeTint(if (dark) hex(0x1B1B20, 0.92f) else hex(0xFFFFFF, 0.90f)),
        ))
    }
    m = m.background(fill)
    if (tint != null) m = m.background(tint.copy(alpha = 0.18f))
    return m
        .background(Brush.linearGradient(listOf(Color.White.copy(alpha = if (dark) 0.11f else 0.48f), Color.Transparent, Color.Transparent)))
        .border(0.8.dp, strokeBrush, shape)
}

fun Modifier.pressable(scale: Float = 0.965f, enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) scale else 1f, spring(0.72f, Spring.StiffnessMedium), label = "press")
    graphicsLayer { scaleX = (s + 1f) * .5f; scaleY = s }.clickable(src, null, enabled = enabled, onClick = onClick)
}

// ============================================================ Botões e chips

@Composable
fun GlassIconButton(
    name: String, size: Dp = 42.dp, iconSize: Dp = size * 0.45f, tint: Color? = null,
    foreground: Color = Theme.text, badge: Boolean = false, desc: String = "", onClick: () -> Unit,
) {
    Box(
        Modifier.size(maxOf(size, 44.dp)).pressable(0.9f) { Haptics.light(); onClick() }.semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(size).glass(CircleShape, tint), contentAlignment = Alignment.Center) {
            Icon(sf(name), null, tint = foreground, modifier = Modifier.size(iconSize))
        }
        if (badge) Box(Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 3.dp).size(10.dp).background(Theme.rose, CircleShape).border(1.5.dp, Theme.canvas, CircleShape))
    }
}

@Composable
fun PrismChip(title: String, active: Boolean, icon: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.height(44.dp).pressable(0.94f) { Haptics.selection(); onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.height(38.dp)
                .then(if (active) (if (LocalFlatGlass.current) Modifier else Modifier.shadow(7.dp, shape, spotColor = Theme.rose.copy(0.38f))).clip(shape).background(Theme.prismDiagonal).border(0.8.dp, Color.White.copy(0.55f), shape)
                else Modifier.glass(shape))
                .padding(horizontal = 15.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) Icon(sf(icon), null, tint = if (active) Theme.onPrism else Theme.text, modifier = Modifier.size(15.dp))
            Text(title, style = Theme.font(13.5f, FontWeight.SemiBold, if (active) Theme.onPrism else Theme.text), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun PrismButton(
    title: String, icon: String? = null, height: Dp = 50.dp, modifier: Modifier = Modifier.fillMaxWidth(),
    fontSize: Float = 15.5f, iconSize: Dp = 18.dp, onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier.height(maxOf(height, 46.dp)).pressable { Haptics.medium(); onClick() }
            .shadow(12.dp, shape, spotColor = Theme.rose.copy(0.42f)).clip(shape).background(Theme.prismDiagonal).border(0.8.dp, Color.White.copy(0.5f), shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Icon(sf(icon), null, tint = Theme.onPrism, modifier = Modifier.size(iconSize)); Spacer(Modifier.width(7.dp)) }
        Text(title, style = Theme.font(fontSize, FontWeight.SemiBold, Theme.onPrism), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GlassButton(
    title: String, icon: String? = null, height: Dp = 50.dp, modifier: Modifier = Modifier.fillMaxWidth(),
    fontSize: Float = 15.5f, iconSize: Dp = 18.dp, tint: Color? = null, foreground: Color = Theme.text, onClick: () -> Unit,
) {
    Row(
        modifier.height(maxOf(height, 46.dp)).pressable { Haptics.light(); onClick() }.glass(RoundedCornerShape(50), tint = tint)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Icon(sf(icon), null, tint = foreground, modifier = Modifier.size(iconSize)); Spacer(Modifier.width(7.dp)) }
        Text(title, style = Theme.font(fontSize, FontWeight.SemiBold, foreground), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SectionHeader(title: String, subtitle: String? = null, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Theme.font(21f, FontWeight.Bold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onAction != null) {
            Row(
                Modifier.height(40.dp).pressable(0.94f) { Haptics.light(); onAction() }.padding(start = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(actionLabel ?: L("Ver tudo"), style = Theme.font(14f, FontWeight.SemiBold, Theme.accent), maxLines = 1)
                Icon(sf("chevron.right"), null, tint = Theme.accent.copy(0.85f), modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
fun EmptyState(icon: String, title: String, message: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(72.dp).glass(CircleShape), contentAlignment = Alignment.Center) {
            Icon(sf(icon), null, tint = Theme.rose, modifier = Modifier.size(32.dp))
        }
        Text(title, style = Theme.font(17f, FontWeight.SemiBold, Theme.text), textAlign = TextAlign.Center)
        Text(message, style = Theme.font(14f, color = Theme.secondary), textAlign = TextAlign.Center)
    }
}

@Composable
fun LumeMark(size: Dp = 32.dp) {
    // a mesma arte do ícone novo (PrismMark do iOS)
    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.adriano.lumemusic.R.drawable.lume_mark), null, Modifier.size(size))
}

@Composable
fun LumeWordmark(size: Float = 26f) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((size * 0.32f).dp)) {
        LumeMark((size * 1.22f).dp)
        Text("Lume", style = Theme.rounded(size, FontWeight.Bold, Theme.text))
    }
}

// ============================================================ Imagens

@Composable
fun ArtworkImage(url: String, modifier: Modifier = Modifier, cornerRadius: Dp = 12.dp, icon: String = "music.note", shape: Shape? = null, sizePx: Int? = null) {
    val sh = shape ?: RoundedCornerShape(cornerRadius)
    val ctx = LocalContext.current
    Box(modifier.clip(sh).background(Brush.linearGradient(listOf(Theme.fillStrong, Theme.fill))), contentAlignment = Alignment.Center) {
        Icon(sf(icon), null, tint = Theme.tertiary, modifier = Modifier.size(22.dp))
        if (url.isNotEmpty()) {
            AsyncImage(
                model = remember(url, sizePx) { ImageRequest.Builder(ctx).data(url).apply { if (sizePx != null) size(sizePx) }.build() },
                contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun TrackArtwork(track: Track, modifier: Modifier = Modifier, cornerRadius: Dp = 10.dp, shape: Shape? = null) {
    LaunchedEffect(track.id) { ArtworkStore.ensure(track) }
    ArtworkImage(ArtworkStore.url(track), modifier, cornerRadius, shape = shape)
}

@Composable
fun ArtistAvatar(name: String, size: Dp = 32.dp) {
    LaunchedEffect(name) { ArtworkStore.ensurePhoto(name) }
    val url = com.adriano.lumemusic.ui.screens.cover(com.adriano.lumemusic.ui.screens.artistKey(name),ArtworkStore.photo(name).orEmpty()).ifEmpty { null }
    if (url != null) ArtworkImage(url, Modifier.size(size), shape = CircleShape, icon = "person.fill")
    else Box(Modifier.size(size).clip(CircleShape).background(Theme.prismDiagonal), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), style = Theme.rounded(size.value * 0.42f, FontWeight.Bold, Theme.onPrism))
    }
}

// ============================================================ Faixas

/** Cor da posição nas paradas (6.4.0, igual ao ChartRank do iPhone): 1º ouro, 2º prata, 3º bronze; o resto em cinza suave. */
@Composable
fun chartRankColor(rank: Int): Color = when (rank) {
    1 -> hex(0xFFC861)
    2 -> hex(0xC9CED6)
    3 -> hex(0xD9895B)
    else -> Theme.secondary
}

@Composable
fun TrackRow(track: Track, rank: Int? = null, queue: List<Track>? = null, showArtwork: Boolean = true, onPlay: (() -> Unit)? = null, source: QueueLogic.QueueSource = QueueLogic.QueueSource.SINGLE) {
    val active by remember(track.id) { androidx.compose.runtime.derivedStateOf { AudioPlayer.currentTrack?.id == track.id } }
    val downloaded by remember(track.id, track.videoId) { androidx.compose.runtime.derivedStateOf { LibraryStore.isDownloaded(track) } }
    val progress by remember(track.id) { androidx.compose.runtime.derivedStateOf { DownloadManager.progressById[track.id] } }
    com.adriano.lumemusic.ui.SwipeSong(track) {
        Row(
            Modifier.fillMaxWidth().defaultMinHeight()
                .then(if (active) Modifier.padding(horizontal = 10.dp).clip(RoundedCornerShape(14.dp)).background(Theme.fill) else Modifier)
                .pressable(0.985f) { Haptics.light(); if (onPlay != null) onPlay() else AudioPlayer.playFrom(track, queue, source) }
                .padding(start = if (active) 10.dp else 20.dp, end = if (active) 0.dp else 8.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (rank != null) {
                val c = chartRankColor(rank)
                Text("$rank", style = Theme.font(14.5f, FontWeight.Bold, c), modifier = Modifier.width(26.dp), textAlign = TextAlign.Center)
            }
            if (showArtwork) {
                Box(Modifier.size(50.dp).border(0.5.dp, Theme.hairline, RoundedCornerShape(9.dp))) {
                    TrackArtwork(track, Modifier.fillMaxSize(), 9.dp)
                    if (active) Box(Modifier.fillMaxSize().clip(RoundedCornerShape(9.dp)).background(Color.Black.copy(0.38f)), contentAlignment = Alignment.Center) {
                        Icon(sf("waveform"), null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(track.title, style = Theme.font(15.5f, if (active) FontWeight.SemiBold else FontWeight.Medium, if (active) Theme.accent else Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (track.isExplicit) Icon(sf("e.square.fill"), null, tint = Theme.tertiary, modifier = Modifier.size(12.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (downloaded) Icon(sf("arrow.down.circle.fill"), null, tint = Theme.secondary, modifier = Modifier.size(12.dp))
                    Text(track.artist, style = Theme.font(13.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val prog = progress
            if (prog != null) Box(Modifier.size(18.dp).drawBehind {
                drawArc(Theme.accentStatic, -90f, (360f * prog.toFloat()), false, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
            })
            Box(Modifier.size(width = 44.dp, height = Chrome.minTouch).pressable(0.85f) { AppModel.showTrackMenu(track, queue, source) }.semantics { contentDescription = L("Mais opções") }, contentAlignment = Alignment.Center) {
                Icon(sf("ellipsis"), null, tint = Theme.secondary, modifier = Modifier.size(19.dp))
            }
        }
    }
}

private fun Modifier.defaultMinHeight() = this.heightIn(min = 60.dp)
private val Theme.accentStatic: Color get() = Theme.rose

// ============================================================ Tiles

@Composable
fun AlbumTile(album: AlbumShowcase, width: Dp = 150.dp, subtitle: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.width(width).pressable(0.96f) { Haptics.light(); onClick() }, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        ArtworkImage(album.artworkURL, Modifier.size(width).shadow(6.dp, shape, ambientColor = Theme.shadow, spotColor = Theme.shadow).border(0.6.dp, Theme.hairline, shape), 16.dp, icon = "square.stack.fill")
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(album.title, style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle ?: listOf(album.artist, album.year).filter { it.isNotEmpty() }.joinToString(" · "),
                style = Theme.font(12.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ArtistBubble(artist: ArtistInfo, size: Dp = 96.dp, onClick: () -> Unit) {
    Column(Modifier.width(size + 8.dp).pressable(0.95f) { Haptics.light(); onClick() }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(size).shadow(6.dp, CircleShape, ambientColor = Theme.shadow, spotColor = Theme.shadow).border(0.6.dp, Theme.hairline, CircleShape)) {
            val portrait = com.adriano.lumemusic.ui.screens.cover(com.adriano.lumemusic.ui.screens.artistKey(artist.name),artist.pictureURL)
            if (portrait.isNotEmpty()) ArtworkImage(portrait, Modifier.fillMaxSize(), shape = CircleShape, icon = "person.fill")
            else ArtistAvatar(artist.name, size)
        }
        Text(artist.name, style = Theme.font(13f, FontWeight.Medium, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
fun TallTrackCard(track: Track, rank: Int? = null, queue: List<Track>, width: Dp = 150.dp, onPlay: (() -> Unit)? = null, source: QueueLogic.QueueSource = QueueLogic.QueueSource.SINGLE) {
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.width(width).pressable(0.96f) { Haptics.light(); if (onPlay != null) onPlay() else AudioPlayer.playFrom(track, queue, source) }, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box {
            TrackArtwork(track, Modifier.size(width).shadow(6.dp, shape, ambientColor = Theme.shadow, spotColor = Theme.shadow).border(0.6.dp, Theme.hairline, shape), 16.dp)
            if (rank != null) Text("$rank", style = Theme.rounded(12.5f, FontWeight.Bold, Color.White),
                modifier = Modifier.padding(8.dp).background(Color.Black.copy(0.52f), RoundedCornerShape(50)).border(0.6.dp, Color.White.copy(0.28f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp))
        }
        com.adriano.lumemusic.ui.SwipeSong(track) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(track.title, style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = Theme.font(12.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Cartão com gradiente (moods, países, gêneros, mixes). */
@Composable
fun GradientCard(title: String, subtitle: String? = null, icon: String? = null, hexA: Long, hexB: Long, modifier: Modifier = Modifier, emoji: String? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier.pressable(0.96f) { Haptics.light(); onClick() }
            .shadow(6.dp, shape, ambientColor = hex(hexB).copy(0.28f), spotColor = hex(hexB).copy(0.28f))
            .clip(shape).background(Brush.linearGradient(listOf(hex(hexA), hex(hexB))))
            .background(Brush.verticalGradient(listOf(Color.White.copy(0.14f), Color.Transparent)))
            .border(0.7.dp, Color.White.copy(0.28f), shape).padding(14.dp),
    ) {
        if (icon != null) Icon(sf(icon), null, tint = Color.White.copy(0.26f), modifier = Modifier.size(54.dp).align(Alignment.BottomEnd))
        Column(Modifier.align(Alignment.TopStart), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (emoji != null) Text(emoji, style = Theme.font(24f))
            Text(title, style = Theme.font(16f, FontWeight.Bold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = Theme.font(12f, color = Color.White.copy(0.86f)), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun Skeleton(modifier: Modifier, shape: Shape = RoundedCornerShape(12.dp)) {
    Box(modifier.clip(shape).background(Theme.fill))
}

@Composable
fun HRow(contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp), spacing: Dp = 14.dp, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyRow(contentPadding = contentPadding, horizontalArrangement = Arrangement.spacedBy(spacing), content = content)
}

/**
 * Cabeçalho padrão das telas de detalhe (igual ao iOS): linha com voltar de vidro, título compacto e ações à direita.
 * Fica NO FLUXO (a lista começa abaixo dele), então nada flutua cobrindo títulos. Com [scroll], o título compacto só aparece
 * quando o título grande do conteúdo sai da tela ([titleOffset] = quanto a lista precisa rolar para isso); sem [scroll], fica sempre visível.
 */
@Composable
fun DetailHeader(
    title: String, scroll: LazyListState? = null, titleOffset: Dp = 220.dp,
    overlay: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val compact by remember(scroll, density) {
        derivedStateOf { scroll == null || scroll.firstVisibleItemIndex > 0 || scroll.firstVisibleItemScrollOffset > with(density) { titleOffset.toPx() } }
    }
    val titleAlpha by animateFloatAsState(if (compact) 1f else 0f, tween(180), label = "hdrTitle")
    val bgColor = if (overlay) Theme.canvas.copy(alpha = 0.95f * titleAlpha) else Theme.canvas.copy(alpha = 0.96f)
    Column(Modifier.fillMaxWidth().background(bgColor).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Chrome.detailHeaderMin).padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassIconButton("chevron.left", size = 42.dp, desc = L("Voltar")) { AppModel.pop() }
            Text(
                title, style = Theme.font(17f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).graphicsLayer { alpha = titleAlpha },
            )
            trailing?.invoke()
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).graphicsLayer { alpha = titleAlpha }.background(Theme.hairline))
    }
}

/** Preenche o glifo com o gradiente prisma horizontal (Theme.prism do iOS: pêssego → rosa → lavanda → céu). */
@Composable
fun PrismIcon(name: String, size: Dp, modifier: Modifier = Modifier) {
    val brush = Theme.prismHorizontal
    Icon(
        sf(name), null, tint = Color.Black,
        modifier = modifier.size(size).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent { drawContent(); drawRect(brush, blendMode = BlendMode.SrcIn) },
    )
}

// ============================================================ Layout de fluxo alinhado à esquerda (6.4.0)

/**
 * Itens lado a lado que QUEBRAM LINHA quando faltam dp na largura (todos visíveis, nada cortado), alinhados à esquerda
 * e centralizados na vertical dentro de cada linha. Equivale ao `WrapLayout` do iPhone (listas de pílulas).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WrapRow(
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    lineSpacing: Dp = 8.dp,
    content: @Composable () -> Unit,
) {
    androidx.compose.foundation.layout.FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(lineSpacing),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}
