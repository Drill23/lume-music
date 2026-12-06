@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.adriano.lumemusic.ui.screens

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.MoodCategory
import com.adriano.lumemusic.data.MusicGenre
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.delay

// ============================================================================================
//  Lume Music TV — peças reutilizáveis ("10 pés"): foco, texto, botões, capas, trilho, aurora…
// ============================================================================================

/** Medidas fixas da TV: margens seguras de overscan e larguras do trilho lateral. */
object TvDims {
    val overscanH = 48.dp
    val overscanV = 27.dp
    val railCollapsed = 84.dp
    val railExpanded = 288.dp
    /** Respiro entre o trilho recolhido e o conteúdo. */
    val gap = 20.dp
    val gridGap = 8.dp
}

/** Tamanhos derivados da largura real da tela (Fire Stick 1080p = ~960 dp): cabem 5 capas inteiras + metade da 6ª. */
@Immutable
class TvMetrics(val contentWidth: Dp, val cover: Dp, val gridCover: Dp)

val LocalTvMetrics = staticCompositionLocalOf { TvMetrics(808.dp, 131.dp, 130.dp) }

fun tvMetrics(totalWidth: Dp): TvMetrics {
    val cw = totalWidth - TvDims.overscanH - TvDims.railCollapsed - TvDims.gap
    val cover = (cw / 5.5f - 16.dp).coerceIn(104.dp, 240.dp)
    val cell = (cw - TvDims.gridGap * 4) / 5
    val gridCover = (cell - 16.dp).coerceIn(104.dp, 260.dp)
    return TvMetrics(cw, cover, gridCover)
}

internal enum class TvSection(val title: String, val icon: String) {
    HOME("Início", "house.fill"),
    FOR_YOU("Feito para você", "sparkles"),
    EXPLORE("Explorar", "safari"),
    SEARCH("Buscar", "magnifyingglass"),
    LIBRARY("Biblioteca", "square.stack.fill"),
    RADIO("Rádios", "dot.radiowaves.left.and.right"),
    SETTINGS("Ajustes", "gearshape.fill"),
}

/** Telas de detalhe (listas) abertas por cima de uma seção. */
internal sealed interface TvDetail {
    data class Genre(val genre: MusicGenre) : TvDetail
    data class Mood(val mood: MoodCategory) : TvDetail
    data class Playlist(val id: String) : TvDetail
    data class Album(val album: AlbumShowcase) : TvDetail
    data class Artist(val name: String, val deezerId: Long?) : TvDetail
}

internal data class TvPage(val section: TvSection, val detail: TvDetail?)

/** Ações de navegação entregues às telas. */
internal class TvNav(
    val openNowPlaying: () -> Unit,
    val openDetail: (TvDetail) -> Unit,
    val goSection: (TvSection) -> Unit,
    val pair: () -> Unit,
    val disconnect: () -> Unit,
    val exitTv: (() -> Unit)?,
)

internal fun TvNav.play(track: Track, list: List<Track>, context: String) {
    AudioPlayer.shuffleEnabled = false
    AudioPlayer.play(track, list, context)
    openNowPlaying()
}

internal fun TvNav.shuffle(list: List<Track>, context: String) {
    if (list.isEmpty()) return
    AudioPlayer.shuffleEnabled = true
    AudioPlayer.play(list.random(), list, context)
    openNowPlaying()
}

// ------------------------------------------------------------------ foco

@Stable
class TvFocusState {
    var focused by mutableStateOf(false)
}

@Composable
fun rememberTvFocusState(): TvFocusState = remember { TvFocusState() }

/** Texto: 70% de opacidade em repouso → 100% com foco. */
@Composable
fun TvFocusState.dimAlpha(): State<Float> = animateFloatAsState(if (focused) 1f else 0.7f, tween(160), label = "tvDim")

/**
 * Visual de foco da TV: escala 1.0→[scaleFocused] com spring, anel de 3 dp com o varrido do Prisma e brilho suave.
 * Só desenha (não torna o elemento focável) — use [tvFocusable] para botões/cartões.
 */
fun Modifier.tvFocusVisual(shape: Shape, state: TvFocusState, scaleFocused: Float = 1.08f): Modifier = composed {
    val scale = animateFloatAsState(if (state.focused) scaleFocused else 1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow), label = "tvScale")
    val ring = animateFloatAsState(if (state.focused) 1f else 0f, tween(180), label = "tvRing")
    val sweep = remember { Theme.prismSweep }
    val glow = Theme.rose
    this
        .graphicsLayer { val s = scale.value; scaleX = s; scaleY = s }
        .drawWithContent {
            val r = ring.value
            val outline = if (r > 0.01f) shape.createOutline(size, layoutDirection, this) else null
            if (outline != null) {
                for (i in 1..3) drawOutline(outline, color = glow, alpha = r * 0.17f / i, style = Stroke(width = (6.dp * i).toPx()))
            }
            drawContent()
            if (outline != null) drawOutline(outline, brush = sweep, alpha = r, style = Stroke(width = 3.dp.toPx()))
        }
}

/** O modifier de foco da TV: escala + anel Prisma + brilho, clique pelo OK do controle e [FocusRequester] opcional. */
fun Modifier.tvFocusable(
    shape: Shape = RoundedCornerShape(20.dp),
    state: TvFocusState? = null,
    focusRequester: FocusRequester? = null,
    scaleFocused: Float = 1.08f,
    onClick: () -> Unit,
): Modifier = composed {
    val st = state ?: remember { TvFocusState() }
    val src = remember { MutableInteractionSource() }
    this
        .tvFocusVisual(shape, st, scaleFocused)
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onFocusChanged { st.focused = it.isFocused }
        .clickable(interactionSource = src, indication = null, onClick = onClick)
}

/** Foco inicial no primeiro item da tela (sem quebrar se o elemento ainda não existir). */
@Composable
fun rememberInitialFocus(key: Any? = Unit, delayMs: Long = 140): FocusRequester {
    val fr = remember { FocusRequester() }
    LaunchedEffect(key) {
        delay(delayMs)
        try { fr.requestFocus() } catch (_: Throwable) {}
    }
    return fr
}

// ------------------------------------------------------------------ texto

/** Todo texto da TV passa por aqui: sempre com [maxLines] e reticências, para nunca estourar nem sobrepor. */
@Composable
fun TvText(
    text: String,
    size: Float,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Color.White,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    align: TextAlign? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
) {
    Text(
        text,
        modifier,
        style = Theme.font(size, weight, color, letterSpacing),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        textAlign = align,
    )
}

@Composable
fun TvPageHeader(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier) {
        TvText(title, 40f, FontWeight.ExtraBold, Color.White, Modifier.fillMaxWidth())
        if (subtitle != null) TvText(subtitle, 18f, FontWeight.Medium, Color.White.copy(0.6f), Modifier.fillMaxWidth())
    }
}

// ------------------------------------------------------------------ botões

@Composable
fun TvButton(
    label: String,
    modifier: Modifier = Modifier,
    icon: String? = null,
    primary: Boolean = false,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val st = rememberTvFocusState()
    val dim by st.dimAlpha()
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .height(48.dp)
            .tvFocusable(shape, st, focusRequester, 1.08f, onClick)
            .clip(shape)
            .then(if (primary) Modifier.background(Theme.prismHorizontal) else Modifier.background(Color.White.copy(0.10f)))
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.graphicsLayer { alpha = dim }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val fg = if (primary) Theme.onPrism else Color.White
            if (icon != null) Icon(sf(icon), null, tint = fg, modifier = Modifier.size(24.dp))
            TvText(label, 20f, FontWeight.Bold, fg, Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
fun TvIconButton(
    icon: String,
    desc: String,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    iconSize: Dp = 26.dp,
    primary: Boolean = false,
    tint: Color = Color.White,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val st = rememberTvFocusState()
    val dim by st.dimAlpha()
    Box(
        modifier
            .size(size)
            .tvFocusable(CircleShape, st, focusRequester, 1.08f, onClick)
            .clip(CircleShape)
            .then(if (primary) Modifier.background(Theme.prismDiagonal) else Modifier.background(Color.White.copy(0.10f))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(sf(icon), desc, tint = if (primary) Theme.onPrism else tint, modifier = Modifier.size(iconSize).graphicsLayer { alpha = dim })
    }
}

/** Chip de filtro/seleção. [compact]: só mostra o rótulo quando selecionado (economiza largura). */
@Composable
fun TvChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    icon: String? = null,
    compact: Boolean = false,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val st = rememberTvFocusState()
    val dim by st.dimAlpha()
    val shape = RoundedCornerShape(50)
    val showLabel = !compact || selected
    Row(
        modifier
            .height(40.dp)
            .tvFocusable(shape, st, focusRequester, 1.08f, onClick)
            .clip(shape)
            .then(if (selected) Modifier.background(Theme.prismHorizontal) else Modifier.background(Color.White.copy(0.09f)))
            .padding(horizontal = if (showLabel) 18.dp else 12.dp)
            .graphicsLayer { alpha = dim },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val fg = if (selected) Theme.onPrism else Color.White
        if (icon != null) Icon(sf(icon), label, tint = fg, modifier = Modifier.size(22.dp))
        if (showLabel) TvText(label, 18f, FontWeight.SemiBold, fg, Modifier.widthIn(max = 220.dp))
    }
}

/** Fileira rolável de chips (nunca estoura a largura). */
@Composable
fun <T> TvChipRow(items: List<T>, key: (T) -> String, modifier: Modifier = Modifier, chip: @Composable (T) -> Unit) {
    LazyRow(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items.size, key = { key(items[it]) }) { i -> chip(items[i]) }
    }
}

// ------------------------------------------------------------------ capas e linhas

/** Cartão de capa quadrada com título/subtítulo (sempre 1 linha cada, com reticências). */
@Composable
fun TvPoster(
    art: String,
    title: String,
    subtitle: String,
    cover: Dp,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val st = rememberTvFocusState()
    val dim by st.dimAlpha()
    val px = with(LocalDensity.current) { cover.roundToPx() }
    Column(
        modifier
            .width(cover + 16.dp)
            .tvFocusable(RoundedCornerShape(22.dp), st, focusRequester, 1.08f, onClick)
            .padding(8.dp),
    ) {
        Box(Modifier.size(cover)) {
            ArtworkImage(art, Modifier.fillMaxSize(), 16.dp, sizePx = px)
            if (playing) {
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp).clip(CircleShape).background(Color.Black.copy(0.6f)), contentAlignment = Alignment.Center) {
                    Icon(sf("waveform"), null, tint = Theme.rose, modifier = Modifier.size(18.dp))
                }
            }
        }
        Column(Modifier.padding(top = 8.dp).graphicsLayer { alpha = dim }) {
            TvText(title, 18f, FontWeight.Bold, Color.White, Modifier.fillMaxWidth())
            TvText(subtitle.ifBlank { " " }, 15f, FontWeight.Normal, Color.White.copy(0.7f), Modifier.fillMaxWidth())
        }
    }
}

/** Linha de faixa com altura fixa (64 dp): número/ícone, capa, título, artista e duração. */
@Composable
fun TvTrackRow(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    index: Int? = null,
    playing: Boolean = false,
    showDuration: Boolean = true,
    focusRequester: FocusRequester? = null,
) {
    val st = rememberTvFocusState()
    val dim by st.dimAlpha()
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .fillMaxWidth()
            .height(64.dp)
            .tvFocusable(shape, st, focusRequester, 1.03f, onClick)
            .clip(shape)
            .background(if (playing) Color.White.copy(0.11f) else Color.White.copy(0.045f))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (index != null || playing) {
            Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) {
                if (playing) Icon(sf("waveform"), null, tint = Theme.rose, modifier = Modifier.size(22.dp))
                else TvText(index.toString(), 17f, FontWeight.Medium, Color.White.copy(0.5f), align = TextAlign.Center)
            }
        }
        ArtworkImage(track.artworkURL, Modifier.size(44.dp), 10.dp, sizePx = 132)
        Column(Modifier.weight(1f).graphicsLayer { alpha = dim }, verticalArrangement = Arrangement.Center) {
            TvText(track.title, 20f, FontWeight.Bold, Color.White, Modifier.fillMaxWidth())
            TvText(track.artist.ifBlank { " " }, 16f, FontWeight.Normal, Color.White.copy(0.65f), Modifier.fillMaxWidth())
        }
        if (showDuration && track.formattedDuration.isNotEmpty()) {
            TvText(track.formattedDuration, 16f, FontWeight.Medium, Color.White.copy(0.55f), Modifier.width(52.dp), align = TextAlign.End)
        }
    }
}

/** Título de seção + fileira horizontal de cartões. */
@Composable
fun TvShelf(title: String, subtitle: String? = null, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            TvText(title, 24f, FontWeight.ExtraBold, Color.White, Modifier.weight(1f, fill = false))
            if (subtitle != null) TvText(subtitle, 17f, FontWeight.Normal, Color.White.copy(0.5f), Modifier.weight(1f, fill = false))
        }
        LazyRow(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            content = content,
        )
    }
}

@Composable
fun TvLoading(text: String, modifier: Modifier = Modifier) {
    Row(modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        CircularProgressIndicator(Modifier.size(28.dp), color = Theme.rose, strokeWidth = 3.dp)
        TvText(text, 20f, FontWeight.Medium, Color.White.copy(0.7f))
    }
}

/** Estado vazio com botão opcional (garante que o D-pad sempre tem onde pousar). */
@Composable
fun TvEmpty(
    icon: String,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    buttonLabel: String? = null,
    focusRequester: FocusRequester? = null,
    onButton: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(sf(icon), null, tint = Color.White.copy(0.45f), modifier = Modifier.size(44.dp))
        TvText(title, 26f, FontWeight.Bold, Color.White, Modifier.fillMaxWidth(0.8f), align = TextAlign.Center)
        TvText(subtitle, 18f, FontWeight.Normal, Color.White.copy(0.6f), Modifier.fillMaxWidth(0.8f), maxLines = 2, align = TextAlign.Center)
        if (buttonLabel != null && onButton != null) {
            Box(Modifier.padding(top = 8.dp)) { TvButton(buttonLabel, primary = true, focusRequester = focusRequester, onClick = onButton) }
        }
    }
}

/** Selo do plano: "Vitalício" em gradiente Prisma; demais em cinza translúcido. */
@Composable
fun TvBadge(text: String, prism: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier.height(24.dp).clip(shape).then(if (prism) Modifier.background(Theme.prismHorizontal) else Modifier.background(Color.White.copy(0.14f))).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        TvText(text, 15f, FontWeight.Bold, if (prism) Theme.onPrism else Color.White.copy(0.85f))
    }
}

// ------------------------------------------------------------------ aviso (toast)

@Composable
fun TvToastHost(modifier: Modifier = Modifier) {
    val msg = AppModel.toast
    val last = remember { mutableStateOf("") }
    SideEffect { if (msg != null) last.value = msg }
    val shape = RoundedCornerShape(50)
    AnimatedVisibility(
        visible = msg != null,
        modifier = modifier,
        enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 2 },
        exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { it / 2 },
    ) {
        Box(
            Modifier
                .padding(bottom = TvDims.overscanV + 6.dp)
                .shadow(18.dp, shape)
                .clip(shape)
                .background(Theme.canvasRaised)
                .border(1.5.dp, Theme.prismHorizontal, shape)
                .padding(horizontal = 30.dp, vertical = 14.dp),
        ) {
            TvText(msg ?: last.value, 20f, FontWeight.SemiBold, Color.White, Modifier.widthIn(max = 520.dp), maxLines = 2, align = TextAlign.Center)
        }
    }
}

// ------------------------------------------------------------------ fundo "aurora"

/**
 * Fundo escuro neutro do Prisma + 3 manchas radiais suaves com as cores da capa que toca.
 * Troca de cor em 1200 ms; a única animação contínua é uma deriva lenta (~20 s), desligada quando [drift] = false.
 */
@Composable
fun TvAurora(drift: Boolean, modifier: Modifier = Modifier) {
    // Fundo ESTÁTICO: as três manchas de cor da capa são pintadas uma vez numa imagem pequena (1/6 da tela)
    // e esticadas. Antes era animado em tela cheia a cada quadro — no Fire Stick isso travava tudo (110 ms/quadro).
    Spacer(
        modifier
            .fillMaxSize()
            .drawWithCache {
                val pal = AudioPlayer.palette
                val w = (size.width / 6f).toInt().coerceAtLeast(2)
                val h = (size.height / 6f).toInt().coerceAtLeast(2)
                val bmp = ImageBitmap(w, h)
                val cv = androidx.compose.ui.graphics.Canvas(bmp)
                CanvasDrawScope().draw(this, layoutDirection, cv, Size(w.toFloat(), h.toFloat())) {
                    val base = Color(0xFF09090B)
                    drawRect(Brush.verticalGradient(listOf(Color(0xFF141418), base)))
                    val r = maxOf(w, h) * 0.55f
                    fun blob(color: Color, a: Float, cx: Float, cy: Float) {
                        val c = Offset(cx, cy)
                        drawCircle(Brush.radialGradient(listOf(color.copy(a), Color.Transparent), center = c, radius = r), radius = r, center = c)
                    }
                    blob(pal.vibrant, 0.30f, w * 0.23f, h * 0.23f)
                    blob(pal.vibrant2, 0.22f, w * 0.80f, h * 0.38f)
                    blob(pal.quadrants.getOrElse(2) { pal.vibrant }, 0.18f, w * 0.54f, h * 0.95f)
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, base.copy(0.6f))))
                }
                onDrawBehind {
                    drawImage(bmp, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Low)
                }
            },
    )
}

// ------------------------------------------------------------------ trilho lateral

/** Itens do trilho, na ordem em que aparecem (o "Tocando agora" fica antes de Ajustes). */
internal sealed interface RailEntry {
    data class Section(val s: TvSection) : RailEntry
    data object NowPlaying : RailEntry
    data object Pair : RailEntry
}

internal val RailBg = Color(0xFF101014)
internal val RailBgOpen = Color(0xFF16161B)

/**
 * Trilho esquerdo. Recolhido = 84 dp só com ícones; com foco abre para 288 dp com rótulos, POR CIMA do conteúdo,
 * fundo opaco e o conteúdo escurecido (ver TvShell). O controle anda item a item: ▲▼ só dentro do trilho
 * (nunca "vaza" para os cartões escondidos atrás), ▶ volta para o conteúdo, e ao entrar o foco cai na seção atual.
 */
@Composable
internal fun TvRail(
    current: TvSection,
    badgeText: String,
    badgePrism: Boolean,
    onSection: (TvSection) -> Unit,
    onNowPlaying: () -> Unit,
    onPair: () -> Unit,
    modifier: Modifier = Modifier,
    contentFocus: FocusRequester? = null,
    onOpenChange: (Boolean) -> Unit = {},
) {
    var hasFocus by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (hasFocus) TvDims.railExpanded else TvDims.railCollapsed, tween(170), label = "railW")
    val frac = ((width - TvDims.railCollapsed) / (TvDims.railExpanded - TvDims.railCollapsed)).coerceIn(0f, 1f)
    val user = LibraryStore.userName.trim()
    val first = user.substringBefore(" ")
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val deviceName = remember { ctx.getSharedPreferences("lume_link_tv", android.content.Context.MODE_PRIVATE).getString("device", null).orEmpty() }

    val entries = remember {
        buildList {
            for (s in TvSection.entries) {
                if (s == TvSection.SETTINGS) add(RailEntry.NowPlaying)
                add(RailEntry.Section(s))
            }
            add(RailEntry.Pair)
        }
    }
    val reqs = remember { entries.map { FocusRequester() } }
    var focusedIdx by remember { mutableStateOf(-1) }
    val currentIdx = entries.indexOfFirst { it is RailEntry.Section && it.s == current }.coerceAtLeast(0)

    Column(
        modifier
            .fillMaxHeight()
            .width(width)
            .background(if (hasFocus) RailBgOpen else RailBg)
            .drawBehind { drawRect(Color.White.copy(0.06f), topLeft = Offset(size.width - 1.dp.toPx(), 0f), size = Size(1.dp.toPx(), size.height)) }
            .onFocusChanged { hasFocus = it.hasFocus; onOpenChange(it.hasFocus) }
            .focusProperties {
                @Suppress("DEPRECATION")
                enter = { reqs[currentIdx] }
            }
            .focusGroup()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionDown, Key.DirectionUp -> {
                        val from = if (focusedIdx >= 0) focusedIdx else currentIdx
                        val to = (from + if (ev.key == Key.DirectionDown) 1 else -1).coerceIn(0, entries.lastIndex)
                        try { reqs[to].requestFocus() } catch (_: Throwable) {}
                        true
                    }
                    Key.DirectionRight -> {
                        if (contentFocus != null) { try { contentFocus.requestFocus() } catch (_: Throwable) {} ; true } else false
                    }
                    Key.DirectionLeft -> true
                    else -> false
                }
            }
            .padding(vertical = TvDims.overscanV),
    ) {
        // Logo + nome
        Row(Modifier.fillMaxWidth().height(40.dp).padding(start = 22.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(Theme.prismDiagonal), contentAlignment = Alignment.Center) {
                Icon(sf("music.note"), null, tint = Theme.onPrism, modifier = Modifier.size(20.dp))
            }
            if (frac > 0.02f) TvText("Lume Music", 21f, FontWeight.ExtraBold, Color.White, Modifier.graphicsLayer { alpha = frac }.weight(1f))
        }
        Spacer(Modifier.height(12.dp))

        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            entries.forEachIndexed { i, e ->
                if (e is RailEntry.Pair) return@forEachIndexed
                val (icon, label, selected, click) = when (e) {
                    is RailEntry.Section -> RailSpec(
                        e.s.icon,
                        if (e.s == TvSection.FOR_YOU && first.isNotEmpty()) L("Feito para {0}", first) else L(e.s.title),
                        current == e.s,
                    ) { onSection(e.s) }
                    RailEntry.NowPlaying -> RailSpec("compactdisc", L("Tocando agora"), false, onNowPlaying)
                    RailEntry.Pair -> RailSpec("qrcode", "", false, onPair)
                }
                if (e is RailEntry.NowPlaying) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp).height(1.dp).background(Color.White.copy(0.08f)))
                }
                RailItem(icon, label, selected, frac, reqs[i], onFocused = { focusedIdx = i }, onClick = click)
            }
        }

        // Conta (rodapé): é também o botão de conectar outro celular
        val pi = entries.lastIndex
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            RailAccount(user.ifEmpty { deviceName.ifEmpty { L("Sua conta") } }, (first.ifEmpty { deviceName.ifEmpty { "L" } }).take(1).uppercase(), badgeText, badgePrism, frac, reqs[pi], onFocused = { focusedIdx = pi }, onClick = onPair)
        }
    }
}

@Composable
private fun RailAccount(name: String, initial: String, badge: String, prism: Boolean, frac: Float, req: FocusRequester, onFocused: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val src = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .focusRequester(req)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .clip(shape)
            .background(if (focused) Color.White else Color.White.copy(0.05f))
            .padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Theme.prismDiagonal), contentAlignment = Alignment.Center) {
            TvText(initial, 19f, FontWeight.ExtraBold, Theme.onPrism, align = TextAlign.Center)
        }
        if (frac > 0.02f) Column(Modifier.weight(1f).graphicsLayer { alpha = frac }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TvText(name, 17f, FontWeight.Bold, if (focused) Color(0xFF121216) else Color.White, Modifier.fillMaxWidth())
            if (focused) TvText(L("Conectar outro celular"), 13f, FontWeight.SemiBold, Color(0xFF121216).copy(0.7f), Modifier.fillMaxWidth())
            else TvBadge(badge, prism)
        }
    }
}

private data class RailSpec(val icon: String, val label: String, val selected: Boolean, val click: () -> Unit)

@Composable
private fun RailItem(icon: String, label: String, selected: Boolean, frac: Float, req: FocusRequester, onFocused: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val src = remember { MutableInteractionSource() }
    val bg = when {
        focused -> Color.White
        selected -> Color.White.copy(0.10f)
        else -> Color.Transparent
    }
    val fg = when {
        focused -> Color(0xFF121216)
        selected -> Color.White
        else -> Color.White.copy(0.62f)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(42.dp)
            .focusRequester(req)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .clip(shape)
            .background(bg)
            .padding(start = 18.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Icon(sf(icon), null, tint = if (selected && !focused) Theme.rose else fg, modifier = Modifier.size(24.dp))
        }
        if (frac > 0.02f) TvText(label, 19f, if (selected || focused) FontWeight.Bold else FontWeight.Medium, fg, Modifier.weight(1f).graphicsLayer { alpha = frac })
        else if (selected) Box(Modifier.size(6.dp).clip(CircleShape).background(Theme.rose))
    }
}
