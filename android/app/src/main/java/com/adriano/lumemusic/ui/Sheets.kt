package com.adriano.lumemusic.ui

import com.adriano.lumemusic.i18n.L
import android.content.Intent
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.DownloadManager
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.SleepTimerOption
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf

@Composable
fun SheetsHost() {
    AppModel.menuTrack?.let { t -> TrackMenuSheet(t, AppModel.menuQueue) { AppModel.menuTrack = null } }
    AppModel.playlistPickerTrack?.let { t -> AddToPlaylistSheet(t) { AppModel.playlistPickerTrack = null } }
    if (AppModel.showQueue) QueueSheet { AppModel.showQueue = false }
    if (AppModel.showSuggestions) SuggestionsSheet { AppModel.showSuggestions = false; AppModel.suggestionsTrack = null }
    if (AppModel.tabletSheet == "sleep") SleepTimerSheet { AppModel.tabletSheet = null }
    if (AppModel.tabletSheet == "styles") StylesSheet { AppModel.tabletSheet = null }
    if (AppModel.showQueueShare) com.adriano.lumemusic.ui.screens.QueueShareSheet(AppModel.queueShareInitialTab) { AppModel.showQueueShare = false }
    AppModel.shareStoryTrack?.let { tr -> com.adriano.lumemusic.ui.screens.ShareStorySheet(tr) { AppModel.shareStoryTrack = null } }
}

@Composable
private fun LumeSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = state,
        containerColor = Theme.canvas, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        contentColor = Theme.text,
    ) {
        Column(Modifier.navigationBarsPadding().imePadding().keyboardDismissing()) { content() }
    }
}

@Composable
private fun SheetHeader(title: String, subtitle: String? = null, trailingLabel: String = L("OK"), onTrailing: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = Theme.font(20f, FontWeight.Bold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.height(38.dp).pressable(0.92f) { Haptics.light(); onTrailing() }
                .glass(RoundedCornerShape(50)).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(trailingLabel, style = Theme.font(14f, FontWeight.Bold, Theme.text))
        }
    }
}

@Composable
private fun SheetCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(22.dp)).background(Theme.canvasRaised)
            .border(0.6.dp, Theme.hairline, RoundedCornerShape(22.dp)),
        content = content,
    )
}

@Composable
private fun SheetDivider() {
    HorizontalDivider(Modifier.padding(start = 52.dp, end = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
}

@Composable
private fun MenuRow(icon: String, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val tint = if (danger) Theme.danger else Theme.accent
    val fg = if (danger) Theme.danger else Theme.text
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).pressable(0.985f) { Haptics.light(); onClick() }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(sf(icon), null, tint = tint, modifier = Modifier.size(21.dp))
        Text(label, style = Theme.font(15.5f, FontWeight.Medium, fg), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

@Composable
fun TrackMenuSheet(track: Track, queue: List<Track>?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val fav = track.id in LibraryStore.favoriteIds
    val downloaded = track.id in LibraryStore.downloadedIds
    LumeSheet(onDismiss) {
        SheetHeader(L("Opções"), onTrailing = onDismiss)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Cartão principal com a faixa + ações principais (idêntico ao iOS)
            SheetCard {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TrackArtwork(track, Modifier.size(50.dp).border(0.5.dp, Theme.hairline, RoundedCornerShape(10.dp)), 10.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(track.title, style = Theme.font(16f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, style = Theme.font(13.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
                MenuRow("text.badge.plus", L("Adicionar a uma playlist")) { onDismiss(); AppModel.playlistPickerTrack = track }
                SheetDivider()
                MenuRow("music.mic", L("Ver artista")) { onDismiss(); AppModel.showPlayer = false; AppModel.openArtist(track.artist) }
                SheetDivider()
                MenuRow("dot.radiowaves.left.and.right", L("Iniciar rádio desta música")) { AudioPlayer.startRadio(track); onDismiss() }
                SheetDivider()
                MenuRow("sparkles", L("Sugestões")) { onDismiss(); AppModel.suggestionsTrack = track; AppModel.showSuggestions = true }
                SheetDivider()
                MenuRow(if (fav) "heart.slash" else "heart", if (fav) L("Remover das curtidas") else L("Curtir")) { LibraryStore.toggleFavorite(track); onDismiss() }
                SheetDivider()
                MenuRow("photo.on.rectangle.angled", L("Cartão Stories 9:16")) { onDismiss(); AppModel.shareStoryTrack = track }
                SheetDivider()
                MenuRow("square.and.arrow.up", L("Compartilhar música")) {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, L("Ouvindo {0} — {1} no Lume Music\nhttps://lume-music-enq.pages.dev/", track.title, track.artist))
                    }
                    runCatching { ctx.startActivity(Intent.createChooser(share, L("Compartilhar música"))) }
                    onDismiss()
                }
            }

            // Fila e download
            SheetCard {
                MenuRow("play.fill", L("Tocar agora")) { AudioPlayer.playFrom(track, queue, AppModel.menuSource); onDismiss() }
                SheetDivider()
                MenuRow("text.line.first.and.arrowtriangle.forward", L("Tocar a seguir")) { AudioPlayer.playNextInQueue(track); onDismiss() }
                SheetDivider()
                MenuRow("text.line.last.and.arrowtriangle.forward", L("Adicionar à fila")) { AudioPlayer.addToQueue(track); AppModel.showToast(L("Adicionada à fila")); onDismiss() }
                SheetDivider()
                when {
                    downloaded -> MenuRow("trash", L("Remover download"), danger = true) { LibraryStore.removeDownload(track.id); onDismiss() }
                    DownloadManager.isDownloading(track.id) -> MenuRow("xmark.circle", L("Cancelar download")) { DownloadManager.cancel(track.id); onDismiss() }
                    else -> MenuRow("arrow.down.circle", L("Baixar para ouvir offline")) { DownloadManager.download(track); onDismiss() }
                }
            }

            // Atalho de estilo do Tocando agora (igual ao iOS)
            SheetCard {
                MenuRow("paintpalette.fill", L("Estilo do Tocando agora")) { onDismiss(); AppModel.tabletSheet = "styles" }
            }
        }
    }
}

@Composable
fun AddToPlaylistSheet(track: Track, onDismiss: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    LumeSheet(onDismiss) {
        val closeKeyboard = rememberKeyboardCloser()
        SheetHeader(L("Adicionar à playlist"), "${track.title} · ${track.artist}", onTrailing = onDismiss)
        SheetCard(Modifier.padding(bottom = 12.dp)) {
            if (creating) {
                fun submitNew() {
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) return
                    closeKeyboard()
                    val pl = LibraryStore.createPlaylist(trimmed, tracks = listOf(track))
                    com.adriano.lumemusic.link.LumeLink.record(track,pl)
                    AppModel.showToast(L("Adicionada a “{0}”", pl.name))
                    onDismiss()
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).height(46.dp).glass(RoundedCornerShape(23.dp)).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                        if (name.isEmpty()) Text(L("Nome da playlist"), style = Theme.font(15f, color = Theme.tertiary))
                        BasicTextField(name, { name = it }, singleLine = true, textStyle = Theme.font(15.5f, color = Theme.text), cursorBrush = SolidColor(Theme.rose),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) submitNew() else closeKeyboard() }),
                            modifier = Modifier.fillMaxWidth())
                    }
                    PrismButton(L("Criar"), modifier = Modifier.width(92.dp).alpha(if (name.isBlank()) 0.45f else 1f), height = 46.dp, fontSize = 14.5f) {
                        submitNew()
                    }
                }
            } else {
                MenuRow("plus", L("Nova playlist")) { creating = true }
            }
        }
        if (LibraryStore.playlists.isEmpty()) {
            EmptyState("music.note.list", L("Nenhuma playlist ainda"), L("Toque em Nova playlist acima para criar a primeira."))
        } else {
            SheetCard(Modifier.padding(bottom = 16.dp)) {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    itemsIndexed(LibraryStore.playlists, key = { _, p -> p.id }) { idx, pl ->
                        if (idx > 0) SheetDivider()
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 62.dp).pressable(0.985f) {
                                if (track.id in pl.trackIds) {
                                    AppModel.showToast(L("Já está em “{0}”", pl.name))
                                } else {
                                    LibraryStore.addTrack(track, pl.id)
                                    AppModel.showToast(L("Adicionada a “{0}”", pl.name))
                                }
                                onDismiss()
                            }.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ArtworkImage(pl.artworkURL, Modifier.size(44.dp).border(0.5.dp, Theme.hairline, RoundedCornerShape(10.dp)), 10.dp, icon = "music.note.list")
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(pl.name, style = Theme.font(15.5f, FontWeight.Medium, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(L("{0} músicas", pl.trackIds.size), style = Theme.font(12.5f, color = Theme.secondary))
                            }
                            if (track.id in pl.trackIds) Icon(sf("checkmark.circle.fill"), null, tint = Theme.ok, modifier = Modifier.size(21.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QueueSheet(onDismiss: () -> Unit) {
    val q = AudioPlayer.queue
    val cur = AudioPlayer.currentIndex
    LumeSheet(onDismiss) {
        SheetHeader(
            L("Fila"),
            if (AudioPlayer.contextTitle.isNotEmpty()) AudioPlayer.contextLabel() else L("{0} músicas", q.size),
            trailingLabel = if (q.size > cur + 1) L("Limpar") else L("OK"),
            onTrailing = {
                if (q.size > cur + 1) AudioPlayer.clearUpcoming() else onDismiss()
            },
        )
        HRow(contentPadding = PaddingValues(horizontal = 16.dp), spacing = 8.dp) {
            item { PrismChip(L("Aleatório"), AudioPlayer.shuffleEnabled, "shuffle") { AudioPlayer.shuffleEnabled = !AudioPlayer.shuffleEnabled } }
            item {
                PrismChip(
                    when (AudioPlayer.repeatMode.raw) { "one" -> L("Repetir 1") else -> L("Repetir") },
                    AudioPlayer.repeatMode.raw != "off",
                    AudioPlayer.repeatMode.let { if (it.raw == "one") "repeat.1" else "repeat" },
                ) { AudioPlayer.repeatMode = AudioPlayer.repeatMode.next }
            }
            item { PrismChip(L("Rádio"), AudioPlayer.autoplayRadio, "infinity") { AudioPlayer.autoplayRadio = !AudioPlayer.autoplayRadio } }
            item {
                PrismChip(L("QR / Jam"), false, "qrcode") {
                    onDismiss()
                    AppModel.queueShareInitialTab = if (q.isEmpty() && AudioPlayer.currentTrack == null) "scan" else "show"
                    AppModel.showQueueShare = true
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SheetCard(Modifier.padding(bottom = 16.dp)) {
            if (q.isEmpty()) {
                EmptyState("list.bullet", L("Fila vazia"), L("Escolha uma música para começar."))
            } else {
                val state = rememberLazyListState()
                var held by remember(q, cur) { mutableStateOf(-1) }
                var drag by remember(q, cur) { mutableStateOf(0f) }
                var destination by remember(q, cur) { mutableStateOf(-1) }
                val moveUp = L("Subir")
                val moveDown = L("Descer")
                val remove = L("Remover da fila")
                LazyColumn(Modifier.heightIn(max = 420.dp), state = state) {
                    itemsIndexed(q, key = { i, t -> "${t.id}#$i" }) { i, t ->
                        val active = i == cur
                        val upcoming = i > cur
                        var swipe by remember(q, cur) { mutableStateOf(0f) }
                        var reveal by remember(q, cur) { mutableStateOf(false) }
                        fun stillHere() = AudioPlayer.currentIndex == cur && AudioPlayer.queue === q && !active
                        fun erase() { if (stillHere()) AudioPlayer.removeFromQueue(i) }
                        val movable = if (active) Modifier else Modifier
                            .semantics {
                                customActions = buildList {
                                    if (upcoming && i > cur + 1) add(CustomAccessibilityAction(moveUp) { AudioPlayer.moveQueue(i,i-1);true })
                                    if (upcoming && i < q.lastIndex) add(CustomAccessibilityAction(moveDown) { AudioPlayer.moveQueue(i,i+1);true })
                                    add(CustomAccessibilityAction(remove) { erase();true })
                                }
                            }
                            .pointerInput(q, cur, i) {
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        if (stillHere() && t.sourceService!="Radio") {
                                            if (swipe>=64.dp.toPx()) AudioPlayer.playNextInQueue(t)
                                            else if (swipe<=-64.dp.toPx()) { onDismiss(); AppModel.playlistPickerTrack=t }
                                        }
                                        swipe = 0f
                                    },
                                    onDragCancel = { swipe = 0f },
                                ) { change, dx ->
                                    change.consume()
                                    swipe = (swipe + dx).coerceIn(-size.width * .6f, size.width * .6f)
                                }
                            }
                        Box(Modifier.fillMaxWidth().height(62.dp).zIndex(if (held == i) 2f else 0f)) {
                            if (swipe != 0f) {
                                Box(Modifier.matchParentSize().background(Theme.accent.copy(.2f)).padding(horizontal = 14.dp),
                                    contentAlignment = if (swipe > 0) Alignment.CenterStart else Alignment.CenterEnd) {
                                    Icon(sf(if(swipe>0) "text.line.first.and.arrowtriangle.forward" else "text.badge.plus"), null, tint=Theme.accent)
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().height(62.dp)
                                    .graphicsLayer {
                                        translationX = swipe
                                        translationY = when {
                                            held == i -> drag
                                            held < 0 -> 0f
                                            i > held && i <= destination -> -size.height
                                            i < held && i >= destination -> size.height
                                            else -> 0f
                                        }
                                    }
                                    .then(movable)
                                    .background(if (held == i) Theme.canvasRaised else if (active) Theme.fill else if (swipe != 0f) Theme.canvas else Color.Transparent, RoundedCornerShape(12.dp))
                                    .padding(start = 14.dp, end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(Modifier.weight(1f).height(60.dp).clickable {
                                    if (reveal) reveal = false else if (held < 0) AudioPlayer.jumpToQueueIndex(i)
                                }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    TrackArtwork(t, Modifier.size(44.dp).border(0.5.dp, Theme.hairline, RoundedCornerShape(8.dp)), 8.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(t.title, style = Theme.font(15f, if (active) FontWeight.SemiBold else FontWeight.Medium, if (active) Theme.accent else Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(t.artist, style = Theme.font(12.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (reveal && !active) {
                                    Box(Modifier.size(44.dp).clickable { erase() }, contentAlignment = Alignment.Center) {
                                        Icon(sf("trash"), remove, tint = Theme.danger)
                                    }
                                }
                                if (upcoming) {
                                    Column(Modifier.size(44.dp).clickable { reveal = !reveal }
                                        .pointerInput(q, cur, i) {
                                            val height = 62.dp.toPx()
                                            fun reset() { held = -1; destination = -1; drag = 0f }
                                            detectDragGestures(
                                                onDragStart = { reveal = false; held = i; destination = i; drag = 0f; Haptics.selection() },
                                                onDragCancel = { reset() },
                                                onDragEnd = {
                                                    val target = destination
                                                    reset()
                                                    if (stillHere() && target > cur && target != i && target in q.indices) AudioPlayer.moveQueue(i, target)
                                                }
                                            ) { change, amount ->
                                                change.consume()
                                                val visible = state.layoutInfo.visibleItemsInfo
                                                val first = maxOf(cur + 1,visible.firstOrNull()?.index ?: i)
                                                val last = visible.lastOrNull()?.index ?: i
                                                if (first <= last) {
                                                    drag = (drag + amount.y).coerceIn((first - i) * height, (last - i) * height)
                                                    destination = (i + (drag / height).roundToInt()).coerceIn(first,last)
                                                }
                                            }
                                        },
                                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp,Alignment.CenterVertically)) {
                                        repeat(3) { Box(Modifier.size(20.dp, 2.dp).background(if (held == i) Theme.accent else Theme.secondary, RoundedCornerShape(1.dp))) }
                                    }
                                } else if (active) {
                                    Icon(sf("waveform"), null, tint = Theme.accent, modifier = Modifier.padding(end = 10.dp).size(20.dp))
                                }
                            }
                        }
                    }
                }
                // a rádio ainda está chegando e não há nada depois da atual
                if (AudioPlayer.radioLoading && q.size <= cur + 1) {
                    SheetDivider()
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = Theme.secondary, strokeWidth = 2.dp)
                        Text(L("Buscando músicas parecidas…"), style = Theme.font(14f, color = Theme.secondary))
                    }
                }
            }
        }
    }
}

@Composable
fun SleepTimerSheet(onDismiss: () -> Unit) {
    LumeSheet(onDismiss) {
        SheetHeader(L("Timer de dormir"), L("Pausa a música automaticamente"), onTrailing = onDismiss)
        SheetCard(Modifier.padding(bottom = 16.dp)) {
            SleepTimerOption.entries.forEachIndexed { idx, o ->
                if (idx > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
                val sel = AudioPlayer.sleepTimerOption == o
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).pressable(0.985f) { Haptics.selection(); AudioPlayer.setSleepTimer(o); onDismiss() }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(L(o.label), style = Theme.font(15.5f, if (sel) FontWeight.SemiBold else FontWeight.Medium, if (sel) Theme.accent else Theme.text), modifier = Modifier.weight(1f))
                    if (sel) Icon(sf("checkmark"), null, tint = Theme.accent, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** Painel de Estilos do Tocando agora: palco, ondas, toca-discos, disco, K7. */
@Composable
fun StylesSheet(onDismiss: () -> Unit) {
    val s = LibraryStore
    @Composable fun <T> StyleRow(title: String, items: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title.uppercase(), style = Theme.font(11.5f, FontWeight.SemiBold, Theme.secondary), modifier = Modifier.padding(start = 20.dp, top = 6.dp))
            androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(items) { _, (label, v) -> PrismChip(L(label), v == selected) { onSelect(v) } }
            }
        }
    }
    LumeSheet(onDismiss) {
        SheetHeader(L("Estilos do Tocando agora"), listOf(L("Capa"), L("Vinil"), L("K7")).joinToString(" · "), onTrailing = onDismiss)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StyleRow(L("Palco"), listOf(com.adriano.lumemusic.data.PlayerSurfaceTab.ARTWORK, com.adriano.lumemusic.data.PlayerSurfaceTab.VINYL, com.adriano.lumemusic.data.PlayerSurfaceTab.CASSETTE).map { it.raw to it }, AppModel.playerStyle) { AppModel.playerStyle = it; AppModel.playerTab = it }
            StyleRow(L("Tela de bloqueio"), com.adriano.lumemusic.data.LockArtStyle.entries.map { it.title to it }, s.lockArtStyle) { s.lockArtStyle = it; AudioPlayer.refreshLockScreenArtwork() }
            StyleRow(L("Acabamento do toca-discos"), com.adriano.lumemusic.data.TurntableFinish.entries.map { it.raw to it }, s.turntableFinish) { s.turntableFinish = it }
            StyleRow(L("Edição do disco"), com.adriano.lumemusic.data.VinylEdition.entries.map { it.raw to it }, s.vinylEdition) { s.vinylEdition = it; AudioPlayer.refreshLockScreenArtwork() }
            StyleRow(L("Estilo da fita K7"), com.adriano.lumemusic.data.CassetteStyle.entries.map { it.raw to it }, s.cassetteStyle) { s.cassetteStyle = it; AudioPlayer.refreshLockScreenArtwork() }
        }
    }
}

// ============================================================ Sugestões (Tocando agora)

/** Duas fileiras: mais do mesmo artista e músicas parecidas (mesmo estilo). Toque toca a fileira como fila; toque longo abre o menu (adicionar à fila etc.). */
@Composable
fun SuggestionsSheet(onDismiss: () -> Unit) {
    val track = AppModel.suggestionsTrack ?: AudioPlayer.currentTrack
    androidx.compose.runtime.LaunchedEffect(track?.id) { if (track != null) SuggestionsModel.ensure(track) }
    val data = SuggestionsModel.dataFor(track)
    LumeSheet(onDismiss) {
        SheetHeader(L("Sugestões"), track?.title, onTrailing = onDismiss)
        when {
            data != null -> Column(
                Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (data.moreFromArtist.isNotEmpty()) SuggestionRow(L("Mais de {0}", data.artistName), data.moreFromArtist, L("Mais de {0}", data.artistName), onDismiss)
                if (data.similar.isNotEmpty()) SuggestionRow(L("Parecidas com {0}", track?.title ?: L("esta música")), data.similar, L("Parecidas com {0}", track?.title ?: data.artistName), onDismiss)
            }
            SuggestionsModel.unavailable(track) -> EmptyState("sparkles", L("Sem sugestões agora"), L("Não encontramos músicas parecidas para esta faixa."))
            else -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(26.dp), color = Theme.rose, strokeWidth = 2.5.dp)
            }
        }
    }
}

@Composable
private fun SuggestionRow(title: String, tracks: List<Track>, context: String, onPlayed: () -> Unit) {
    val list = tracks.distinctBy { it.id }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader(title)
        HRow(spacing = 12.dp) { items(list, key = { it.id }) { t -> SuggestionCard(t, list, context, onPlayed) } }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SuggestionCard(track: Track, queue: List<Track>, context: String, onPlayed: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val width = 128.dp
    Column(
        Modifier.width(width).clip(shape).combinedClickable(
            onClick = { Haptics.light(); AudioPlayer.play(track, queue, context); onPlayed() },
            onLongClick = { Haptics.medium(); AppModel.showTrackMenu(track, queue, com.adriano.lumemusic.audio.QueueLogic.QueueSource.SUGGESTIONS) },
        ),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box {
            TrackArtwork(track, Modifier.size(width).border(0.6.dp, Theme.hairline, shape), 16.dp)
            Box(
                Modifier.align(Alignment.BottomEnd).padding(6.dp).size(30.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color.Black.copy(0.52f))
                    .pressable(0.88f) { AudioPlayer.addToQueue(track); AppModel.showToast(L("Adicionada à fila")) },
                contentAlignment = Alignment.Center,
            ) { Icon(sf("plus"), L("Adicionar à fila"), tint = Color.White, modifier = Modifier.size(16.dp)) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(track.title, style = Theme.font(14f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, style = Theme.font(12.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
