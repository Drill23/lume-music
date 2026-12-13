package com.adriano.lumemusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.WbCloudy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.ChartCountry
import com.adriano.lumemusic.data.MoodCategory
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.ChartList
import com.adriano.lumemusic.engine.ChartPlace
import com.adriano.lumemusic.engine.DiscText
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.DetailHeader
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.Skeleton
import com.adriano.lumemusic.ui.TrackRow
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.hex
import com.adriano.lumemusic.ui.theme.sf

/**
 * Peças do Explorar 6.4 (porta de ExploreView / ChartsKit / ChartsAndGenresViews do iPhone).
 * Todas com nome próprio (Exp*) para não colidir com as peças de outras telas.
 */

/** Margem lateral e espaço entre seções do Início/Explorar (FeedLayout do iPhone). */
internal object ExpLayout {
    val gutter = 18.dp
    val sectionGap = 22.dp
}

// ============================================================ Cabeçalho de seção

/** Título ~21 forte, subtítulo cinza, "Ver tudo" cinza com seta à direita (FeedSectionHeader). */
@Composable
internal fun ExpSectionHeader(title: String, subtitle: String? = null, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ExpLayout.gutter),
        verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Theme.font(21f, FontWeight.Bold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onAction != null) {
            Row(
                Modifier.padding(top = 2.dp).height(32.dp).pressable(0.94f) { Haptics.light(); onAction() },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(actionLabel ?: L("Ver tudo"), style = Theme.font(14f, FontWeight.Medium, Theme.secondary), maxLines = 1)
                Icon(sf("chevron.right"), null, tint = Theme.secondary, modifier = Modifier.size(13.dp))
            }
        }
    }
}

/** Fileira horizontal que rola, com a margem de 18 (FeedRow). */
@Composable
internal fun ExpRow(spacing: Dp = 12.dp, content: LazyListScope.() -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = ExpLayout.gutter, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(spacing), content = content,
    )
}

// ============================================================ Faixa numerada com medalhas

/** Linha de música numerada com as cores de medalha (RankedTrackRow). O número fica fora do TrackRow. */
@Composable
internal fun ExpRankedTrackRow(
    track: Track, rank: Int, queue: List<Track>?,
    source: QueueLogic.QueueSource = QueueLogic.QueueSource.SINGLE,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.padding(start = ExpLayout.gutter).size(width = 26.dp, height = 44.dp)
                .pressable(0.9f) { Haptics.light(); AudioPlayer.playFrom(track, queue, source) },
            contentAlignment = Alignment.Center,
        ) {
            Text("$rank", style = Theme.font(16f, FontWeight.Bold, com.adriano.lumemusic.ui.chartRankColor(rank)), maxLines = 1)
        }
        Box(Modifier.weight(1f).offset(x = (-8).dp)) { TrackRow(track, rank = null, queue = queue, source = source) }
    }
}

/** Lista Top N: carregando / indisponível / pronta (ChartTrackList do iPhone, com medalhas). */
@Composable
internal fun ExpChartTrackList(list: ChartList?, loading: Boolean, limit: Int = 10, retry: () -> Unit) {
    if (list != null && list.songs.isNotEmpty()) {
        Column {
            list.songs.distinctBy { it.id }.take(limit).forEachIndexed { i, t -> ExpRankedTrackRow(t, i + 1, list.songs) }
        }
    } else if (loading) {
        Column(Modifier.padding(horizontal = ExpLayout.gutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(minOf(limit, 10)) { Skeleton(Modifier.fillMaxWidth().height(50.dp)) }
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(sf("wifi.exclamationmark"), null, tint = Theme.tertiary, modifier = Modifier.size(26.dp))
            Text(L("Parada indisponível agora"), style = Theme.font(15f, FontWeight.SemiBold, Theme.text))
            Text(
                L("Tentar de novo"), style = Theme.font(14f, FontWeight.SemiBold, Theme.text),
                modifier = Modifier.height(44.dp).pressable(0.95f) { Haptics.light(); retry() }
                    .glass(RoundedCornerShape(50)).padding(horizontal = 18.dp, vertical = 12.dp),
            )
        }
    }
}

// ============================================================ Seletor de país / Global

/** Chips de país com bandeira (PlaceChipsBar), margem de 18. */
@Composable
internal fun ExpPlaceChipsBar(selected: String, onSelect: (ChartPlace) -> Unit) {
    val places = androidx.compose.runtime.remember(com.adriano.lumemusic.engine.RegionService.current) { ChartPlace.chips() }
    val state = rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(selected) {
        val i = places.indexOfFirst { it.id == selected }
        if (i >= 0) runCatching { state.animateScrollToItem(maxOf(0, i - 1)) }
    }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = ExpLayout.gutter, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(places, key = { it.id }) { p -> com.adriano.lumemusic.ui.PrismChip("${p.flag} ${p.short}", p.id == selected) { onSelect(p) } }
    }
}

// ============================================================ Cartões coloridos

/** Entrada colorida da grade do topo do Explorar (ExploreEntryCard): 64 de altura, canto 20. */
@Composable
internal fun ExpEntryCard(title: String, icon: ImageVector, hexA: Long, hexB: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier.height(64.dp).pressable(0.97f) { Haptics.light(); onClick() }
            .clip(shape)
            .background(Brush.linearGradient(listOf(hex(hexA), hex(hexB)))).background(Brush.verticalGradient(listOf(Color.Black.copy(.12f),Color.Black.copy(.55f))))
            .background(Brush.verticalGradient(0f to Color.Black.copy(.38f), 1f to Color.Transparent))
            .border(0.8.dp, Color.White.copy(0.18f), shape),
    ) {
        Icon(icon, null, tint = Color.White.copy(0.24f), modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).size(46.dp).rotate(12f))
        Row(
            Modifier.align(Alignment.CenterStart).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(17.dp))
            Text(title, style = Theme.font(16f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Cartão de clima / década (MoodCard): 100 de altura, canto 22, ícone grande inclinado. */
@Composable
internal fun ExpMoodCard(mood: MoodCategory, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier.height(100.dp).pressable(0.97f) { Haptics.light(); onClick() }
            .shadow(8.dp, shape, ambientColor = hex(mood.hexB).copy(0.35f), spotColor = hex(mood.hexB).copy(0.35f))
            .clip(shape)
            .background(Brush.linearGradient(listOf(hex(mood.hexA), hex(mood.hexB))))
            .background(Brush.verticalGradient(0f to Color.Black.copy(0.16f), 1f to Color.Black.copy(0.60f)))
            .border(0.8.dp, Color.White.copy(0.18f), shape),
    ) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Icon(sf(mood.icon), null, tint = Color.White.copy(0.28f), modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 4.dp).offset(x = 16.dp, y = 6.dp).size(64.dp).rotate(15f))
        }
        Text(
            L(mood.title), style = Theme.font(17f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
        )
    }
}

/** Cartão de país com bandeira (CountryFlagCard): 112 de altura, canto 22. */
@Composable
internal fun ExpCountryFlagCard(country: ChartCountry, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier.height(112.dp).pressable(0.97f) { Haptics.light(); AppModel.push(LumeRoute.Country(country)) }
            .shadow(8.dp, shape, ambientColor = hex(country.hexB).copy(0.35f), spotColor = hex(country.hexB).copy(0.35f))
            .clip(shape)
            .background(Brush.linearGradient(listOf(hex(country.hexA), hex(country.hexB))))
            .background(Brush.verticalGradient(0f to Color.White.copy(0.20f), 0.5f to Color.Transparent))
            .border(0.8.dp, Color.White.copy(0.22f), shape),
    ) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Text(country.flag, style = Theme.font(54f), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).offset(x = 10.dp, y = (-4).dp).rotate(12f).alpha(0.28f))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(country.flag, style = Theme.font(26f))
            Text(L(country.name), style = Theme.font(15.5f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(L("Top 50"), style = Theme.font(11.5f, FontWeight.SemiBold, Color.White.copy(0.82f)))
        }
    }
}

// ============================================================ Coleções (Climas, Décadas, Países)

/** Marcadores para abrir as coleções pela rota Mood (a tela de Mood detecta o prefixo e mostra a coleção). */
internal const val EXPLORE_COLLECTION_PREFIX = "__explore_"

internal fun exploreCollectionRoute(kind: String, title: String): LumeRoute =
    LumeRoute.Mood(MoodCategory(EXPLORE_COLLECTION_PREFIX + kind, title, "", "music.note", 0x8B5CF6, 0x4338CA))

/** Lançamentos: os dos artistas ouvidos primeiro, depois os do país e do mundo (sem repetir). */
internal fun exploreReleaseItems(): List<AlbumShowcase> {
    val mine = AppModel.artistReleases
    val feed = AppModel.feed ?: return mine
    val regional = feed.brazilReleases + feed.newReleases
    val seen = HashSet<String>()
    val out = mutableListOf<AlbumShowcase>()
    for (a in mine + regional) {
        if (seen.add(DiscText.normalize(a.title) + "|" + DiscText.normalize(a.artist))) out.add(a)
    }
    return out
}

/** ExploreCollectionView do iPhone: título grande, subtítulo e grade de 2 colunas. */
@Composable
internal fun ExploreCollectionScreen(kind: String, bottomInset: Dp) {
    val title = when (kind) { "moods" -> L("Climas"); "decades" -> L("Décadas"); else -> L("Países") }
    val subtitle = when (kind) {
        "moods" -> L("Climas e momentos para cada hora")
        "decades" -> L("Os hits de cada época")
        else -> L("Top 50 de cada país")
    }
    val listState = rememberLazyListState()
    com.adriano.lumemusic.ui.RegisterScrollTop(listState)
    Column(Modifier.fillMaxSize()) {
        DetailHeader(title, listState, 40.dp)
        LazyColumn(
            Modifier.fillMaxSize(), state = listState,
            contentPadding = PaddingValues(top = 8.dp, bottom = bottomInset + 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(horizontal = ExpLayout.gutter).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = Theme.font(34f, FontWeight.Bold, Theme.text))
                    Text(subtitle, style = Theme.font(14f, color = Theme.secondary))
                }
            }
            if (kind == "countries") {
                val countries = ChartPlace.chips().filter { !it.isGlobal }.map { it.chartCountry }
                items(countries.chunked(2)) { pair ->
                    Row(Modifier.padding(horizontal = ExpLayout.gutter), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEach { c -> ExpCountryFlagCard(c, Modifier.weight(1f)) }
                        if (pair.size == 1) Box(Modifier.weight(1f)) {}
                    }
                }
            } else {
                val moods = if (kind == "moods") MoodCategory.activities else MoodCategory.decades
                items(moods.chunked(2)) { pair ->
                    Row(Modifier.padding(horizontal = ExpLayout.gutter), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEach { m -> ExpMoodCard(m, Modifier.weight(1f)) { AppModel.push(LumeRoute.Mood(m)) } }
                        if (pair.size == 1) Box(Modifier.weight(1f)) {}
                    }
                }
            }
        }
    }
}

// ============================================================ Grade de entradas do topo

internal data class ExpEntry(val id: String, val title: String, val icon: ImageVector, val hexA: Long, val hexB: Long, val action: () -> Unit)

@Composable
internal fun ExpEntriesGrid() {
    val items = listOf(
        ExpEntry("genres", L("Gêneros"), sf("square.grid.2x2.fill"), 0xF0588F, 0x9D2A62) { AppModel.push(LumeRoute.GenresHub) },
        ExpEntry("moods", L("Climas"), Icons.Rounded.WbCloudy, 0x8B5CF6, 0x4338CA) { AppModel.push(exploreCollectionRoute("moods", "Climas")) },
        ExpEntry("countries", L("Países"), sf("globe.americas.fill"), 0x0EA5E9, 0x1D4ED8) { AppModel.push(exploreCollectionRoute("countries", "Países")) },
        ExpEntry("decades", L("Décadas"), Icons.Rounded.History, 0xF59E0B, 0xB45309) { AppModel.push(exploreCollectionRoute("decades", "Décadas")) },
        ExpEntry("releases", L("Lançamentos"), sf("sparkles.rectangle.stack.fill"), 0x10B981, 0x047857) {
            val list = exploreReleaseItems()
            if (list.isEmpty()) AppModel.push(LumeRoute.Releases) else AppModel.push(LumeRoute.Albums(L("Lançamentos"), list))
        },
        ExpEntry("radio", L("Rádios"), sf("dot.radiowaves.left.and.right"), 0xF43F5E, 0x9F1239) { AppModel.push(LumeRoute.WorldRadio) },
        ExpEntry("podcasts", L("Podcasts"), sf("mic.fill"), 0xA855F7, 0x6D28D9) { AppModel.push(LumeRoute.Podcasts) },
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = ExpLayout.gutter), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { e -> ExpEntryCard(e.title, e.icon, e.hexA, e.hexB, Modifier.weight(1f), e.action) }
                if (pair.size == 1) Box(Modifier.weight(1f)) {}
            }
        }
    }
}

// ============================================================ Feito para você (Lume DNA) — só o visual

/** Cartão hero do Lume DNA: selo, título, aviso de Mix/Trava e botões. [message] já vem decidido pela lógica. */
@Composable
internal fun ExpDnaHeroCard(title: String, message: String, canPlay: Boolean, onPlay: () -> Unit, onSpin: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        Modifier.padding(horizontal = ExpLayout.gutter).fillMaxWidth()
            .shadow(10.dp, shape, ambientColor = Theme.shadow, spotColor = Theme.shadow)
            .clip(shape).background(Theme.canvasRaised)
            .background(Theme.prismDiagonal, alpha = 0.2f)
            .border(0.8.dp, Theme.text.copy(alpha = 0.08f), shape)
            .padding(18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.height(24.dp).glass(CircleShape).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(sf("sparkles"), null, tint = Theme.text, modifier = Modifier.size(12.dp))
                Text(
                    "LUME DNA · " + L("DESCOBERTA INÉDITA"), maxLines = 1,
                    style = Theme.font(10.5f, FontWeight.Bold, Theme.text, letterSpacing = TextUnit(0.9f, TextUnitType.Sp)),
                )
            }
            Text(title, style = Theme.font(26f, FontWeight.ExtraBold, Theme.text))
            Text(message, style = Theme.font(13.5f, FontWeight.Medium, Theme.secondary))
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f).then(if (canPlay) Modifier else Modifier.alpha(0.5f))) {
                    com.adriano.lumemusic.ui.PrismButton(L("Tocar inéditas"), "play.fill", height = 40.dp, modifier = Modifier.fillMaxWidth()) { if (canPlay) onPlay() }
                }
                com.adriano.lumemusic.ui.GlassButton(L("Girar radar"), "arrow.triangle.2.circlepath", height = 40.dp, modifier = Modifier.weight(1f)) { onSpin() }
            }
        }
    }
}

/** Campo "Outro estilo inédito": cápsula de 40 com lupa, texto e botão de limpar. */
@Composable
internal fun ExpDnaStyleField(draft: String, onDraft: (String) -> Unit, hasActive: Boolean, onSubmit: () -> Unit, onClear: () -> Unit) {
    Row(
        Modifier.padding(horizontal = ExpLayout.gutter).fillMaxWidth().height(40.dp)
            .clip(CircleShape).background(Theme.canvasRaised.copy(alpha = 0.9f))
            .border(0.8.dp, Theme.text.copy(alpha = 0.08f), CircleShape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(sf("magnifyingglass"), null, tint = Theme.accent, modifier = Modifier.size(16.dp))
        androidx.compose.foundation.text.BasicTextField(
            value = draft, onValueChange = onDraft, singleLine = true,
            textStyle = Theme.font(13.5f, FontWeight.Medium, Theme.text),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Theme.accent),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSubmit() }),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (draft.isEmpty()) Text(L("Outro estilo inédito (ex: Reggae Roots, Blues, Lo-Fi…)"), style = Theme.font(13.5f, FontWeight.Medium, Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (draft.isNotEmpty() || hasActive) {
            Box(Modifier.size(32.dp).pressable(0.9f) { onClear() }, contentAlignment = Alignment.Center) {
                Icon(sf("xmark.circle.fill"), null, tint = Theme.secondary, modifier = Modifier.size(18.dp))
            }
        }
    }
}
