@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.ui.songRemote

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import com.adriano.lumemusic.ui.theme.ArtworkPalette
import kotlin.math.abs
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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.geometry.CornerRadius
import coil3.request.allowHardware
import coil3.toBitmap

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

// ------------------------------------------------------------------ cor de destaque (vem da capa)

/**
 * Cor de destaque da TV tirada da capa que está tocando, como o Tema Adaptativo do player.
 * [a] → [b]: gradiente claro (texto escuro por cima). [glow]: brilho, ícones e anel. [deep]: tom escuro para fundos.
 * Sem capa (paleta padrão) fica o pêssego de sempre; capa em preto e branco vira prata.
 */
@Immutable
class TvAccent(val a: Color, val b: Color, val glow: Color, val deep: Color) {
    val brush: Brush = Brush.horizontalGradient(listOf(a, b))
    val brushV: Brush = Brush.verticalGradient(listOf(a, b))
    /** Pílula de foco do trilho: quase branca, puxada para a cor da capa. */
    val pill: Brush = Brush.horizontalGradient(listOf(lerp(Color.White, a, 0.28f), lerp(Color.White, b, 0.5f)))
    // 8.0.1 · anel de foco quase branco com um eco leve da capa (antes: arco-íris da paleta inteira).
    val ring: Brush = Brush.sweepGradient(listOf(Color.White, lerp(Color.White, a, 0.35f), Color.White, lerp(Color.White, b, 0.35f), Color.White))

    companion object {
        val Warm = TvAccent(Color(0xFFABFFEB), Color(0xFF85C3FF), Color(0xFF79EED6), Color(0xFF082436))
        private val Silver = TvAccent(Color(0xFFEFEDF7), Color(0xFFB9B5CC), Color(0xFFDCD8EA), Color(0xFF17161D))

        private fun hsl(h: Float, s: Float, l: Float) = Color(ColorUtils.HSLToColor(floatArrayOf(h, s, l)))

        fun from(p: ArtworkPalette): TvAccent {
            if (p == ArtworkPalette.Fallback) return Warm
            val c1 = FloatArray(3).also { ColorUtils.colorToHSL(p.vibrant.toArgb(), it) }
            val c2 = FloatArray(3).also { ColorUtils.colorToHSL(p.vibrant2.toArgb(), it) }
            if (c1[1] < 0.14f) return Silver
            // A segunda cor só entra se combinar (cor vizinha); senão o gradiente usa um tom análogo da primeira.
            val dist = abs(((c2[0] - c1[0] + 540f) % 360f) - 180f)
            val hb = if (c2[1] < 0.14f || dist > 70f) (c1[0] + 336f) % 360f else c2[0]
            val s = c1[1].coerceIn(0.55f, 0.90f)
            return TvAccent(
                hsl(c1[0], s, 0.80f),
                hsl(hb, s, 0.68f),
                hsl(c1[0], c1[1].coerceIn(0.60f, 0.95f), 0.70f),
                hsl(c1[0], (c1[1] * 0.6f).coerceIn(0.20f, 0.45f), 0.11f),
            )
        }
    }
}

val LocalTvAccent = compositionLocalOf { TvAccent.Warm }

/** Resolve se a interface da TV deve usar o tema escuro ("dark", "light" ou "auto"). */
fun resolveTvDark(preference: String, systemDark: Boolean): Boolean = when (preference) {
    "dark" -> true
    "light" -> false
    else -> systemDark
}

/** Paleta da TV para Modo Escuro e Modo Claro (alto contraste a 3 m de distância; capas e palcos mantêm suas cores). */
@Immutable
class TvPalette(
    val isDark: Boolean,
    val bg: Color,
    val bgTop: Color,
    val solidBg: Color,
    val railBg: Color,
    val railBgOpen: Color,
    val surface: Color,
    val cardTop: Color,
    val cardBottom: Color,
    val ink: Color,
    val inkMuted: Color,
    val inkSubtle: Color,
    val glassBase: Color,
    val glassFillScale: Float,
    val glassEdgeScale: Float,
    val rowIdle: Color,
    val rowFocused: Color,
    val scrim: Color,
    val focusRingLight: Brush?,
    val focusGlowLight: Color?,
    val primaryBgLight: Brush?,
    val onPrimary: Color,
    val accentInkLight: Color?,
    val statusOk: Color,
    val statusWarn: Color,
    val divider: Color,
) {
    companion object {
        val Dark = TvPalette(
            isDark = true,
            bg = Color(0xFF0B090F),
            bgTop = Color(0xFF1D1520),
            solidBg = Color(0xFF071321),
            railBg = Color(0xD60E1015),
            railBgOpen = Color(0xFF0E1015),
            surface = Color(0xFF16192D),
            cardTop = Color(0xF01B1D23),
            cardBottom = Color(0xEF111317),
            ink = Color.White,
            inkMuted = Color.White.copy(0.77f),
            inkSubtle = Color.White.copy(0.58f),
            glassBase = Color.White,
            glassFillScale = 1f,
            glassEdgeScale = 1f,
            rowIdle = Color.White.copy(0.05f),
            rowFocused = Color.White.copy(0.17f),
            scrim = Color.Black.copy(0.62f),
            focusRingLight = null,
            focusGlowLight = null,
            primaryBgLight = null,
            onPrimary = Theme.onPrism,
            accentInkLight = null,
            statusOk = Theme.mint,
            statusWarn = Theme.peach,
            divider = Color.White.copy(0.12f),
        )
        val Light = TvPalette(
            isDark = false,
            bg = Color(0xFFEAF2FA),
            bgTop = Color(0xFFF7FAFF),
            solidBg = Color(0xFFEDF4FA),
            railBg = Color(0xEBF3F8FD),
            railBgOpen = Color(0xFFF8FBFF),
            surface = Color(0xFFFFFFFF),
            cardTop = Color(0xFAFFFFFF),
            cardBottom = Color(0xF5F4F8FD),
            ink = Color(0xFF13263E),
            inkMuted = Color(0xFF3A5068),
            inkSubtle = Color(0xFF4F667E),
            glassBase = Color(0xFF13263E),
            glassFillScale = 0.85f,
            glassEdgeScale = 1.15f,
            rowIdle = Color(0xCCFFFFFF),
            rowFocused = Color(0xFFFFFFFF),
            scrim = Color(0x660E1D30),
            focusRingLight = Brush.sweepGradient(listOf(Color(0xFF13263E), Color(0xFFB22E63), Color(0xFF13263E), Color(0xFF0D6B62), Color(0xFF13263E))),
            focusGlowLight = Color(0xFF13263E),
            primaryBgLight = Brush.horizontalGradient(listOf(Color(0xFF13263E), Color(0xFF213F63))),
            onPrimary = Color.White,
            accentInkLight = Color(0xFF0B5F57),
            statusOk = Color(0xFF0B6851),
            statusWarn = Color(0xFFA63E12),
            divider = Color(0xFF13263E).copy(0.12f),
        )
    }
}

val LocalTvPalette = staticCompositionLocalOf { TvPalette.Dark }

/** Vidro adaptável ao tema: translúcido no escuro, fosco claro no modo claro. */
fun Modifier.tvGlass(shape: Shape, fill: Float = 0.08f, edge: Float = 0.14f): Modifier = composed {
    val tv = LocalTvPalette.current
    if (tv.isDark) {
        this
            .background(Color.White.copy(fill), shape)
            .border(1.dp, Brush.linearGradient(0f to Color.White.copy(edge * 1.25f), 0.45f to Color.White.copy(edge * 0.22f), 1f to Color.White.copy(edge * 0.5f)), shape)
    } else {
        val bg = if (fill <= 0.001f) Color.Transparent else Color.White.copy((0.72f + fill * 1.4f).coerceAtMost(0.96f))
        val borderAlpha = (edge * 1.15f).coerceIn(0.08f, 0.30f)
        this
            .background(bg, shape)
            .border(1.dp, tv.glassBase.copy(borderAlpha), shape)
    }
}

/** Brilho de vidro na metade de cima (botões e chips com cor). */
private val TopSheen = Brush.verticalGradient(0f to Color.White.copy(0.24f), 0.55f to Color.White.copy(0f))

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
    data class Chart(val code: String) : TvDetail
    data class Picker(val language: Boolean) : TvDetail
    data class Genre(val genre: MusicGenre) : TvDetail
    data class Mood(val mood: MoodCategory) : TvDetail
    data class Playlist(val id: String) : TvDetail
    data class CatalogPlaylist(val playlist: com.adriano.lumemusic.data.RemotePlaylist) : TvDetail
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
    val openPalcos: () -> Unit = openNowPlaying,
)

internal fun TvNav.play(track: Track, list: List<Track>, context: String) {
    AudioPlayer.shuffleEnabled = false
    AudioPlayer.play(track, list, context)
    openNowPlaying()
}

internal fun TvNav.playSingle(track: Track, fallbackList: List<Track> = emptyList(), context: String? = null) {
    AudioPlayer.shuffleEnabled = false
    AudioPlayer.playSingle(track.copy(radioGenre = null), fallbackList, context)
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

/** Texto: 88% de opacidade em repouso → 100% com foco. */
@Composable
fun TvFocusState.dimAlpha(): State<Float> = animateFloatAsState(if (focused) 1f else 0.88f, tween(160), label = "tvDim")

/**
 * A moldura e o brilho indicam foco sem ampliar, deslocar ou medir o item novamente.
 * O contorno é desenhado por cima da arte, sem alterar os limites usados pelo controle.
 */
fun Modifier.tvFocusVisual(shape: Shape, state: TvFocusState): Modifier = composed {
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val sweep = tv.focusRingLight ?: acc.ring
    val glowColor = remember(acc.glow, tv.isDark) { tv.focusGlowLight ?: lerp(Color.White, acc.glow, 0.4f) }
    val a1 = if (tv.isDark) 0.14f else 0.18f
    val a2 = if (tv.isDark) 0.07f else 0.09f
    this
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val s1 = Stroke(width = 6.dp.toPx())
            val s2 = Stroke(width = 12.dp.toPx())
            val sRing = Stroke(width = 2.5.dp.toPx())
            onDrawWithContent {
                val focused = state.focused
                if (focused) {
                    drawOutline(outline, color = glowColor, alpha = a1, style = s1)
                    drawOutline(outline, color = glowColor, alpha = a2, style = s2)
                }
                drawContent()
                if (focused) drawOutline(outline, brush = sweep, alpha = 1f, style = sRing)
            }
        }
}

/** Moldura da TV, clique pelo OK do controle e [FocusRequester] opcional. */
fun Modifier.tvFocusable(
    shape: Shape = RoundedCornerShape(20.dp),
    state: TvFocusState? = null,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val st = state ?: remember { TvFocusState() }
    val src = remember { MutableInteractionSource() }
    this
        .tvFocusVisual(shape, st)
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onFocusChanged { st.focused = it.isFocused }
        .clickable(interactionSource = src, indication = null, onClick = onClick)
}

/** Só o foco e o clique, sem desenho: quem chama desenha o anel onde quiser (ex.: só na capa). */
fun Modifier.tvFocusTarget(state: TvFocusState, focusRequester: FocusRequester? = null, onClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    this
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onFocusChanged { state.focused = it.isFocused }
        .clickable(interactionSource = src, indication = null, onClick = onClick)
}

/** Foco inicial no primeiro item da tela (sem quebrar se o elemento ainda não existir). */
@Composable
fun rememberInitialFocus(key: Any? = Unit, delayMs: Long = 32): FocusRequester {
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
    color: Color = LocalTvPalette.current.ink,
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
fun TvPageHeader(title: String, subtitle: String? = null, modifier: Modifier = Modifier, icon: String? = null) {
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (icon != null) {
            Box(
                Modifier.size(50.dp).clip(CircleShape)
                    .background(
                        if (tv.isDark) Brush.linearGradient(listOf(acc.glow.copy(0.30f), acc.deep.copy(0.55f)))
                        else Brush.linearGradient(listOf(Color.White, Color(0xFFE3EEF8)))
                    )
                    .border(
                        1.dp,
                        if (tv.isDark) Brush.verticalGradient(listOf(acc.a.copy(0.55f), acc.a.copy(0.10f)))
                        else Brush.verticalGradient(listOf(tv.ink.copy(0.18f), tv.ink.copy(0.08f))),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) { Icon(sf(icon), null, tint = tv.accentInkLight ?: acc.a, modifier = Modifier.size(24.dp)) }
        }
        Column(Modifier.weight(1f)) {
            TvText(title, 37f, FontWeight.SemiBold, tv.ink, Modifier.fillMaxWidth())
            if (subtitle != null) TvText(subtitle, 18f, FontWeight.Medium, tv.inkMuted, Modifier.fillMaxWidth())
        }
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
    horizontalPadding: Dp = 22.dp,
    onClick: () -> Unit,
) {
    val st = rememberTvFocusState()
    val dim = if (st.focused) 1f else 0.88f
    val shape = RoundedCornerShape(50)
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val primaryBg = tv.primaryBgLight ?: acc.pill
    Box(
        modifier
            .height(48.dp)
            .tvFocusable(shape, st, focusRequester, onClick)
            .clip(shape)
            .then(
                if (primary) Modifier.background(primaryBg).then(if (tv.isDark) Modifier.background(TopSheen) else Modifier)
                else Modifier.tvGlass(shape, if (st.focused) 0.16f else 0.08f)
            )
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.graphicsLayer { alpha = dim }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val fg = if (primary) tv.onPrimary else tv.ink
            if (icon != null) Icon(sf(icon), null, tint = fg, modifier = Modifier.size(24.dp))
            TvText(label, 19f, FontWeight.SemiBold, fg, Modifier.weight(1f, fill = false))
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
    tint: Color = LocalTvPalette.current.ink,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val st = rememberTvFocusState()
    val dim = if (st.focused) 1f else 0.88f
    val tv = LocalTvPalette.current
    val primaryBg = tv.primaryBgLight ?: LocalTvAccent.current.pill
    Box(
        modifier
            .size(size)
            .tvFocusable(CircleShape, st, focusRequester, onClick)
            .clip(CircleShape)
            .then(if (primary) Modifier.background(primaryBg).then(if (tv.isDark) Modifier.background(TopSheen) else Modifier) else Modifier.tvGlass(CircleShape, if (st.focused) 0.16f else 0.08f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(sf(icon), desc, tint = if (primary) tv.onPrimary else tint, modifier = Modifier.size(iconSize).graphicsLayer { alpha = dim })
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
    shape: RoundedCornerShape = RoundedCornerShape(14.dp),
    onClick: () -> Unit,
) {
    val st = rememberTvFocusState()
    val dim = if (st.focused) 1f else 0.88f
    val showLabel = !compact || selected
    val tv = LocalTvPalette.current
    val selectedBg = tv.primaryBgLight ?: LocalTvAccent.current.pill
    Row(
        modifier
            .height(40.dp)
            .tvFocusable(shape, st, focusRequester, onClick)
            .clip(shape)
            .then(if (selected) Modifier.background(selectedBg).then(if (tv.isDark) Modifier.background(TopSheen) else Modifier) else Modifier.tvGlass(shape, if (st.focused) 0.15f else 0.07f, 0.12f))
            .padding(horizontal = if (showLabel) 18.dp else 12.dp)
            .graphicsLayer { alpha = dim },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val fg = if (selected) tv.onPrimary else tv.ink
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
    song: Track? = null,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val st = rememberTvFocusState()
    val dim = if (st.focused) 1f else 0.88f
    val acc = LocalTvAccent.current
    val px = with(LocalDensity.current) { cover.roundToPx() }
    val badge = if (st.focused) 1f else 0f
    Column(
        modifier
            .then(if (song!=null) Modifier.songRemote(song,onClick) else Modifier)
            .width(cover + 16.dp)
            .tvFocusTarget(st, focusRequester, onClick)
            .padding(8.dp),
    ) {
        // O anel de foco fica só em volta da capa (o tamanho não muda: nada de tremer ao navegar).
        Box(Modifier.size(cover).tvFocusVisual(RoundedCornerShape(22.dp), st).border(1.dp, TopSheen, RoundedCornerShape(22.dp))) {
            ArtworkImage(art, Modifier.fillMaxSize(), 22.dp, sizePx = px)
            if (playing) {
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp).clip(CircleShape).background(Color.Black.copy(0.6f)), contentAlignment = Alignment.Center) {
                    Icon(sf("waveform"), null, tint = acc.glow, modifier = Modifier.size(18.dp))
                }
            }
            if (badge > 0.01f) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(8.dp).size(34.dp)
                        .clip(CircleShape).background(acc.pill).background(TopSheen)
                        .border(1.dp, Color.Black.copy(0.28f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(sf(if (playing) "waveform" else "play.fill"), null, tint = Theme.onPrism, modifier = Modifier.size(17.dp)) }
            }
        }
        Column(Modifier.padding(top = 8.dp).graphicsLayer { alpha = dim }) {
            val tv = LocalTvPalette.current
            TvText(title, 18f, FontWeight.Bold, tv.ink, Modifier.fillMaxWidth())
            TvText(subtitle.ifBlank { " " }, 15f, FontWeight.Normal, tv.inkMuted, Modifier.fillMaxWidth())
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
    snippet: String = "",
) {
    val st = rememberTvFocusState()
    val dim = if (st.focused) 1f else 0.88f
    val shape = RoundedCornerShape(24.dp)
    val tv = LocalTvPalette.current
    val acc = LocalTvAccent.current
    Row(
        modifier
            .fillMaxWidth()
            .height(if (snippet.isBlank()) 64.dp else 88.dp)
            .songRemote(track,onClick)
            .tvFocusable(shape, st, focusRequester, onClick)
            .clip(shape)
            .then(
                when {
                    playing && tv.isDark -> Modifier.background(Brush.horizontalGradient(listOf(acc.glow.copy(0.20f), Color.White.copy(0.05f))))
                    playing -> Modifier.background(Brush.horizontalGradient(listOf(Color(0xFFD8EFEA), Color(0xF0FFFFFF)))).border(1.dp, Color(0xFF0B5F57).copy(0.28f), shape)
                    st.focused -> Modifier.tvGlass(shape, .17f, .32f)
                    else -> Modifier.background(tv.rowIdle).then(if (!tv.isDark) Modifier.border(1.dp, tv.divider, shape) else Modifier)
                }
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (index != null || playing) {
            Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) {
                if (playing) Icon(sf("waveform"), null, tint = tv.accentInkLight ?: acc.glow, modifier = Modifier.size(22.dp))
                else TvText(index.toString(), 17f, FontWeight.Medium, tv.inkSubtle, align = TextAlign.Center)
            }
        }
        ArtworkImage(track.artworkURL, Modifier.size(44.dp), 10.dp, sizePx = 132)
        Column(Modifier.weight(1f).graphicsLayer { alpha = dim }, verticalArrangement = Arrangement.Center) {
            TvText(track.title, 20f, FontWeight.Bold, tv.ink, Modifier.fillMaxWidth())
            TvText(track.artist.ifBlank { " " }, 16f, FontWeight.Normal, tv.inkMuted, Modifier.fillMaxWidth())
            if (snippet.isNotBlank()) TvText(snippet, 15f, FontWeight.Medium, tv.accentInkLight ?: acc.glow, Modifier.fillMaxWidth())
        }
        if (showDuration && track.formattedDuration.isNotEmpty()) {
            TvText(track.formattedDuration, 16f, FontWeight.Medium, tv.inkSubtle, Modifier.width(52.dp), align = TextAlign.End)
        }
    }
}

@Composable
internal fun TvShelfMarker() {
    val tv = LocalTvPalette.current
    Box(Modifier.width(4.dp).height(22.dp).clip(RoundedCornerShape(50)).background(tv.primaryBgLight ?: LocalTvAccent.current.brushV))
}

/** Título de seção + fileira horizontal de cartões. */
@Composable
fun TvShelf(title: String, subtitle: String? = null, content: LazyListScope.() -> Unit) {
    val tv = LocalTvPalette.current
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvShelfMarker()
            TvText(title, 24f, FontWeight.ExtraBold, tv.ink, Modifier.weight(1f, fill = false))
            if (subtitle != null) TvText(subtitle, 17f, FontWeight.Normal, tv.inkSubtle, Modifier.weight(1f, fill = false))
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
    val tv = LocalTvPalette.current
    Row(modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        CircularProgressIndicator(Modifier.size(28.dp), color = tv.accentInkLight ?: LocalTvAccent.current.glow, strokeWidth = 3.dp)
        TvText(text, 20f, FontWeight.Medium, tv.inkMuted)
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
    val tv = LocalTvPalette.current
    Column(modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val acc = LocalTvAccent.current
        Box(
            Modifier.size(84.dp).clip(CircleShape)
                .background(
                    if (tv.isDark) Brush.radialGradient(listOf(acc.glow.copy(0.22f), acc.glow.copy(0.04f)))
                    else Brush.radialGradient(listOf(Color.White, Color(0xFFDDEAF6)))
                )
                .border(1.dp, if (tv.isDark) acc.a.copy(0.22f) else tv.divider, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(sf(icon), null, tint = tv.accentInkLight ?: acc.a.copy(0.9f), modifier = Modifier.size(38.dp)) }
        TvText(title, 26f, FontWeight.Bold, tv.ink, Modifier.fillMaxWidth(0.8f), align = TextAlign.Center)
        TvText(subtitle, 18f, FontWeight.Normal, tv.inkMuted, Modifier.fillMaxWidth(0.8f), maxLines = 2, align = TextAlign.Center)
        if (buttonLabel != null && onButton != null) {
            Box(Modifier.padding(top = 8.dp)) { TvButton(buttonLabel, primary = true, focusRequester = focusRequester, onClick = onButton) }
        }
    }
}

/** Selo do plano: "Vitalício" em gradiente Prisma; demais em cinza translúcido. */
@Composable
fun TvBadge(text: String, prism: Boolean, modifier: Modifier = Modifier, onDarkSurface: Boolean = false) {
    val tv = LocalTvPalette.current
    val dark = tv.isDark || onDarkSurface
    val shape = RoundedCornerShape(50)
    Box(
        modifier.height(24.dp).clip(shape).then(
            if (prism) Modifier.background(LocalTvAccent.current.brush)
            else Modifier.background(if (dark) Color.White.copy(0.14f) else tv.ink.copy(0.10f))
        ).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        TvText(text, 15f, FontWeight.Bold, if (prism) Theme.onPrism else if (dark) Color.White.copy(0.85f) else tv.ink)
    }
}

// ------------------------------------------------------------------ aviso (toast)

@Composable
fun TvToastHost(modifier: Modifier = Modifier) {
    val msg = AppModel.toast
    val last = remember { mutableStateOf("") }
    SideEffect { if (msg != null) last.value = msg }
    val shape = RoundedCornerShape(50)
    val tv = LocalTvPalette.current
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
                .background(tv.surface)
                .border(1.5.dp, tv.focusRingLight ?: LocalTvAccent.current.brush, shape)
                .padding(horizontal = 30.dp, vertical = 14.dp),
        ) {
            TvText(msg ?: last.value, 20f, FontWeight.SemiBold, tv.ink, Modifier.widthIn(max = 520.dp), maxLines = 2, align = TextAlign.Center)
        }
    }
}

// ------------------------------------------------------------------ fundo "aurora"

/**
 * Fundo da TV em baixa resolução, sem animação contínua. Adapta-se ao Modo Claro e Modo Escuro.
 */
@Composable
fun TvAurora(modifier: Modifier = Modifier) {
    val tv = LocalTvPalette.current
    if (com.adriano.lumemusic.ui.theme.LocalSolid.current) {
        Spacer(modifier.fillMaxSize().background(tv.solidBg))
        return
    }
    val ctx = LocalContext.current
    val art = AudioPlayer.currentArtwork.ifBlank { AudioPlayer.currentTrack?.artworkURL.orEmpty() }
    var wash by remember(art) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(art) {
        wash = if (art.isBlank()) null else withContext(Dispatchers.IO) { runCatching { tvWash(ctx, art) }.getOrNull() }
    }
    val dark = tv.isDark
    Spacer(
        modifier
            .fillMaxSize()
            .drawWithCache {
                val pal = if (art.isBlank()) ArtworkPalette.Fallback else AudioPlayer.palette
                val wb = wash
                val warm = pal == ArtworkPalette.Fallback
                val w = (size.width / 6f).toInt().coerceAtLeast(2)
                val h = (size.height / 6f).toInt().coerceAtLeast(2)
                val bmp = ImageBitmap(w, h)
                val cv = androidx.compose.ui.graphics.Canvas(bmp)
                CanvasDrawScope().draw(this, layoutDirection, cv, Size(w.toFloat(), h.toFloat())) {
                    val base = tv.bg
                    drawRect(Brush.verticalGradient(listOf(tv.bgTop, base)))
                    if (wb != null) {
                        drawImage(wb, dstSize = IntSize(w, h), filterQuality = FilterQuality.Low)
                        drawRect(base.copy(alpha = if (dark) 0.52f else 0.84f))
                    }
                    val r = maxOf(w, h) * 0.55f
                    fun blob(color: Color, a: Float, cx: Float, cy: Float) {
                        val c = Offset(cx, cy)
                        drawCircle(Brush.radialGradient(listOf(color.copy(a), Color.Transparent), center = c, radius = r), radius = r, center = c)
                    }
                    val k = if (dark) (if (wb != null) 0.7f else 1.25f) else (if (wb != null) 0.35f else 0.65f)
                    if (warm) {
                        blob(Color(0xFFFFA078), 0.13f * k, w * 0.82f, h * 0.12f)
                        blob(Color(0xFF8A3D62), 0.20f * k, w * 0.22f, h * 0.30f)
                        blob(Color(0xFF3B2C5E), 0.22f * k, w * 0.55f, h * 0.98f)
                    } else {
                        blob(pal.vibrant, 0.16f * k, w * 0.82f, h * 0.10f)
                        blob(pal.vibrant2, 0.13f * k, w * 0.25f, h * 0.30f)
                        blob(pal.quadrants.getOrElse(2) { pal.vibrant }, 0.18f * k, w * 0.54f, h * 0.98f)
                    }
                    if (dark) {
                        drawRect(Brush.horizontalGradient(0f to base.copy(0.62f), 0.5f to base.copy(0.12f), 1f to Color.Transparent))
                        drawRect(Brush.verticalGradient(0.4f to Color.Transparent, 1f to base.copy(0.72f)))
                    } else {
                        drawRect(Brush.horizontalGradient(0f to base.copy(0.48f), 0.5f to base.copy(0.16f), 1f to Color.Transparent))
                        drawRect(Brush.verticalGradient(0.4f to Color.Transparent, 1f to base.copy(0.42f)))
                    }
                }
                onDrawBehind {
                    drawImage(bmp, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Low)
                }
            },
    )
}

/** Capa reduzida e desfocada (64×36) para o fundo: as cores da música sem custo por quadro. */
private suspend fun tvWash(ctx: android.content.Context, url: String): ImageBitmap? {
    val loader = coil3.SingletonImageLoader.get(ctx)
    val req = coil3.request.ImageRequest.Builder(ctx).data(url).size(coil3.size.Size(48, 48)).allowHardware(false).build()
    val res = loader.execute(req) as? coil3.request.SuccessResult ?: return null
    val src = res.image.toBitmap()
    val small = android.graphics.Bitmap.createScaledBitmap(src, 8, 8, true)
    val w = 64
    val h = 36
    val big = android.graphics.Bitmap.createScaledBitmap(small, w, h, true)
    val px = IntArray(w * h)
    big.getPixels(px, 0, w, 0, 0, w, h)
    if (small !== src) small.recycle()
    if (big !== small && big !== src) big.recycle()
    repeat(2) { boxBlur(px, w, h, 5) }
    return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
    val tmp = IntArray(px.size)
    fun avg(get: (Int) -> Int): Int {
        var rr = 0; var gg = 0; var bb = 0
        for (k in -r..r) { val p = get(k); rr += (p shr 16) and 255; gg += (p shr 8) and 255; bb += p and 255 }
        val n = 2 * r + 1
        return (0xFF shl 24) or ((rr / n) shl 16) or ((gg / n) shl 8) or (bb / n)
    }
    for (y in 0 until h) for (x in 0 until w) tmp[y * w + x] = avg { k -> px[y * w + (x + k).coerceIn(0, w - 1)] }
    for (y in 0 until h) for (x in 0 until w) px[y * w + x] = avg { k -> tmp[(y + k).coerceIn(0, h - 1) * w + x] }
}

// ------------------------------------------------------------------ trilho lateral

/** Itens do trilho, na ordem em que aparecem (o "Tocando agora" fica antes de Ajustes). */
internal sealed interface RailEntry {
    data class Section(val s: TvSection) : RailEntry
    data object NowPlaying : RailEntry
    data object Pair : RailEntry
}

/** Recolhido: vidro escuro translúcido (o fundo com a cor da capa aparece). Aberto: opaco, por cima do conteúdo. */
internal val RailBg = Color(0xD60E1015)
internal val RailBgOpen = Color(0xFF0E1015)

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
    val width = if (hasFocus) TvDims.railExpanded else TvDims.railCollapsed
    val frac = ((width - TvDims.railCollapsed) / (TvDims.railExpanded - TvDims.railCollapsed)).coerceIn(0f, 1f)
    val user = LibraryStore.userName.trim()
    val first = user.substringBefore(" ")
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val deviceName = remember { ctx.getSharedPreferences("lume_link_tv", android.content.Context.MODE_PRIVATE).getString("device", null).orEmpty() }
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val solid = com.adriano.lumemusic.ui.theme.LocalSolid.current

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
            .clip(RoundedCornerShape(topEnd = 30.dp, bottomEnd = 30.dp))
            .border(
                1.dp,
                if (tv.isDark) Brush.verticalGradient(listOf(Color.White.copy(.16f), Color.White.copy(.03f), acc.b.copy(.10f)))
                else Brush.verticalGradient(listOf(tv.divider, tv.divider)),
                RoundedCornerShape(topEnd = 30.dp, bottomEnd = 30.dp),
            )
            .drawWithCache {
                val baseBg = if (solid) tv.railBgOpen else tv.railBg
                val openBg = if (tv.isDark) Brush.verticalGradient(listOf(lerp(tv.railBgOpen, acc.deep, 0.28f), tv.railBgOpen))
                else Brush.verticalGradient(listOf(tv.railBgOpen, Color(0xFFEAF2FA)))
                val openGlow = Brush.radialGradient(listOf(acc.glow.copy(if (tv.isDark) 0.08f else 0.14f), Color.Transparent), center = Offset.Zero, radius = size.width * 1.2f)
                val edge = if (tv.isDark) Brush.verticalGradient(listOf(Color.White.copy(0.02f), Color.White.copy(0.11f), Color.White.copy(0.02f)))
                else Brush.verticalGradient(listOf(tv.divider, tv.ink.copy(0.14f), tv.divider))
                val edgeW = 1.dp.toPx()
                onDrawBehind {
                    drawRect(baseBg)
                    if (frac > 0.01f) {
                        drawRect(openBg, alpha = frac)
                        drawRect(openGlow, alpha = frac)
                    }
                    drawRect(edge, topLeft = Offset(size.width - edgeW, 0f), size = Size(edgeW, size.height))
                }
            }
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
            androidx.compose.foundation.Image(
                androidx.compose.ui.res.painterResource(com.adriano.lumemusic.R.drawable.lume_mark),
                null, Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
            )
            if (frac > 0.02f) Row(Modifier.graphicsLayer { alpha = frac }.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvText("Lume Music", 21f, FontWeight.ExtraBold, tv.ink, Modifier.weight(1f, fill = false))
                Box(Modifier.clip(RoundedCornerShape(6.dp)).background(tv.primaryBgLight ?: acc.pill).padding(horizontal = 6.dp)) {
                    TvText("TV", 12f, FontWeight.ExtraBold, tv.onPrimary)
                }
            }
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
                    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp).height(1.dp).background(Brush.horizontalGradient(listOf(tv.divider, Color.Transparent))))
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
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val focusBg = tv.primaryBgLight ?: acc.pill
    val focusFg = tv.onPrimary
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .focusRequester(req)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .clip(shape)
            .then(if (focused) Modifier.background(focusBg) else Modifier.tvGlass(shape, 0.05f, 0.10f))
            .padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(acc.pill).background(TopSheen)
                .border(1.5.dp, Color.White.copy(if (focused) 0f else 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            TvText(initial, 19f, FontWeight.ExtraBold, Theme.onPrism, align = TextAlign.Center)
        }
        if (frac > 0.02f) Column(Modifier.weight(1f).graphicsLayer { alpha = frac }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TvText(name, 17f, FontWeight.Bold, if (focused) focusFg else tv.ink, Modifier.fillMaxWidth())
            if (focused) TvText(L("Conectar outro celular"), 13f, FontWeight.SemiBold, focusFg.copy(0.78f), Modifier.fillMaxWidth())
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
    val acc = LocalTvAccent.current
    val tv = LocalTvPalette.current
    val focusBg = tv.primaryBgLight ?: acc.pill
    val fg = when {
        focused -> tv.onPrimary
        selected -> tv.ink
        else -> tv.inkMuted
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(42.dp)
            .focusRequester(req)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .clip(shape)
            .then(
                when {
                    focused -> Modifier.background(focusBg)
                    selected -> Modifier.background(
                        if (tv.isDark) Brush.horizontalGradient(listOf(Color.White.copy(0.09f), Color.White.copy(0.015f)))
                        else Brush.horizontalGradient(listOf(tv.ink.copy(0.10f), tv.ink.copy(0.03f)))
                    )
                    else -> Modifier
                }
            )
            .drawBehind {
                if (selected && !focused) drawRoundRect(
                    tv.primaryBgLight ?: acc.brushV, topLeft = Offset(0f, size.height * 0.24f), size = Size(3.dp.toPx(), size.height * 0.52f),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
            .padding(start = 18.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Icon(sf(icon), null, tint = if (selected && !focused) (tv.accentInkLight ?: acc.glow) else fg, modifier = Modifier.size(24.dp))
        }
        if (frac > 0.02f) TvText(label, 18f, if (selected || focused) FontWeight.SemiBold else FontWeight.Medium, fg, Modifier.weight(1f).graphicsLayer { alpha = frac })
    }
}
