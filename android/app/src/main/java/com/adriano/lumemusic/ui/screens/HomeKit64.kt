package com.adriano.lumemusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.PersonalizedMix
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.CatalogExplorerService
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.HomeStore
import com.adriano.lumemusic.ui.OnboardingGenres
import com.adriano.lumemusic.ui.PrismIcon
import com.adriano.lumemusic.ui.TrackArtwork
import com.adriano.lumemusic.ui.TrackRow
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.hex
import com.adriano.lumemusic.ui.theme.sf

/**
 * 6.4 · Peças comuns do Início (porta de FeedLayout / FeedSectionHeader / FeedRow / RankedTrackRow / HomePill /
 * ContinueCard / MomentMixHeroCard do iPhone). Arquivo só da área Início.
 */

object FeedLayout {
    /** Margem lateral das telas Início e Explorar. */
    val gutter = 20.dp
    /** Espaço entre seções. */
    val sectionGap = 26.dp
}

/** Texto de uma linha que encolhe até [minScale] antes de cortar (o minimumScaleFactor do iPhone). */
@Composable
fun FitText(text: String, style: TextStyle, minScale: Float, modifier: Modifier = Modifier) {
    var scale by remember(text, style.fontSize) { mutableFloatStateOf(1f) }
    Text(
        text, style = style.copy(fontSize = style.fontSize * scale), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        modifier = modifier,
        onTextLayout = { if (it.hasVisualOverflow && scale > minScale) scale = maxOf(minScale, scale * 0.93f) },
    )
}

/** Título de seção: ~21 forte, "Ver tudo" cinza à direita. */
@Composable
fun FeedSectionHeader(title: String, subtitle: String? = null, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = FeedLayout.gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(Modifier.width(4.dp).height(23.dp).background(Theme.prismVertical, CircleShape))
                FitText(title, Theme.font(22f, FontWeight.Bold, Theme.text), 0.8f, Modifier.padding(top = 3.dp))
            }
            if (subtitle != null) Text(subtitle, style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onAction != null) {
            Row(
                Modifier.heightIn(min = 34.dp).background(Theme.fill, CircleShape).padding(horizontal=6.dp).pressable(0.94f) { Haptics.light(); onAction() }.padding(start = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(actionLabel ?: L("Ver tudo"), style = Theme.font(14f, FontWeight.Medium, Theme.secondary), maxLines = 1)
                Icon(sf("chevron.right"), null, tint = Theme.secondary, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** Fileira horizontal que rola, com a margem de 18. */
@Composable
fun FeedRow(spacing: Dp = 12.dp, content: LazyListScope.() -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = FeedLayout.gutter, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.Top, content = content,
    )
}

// ---------------- Cores de posição nas paradas ----------------

object ChartRank {
    /** 1º ouro, 2º prata, 3º bronze; o resto em cinza suave. */
    @Composable
    fun color(rank: Int): Color = when (rank) {
        1 -> hex(0xFFC861); 2 -> hex(0xC9CED6); 3 -> hex(0xD9895B); else -> Theme.secondary
    }
}

/** Linha de música numerada com as cores de medalha: o número fica na margem e a faixa vem logo depois (como no iPhone). */
@Composable
fun RankedTrackRow(track: Track, rank: Int, queue: List<Track>? = null) {
    Box(Modifier.fillMaxWidth()) {
        // O TrackRow traz 20 dp de margem própria à esquerda: encosta ele para a direita até a capa ficar em 18 + 26 + 12.
        val shift = 36.dp
        Box(Modifier.layout { m, c ->
            val p = m.measure(c.copy(minWidth = 0, maxWidth = (c.maxWidth - shift.roundToPx()).coerceAtLeast(0)))
            layout(c.maxWidth, p.height) { p.placeRelative(shift.roundToPx(), 0) }
        }) { TrackRow(track, rank = null, queue = queue) }
        Box(
            Modifier.align(Alignment.CenterStart).padding(start = FeedLayout.gutter).size(width = 26.dp, height = 44.dp)
                .pressable(0.9f) { Haptics.light(); AudioPlayer.playFrom(track, queue, com.adriano.lumemusic.audio.QueueLogic.QueueSource.SINGLE) },
            contentAlignment = Alignment.Center,
        ) {
            Text("$rank", style = Theme.font(16f, FontWeight.Bold, ChartRank.color(rank)), maxLines = 1)
        }
    }
}

// ---------------- Pílula de atalho ----------------

@Composable
fun HomePill(title: String, icon: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(Modifier.height(44.dp).pressable(0.95f) { Haptics.selection(); onClick() }, contentAlignment = Alignment.Center) {
        Row(
            Modifier.height(38.dp).clip(shape).background(Theme.fill).border(0.6.dp, Theme.hairline, shape).padding(horizontal = 15.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PrismIcon(icon, 15.dp)
            Text(title, style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text), maxLines = 1, softWrap = false)
        }
    }
}

// ---------------- Continuar ouvindo ----------------

/** Capa limpa, play pequeno sólido no canto, barrinha de progresso quando a música parou no meio. */
@Composable
fun ContinueCard(track: Track, queue: List<Track>, resumeAt: Double? = null, onPlay: (() -> Unit)? = null) {
    val side = 142.dp
    val shape = RoundedCornerShape(14.dp)
    val duration = if (track.duration > 0) track.duration else PlaybackClock.duration
    val fraction: Float? = if (resumeAt != null && duration > 0 && resumeAt > 3 && resumeAt < duration - 2) (resumeAt / duration).toFloat().coerceIn(0f, 1f) else null
    val remaining = if (fraction != null && resumeAt != null) L("{0} restantes", Theme.formatTime(duration - resumeAt)) else null
    Column(
        Modifier.width(side).pressable(0.97f) {
            Haptics.light()
            if (onPlay != null) onPlay() else AudioPlayer.playFrom(track, queue, com.adriano.lumemusic.audio.QueueLogic.QueueSource.SINGLE)
        },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(side).shadow(10.dp, shape, ambientColor = Theme.shadow, spotColor = Theme.shadow).clip(shape).border(0.5.dp, Theme.hairline, shape)) {
            TrackArtwork(track, Modifier.fillMaxSize(), 0.dp)
            if (fraction != null) {
                val barW = side - 8.dp - 54.dp
                Box(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 12.dp).size(barW, 4.dp).clip(CircleShape).background(Color.White.copy(0.35f))) {
                    Box(Modifier.width(barW * fraction).height(4.dp).clip(CircleShape).background(Color.White))
                }
            }
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 8.dp).shadow(6.dp, CircleShape, ambientColor = Color.Black.copy(0.35f), spotColor = Color.Black.copy(0.35f))
                    .size(34.dp).clip(CircleShape).background(Color.White),
                contentAlignment = Alignment.Center,
            ) { Icon(sf("play.fill"), null, tint = hex(0x16131F), modifier = Modifier.size(18.dp)) }
        }
        com.adriano.lumemusic.ui.SwipeSong(track) {
            Column(Modifier.width(side), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(track.title, style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (remaining != null) Text(remaining, style = Theme.font(12.5f, color = Theme.tertiary), maxLines = 1)
            }
        }
    }
}

// ---------------- Feito pra agora (mix da hora) ----------------

/** Cartão grande do mix da hora do dia: degradê da cor do mix, ícone, nome, descrição e play branco. */
@Composable
fun MomentMixHeroCard(kind: MomentMixKind = MomentMixKind.current()) {
    val shape = RoundedCornerShape(22.dp)
    val accent = if (kind.colors.size > 1) kind.colors[1] else kind.colors.first()
    Box(
        Modifier.fillMaxWidth().padding(horizontal = FeedLayout.gutter).height(132.dp)
            .shadow(14.dp, shape, ambientColor = kind.colors.first().copy(0.28f), spotColor = kind.colors.first().copy(0.28f))
            .clip(shape)
            .background(Brush.linearGradient(kind.colors))
            .background(Brush.horizontalGradient(listOf(Color.Black.copy(.59f), Color.Black.copy(.11f))))
            .drawBehind {
                // brilho suave no canto superior direito (o círculo borrado do iPhone)
                val c = Offset(size.width - 56.dp.toPx(), 22.dp.toPx())
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(0.20f), Color.Transparent), center = c, radius = 120.dp.toPx()), radius = 120.dp.toPx(), center = c)
            }
            .border(0.8.dp, Color.White.copy(0.22f), shape)
            .pressable(0.98f) { MomentMixLauncher.launch(kind) },
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp)) {
            Icon(sf(kind.icon), null, tint = Color.White.copy(0.92f), modifier = Modifier.size(26.dp))
            Spacer(Modifier.weight(1f))
            Text(L("Mix {0}", L(kind.titleKey)), style = Theme.font(21f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(L(kind.subtitleKey), style = Theme.font(13.5f, FontWeight.Medium, Color.White.copy(0.78f)), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp, end = 64.dp))
        }
        Box(
            Modifier.align(Alignment.BottomEnd).padding(16.dp)
                .shadow(8.dp, CircleShape, ambientColor = Color.Black.copy(0.25f), spotColor = Color.Black.copy(0.25f))
                .size(48.dp).clip(CircleShape).background(Color.White),
            contentAlignment = Alignment.Center,
        ) { Icon(sf("play.fill"), null, tint = accent.copy(0.95f), modifier = Modifier.size(26.dp)) }
    }
}

// ---------------- Para você / Mixes ----------------

/** Mixes de "Para você": os dos gêneros + os do histórico (só recalcula quando plays/curtidas/seguidos mudam). */
@Composable
fun rememberForYouMixes(limit: Int = 6): List<PersonalizedMix> {
    val store = LibraryStore
    val genreMixes = HomeStore.genreMixes
    return remember(store.playCounts, store.favoriteIds, store.recentIds, store.followedArtists, genreMixes, limit) {
        val fromHistory = CatalogExplorerService.buildPersonalizedMixes(
            store.mostPlayedTracks, store.favoriteTracks, store.recentTracks, store.topListenedArtists, null,
        ).filter { it.id in setOf("mix_norepeat", "mix_daily1", "mix_daily2", "mix_favorites") }
        (genreMixes + fromHistory).take(limit)
    }
}

@Composable
fun forYouSubtitle(): String {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return if (OnboardingGenres.selected(ctx).isEmpty()) L("Com base no que você ouve") else L("Seus gêneros e o que você ouve")
}

/** Todos os mixes (o iPhone empilha uma tela "Mixes"; aqui é uma folha cheia, sem rota nova): os do momento e os seus. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MixesHubSheet(onDismiss: () -> Unit) {
    val personal = rememberForYouMixes(10)
    val now = remember { MomentMixKind.current() }
    val kinds = remember { MomentMixKind.orderedForNow() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Theme.canvas,
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(FeedLayout.sectionGap)) {
            item {
                Column(Modifier.padding(horizontal = FeedLayout.gutter), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(L("Mixes"), style = Theme.font(34f, FontWeight.Bold, Theme.text))
                    Text(L("Trilha certa para cada hora do dia"), style = Theme.font(14f, color = Theme.secondary))
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FeedSectionHeader(L("Mixes do momento"))
                    Column(Modifier.padding(horizontal = FeedLayout.gutter), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        kinds.chunked(2).forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                pair.forEach { k -> Box(Modifier.weight(1f)) { MomentMixCard(k, k == now, width = null) } }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            if (personal.isNotEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FeedSectionHeader(L("Para você"), L("Com base no que você ouve"))
                    FeedRow(14.dp) { items(personal.distinctBy { it.id }, key = { it.id }) { m -> PersonalizedMixCard(m) } }
                }
            }
        }
    }
}
