package com.adriano.lumemusic.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.MusicStyle
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.GlassButton
import kotlinx.coroutines.*
import java.io.File
import java.security.MessageDigest

private val coverRevision = mutableIntStateOf(0)
internal fun artistKey(name: String) = "artist:"+MusicStyle.key(name)
@Composable internal fun cover(key: String, fallback: String): String {
    val ctx = LocalContext.current
    return remember(key, fallback, coverRevision.intValue) {
        ctx.getSharedPreferences("musicCovers",0).getString(key,null) ?: fallback
    }
}

private fun readPhoto(c: Context, uri: Uri, key: String): String {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it,null,opts) }
    require(opts.outWidth > 0 && opts.outHeight > 0)
    while (maxOf(opts.outWidth,opts.outHeight) / opts.inSampleSize > 1024) opts.inSampleSize *= 2
    opts.inJustDecodeBounds = false
    val bitmap = c.contentResolver.openInputStream(uri)!!.use { requireNotNull(BitmapFactory.decodeStream(it,null,opts)) }
    val prefix = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    val dir = File(c.filesDir,"PersonalCovers").apply { mkdirs() }
    val file = File.createTempFile(prefix,".jpg",dir)
    try { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,86,it)) } }
    finally { bitmap.recycle() }
    return Uri.fromFile(file).toString()
}

@Composable internal fun Personalize(key: String, artist: String? = null, tv: Boolean = false, alternatives: List<String> = emptyList()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = cover(key,"")
    fun save(value: String?) {
        context.getSharedPreferences("musicCovers",0).edit().putString(key,value).apply()
        coverRevision.intValue++
        if (current.startsWith("file:") && current != value) {
            Uri.parse(current).path?.let { File(it) }?.takeIf { it.parentFile == File(context.filesDir,"PersonalCovers") }?.delete()
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { save(withContext(Dispatchers.IO) { readPhoto(context,uri,key) }) }
            catch (e: Exception) { if (e is CancellationException) throw e; AppModel.showToast("Não foi possível abrir a foto") }
        }
    }
    fun pick() {
        try { launcher.launch("image/*") }
        catch (_: android.content.ActivityNotFoundException) { AppModel.showToast("Instale um seletor de imagens ou use uma capa da lista") }
    }
    val label = if (artist != null && MusicStyle.blocked(artist)) "Desbloquear artista" else "Bloquear artista"
    fun block() { artist?.let { MusicStyle.toggle(it); if (MusicStyle.blocked(it)) AudioPlayer.refreshArtistBlock() } }
    if (tv) {
        TvButton("Escolher capa",Modifier.fillMaxWidth()) { pick() }
        val choices = alternatives.filter { it.startsWith("https://") }.distinct()
        if (choices.isNotEmpty()) TvButton("Capa da lista",Modifier.fillMaxWidth()) { save(choices[(choices.indexOf(current)+1)%choices.size]) }
        if (current.isNotBlank()) TvButton("Restaurar capa",Modifier.fillMaxWidth()) { save(null) }
        if (artist != null) TvButton(label,Modifier.fillMaxWidth()) { block() }
    } else {
        Column(Modifier.padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                GlassButton("Escolher capa",modifier=Modifier.weight(1f),fontSize=13f) { pick() }
                if (artist != null) GlassButton(label,modifier=Modifier.weight(1f),fontSize=13f) { block() }
            }
            if (current.isNotEmpty()) GlassButton("Restaurar capa original",fontSize=13f) { save(null) }
        }
    }
}
