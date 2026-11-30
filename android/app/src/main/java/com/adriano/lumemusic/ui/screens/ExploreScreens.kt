package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import com.adriano.lumemusic.ui.Chrome
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.ArtistInfo
import com.adriano.lumemusic.data.ArtworkStore
import com.adriano.lumemusic.data.ChartCountry
import com.adriano.lumemusic.data.DownloadManager
import com.adriano.lumemusic.data.MoodCategory
import com.adriano.lumemusic.data.MusicGenre
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.CatalogExplorerService
import com.adriano.lumemusic.engine.ChartList
import com.adriano.lumemusic.engine.ChartPlace
import com.adriano.lumemusic.engine.ChartsService
import com.adriano.lumemusic.engine.CountryChartBundle
import com.adriano.lumemusic.engine.GenreHubBundle
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.ArtistBubble
import com.adriano.lumemusic.ui.DetailHeader
import com.adriano.lumemusic.ui.EmptyState
import com.adriano.lumemusic.ui.GlassIconButton
import com.adriano.lumemusic.ui.GradientCard
import com.adriano.lumemusic.ui.HRow
import com.adriano.lumemusic.ui.HomeStore
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.PrismChip
import com.adriano.lumemusic.ui.SectionHeader
import com.adriano.lumemusic.ui.Skeleton
import com.adriano.lumemusic.ui.TallTrackCard
import com.adriano.lumemusic.ui.TrackRow
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.hex
import kotlinx.coroutines.launch

/** Botões Tocar / Aleatório de listas de faixas. */
@Composable
fun PlayShuffleRow(tracks: List<Track>, context: String, modifier: Modifier = Modifier.fillMaxWidth(), horizontalPadding: Dp = 20.dp) {
    Row(modifier.padding(horizontal = horizontalPadding), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        com.adriano.lumemusic.ui.PrismButton(L("Tocar"), "play.fill", modifier = Modifier.weight(1f)) {
            if (tracks.isNotEmpty()) { AudioPlayer.shuffleEnabled = false; AudioPlayer.play(tracks.first(), tracks, context) }
        }
        com.adriano.lumemusic.ui.GlassButton(L("Aleatório"), "shuffle", modifier = Modifier.weight(1f)) {
            if (tracks.isNotEmpty()) { AudioPlayer.shuffleEnabled = true; val t = tracks.random(); AudioPlayer.play(t, tracks, context) }
        }
    }
}

@Composable
private fun ExploreSkeleton() {
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { repeat(8) { Skeleton(Modifier.fillMaxWidth().height(56.dp)) } }
}

// ============================================================ Explorar

private enum class ArtistScope(val title: String) { BRAZIL(N("Brasil")), WORLD(N("Mundo")) }
/** Grupos de "Gêneros, Climas & Décadas": "local" = do país da pessoa; "brasil" só aparece para quem não é do Brasil. */
private val browseGroups = listOf("local", "brasil", "intl", "climas", "decadas")

@Composable
private fun browseGroupLabel(g: String): String = when (g) {
    "local" -> L("Do seu país · {0}", regionLabel())
    "brasil" -> L("Brasil")
    "intl" -> L("Internacional")
    "climas" -> L("Climas")
    else -> L("Décadas")
}

/** Nome do país da pessoa no idioma do app ("Mundo" quando não há país). */
@Composable
internal fun regionLabel(): String {
    val cc = com.adriano.lumemusic.engine.RegionService.current
    com.adriano.lumemusic.i18n.Lang.resolved   // recompõe na troca de idioma
    return if (cc == com.adriano.lumemusic.engine.RegionService.WORLD) L("Mundo") else com.adriano.lumemusic.engine.RegionService.countryName(cc)
}

/**
 * Explorar — paradas por país e Global (seletor), cantores mais ouvidos (Brasil/Mundo),
 * gêneros reais, climas, décadas e lançamentos (igual ao ExploreView do iOS).
 */
@Composable
fun ExploreScreen(bottomInset: Dp) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf(HomeStore.place) }
    var list by remember { mutableStateOf<ChartList?>(null) }
    var loadingChart by remember { mutableStateOf(false) }
    var artistScope by remember { mutableStateOf(ArtistScope.BRAZIL) }
    var group by remember { mutableStateOf(browseGroups[0]) }
    var reloadToken by remember { mutableStateOf(0) }
    val feed = AppModel.feed
    val region = com.adriano.lumemusic.engine.RegionService.current
    val regionName = regionLabel()
    // O país mudou (Ajustes › País da música): o seletor volta para o país novo.
    LaunchedEffect(HomeStore.place.id) { place = HomeStore.place }
    val groups = browseGroups.filter { it != "brasil" }   // o grupo "Brasil" não aparece para ninguém: Brasil usa "local"
    if (group !in groups) group = groups[0]

    // Mostra o cache na hora e atualiza em seguida.
    LaunchedEffect(place.id, reloadToken) {
        loadingChart = true
        com.adriano.lumemusic.engine.guarded {
            list = ChartsService.cached(place)
            val fresh = ChartsService.load(place, force = reloadToken > 0)
            if (fresh != null) list = fresh
        }
        loadingChart = false
    }

    PullToRefreshBox(
        refreshing,
        onRefresh = { scope.launch { refreshing = true; com.adriano.lumemusic.engine.guarded { HomeStore.refresh(); AppModel.refreshArtistReleases() }; reloadToken++; refreshing = false } },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), state = com.adriano.lumemusic.ui.rememberTopLazyListState(), contentPadding = PaddingValues(top = 6.dp, bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(30.dp)) {
            // Cabeçalho
            item {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(L("Explorar"), style = Theme.font(34f, FontWeight.Bold, Theme.text))
                    Text(list?.caption ?: L("Paradas do mundo inteiro"), style = Theme.font(14f, color = Theme.secondary))
                }
            }

            // Paradas (país / Global)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SectionHeader(L("Paradas"), L("Top 10 de cada país e do mundo"), L("Top 50"), onAction = { AppModel.push(LumeRoute.Country(place.chartCountry)) })
                    PlaceChipsBar(place.id) { place = it }
                    androidx.compose.runtime.key(place.id) {
                        ChartTrackList(list, loadingChart, 10) { reloadToken++ }
                    }
                    val albums = list?.albums ?: emptyList()
                    if (albums.isNotEmpty()) Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(
                            if (place.isGlobal) L("Álbuns em alta no mundo") else L("Álbuns mais ouvidos · {0}", L(place.name)),
                            actionLabel = L("Ver tudo"), onAction = { AppModel.push(LumeRoute.Albums(L("Álbuns · {0}", L(place.name)), albums)) },
                        )
                        HRow { items(albums.distinctBy { it.id }.take(16), key = { it.id }) { a -> DatedAlbumTile(a) } }
                    }
                }
            }

            if (feed == null) {
                item {
                    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        Skeleton(Modifier.size(width = 200.dp, height = 22.dp), RoundedCornerShape(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Skeleton(Modifier.size(width = 206.dp, height = 276.dp), RoundedCornerShape(26.dp))
                            Skeleton(Modifier.size(width = 206.dp, height = 276.dp), RoundedCornerShape(26.dp))
                        }
                    }
                }
            } else {
                // Música brasileira de verdade (playlist "Top Brasil" do Deezer) — a parada da Apple traz muitos hits gringos.
                val hits = if (region == com.adriano.lumemusic.engine.RegionService.WORLD) emptyList() else feed.brazilianHits ?: emptyList()
                if (hits.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val hitsTitle = if (region == "br") L("Música brasileira") else L("Mais tocadas · {0}", regionName)
                        SectionHeader(hitsTitle, if (region == "br") L("Só o que é nacional e está tocando agora") else L("O que está tocando agora no seu país"), L("Tocar"),
                            onAction = { AudioPlayer.play(hits.first(), hits, hitsTitle) })
                        HRow(spacing = 14.dp) { itemsIndexed(hits.take(15), key = { i, t -> "$i|${t.id}" }) { i, t -> TallTrackCard(t, rank = i + 1, queue = hits) } }
                    }
                }

                // Cantores mais ouvidos (Brasil | Mundo)
                item {
                    val world = feed.globalTopArtists ?: emptyList()
                    val artists: List<ArtistInfo> = if (artistScope == ArtistScope.WORLD && world.isNotEmpty()) world else feed.topArtists
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(L("Cantores mais ouvidos"), style = Theme.font(21f, FontWeight.Bold, Theme.text))
                                Text(if (artistScope == ArtistScope.BRAZIL) (if (region == "br") L("Os mais tocados na parada brasileira") else L("Os mais tocados na parada de {0}", regionName)) else L("Os mais tocados na parada mundial"),
                                    style = Theme.font(13f, color = Theme.secondary))
                            }
                            Row(
                                Modifier.glass(RoundedCornerShape(50)).padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ArtistScope.entries.forEach { sc ->
                                    val on = artistScope == sc
                                    Box(
                                        Modifier.height(34.dp).clip(RoundedCornerShape(50))
                                            .then(if (on) Modifier.background(Theme.prismDiagonal) else Modifier)
                                            .pressable(0.94f) { com.adriano.lumemusic.platform.Haptics.selection(); artistScope = sc }
                                            .padding(horizontal = 13.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(if (sc == ArtistScope.BRAZIL) regionName else L(sc.title), style = Theme.font(12.5f, FontWeight.SemiBold, if (on) Theme.onPrism else Theme.secondary), maxLines = 1)
                                    }
                                }
                            }
                        }
                        HRow(spacing = 16.dp) { items(artists.distinctBy { it.id }.take(20), key = { it.id }) { a -> ArtistBubble(a) { AppModel.openArtist(a.name, a.deezerId, alreadySingle = true) } } }
                    }
                }

                // Em alta no YouTube Music Brasil
                if (feed.trending.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(L("Vídeos musicais em alta"), if (region == "br") L("Vídeos de música em alta no Brasil") else L("Vídeos de música em alta · {0}", regionName), L("Ver tudo"),
                            onAction = { AppModel.push(LumeRoute.Tracks(if (region == "br") L("Vídeos musicais em alta · Brasil") else L("Em alta · {0}", regionName), feed.trending)) })
                        HRow(spacing = 12.dp) { items(feed.trending.distinctBy { it.id }.take(12), key = { it.id }) { t -> TallTrackCard(t, queue = feed.trending, width = 128.dp) } }
                    }
                }

                // Gêneros, Climas e Décadas
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SectionHeader(L("Gêneros, Climas & Décadas"))
                        HRow(spacing = 8.dp) { items(groups) { g -> PrismChip(browseGroupLabel(g), group == g) { group = g } } }
                        val cards: List<Triple<String, Pair<Long, Long>, () -> Unit>> = when (group) {
                            "local" -> com.adriano.lumemusic.data.LocalGenres.forRegion(region, regionName).map { g -> Triple(L(g.title), g.hexA to g.hexB) { AppModel.push(LumeRoute.Genre(g)) } }
                            "brasil" -> MusicGenre.all.filter { it.group == MusicGenre.Group.BRASIL }.map { g -> Triple(L(g.title), g.hexA to g.hexB) { AppModel.push(LumeRoute.Genre(g)) } }
                            "intl" -> MusicGenre.all.filter { it.group == MusicGenre.Group.INTERNACIONAL }.map { g -> Triple(L(g.title), g.hexA to g.hexB) { AppModel.push(LumeRoute.Genre(g)) } }
                            "climas" -> MoodCategory.activities.map { m -> Triple(L(m.title), m.hexA to m.hexB) { AppModel.push(LumeRoute.Mood(m)) } }
                            else -> MoodCategory.decades.map { m -> Triple(L(m.title), m.hexA to m.hexB) { AppModel.push(LumeRoute.Mood(m)) } }
                        }
                        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            cards.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    pair.forEach { (title, cols, click) -> GradientCard(title, null, null, cols.first, cols.second, Modifier.weight(1f).height(100.dp), onClick = click) }
                                    if (pair.size == 1) Column(Modifier.weight(1f)) {}
                                }
                            }
                        }
                    }
                }

                // Lançamentos
                if (AppModel.artistReleases.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(L("Dos seus artistas"), L("Lançamentos de quem você ouve"), L("Ver tudo"), onAction = { AppModel.push(LumeRoute.Releases) })
                        HRow { items(AppModel.artistReleases.distinctBy { it.id }.take(12), key = { it.id }) { a -> DatedAlbumTile(a, showDate = true) } }
                    }
                }
                val week = feed.newReleases.ifEmpty { feed.brazilReleases }
                if (week.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SectionHeader(L("Lançamentos da semana"), actionLabel = L("Ver tudo"), onAction = { AppModel.push(LumeRoute.Albums(L("Lançamentos da semana"), week)) })
                        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            week.take(6).chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    pair.forEach { a -> Box(Modifier.weight(1f)) { BoxWithAlbum(a) } }
                                    if (pair.size == 1) Column(Modifier.weight(1f)) {}
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxWithAlbum(a: com.adriano.lumemusic.data.AlbumShowcase) {
    androidx.compose.foundation.layout.BoxWithConstraints {
        DatedAlbumTile(a, maxWidth, showDate = true)
    }
}

// ============================================================ Parada de País

private enum class CountryScope(val title: String) { SONGS(N("Top 50")), ALBUMS(N("Álbuns")), ARTISTS(N("Artistas")), TRENDING(N("Em Alta")) }

@Composable
fun CountryChartScreen(country: ChartCountry, bottomInset: Dp) {
    var selected by remember { mutableStateOf(country) }
    var bundle by remember { mutableStateOf<CountryChartBundle?>(null) }
    var loading by remember { mutableStateOf(true) }
    var caption by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf(CountryScope.SONGS) }

    // Stale-while-revalidate: mostra o que já existe NA HORA, atualiza as músicas e só então completa artistas/em alta.
    LaunchedEffect(selected.code) {
        val c = selected
        com.adriano.lumemusic.engine.guarded {
            val cached = CatalogExplorerService.cachedCountryChart(c)
            if (cached != null) { bundle = cached; loading = false } else { bundle = null; loading = true }
            val place = ChartPlace.place(c.code)
            if (place != null) ChartsService.cached(place)?.let { caption = it.caption }
            val fast = CatalogExplorerService.countryChartFast(c)
            if (fast != null && fast.topSongs.isNotEmpty()) { bundle = fast; loading = false }
            val full = CatalogExplorerService.countryChart(c)
            if (full.topSongs.isNotEmpty()) bundle = full
            if (place != null) ChartsService.cached(place)?.let { caption = it.caption }
            ArtworkStore.register(full.topArtists)
        }
        loading = false
    }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    com.adriano.lumemusic.ui.RegisterScrollTop(listState)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            // Hero full-bleed até o topo (sem recorte branco sob o botão voltar)
            item {
                Box(Modifier.fillMaxWidth().height(270.dp).background(Brush.linearGradient(listOf(hex(selected.hexA), hex(selected.hexB))))) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(0.24f), Color.Black.copy(0.15f), Color.Black.copy(0.48f)))))
                    Text(selected.flag, style = Theme.font(130f), modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp).alpha(0.25f))
                    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(L(selected.region).uppercase(), style = Theme.font(11f, FontWeight.Bold, Color.White.copy(0.85f), letterSpacing = androidx.compose.ui.unit.TextUnit(1.1f, androidx.compose.ui.unit.TextUnitType.Sp)))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(selected.flag, style = Theme.font(36f))
                            Text(if (selected.code == "world") L("Top 50 Global") else L("Top 50 {0}", L(selected.name)), style = Theme.font(30f, FontWeight.ExtraBold, Color.White), maxLines = 2)
                        }
                        Text(if (selected.code == "world") L("As músicas mais ouvidas no mundo inteiro") else L("As músicas, álbuns e cantores mais ouvidos no país"),
                            style = Theme.font(13.5f, FontWeight.Medium, Color.White.copy(0.86f)))
                        if (caption.isNotEmpty()) Text(caption, style = Theme.font(11.5f, FontWeight.SemiBold, Color.White.copy(0.7f)))
                    }
                }
            }
            item { PlaceChipsBar(selected.code) { selected = it.chartCountry } }
            item { HRow(spacing = 8.dp) { items(CountryScope.entries.toList()) { s -> PrismChip(L(s.title), scope == s) { scope = s } } } }

            val b = bundle
            if (loading && b == null) item { ExploreSkeleton() }
            else if (b == null) item { EmptyState("wifi.exclamationmark", L("Parada indisponível"), L("Não foi possível carregar os rankings deste país agora.")) }
            else when (scope) {
                CountryScope.SONGS -> {
                    item {
                        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.weight(1f)) { PlayShuffleRow(b.topSongs, L("Top 50 {0}", L(b.country.name)), horizontalPadding = 0.dp) }
                            GlassIconButton("arrow.down.circle", size = 48.dp, desc = L("Baixar Top 10")) {
                                val top10 = b.topSongs.take(10)
                                val pending = top10.filter { !com.adriano.lumemusic.data.LibraryStore.isDownloaded(it.id) }
                                if (pending.isEmpty()) AppModel.showToast(L("Top 10 de {0} já está baixado", L(b.country.name)))
                                else {
                                    DownloadManager.downloadBatch(pending)
                                    AppModel.showToast(L("Baixando {0} músicas de {1}", pending.size, L(b.country.name)))
                                }
                            }
                        }
                    }
                    itemsIndexed(b.topSongs, key = { i, t -> "$i|${t.id}" }) { i, t -> TrackRow(t, rank = i + 1, queue = b.topSongs) }
                }
                CountryScope.ALBUMS -> {
                    if (b.topAlbums.isEmpty()) item { EmptyState("square.stack", L("Sem álbuns"), L("Nenhum álbum ranqueado disponível agora.")) }
                    else items(b.topAlbums.chunked(2)) { pair ->
                        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            pair.forEach { a -> Box(Modifier.weight(1f)) { BoxWithAlbum(a) } }
                            if (pair.size == 1) Column(Modifier.weight(1f)) {}
                        }
                    }
                }
                CountryScope.ARTISTS -> {
                    if (b.topArtists.isEmpty()) item { EmptyState("music.mic", L("Sem artistas"), L("Nenhum artista ranqueado disponível agora.")) }
                    else items(b.topArtists.chunked(3)) { trio ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            trio.forEach { a -> Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { ArtistBubble(a, size = 92.dp) { AppModel.openArtist(a.name, a.deezerId, alreadySingle = true) } } }
                            repeat(3 - trio.size) { Box(Modifier.weight(1f)) {} }
                        }
                    }
                }
                CountryScope.TRENDING -> {
                    if (b.trending.isEmpty()) item { EmptyState("play.rectangle", L("Sem vídeos em alta"), L("Não encontramos vídeos em alta para este lugar agora.")) }
                    else {
                        item { PlayShuffleRow(b.trending, L("Em alta · {0}", L(b.country.name))) }
                        itemsIndexed(b.trending, key = { i, t -> "$i|${t.id}" }) { i, t -> TrackRow(t, rank = i + 1, queue = b.trending) }
                    }
                }
            }
        }
        DetailHeader("${selected.flag} ${if (selected.code == "world") L("Top 50 Global") else L("Top 50 · {0}", L(selected.name))}", listState, 180.dp, overlay = true)
    }
}

// ============================================================ Hub de Gênero

@Composable
fun GenreHubScreen(genre: MusicGenre, bottomInset: Dp) {
    var hub by remember { mutableStateOf<GenreHubBundle?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(genre.id) {
        com.adriano.lumemusic.engine.guarded {
            val cached = CatalogExplorerService.cachedGenreHub(genre)
            if (cached != null) { hub = cached; loading = false } else loading = true
            val fresh = CatalogExplorerService.genreHub(genre)
            if (fresh.topSongs.isNotEmpty()) hub = fresh
            hub?.topArtists?.let { ArtworkStore.register(it) }
        }
        loading = false
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    com.adriano.lumemusic.ui.RegisterScrollTop(listState)
    Box(Modifier.fillMaxSize()) {
        val h = hub
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(26.dp)) {
            item {
                Box(Modifier.fillMaxWidth().height(265.dp).background(Brush.linearGradient(listOf(hex(genre.hexA), hex(genre.hexB))))) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(0.24f), Color.Black.copy(0.16f), Color.Black.copy(0.45f)))))
                    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(L(genre.group.raw).uppercase(), style = Theme.font(11f, FontWeight.Bold, Color.White.copy(0.84f), letterSpacing = androidx.compose.ui.unit.TextUnit(1.1f, androidx.compose.ui.unit.TextUnitType.Sp)))
                        Text(L(genre.title), style = Theme.font(34f, FontWeight.ExtraBold, Color.White), maxLines = 2)
                        Text(L(genre.subtitle), style = Theme.font(14f, FontWeight.Medium, Color.White.copy(0.85f)))
                    }
                }
            }
            if (h == null) {
                if (loading) item { ExploreSkeleton() }
            } else {
                if (h.topSongs.isNotEmpty()) item {
                    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) { PlayShuffleRow(h.topSongs, L(genre.title), horizontalPadding = 0.dp) }
                        GlassIconButton("dot.radiowaves.left.and.right", size = 48.dp, desc = L("Rádio do estilo")) { h.topSongs.firstOrNull()?.let { AudioPlayer.startRadio(it) } }
                    }
                }
                if (h.topArtists.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(L("Principais artistas"), actionLabel = L("Ver todos"), onAction = { AppModel.push(LumeRoute.Artists(L("Artistas · {0}", L(genre.title)), h.topArtists)) })
                        HRow(spacing = 16.dp) { items(h.topArtists.distinctBy { it.id }.take(16), key = { it.id }) { a -> ArtistBubble(a) { AppModel.openArtist(a.name, a.deezerId, alreadySingle = true) } } }
                    }
                }
                if (h.topSongs.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(L("Mais tocadas em {0}", L(genre.title)), actionLabel = if (h.topSongs.size > 10) L("Ver tudo") else null,
                            onAction = if (h.topSongs.size > 10) { { AppModel.push(LumeRoute.Tracks(L("Top {0}", L(genre.title)), h.topSongs, QueueLogic.QueueSource.GENRE_CHART)) } } else null)
                        h.topSongs.take(12).forEachIndexed { i, t -> TrackRow(t, rank = i + 1, queue = h.topSongs, source = QueueLogic.QueueSource.GENRE_CHART) }
                    }
                }
                if (h.topAlbums.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(L("Álbuns em destaque"), actionLabel = L("Ver tudo"), onAction = { AppModel.push(LumeRoute.Albums(L("Álbuns · {0}", L(genre.title)), h.topAlbums)) })
                        HRow { items(h.topAlbums.distinctBy { it.id }.take(16), key = { it.id }) { a -> DatedAlbumTile(a, showDate = true) } }
                    }
                }
                if (h.playlists.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(L("Playlists selecionadas"))
                        HRow { items(h.playlists.distinctBy { it.id }, key = { it.id }) { p ->
                            Column(Modifier.size(width = 152.dp, height = 210.dp).pressable(0.97f) { AppModel.push(LumeRoute.RemotePlaylistRoute(p)) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                com.adriano.lumemusic.ui.ArtworkImage(p.artworkURL, Modifier.size(152.dp), 14.dp, icon = "music.note.list")
                                Text(p.title, style = Theme.font(14f, FontWeight.Medium, Theme.text), maxLines = 1)
                                Text(p.subtitle, style = Theme.font(12f, color = Theme.secondary), maxLines = 1)
                            }
                        } }
                    }
                }
            }
        }
        DetailHeader(L(genre.title), listState, 180.dp, overlay = true)
    }
}

// ============================================================ Gêneros (hub)

/** Estilos do Brasil, internacionais, climas e décadas (GenresHubView do iOS). */
@Composable
fun GenresHubScreen(bottomInset: Dp) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    com.adriano.lumemusic.ui.RegisterScrollTop(listState)
    val cc = com.adriano.lumemusic.engine.RegionService.current
    val ccName = regionLabel()
    val local = com.adriano.lumemusic.data.LocalGenres.forRegion(cc, ccName)
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("Gêneros"), listState, 48.dp)
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = 6.dp, bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(28.dp)) {
            item {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(L("Gêneros"), style = Theme.font(34f, FontWeight.Bold, Theme.text))
                    Text(L("Toque num estilo para ver as mais tocadas, artistas e álbuns"), style = Theme.font(14f, color = Theme.secondary))
                }
            }
            fun group(title: String, cards: List<Triple<String, Pair<Long, Long>, () -> Unit>>, subtitles: List<String?>) {
                item(key = title) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title)
                        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            cards.withIndex().toList().chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    pair.forEach { (i, c) -> GradientCard(c.first, subtitles[i], null, c.second.first, c.second.second, Modifier.weight(1f).height(98.dp), onClick = c.third) }
                                    if (pair.size == 1) Column(Modifier.weight(1f)) {}
                                }
                            }
                        }
                    }
                }
            }
            val br = MusicGenre.all.filter { it.group == MusicGenre.Group.BRASIL }
            val intl = MusicGenre.all.filter { it.group == MusicGenre.Group.INTERNACIONAL }
            if (cc != "br") group(L("Do seu país · {0}", ccName), local.map { g -> Triple(L(g.title), g.hexA to g.hexB) { AppModel.push(LumeRoute.Genre(g)) } }, local.map { L(it.subtitle) })
            if (cc == "br") group(L("Estilos do Brasil"), br.map { g -> Triple(L(g.title), g.hexA to g.hexB) { AppModel.push(LumeRoute.Genre(g)) } }, br.map { L(it.subtitle) })
            group(L("Internacionais"), intl.map { g -> Triple(L(g.title), g.hexA to g.hexB) { AppModel.push(LumeRoute.Genre(g)) } }, intl.map { L(it.subtitle) })
            group(L("Climas e momentos"), MoodCategory.activities.map { m -> Triple(L(m.title), m.hexA to m.hexB) { AppModel.push(LumeRoute.Mood(m)) } }, MoodCategory.activities.map { null })
            group(L("Décadas"), MoodCategory.decades.map { m -> Triple(L(m.title), m.hexA to m.hexB) { AppModel.push(LumeRoute.Mood(m)) } }, MoodCategory.decades.map { null })
        }
    }
}

@Composable
fun MoodScreen(mood: MoodCategory, bottomInset: Dp) {
    val tracks by produceState<List<Track>?>(null, mood) { value = com.adriano.lumemusic.engine.safely<List<Track>?>(emptyList()) { MusicEngine.searchSongs(mood.regionalQuery, 30) } }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    com.adriano.lumemusic.ui.RegisterScrollTop(listState)
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L(mood.title), listState, 90.dp)
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { GradientCard(L(mood.title), null, mood.icon, mood.hexA, mood.hexB, Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(110.dp)) {} }
            val t = tracks
            if (t == null) item { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { repeat(8) { Skeleton(Modifier.fillMaxWidth().height(56.dp)) } } }
            else {
                item { PlayShuffleRow(t, L(mood.title)) }
                items(t.distinctBy { it.id }, key = { it.id }) { TrackRow(it, queue = t) }
            }
        }
    }
}
