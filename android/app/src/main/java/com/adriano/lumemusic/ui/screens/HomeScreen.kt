package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.AppTab
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.PersonalizedMix
import com.adriano.lumemusic.engine.CatalogExplorerService
import com.adriano.lumemusic.engine.DiscText
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.GlassIconButton
import com.adriano.lumemusic.ui.HRow
import com.adriano.lumemusic.ui.HomeStore
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.LumeWordmark
import com.adriano.lumemusic.ui.OnboardingGenres
import com.adriano.lumemusic.ui.SectionHeader
import com.adriano.lumemusic.ui.Skeleton
import com.adriano.lumemusic.ui.TallTrackCard
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.ui.LumeMark
import java.util.Calendar

fun greeting(): String {
    val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when { h < 5 -> L("Boa madrugada"); h < 12 -> L("Bom dia"); h < 18 -> L("Boa tarde"); else -> L("Boa noite") }
}

/**
 * Início (6.4) — pessoal e com pouca coisa por vez: saudação, atalhos em pílulas, continuar ouvindo, o mix da hora,
 * uma vitrine curta de paradas, novidades dos seus artistas e "Para você". A descoberta completa fica no Explorar.
 */
@Composable
fun HomeScreen(bottomInset: Dp) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var showMixes by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { com.adriano.lumemusic.engine.guarded { HomeStore.start() } }
    Box(Modifier.fillMaxSize()) {
        // brilho de fundo: lavanda → rosa descendo do topo (fixo, como no iPhone)
        Box(
            Modifier.fillMaxWidth().height(440.dp).background(
                Brush.verticalGradient(
                    0f to Theme.lavender.copy(0.26f), 0.35f to Theme.sky.copy(0.10f), 0.72f to Theme.rose.copy(0.02f), 1f to Color.Transparent,
                ),
            ),
        )
        PullToRefreshBox(
            refreshing,
            onRefresh = { scope.launch { refreshing = true; com.adriano.lumemusic.engine.guarded { HomeStore.refresh(); AppModel.refreshArtistReleases() }; refreshing = false } },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(), state = com.adriano.lumemusic.ui.rememberTopLazyListState(),
                contentPadding = PaddingValues(top = 6.dp, bottom = bottomInset + 8.dp), verticalArrangement = Arrangement.spacedBy(FeedLayout.sectionGap),
            ) {
                item { Header() }
                item { Pills(onMixes = { showMixes = true }) }
                if (com.adriano.lumemusic.data.OfflineReserve.enabled) item { ReserveCard() }
                item { ContinueSection() }
                item { NowMix(onMixes = { showMixes = true }) }
                item { ChartsShowcase() }
                item { ArtistReleases() }
                item { ForYou() }
                item { Text(Theme.credit, style = Theme.font(11.5f, color = Theme.tertiary), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
            }
        }
    }
    if (showMixes) MixesHubSheet(onDismiss = { showMixes = false })
}

// ---------------- Cabeçalho ----------------

private fun subline(unseen: Int): String {
    if (unseen == 1) return L("1 lançamento novo pra você")
    if (unseen > 1) return L("{0} lançamentos novos pra você", unseen)
    val loc = com.adriano.lumemusic.i18n.Lang.locale()
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(loc, "EEEEdMMMM")
    val text = java.text.SimpleDateFormat(pattern, loc).format(java.util.Date())
    return text.replaceFirstChar { it.uppercase() }
}

@Composable
private fun Header() {
    val name = LibraryStore.userName.trim()
    val first = name.split(" ").firstOrNull { it.isNotEmpty() }
    val title = if (first != null) "${greeting()}, $first" else greeting()
    val unseen = AppModel.artistReleases.count { it.id !in LibraryStore.seenReleaseIds }
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = FeedLayout.gutter),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(sf("waveform"), null, tint = Theme.accent, modifier = Modifier.size(16.dp))
                Text("Lume Music", style = Theme.font(13f, FontWeight.SemiBold, Theme.accent))
            }
            FitText(title, Theme.font(34f, FontWeight.Bold, Theme.text), 0.7f)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (LibraryStore.offlineMode) {
                    Row(Modifier.height(22.dp).clip(RoundedCornerShape(50)).background(Theme.fillStrong).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(sf("airplane"), null, tint = Theme.accent, modifier = Modifier.size(12.dp))
                        Text(L("Offline"), style = Theme.font(11f, FontWeight.SemiBold, Theme.accent))
                    }
                }
                Text(subline(unseen), style = Theme.font(14.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton("bell", size = 40.dp, badge = AppModel.hasUnseenReleases, desc = L("Novidades dos seus artistas")) { AppModel.push(LumeRoute.Releases) }
            Box {
                Box(
                    Modifier.size(44.dp).pressable(0.9f) { Haptics.light(); menu = true }.semantics { contentDescription = L("Menu do Lume") },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.shadow(8.dp, CircleShape, ambientColor = Theme.lavender.copy(0.30f), spotColor = Theme.lavender.copy(0.30f))) { LumeMark(40.dp) }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(L("Sugestões")) }, leadingIcon = { Icon(sf("sparkles"), null) }, onClick = { menu = false; AppModel.push(LumeRoute.Replay) })
                    DropdownMenuItem(text = { Text(L("Modo Carro")) }, leadingIcon = { Icon(sf("car.fill"), null) }, onClick = { menu = false; AppModel.openCarMode() })
                    DropdownMenuItem(text = { Text(L("Ajustes")) }, leadingIcon = { Icon(sf("gearshape"), null) }, onClick = { menu = false; AppModel.push(LumeRoute.Settings) })
                }
            }
        }
    }
}

// ---------------- Atalhos em pílulas (navegam, não filtram) ----------------

private fun releaseItems(): List<AlbumShowcase> {
    val feed = AppModel.feed ?: return AppModel.artistReleases
    val regional = if (HomeStore.homePlace.id == "br") feed.brazilReleases + feed.newReleases else feed.newReleases + feed.brazilReleases
    val seen = HashSet<String>()
    val out = mutableListOf<AlbumShowcase>()
    for (a in AppModel.artistReleases + regional) {
        val key = DiscText.normalize(a.title) + "|" + DiscText.normalize(a.artist)
        if (seen.add(key)) out.add(a)
    }
    return out
}

@Composable
private fun Pills(onMixes: () -> Unit) {
    val items: List<Triple<String, String, () -> Unit>> = listOf(
        Triple(L("Paradas"), "chart.bar.fill") { AppModel.push(LumeRoute.Country(HomeStore.homePlace.chartCountry)) },
        Triple(L("Rádios"), "dot.radiowaves.left.and.right") { AppModel.push(LumeRoute.WorldRadio) },
        Triple(L("Podcasts"), "mic.fill") { AppModel.push(LumeRoute.Podcasts) },
        Triple(L("Mixes"), "waveform") { onMixes() },
        Triple(L("Gêneros"), "square.grid.2x2.fill") { AppModel.push(LumeRoute.GenresHub) },
        Triple(L("Lançamentos"), "sparkles.rectangle.stack.fill") {
            val list = releaseItems()
            if (list.isEmpty()) AppModel.push(LumeRoute.Releases) else AppModel.push(LumeRoute.Albums(L("Lançamentos"), list))
        },
        Triple(L("Lume Flow"), "infinity") { Haptics.medium(); AppModel.startFlow() },
        Triple(L("Cover Flow"), "square.stack.3d.down.right.fill") { Haptics.medium(); AppModel.showCoverFlow = true },
    )
    LazyRow(contentPadding = PaddingValues(horizontal = FeedLayout.gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(items, key = { it.second }) { (title, icon, click) -> HomePill(title, icon, click) }
    }
}

// ---------------- Continuar ouvindo ----------------

@Composable
private fun ContinueSection() {
    // O 1º cartão é a música da última sessão (tocar nele continua da posição); depois os recentes, sem repetir essa faixa.
    val session = AudioPlayer.currentTrack
    val recent = LibraryStore.recentTracks.filter { session == null || it.id != session.id }.take(if (session != null) 9 else 10)
    if (recent.isEmpty() && session == null) return
    val cards = (listOfNotNull(session) + recent).distinctBy { it.id }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FeedSectionHeader(L("Continuar ouvindo"), actionLabel = L("Ver tudo"), onAction = { AppModel.push(LumeRoute.Tracks(L("Histórico"), LibraryStore.recentTracks)) })
        FeedRow(13.dp) {
            items(cards, key = { it.id }) { t ->
                if (session != null && t.id == session.id)
                    ContinueCard(t, queue = cards, resumeAt = if (AudioPlayer.isPlaying) null else PlaybackClock.currentTime, onPlay = { AudioPlayer.continueSession() })
                else ContinueCard(t, queue = recent)
            }
        }
    }
}

// ---------------- Feito pra agora ----------------

@Composable
private fun NowMix(onMixes: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FeedSectionHeader(L("Feito pra agora"), actionLabel = L("Mixes"), onAction = onMixes)
        MomentMixHeroCard(remember { MomentMixKind.current() })
    }
}

// ---------------- Vitrine de paradas (uma só: os 3 primeiros do país) ----------------

@Composable
private fun ChartsShowcase() {
    val place = HomeStore.homePlace
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FeedSectionHeader(
            if (place.isGlobal) L("Em alta no mundo") else L("Em alta · {0}", L(place.name)),
            actionLabel = L("Top 50"), onAction = { AppModel.select(AppTab.EXPLORE) },
        )
        ChartTrackList(HomeStore.homeList, HomeStore.isLoadingHome || !HomeStore.settled, 3) {
            scope.launch { com.adriano.lumemusic.engine.guarded { HomeStore.refresh() } }
        }
    }
}

// ---------------- Novidades dos seus artistas ----------------

@Composable
private fun ArtistReleases() {
    val items = AppModel.artistReleases
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FeedSectionHeader(L("Novidades dos seus artistas"), L("Lançamentos de quem você ouve"), L("Ver tudo")) {
            AppModel.push(LumeRoute.Albums(L("Novidades dos seus artistas"), items))
        }
        FeedRow(13.dp) { items(items.distinctBy { it.id }.take(16), key = { it.id }) { a -> DatedAlbumTile(a, 142.dp) } }
    }
}

// ---------------- Para você ----------------

@Composable
private fun ForYou() {
    val mixes = rememberForYouMixes(6)
    if (mixes.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FeedSectionHeader(L("Para você"), forYouSubtitle())
        FeedRow(14.dp) { items(mixes.distinctBy { it.id }, key = { it.id }) { m -> PersonalizedMixCard(m) } }
    }
}
