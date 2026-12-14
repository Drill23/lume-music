package com.adriano.lumemusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.data.OfflineReserve
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.TrackRow
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.hex
import com.adriano.lumemusic.ui.theme.sf

@Composable
private fun ReserveArtwork(size: Dp, ready: Boolean) {
    Box(
        Modifier.size(size).background(
            Brush.linearGradient(listOf(hex(0x446689), hex(0x163755), hex(0x056057))), RoundedCornerShape(size * .24f)
        ), contentAlignment = Alignment.Center
    ) {
        Icon(sf("waveform"), null, Modifier.size(size * .60f), tint = Theme.sky)
        if (ready) Icon(sf("checkmark.circle.fill"), null, Modifier.offset(size * .28f, size * .28f).size(size * .30f), tint = Theme.mint)
    }
}

@Composable
fun ReserveCard() {
    var open by remember { mutableStateOf(false) }
    val ready = OfflineReserve.tracks.isNotEmpty()
    val shape = RoundedCornerShape(21.dp)
    Row(
        Modifier.padding(horizontal = FeedLayout.gutter).fillMaxWidth()
            .pressable { OfflineReserve.refresh(); open = true }
            .background(Theme.canvasRaised, shape).border(1.dp, Theme.mint.copy(alpha = .24f), shape).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        ReserveArtwork(58.dp, ready)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(L("Reserva offline"), style = Theme.font(17f, FontWeight.Bold, Theme.text))
            Text(if (ready) OfflineReserve.summary else OfflineReserve.status, style = Theme.font(14f, FontWeight.Medium, Theme.secondary))
            if (ready && (OfflineReserve.disconnected || com.adriano.lumemusic.data.LibraryStore.offlineMode)) {
                Text(OfflineReserve.status, style = Theme.font(12f, FontWeight.Bold, Theme.accent))
            }
        }
        if (OfflineReserve.preparing) CircularProgressIndicator(Modifier.size(17.dp), color = Theme.accent, strokeWidth = 2.dp)
        Icon(sf("chevron.right"), null, Modifier.size(18.dp), tint = Theme.secondary)
    }
    if (open) ReserveSheet { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReserveSheet(dismiss: () -> Unit) {
    val songs = OfflineReserve.tracks
    fun play(track: Track, list: List<Track>) {
        AudioPlayer.play(track, list, L("Reserva offline"), reserve = true)
        dismiss()
    }
    ModalBottomSheet(
        onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Theme.canvas
    ) {
        LazyColumn(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Theme.mint.copy(.14f), Color.Transparent))),
            contentPadding = PaddingValues(start = FeedLayout.gutter, end = FeedLayout.gutter, top = 12.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { ReserveArtwork(132.dp, songs.isNotEmpty()) }
            item { Text(L("Reserva offline"), style = Theme.font(26f, FontWeight.Bold, Theme.text)) }
            item { Text(OfflineReserve.summary, style = Theme.font(17f, FontWeight.SemiBold, Theme.accent)) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (OfflineReserve.preparing) CircularProgressIndicator(Modifier.size(16.dp), color = Theme.accent, strokeWidth = 2.dp)
                    Text(OfflineReserve.status, style = Theme.font(14f, FontWeight.Medium, Theme.secondary))
                }
            }
            item {
                Text(L("Suas mais ouvidas e as recentes, atualizadas no Wi-Fi. Se precisar de espaço, o sistema pode liberar a reserva."),
                    style = Theme.font(14f, color = Theme.secondary), textAlign = TextAlign.Center)
            }
            if (songs.isNotEmpty()) item {
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { play(songs.first(), songs) }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Theme.accent, contentColor = Theme.canvas)) {
                        Icon(sf("play.fill"), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(L("Tocar"))
                    }
                    Button(onClick = { val mix = songs.shuffled(); play(mix.first(), mix) }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Theme.canvasRaised, contentColor = Theme.accent)) {
                        Icon(sf("shuffle"), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(L("Aleatório"))
                    }
                }
            }
            items(songs, key = { it.id }) { track ->
                TrackRow(track, queue = songs, onPlay = { play(track, songs) }, source = QueueLogic.QueueSource.GENERATED_MIX)
            }
        }
    }
}
