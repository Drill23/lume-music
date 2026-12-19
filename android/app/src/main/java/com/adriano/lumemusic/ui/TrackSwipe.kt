package com.adriano.lumemusic.ui

import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.theme.sf
import com.adriano.lumemusic.ui.screens.TvButton
import com.adriano.lumemusic.ui.screens.rememberInitialFocus
import kotlin.math.abs

private val Track.swipable get()=sourceService!="Radio" && videoId?.startsWith("radio:")!=true

@Composable
fun SwipeSong(track:Track, content:@Composable ()->Unit) {
    if(!track.swipable) { content(); return }
    var x by remember(track.id) { mutableFloatStateOf(0f) }
    val limit=with(androidx.compose.ui.platform.LocalDensity.current){64.dp.toPx()}
    Box(Modifier.clipToBounds().pointerInput(track) {
        detectHorizontalDragGestures(onDragEnd={
            if(x>=limit) AudioPlayer.playNextInQueue(track)
            else if(x<=-limit) AppModel.playlistPickerTrack=track
            x=0f
        },onDragCancel={x=0f}) { change,dx ->
            change.consume()
            x=(x+dx).coerceIn(-limit*1.7f,limit*1.7f)
        }
    }) {
        if(x!=0f) Box(Modifier.matchParentSize(),contentAlignment=if(x>0) Alignment.CenterStart else Alignment.CenterEnd) {
            val width=with(androidx.compose.ui.platform.LocalDensity.current){abs(x).toDp()}
            Box(Modifier.width(width).fillMaxHeight().background((if(x>0) Color(0xff41e2a3) else Color(0xff5ed7ff)).copy(alpha=if(abs(x)>=limit) 1f else .6f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center) {
                Icon(sf(if(x>0) "text.line.first.and.arrowtriangle.forward" else "text.badge.plus"),null,tint=Color.Black)
            }
        }
        Box(Modifier.graphicsLayer { translationX=x }) { content() }
    }
}

private var tvSong by mutableStateOf<Track?>(null)

// Keep directional keys for navigation. Menu or holding Select opens the two commands.
fun Modifier.songRemote(track:Track,onPlay:()->Unit):Modifier = composed {
    if(!track.swipable) return@composed this
    this.onPreviewKeyEvent {
        val e=it.nativeKeyEvent
        when(e.keyCode) {
            KeyEvent.KEYCODE_MENU,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if(e.action==KeyEvent.ACTION_UP && !e.isCanceled) {
                    if(e.keyCode==KeyEvent.KEYCODE_MENU || e.eventTime-e.downTime>=450) tvSong=track else onPlay()
                }
                true
            }
            else -> false
        }
    }
}

@Composable
fun TvSongActions() {
    val pick=AppModel.playlistPickerTrack
    val t=pick ?: tvSong ?: return
    fun close() { tvSong=null; AppModel.playlistPickerTrack=null }
    Dialog(onDismissRequest={close()}) {
        key(pick!=null) {
            val first=rememberInitialFocus()
            Column(Modifier.width(420.dp).background(Color(0xff151a25),RoundedCornerShape(22.dp)).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(t.title,color=Color.White,maxLines=1)
                if (pick==null) {
                    TvButton(L("Tocar a seguir"),focusRequester=first,primary=true) { close(); AudioPlayer.playNextInQueue(t) }
                    TvButton(L("Adicionar a uma playlist")) { AppModel.playlistPickerTrack=t }
                } else {
                    val lists=LibraryStore.playlists
                    if(lists.isEmpty()) Text(L("Nenhuma playlist ainda"),color=Color.White)
                    LazyColumn(Modifier.heightIn(max=240.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        items(lists,key={it.id}) { pl ->
                            TvButton((if(t.id in pl.trackIds) "✓ " else "")+pl.name,focusRequester=if(pl.id==lists.first().id) first else null) {
                                if(t.id !in pl.trackIds) {
                                    LibraryStore.addTrack(t,pl.id)
                                    AppModel.showToast(L("Adicionada a “{0}”",pl.name))
                                } else AppModel.showToast(L("Já está em “{0}”",pl.name))
                                close()
                            }
                        }
                    }
                }
                TvButton(L("Cancelar"),focusRequester=if(pick!=null && LibraryStore.playlists.isEmpty()) first else null) { close() }
            }
        }
    }
}
