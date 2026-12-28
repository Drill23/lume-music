package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import androidx.compose.foundation.layout.heightIn
import com.adriano.lumemusic.ui.Chrome
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.adriano.lumemusic.ui.KeyboardOkButton
import com.adriano.lumemusic.ui.keyboardDismissing
import com.adriano.lumemusic.ui.rememberKeyboardCloser
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.DownloadManager
import com.adriano.lumemusic.data.DownloadState
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.MusicPlaylist
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.ImportException
import com.adriano.lumemusic.engine.ImportService
import com.adriano.lumemusic.engine.SuggestionService
import com.adriano.lumemusic.ui.AlbumTile
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.ArtistAvatar
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.DetailHeader
import com.adriano.lumemusic.ui.EmptyState
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.GlassButton
import com.adriano.lumemusic.ui.GlassIconButton
import com.adriano.lumemusic.ui.HRow
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.PrismButton
import com.adriano.lumemusic.ui.PrismChip
import com.adriano.lumemusic.ui.SectionHeader
import com.adriano.lumemusic.ui.TrackRow
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.launch
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.adriano.lumemusic.data.ArtistInfo
import com.adriano.lumemusic.ui.ArtistBubble
import com.adriano.lumemusic.ui.TallTrackCard
import com.adriano.lumemusic.ui.theme.hex

private val libFilters = listOf(N("Playlists"), N("Álbuns"), N("Artistas"), N("Baixadas"))
private val libSorts = listOf(N("Recentes"), N("A–Z"), N("Mais faixas"))

private fun countText(n: Int): String = if (n == 1) L("1 música") else L("{0} músicas", n)

@Composable
fun LibraryScreen(bottomInset: Dp) {
    /** null = tudo (tocar de novo na pílula ativa volta para cá). */
    var category by remember { mutableStateOf<String?>(null) }
    var sortMode by remember { mutableStateOf("Recentes") }
    var filterText by remember { mutableStateOf("") }
    var showNew by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var plusMenu by remember { mutableStateOf(false) }
    val store = LibraryStore
    val failed = DownloadManager.failedItems
    val closeKeyboard = rememberKeyboardCloser()
    val q = filterText.trim().lowercase()

    val playlistsFiltered = remember(store.playlists, q, sortMode) {
        var list = store.playlists
        if (q.isNotEmpty()) list = list.filter { it.name.lowercase().contains(q) || it.subtitle.lowercase().contains(q) }
        when (sortMode) {
            "A–Z" -> list.sortedBy { it.name.lowercase() }
            "Mais faixas" -> list.sortedByDescending { it.trackIds.size }
            else -> list
        }
    }
    val albumsFiltered = remember(store.savedAlbums, q) {
        if (q.isEmpty()) store.savedAlbums else store.savedAlbums.filter { it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) }
    }
    val artistsFiltered = remember(store.followedArtists, store.playCounts, store.favoriteIds, q) {
        (store.followedArtists + store.topListenedArtists).distinctBy { it.lowercase() }.filter { q.isEmpty() || it.lowercase().contains(q) }
    }
    val downloadedFiltered = remember(store.downloadedIds, store.tracksById, q) {
        store.downloadedTracks.let { l -> if (q.isEmpty()) l else l.filter { it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) } }
    }

    Box(Modifier.fillMaxSize()) {
        // Fundo da Biblioteca: véu rosa no topo, como no iPhone.
        Box(Modifier.fillMaxWidth().height(360.dp).background(Brush.verticalGradient(listOf(Theme.rose.copy(alpha = 0.12f), Theme.lavender.copy(alpha = 0.05f), Color.Transparent))))
        LazyColumn(Modifier.fillMaxSize(), state = com.adriano.lumemusic.ui.rememberTopLazyListState(), contentPadding = PaddingValues(top = 6.dp, bottom = bottomInset + 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            // Cabeçalho: título + ordenar (vidro) + "+" (prisma, com menu)
            item {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(L("Biblioteca"), style = Theme.font(34f, FontWeight.Bold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Box {
                        GlassIconButton("arrow.up.arrow.down", size = 44.dp, iconSize = 18.dp, desc = L("Ordenar")) { sortMenu = true }
                        DropdownMenu(sortMenu, { sortMenu = false }, containerColor = Theme.canvasRaised) {
                            libSorts.forEach { m ->
                                DropdownMenuItem(
                                    text = { Text(L(m), color = Theme.text) },
                                    trailingIcon = { if (sortMode == m) Icon(sf("checkmark"), null, tint = Theme.text, modifier = Modifier.size(18.dp)) },
                                    onClick = { Haptics.selection(); sortMode = m; sortMenu = false },
                                )
                            }
                        }
                    }
                    Box {
                        Box(
                            Modifier.size(44.dp).pressable(0.9f) { Haptics.light(); plusMenu = true }.semantics { contentDescription = L("Nova playlist") }
                                .clip(CircleShape).background(Theme.prismDiagonal),
                            contentAlignment = Alignment.Center,
                        ) { Icon(sf("plus"), null, tint = Theme.onPrism, modifier = Modifier.size(22.dp)) }
                        DropdownMenu(plusMenu, { plusMenu = false }, containerColor = Theme.canvasRaised) {
                            DropdownMenuItem(
                                text = { Text(L("Nova playlist"), color = Theme.text) },
                                leadingIcon = { Icon(sf("plus"), null, tint = Theme.text, modifier = Modifier.size(18.dp)) },
                                onClick = { plusMenu = false; showNew = true },
                            )
                            DropdownMenuItem(
                                text = { Text(L("Importar playlist"), color = Theme.text) },
                                leadingIcon = { Icon(sf("square.and.arrow.down"), null, tint = Theme.text, modifier = Modifier.size(18.dp)) },
                                onClick = { plusMenu = false; AppModel.push(LumeRoute.ImportHub) },
                            )
                            DropdownMenuItem(
                                text = { Text(L("Receber fila por QR"), color = Theme.text) },
                                leadingIcon = { Icon(sf("qrcode"), null, tint = Theme.text, modifier = Modifier.size(18.dp)) },
                                onClick = { plusMenu = false; AppModel.queueShareInitialTab = "scan"; AppModel.showQueueShare = true },
                            )
                        }
                    }
                }
            }
            // Busca na biblioteca
            item {
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(40.dp).clip(shape).background(Theme.fill).border(0.7.dp, Theme.hairline, shape)
                        .padding(start = 12.dp, end = if (filterText.isEmpty()) 12.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(sf("magnifyingglass"), null, tint = Theme.tertiary, modifier = Modifier.size(17.dp))
                    Box(Modifier.weight(1f)) {
                        if (filterText.isEmpty()) Text(L("Buscar na biblioteca"), style = Theme.font(16f, color = Theme.tertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicTextField(filterText, { filterText = it }, singleLine = true, textStyle = Theme.font(16f, color = Theme.text), cursorBrush = SolidColor(Theme.rose),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { closeKeyboard() }),
                            modifier = Modifier.fillMaxWidth())
                    }
                    if (filterText.isNotEmpty()) Box(Modifier.size(40.dp).pressable(0.85f) { filterText = "" }.semantics { contentDescription = L("Limpar filtro") }, contentAlignment = Alignment.Center) {
                        Icon(sf("xmark.circle.fill"), null, tint = Theme.tertiary, modifier = Modifier.size(18.dp))
                    }
                }
            }
            // Pílulas: Playlists · Álbuns · Artistas · Baixadas (sem "Tudo"; tocar de novo desmarca)
            item { HRow(spacing = 8.dp) { items(libFilters) { f -> PrismChip(L(f), category == f) { category = if (category == f) null else f } } } }
            if (DownloadManager.pendingCount > 0) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).pressable(0.98f) { AppModel.push(LumeRoute.Downloads) }.glass(RoundedCornerShape(20.dp), tint = Theme.sky).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(sf("arrow.down.circle.fill"), null, tint = Theme.sky, modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (DownloadManager.paused) L("Downloads pausados ({0})", DownloadManager.pendingCount)
                            else if (DownloadManager.pendingCount == 1) L("Baixando 1 música") else L("Baixando {0} músicas", DownloadManager.pendingCount),
                            style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text),
                        )
                        LinearProgressIndicator(progress = { DownloadManager.overallProgress.toFloat() }, modifier = Modifier.fillMaxWidth().clip(CircleShape), color = Theme.sky, trackColor = Theme.fill)
                    }
                    Icon(sf("chevron.right"), null, tint = Theme.tertiary, modifier = Modifier.size(15.dp))
                }
            }
            if (failed.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).pressable(0.98f) { DownloadManager.retryAllFailed() }.glass(RoundedCornerShape(20.dp), tint = Theme.danger).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(sf("exclamationmark.triangle.fill"), null, tint = Theme.danger, modifier = Modifier.size(22.dp))
                    Column { Text(L("{0} downloads falharam", failed.size), style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text)); Text(L("Toque para tentar novamente"), style = Theme.font(12.5f, color = Theme.secondary)) }
                }
            }
            // Atalhos 2×2 + Lume Replay (só na visão "tudo", sem texto no filtro)
            if (q.isEmpty() && category == null) {
                item {
                    val favCount = store.favoriteIds.size
                    val dlCount = store.downloadedIds.size
                    val histCount = store.recentIds.size
                    val topCount = store.playCounts.size
                    var dlSub = L("Ouça sem internet")
                    if (dlCount > 0) {
                        dlSub = countText(dlCount)
                        val size = store.offlineStorageFormatted
                        if (size.isNotEmpty()) dlSub += " · $size"
                    }
                    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LibraryShortcutTile("heart.fill", L("Curtidas"), if (favCount > 0) countText(favCount) else L("Toque ♥ para guardar"), hex(0xFF7EB3), Modifier.weight(1f)) {
                                AppModel.push(LumeRoute.Tracks(L("Curtidas"), store.favoriteTracks))
                            }
                            LibraryShortcutTile("arrow.down.circle.fill", L("Baixadas"), dlSub, hex(0x43CDB4), Modifier.weight(1f)) { AppModel.push(LumeRoute.Downloads) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LibraryShortcutTile("clock.fill", L("Histórico"), if (histCount > 0) countText(histCount) else L("O que você ouvir aparece aqui"), hex(0x9C7BFF), Modifier.weight(1f)) {
                                AppModel.push(LumeRoute.Tracks(L("Histórico"), store.recentTracks))
                            }
                            LibraryShortcutTile("chart.bar.fill", L("Mais ouvidas"), if (topCount == 0) L("O que você ouvir aparece aqui") else countText(topCount), hex(0xFF9F6E), Modifier.weight(1f)) {
                                AppModel.push(LumeRoute.Tracks(L("Mais ouvidas"), store.mostPlayedTracks))
                            }
                        }
                    }
                }
                if (com.adriano.lumemusic.data.OfflineReserve.enabled) item { ReserveCard() }
                item {
                    val totalPlays = remember(store.playCounts) { store.playCounts.values.sum() }
                    val totalMinutes = remember(totalPlays, store.totalListeningSeconds) {
                        maxOf(Math.round(store.totalListeningSeconds / 60.0).toInt(), totalPlays * 3)
                    }
                    Box(Modifier.padding(horizontal = 20.dp)) {
                        LibraryReplayBanner(
                            if (totalPlays > 0) (if (totalPlays == 1) L("1 reprodução · {0} min ouvindo", totalMinutes) else L("{0} reproduções · {1} min ouvindo", totalPlays, totalMinutes))
                            else L("Descubra suas mais ouvidas e artistas favoritos"),
                        ) { AppModel.push(LumeRoute.Replay) }
                    }
                }
            }
            // ---- Conteúdo do filtro ----
            if (category == null || category == "Playlists") {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SectionHeader(L("Suas playlists"), subtitle = if (playlistsFiltered.isEmpty()) null else "${playlistsFiltered.size} ${if (playlistsFiltered.size == 1) "playlist" else "playlists"}")
                        if (q.isEmpty()) Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            LibraryActionRow("plus", L("Nova playlist"), L("Crie e organize do seu jeito"), dashed = true) { showNew = true }
                            LibraryActionRow("square.and.arrow.down", L("Importar playlist"), L("Cole o link de outro app")) { AppModel.push(LumeRoute.ImportHub) }
                            LibraryActionRow("qrcode", L("Receber fila por QR"), L("Leia o código de um amigo")) { AppModel.queueShareInitialTab = "scan"; AppModel.showQueueShare = true }
                        }
                        if (playlistsFiltered.isEmpty()) {
                            if (q.isNotEmpty()) EmptyState("music.note.list", L("Nenhuma playlist encontrada"), L("Tente outro termo para filtrar."))
                        } else Column(Modifier.padding(horizontal = 20.dp).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                            playlistsFiltered.distinctBy { it.id }.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    pair.forEach { pl -> PlaylistCard(pl, Modifier.weight(1f)) }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
            if (category == null && q.isEmpty() && store.recentTracks.isNotEmpty()) item {
                val tracks = store.recentTracks.take(12)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeader(L("Tocadas recentemente"), actionLabel = L("Histórico"), onAction = { AppModel.push(LumeRoute.Tracks(L("Histórico"), store.recentTracks)) })
                    HRow(spacing = 12.dp) { items(tracks.distinctBy { it.id }, key = { "rc${it.id}" }) { tr -> TallTrackCard(tr, queue = tracks) } }
                }
            }
            if ((category == null || category == "Álbuns") && albumsFiltered.isNotEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeader(L("Álbuns salvos"), actionLabel = L("Ver tudo"), onAction = { AppModel.push(LumeRoute.Albums(L("Álbuns salvos"), albumsFiltered)) })
                    HRow { items(albumsFiltered.distinctBy { it.id }, key = { it.id }) { a -> AlbumTile(a, 146.dp) { AppModel.push(LumeRoute.Album(a)) } } }
                }
            }
            if (category == "Álbuns" && albumsFiltered.isEmpty()) item { EmptyState("square.stack", L("Nenhum álbum salvo"), L("Abra qualquer álbum e toque em salvar para vê-lo aqui.")) }
            if (category == "Artistas") {
                if (artistsFiltered.isEmpty()) item { EmptyState("music.mic", L("Nenhum artista encontrado"), L("Ouça ou siga artistas para montar sua coleção.")) }
                else item {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                        artistsFiltered.chunked(3).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { name ->
                                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                                        ArtistBubble(ArtistInfo(id = "lib_$name", name = name), 90.dp) { AppModel.openArtist(name, alreadySingle = true) }
                                    }
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
            if (category == "Baixadas") {
                if (downloadedFiltered.isEmpty()) item { EmptyState("arrow.down.circle", L("Nenhuma música baixada"), L("Baixe suas músicas ou playlists favoritas para ouvir sem internet.")) }
                else {
                    item { SectionHeader(L("Baixadas ({0})", downloadedFiltered.size), actionLabel = L("Gerenciar"), onAction = { AppModel.push(LumeRoute.Downloads) }) }
                    items(downloadedFiltered.distinctBy { it.id }.take(500), key = { "dl${it.id}" }) { TrackRow(it, queue = downloadedFiltered) }
                }
            }
        }
    }
    if (showNew) NewPlaylistDialog(onCreated = { AppModel.push(LumeRoute.Playlist(it.id)) }) { showNew = false }
}

@Composable
fun NewPlaylistDialog(onCreated: (MusicPlaylist) -> Unit = {}, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val closeKeyboard = rememberKeyboardCloser()
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Theme.canvasRaised,
        title = { Text(L("Nova playlist"), color = Theme.text) },
        text = {
            Column(Modifier.keyboardDismissing(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(L("Dê um nome para a sua nova playlist."), style = Theme.font(14f, color = Theme.secondary))
                Box(Modifier.fillMaxWidth().height(48.dp).glass(RoundedCornerShape(24.dp)).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                    if (name.isEmpty()) Text(L("Nome"), style = Theme.font(16f, color = Theme.tertiary))
                    BasicTextField(name, { name = it }, singleLine = true, textStyle = Theme.font(16f, color = Theme.text), cursorBrush = SolidColor(Theme.rose),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { closeKeyboard() }),
                        modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { TextButton({ if (name.isNotBlank()) { val pl = LibraryStore.createPlaylist(name.trim()); onDismiss(); onCreated(pl) } }) { Text(L("Criar"), color = Theme.accent) } },
        dismissButton = { TextButton(onDismiss) { Text(L("Cancelar"), color = Theme.secondary) } },
    )
}

@Composable
fun PlaylistScreen(id: String, bottomInset: Dp) {
    val pl = LibraryStore.playlists.firstOrNull { it.id == id }
    var confirm by remember { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    com.adriano.lumemusic.ui.RegisterScrollTop(listState)
    Column(Modifier.fillMaxSize()) {
        DetailHeader(pl?.name ?: L("Playlist"), listState, 230.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if(pl!=null) GlassIconButton("square.and.arrow.up", size=42.dp, desc=L("Compartilhar playlist")) { PlaylistDialogs.share(pl.id) }
                GlassIconButton("trash", size = 42.dp, desc = L("Excluir")) { confirm = true }
            }
        }
        if (pl == null) { EmptyState("music.note.list", L("Playlist não encontrada"), ""); return@Column }
        val tracks = LibraryStore.tracks(pl)
        val scope = rememberCoroutineScope()
        var recPool by remember(pl.id) { mutableStateOf<List<Track>>(emptyList()) }
        var recVisible by remember(pl.id) { mutableStateOf<List<Track>>(emptyList()) }
        var recDismissed by remember(pl.id) { mutableStateOf<Set<String>>(emptySet()) }
        var recLoading by remember(pl.id) { mutableStateOf(false) }
        var recSeedOffset by remember(pl.id) { mutableIntStateOf(0) }
        var recRefreshNonce by remember(pl.id) { mutableIntStateOf(0) }

        suspend fun loadRecs(replaceVisible: Boolean) {
            recLoading = true
            try {
                val fallback = (LibraryStore.favoriteTracks + LibraryStore.recentTracks).take(10)
                var items = SuggestionService.playlistRecommendations(
                    tracks = tracks,
                    playlistName = pl.name,
                    fallbackSeeds = fallback,
                    excluding = recDismissed,
                    seedOffset = recSeedOffset,
                )
                if (items.size < 4 && recDismissed.isNotEmpty()) {
                    recDismissed = emptySet()
                    items = SuggestionService.playlistRecommendations(
                        tracks = tracks,
                        playlistName = pl.name,
                        fallbackSeeds = fallback,
                        excluding = emptySet(),
                        seedOffset = recSeedOffset,
                    )
                }
                val existingIds = tracks.map { it.id }.toHashSet()
                val filtered = items.filter { it.id !in existingIds }
                if (replaceVisible || recVisible.isEmpty()) {
                    recVisible = filtered.take(8)
                    recPool = filtered.drop(8)
                } else {
                    val visIds = recVisible.map { it.id }.toHashSet()
                    val extra = filtered.filter { it.id !in visIds }
                    val need = (8 - recVisible.size).coerceAtLeast(0)
                    if (need > 0) {
                        recVisible = recVisible + extra.take(need)
                        recPool = extra.drop(need)
                    } else {
                        recPool = extra
                    }
                }
            } finally {
                recLoading = false
            }
        }

        val recTriggerKey = "${pl.id}|${if (tracks.isEmpty()) "empty:${pl.name}" else "tracks"}|$recRefreshNonce"
        LaunchedEffect(recTriggerKey) {
            loadRecs(replaceVisible = true)
        }

        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val coverShape = RoundedCornerShape(24.dp)
                    ArtworkImage(cover("playlist:"+pl.id, pl.artworkURL), Modifier.size(200.dp).shadow(18.dp, coverShape, ambientColor = Theme.shadow, spotColor = Theme.shadow).border(0.6.dp, Theme.hairline, coverShape), 24.dp, icon = "music.note.list")
                    Personalize("playlist:"+pl.id)
                    Text(pl.name, style = Theme.font(24f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp))
                    Text(L("{0} músicas · {1}", tracks.size, if (pl.sourceBadge == "Lume") L("Lume") else L("Importada")), style = Theme.font(13.5f, color = Theme.secondary))
                }
            }
            item {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) { PlayShuffleRow(tracks, pl.name, horizontalPadding = 0.dp) }
                    GlassIconButton("arrow.down.circle", size = 48.dp, desc = L("Baixar tudo")) {
                        val pending = tracks.filter { !LibraryStore.isDownloaded(it.id) }
                        if (pending.isEmpty()) AppModel.showToast(L("Todas as músicas já estão baixadas"))
                        else { DownloadManager.downloadBatch(pending); AppModel.showToast(L("Baixando {0} músicas", pending.size)) }
                    }
                }
            }
            if (tracks.isEmpty()) item { EmptyState("music.note", L("Playlist vazia"), L("Adicione músicas pelo menu ••• ou pelas recomendações abaixo.")) }
            items(tracks.distinctBy { it.id }, key = { "pl${it.id}" }) { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TrackRow(t, queue = tracks, source = QueueLogic.QueueSource.USER_PLAYLIST) }
                    Box(Modifier.padding(end = 6.dp).size(width = 38.dp, height = Chrome.minTouch).pressable(0.85f) { LibraryStore.removeTrack(t.id, pl.id) }, contentAlignment = Alignment.Center) {
                        Icon(sf("minus.circle.fill"), L("Remover da playlist"), tint = Theme.tertiary, modifier = Modifier.size(20.dp))
                    }
                }
            }

            // Bloco "Recomendações — Com base no que está nesta playlist" (estilo Spotify)
            item(key = "rec_header") {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = Theme.hairline)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(L("Recomendações"), style = Theme.font(20f, FontWeight.Bold, Theme.text))
                            Text(
                                if (tracks.isEmpty()) L("Com base no título da playlist") else L("Com base no que está nesta playlist"),
                                style = Theme.font(13f, color = Theme.secondary),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(Theme.fill)
                                .border(1.dp, Theme.hairline, CircleShape)
                                .pressable(0.95f) {
                                    if (!recLoading) {
                                        Haptics.light()
                                        recDismissed = recDismissed + recVisible.mapNotNull { SuggestionService.normTrackKey(it).ifEmpty { null } }
                                        recSeedOffset += 1
                                        recRefreshNonce += 1
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (recLoading) {
                                CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp, color = Theme.text)
                            } else {
                                Icon(sf("arrow.clockwise"), null, tint = Theme.text, modifier = Modifier.size(13.dp))
                            }
                            Text(L("Atualizar"), style = Theme.font(12.5f, FontWeight.SemiBold, Theme.text))
                        }
                    }
                }
            }
            if (recLoading && recVisible.isEmpty()) {
                item(key = "rec_loading") {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Theme.accent)
                        Spacer(Modifier.width(10.dp))
                        Text(L("Buscando recomendações…"), style = Theme.font(13.5f, color = Theme.secondary))
                    }
                }
            }
            items(recVisible, key = { "rec_${it.id}" }) { tr ->
                val active = AudioPlayer.currentTrack?.id == tr.id
                val albumClean = tr.album.trim()
                val sub = if (albumClean.isNotEmpty() && !albumClean.equals(tr.title, ignoreCase = true)) "${tr.artist} · $albumClean" else tr.artist
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .pressable(0.98f) {
                                Haptics.light()
                                AudioPlayer.play(tr, recVisible, L("Recomendações"))
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(48.dp)) {
                            com.adriano.lumemusic.ui.TrackArtwork(tr, Modifier.fillMaxSize(), 8.dp)
                            if (active) {
                                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(0.38f)), contentAlignment = Alignment.Center) {
                                    Icon(sf("waveform"), null, tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(tr.title, style = Theme.font(15.5f, FontWeight.Medium, if (active) Theme.accent else Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(sub, style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(Theme.fill)
                            .border(1.dp, Theme.hairline, CircleShape)
                            .pressable(0.93f) {
                                Haptics.light()
                                LibraryStore.addTrack(tr, pl.id)
                                SuggestionService.normTrackKey(tr).takeIf { it.isNotEmpty() }?.let { recDismissed = recDismissed + it }
                                AppModel.showToast(L("Adicionada à playlist"))
                                val nextList = recVisible.filter { it.id != tr.id }.toMutableList()
                                val currentIds = (tracks.map { it.id } + nextList.map { it.id } + tr.id).toHashSet()
                                val nextCand = recPool.firstOrNull { it.id !in currentIds }
                                if (nextCand != null) {
                                    recPool = recPool.filter { it.id != nextCand.id }
                                    nextList.add(nextCand)
                                }
                                recVisible = nextList
                                if (recPool.size < 3 && !recLoading) {
                                    recSeedOffset += 1
                                    scope.launch { loadRecs(replaceVisible = false) }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(L("Adicionar"), style = Theme.font(13f, FontWeight.SemiBold, Theme.text))
                    }
                }
            }
        }
    }
    if (confirm && pl != null) AlertDialog(
        onDismissRequest = { confirm = false }, containerColor = Theme.canvasRaised, title = { Text(L("Excluir playlist?"), color = Theme.text) },
        text = { Text(L("“{0}” será removida. As músicas continuam na biblioteca.", pl.name), color = Theme.secondary) },
        confirmButton = { TextButton({ LibraryStore.deletePlaylist(pl.id); confirm = false; AppModel.pop() }) { Text(L("Excluir"), color = Theme.danger) } },
        dismissButton = { TextButton({ confirm = false }) { Text(L("Cancelar"), color = Theme.secondary) } },
    )
}

@Composable
fun DownloadsScreen(bottomInset: Dp) {
    val dl = LibraryStore.downloadedTracks
    val states = DownloadManager.statesById
    val active = states.filter { it.value.isActive }
    var confirmClearAll by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("Central de Downloads"))
        LazyColumn(Modifier.fillMaxSize(), state = com.adriano.lumemusic.ui.rememberTopLazyListState(), contentPadding = PaddingValues(bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).glass(RoundedCornerShape(22.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(L("Armazenamento offline"), style = Theme.font(13f, color = Theme.secondary))
                    Text(LibraryStore.offlineStorageFormatted, style = Theme.font(28f, FontWeight.Bold, Theme.text))
                    Text(L("{0} músicas baixadas · {1} na fila", dl.size, DownloadManager.pendingCount), style = Theme.font(13.5f, color = Theme.secondary))
                    if (DownloadManager.pendingCount > 0) {
                        LinearProgressIndicator(progress = { DownloadManager.overallProgress.toFloat() }, modifier = Modifier.fillMaxWidth().clip(CircleShape), color = Theme.rose, trackColor = Theme.fill)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassButton(if (DownloadManager.paused) L("Retomar") else L("Pausar"), if (DownloadManager.paused) "play.fill" else "pause.fill", height = 46.dp, fontSize = 14.5f, modifier = Modifier.weight(1f)) { DownloadManager.togglePauseAll() }
                            GlassButton(L("Cancelar tudo"), "xmark.circle", height = 46.dp, fontSize = 14.5f, modifier = Modifier.weight(1f)) { DownloadManager.cancelAll() }
                        }
                    }
                }
            }
            if (active.isNotEmpty()) {
                item { SectionHeader(L("Em andamento")) }
                items(active.keys.toList(), key = { "act$it" }) { id ->
                    val t = LibraryStore.tracksById[id] ?: return@items
                    val st = states[id]
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        com.adriano.lumemusic.ui.TrackArtwork(t, Modifier.size(46.dp), 8.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(t.title, style = Theme.font(15f, color = Theme.text), maxLines = 1)
                            LinearProgressIndicator(progress = { (st?.fraction ?: 0.0).toFloat() }, modifier = Modifier.fillMaxWidth().clip(CircleShape), color = Theme.rose, trackColor = Theme.fill)
                            Text(
                                when (st) {
                                    is DownloadState.Queued -> L("Na fila")
                                    is DownloadState.Resolving -> L("Preparando…")
                                    is DownloadState.Downloading -> L("Baixando {0}%", (st.progress * 100).toInt())
                                    else -> L("Baixando…")
                                },
                                style = Theme.font(12f, color = Theme.secondary),
                            )
                        }
                        Box(Modifier.size(Chrome.minTouch).pressable(0.85f) { DownloadManager.cancel(id) }, contentAlignment = Alignment.Center) { Icon(sf("xmark.circle.fill"), L("Cancelar"), tint = Theme.tertiary) }
                    }
                }
            }
            val failed = DownloadManager.failedItems
            if (failed.isNotEmpty()) {
                item { SectionHeader(L("Falharam"), actionLabel = L("Tentar todas"), onAction = { DownloadManager.retryAllFailed() }) }
                items(failed.distinctBy { it.first.id }, key = { "f${it.first.id}" }) { (t, reason) ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) { Text(t.title, style = Theme.font(15f, color = Theme.text), maxLines = 1); Text(L(reason), style = Theme.font(12.5f, color = Theme.danger)) }
                        Box(Modifier.size(Chrome.minTouch).pressable(0.85f) { DownloadManager.retry(t.id) }, contentAlignment = Alignment.Center) { Icon(sf("arrow.clockwise"), L("Tentar de novo"), tint = Theme.accent) }
                    }
                }
            }
            item { SectionHeader(L("Baixadas ({0})", dl.size)) }
            if (dl.isEmpty()) item { EmptyState("arrow.down.circle", L("Nenhuma música baixada"), L("Use ••• › Baixar em qualquer música.")) }
            items(dl.distinctBy { it.id }, key = { "d${it.id}" }) { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TrackRow(t, queue = dl) }
                    Text(LibraryStore.fileSizeFormatted(t.id), style = Theme.font(12f, color = Theme.tertiary), modifier = Modifier.padding(end = 20.dp))
                }
            }
            if (dl.isNotEmpty()) item { Box(Modifier.padding(horizontal = 20.dp)) { GlassButton(L("Apagar todos os downloads"), "trash") { confirmClearAll = true } } }
        }
    }
    if (confirmClearAll) AlertDialog(
        onDismissRequest = { confirmClearAll = false },
        containerColor = Theme.canvasRaised,
        title = { Text(L("Apagar todos os downloads?"), color = Theme.text) },
        text = { Text(L("Todas as {0} músicas salvas offline serão removidas deste aparelho. Suas playlists e curtidas continuam intactas.", dl.size), color = Theme.secondary) },
        confirmButton = {
            TextButton({
                LibraryStore.removeAllDownloads()
                confirmClearAll = false
                AppModel.showToast(L("Downloads apagados"))
            }) { Text(L("Apagar"), color = Theme.danger) }
        },
        dismissButton = { TextButton({ confirmClearAll = false }) { Text(L("Cancelar"), color = Theme.secondary) } },
    )
}

@Composable
fun ReplayScreen(bottomInset: Dp) {
    val s = LibraryStore.replaySummary
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("Lume Replay"))
        LazyColumn(Modifier.fillMaxSize(), state = com.adriano.lumemusic.ui.rememberTopLazyListState(), contentPadding = PaddingValues(bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).clip(RoundedCornerShape(28.dp)).background(Theme.prismDiagonal).padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(L("Seu resumo"), style = Theme.font(14f, FontWeight.SemiBold, Theme.onPrism.copy(0.7f)))
                    Text(L("{0} min", s.totalMinutes), style = Theme.rounded(48f, FontWeight.Bold, Theme.onPrism))
                    Text(L("ouvidos em {0} reproduções", s.totalPlays), style = Theme.font(15f, color = Theme.onPrism.copy(0.8f)))
                    Row(horizontalArrangement = Arrangement.spacedBy(22.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Column { Text("${s.uniqueTracks}", style = Theme.rounded(24f, FontWeight.Bold, Theme.onPrism)); Text(L("músicas"), style = Theme.font(12f, color = Theme.onPrism.copy(0.7f))) }
                        Column { Text("${s.uniqueArtists}", style = Theme.rounded(24f, FontWeight.Bold, Theme.onPrism)); Text(L("artistas"), style = Theme.font(12f, color = Theme.onPrism.copy(0.7f))) }
                    }
                }
            }
            if (s.topTracks.isEmpty()) item { EmptyState("sparkles", L("Ainda sem histórico"), L("Ouça algumas músicas e volte aqui para ver o seu resumo.")) }
            else {
                item { SectionHeader(L("Suas músicas favoritas")) }
                items(s.topTracks.size) { i -> val (t, n) = s.topTracks[i]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { TrackRow(t, rank = i + 1, queue = s.topTracks.map { it.first }) }
                        Text("$n×", style = Theme.font(13f, FontWeight.SemiBold, Theme.secondary), modifier = Modifier.padding(end = 20.dp))
                    }
                }
                item { SectionHeader(L("Seus artistas")) }
                items(s.topArtists.size) { i -> val (name, n) = s.topArtists[i]
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).pressable(0.98f) { AppModel.openArtist(name, alreadySingle = true) }.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("${i + 1}", style = Theme.font(14.5f, FontWeight.Bold, Theme.secondary), modifier = Modifier.width(26.dp))
                        ArtistAvatar(name, 46.dp); Text(name, style = Theme.font(16f, color = Theme.text), maxLines = 1, modifier = Modifier.weight(1f)); Text("$n×", style = Theme.font(13f, color = Theme.secondary))
                    }
                }
            }
        }
    }
}

@Composable
fun ImportScreen(bottomInset: Dp) {
    val coordinator = remember { ImportCoordinator() }
    val scope = rememberCoroutineScope()
    val closeKeyboard = rememberKeyboardCloser()
    var showList by remember { mutableStateOf(false) }
    var rawListName by remember { mutableStateOf("") }
    var rawListText by remember { mutableStateOf("") }
    var textFocused by remember { mutableStateOf(false) }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    com.adriano.lumemusic.ui.RegisterScrollTop(listState)
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("Importar músicas"), listState, 48.dp)
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = 6.dp, bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(L("Importar músicas"), style = Theme.font(32f, FontWeight.Bold, Theme.text))
                    Text(L("Traga suas playlists e músicas de outros serviços para a Lume."), style = Theme.font(15f, color = Theme.secondary))
                }
            }
            item {
                Box(Modifier.padding(horizontal = 20.dp)) {
                    ImportHubPanel(coordinator)
                }
            }
            if (coordinator.phase is ImportPhase.Idle) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp).glass(RoundedCornerShape(24.dp)).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 44.dp).pressable(0.98f) { com.adriano.lumemusic.platform.Haptics.light(); showList = !showList },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(Theme.prismDiagonal),
                                contentAlignment = Alignment.Center,
                            ) { Icon(sf("text.badge.plus"), null, tint = Theme.onPrism, modifier = Modifier.size(20.dp)) }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(L("Lista de texto"), style = Theme.font(17f, FontWeight.SemiBold, Theme.text))
                                Text(L("Uma música por linha, no formato Artista - Música."), style = Theme.font(13.5f, color = Theme.secondary))
                            }
                            Icon(sf(if (showList) "chevron.up" else "chevron.down"), null, tint = Theme.tertiary, modifier = Modifier.size(18.dp))
                        }
                        if (showList) {
                            Box(Modifier.fillMaxWidth().height(48.dp).glass(RoundedCornerShape(24.dp)).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                                if (rawListName.isEmpty()) Text(L("Nome da playlist"), style = Theme.font(15f, color = Theme.tertiary))
                                BasicTextField(
                                    rawListName, { rawListName = it }, singleLine = true,
                                    textStyle = Theme.font(15f, color = Theme.text), cursorBrush = SolidColor(Theme.rose),
                                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Box(Modifier.fillMaxWidth().height(140.dp).glass(RoundedCornerShape(18.dp)).padding(12.dp)) {
                                if (rawListText.isEmpty()) Text(L("Uma música por linha:\nArtista - Música\nOutro Artista - Outra Música"), style = Theme.font(13.5f, color = Theme.tertiary))
                                BasicTextField(
                                    rawListText, { rawListText = it },
                                    textStyle = Theme.font(14.5f, color = Theme.text), cursorBrush = SolidColor(Theme.rose),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                                    modifier = Modifier.fillMaxSize().onFocusChanged { textFocused = it.isFocused },
                                )
                                if (textFocused) KeyboardOkButton(Modifier.align(Alignment.BottomEnd))
                            }
                            GlassButton(L("Criar playlist da lista"), "music.note.list", height = 48.dp) {
                                closeKeyboard()
                                val t = rawListText.trim()
                                val n = rawListName.trim()
                                if (t.isNotEmpty()) {
                                    scope.launch {
                                        coordinator.run(L("Lista")) {
                                            val res = ImportService.importFromText(t, n)
                                            if (res.tracks.isEmpty()) throw ImportException(L("Cole pelo menos uma música na lista."))
                                            listOf(res)
                                        }
                                        rawListText = ""; rawListName = ""; showList = false
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
