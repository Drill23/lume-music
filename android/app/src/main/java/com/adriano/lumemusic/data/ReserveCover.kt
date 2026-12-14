package com.adriano.lumemusic.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Network
import android.net.Uri
import android.util.Base64
import com.adriano.lumemusic.audio.PlayerArtwork
import com.adriano.lumemusic.engine.DiscNet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File

/** Um JPEG por áudio. A WebView não tem acesso a arquivos e recebe miniaturas na fila. */
internal class ReserveCover private constructor(
    val file: File, val bytes: Long, val web: String, val thumbnail: String
) {
    val local = Uri.fromFile(file).toString()

    companion object {
        const val LIMIT = 256L * 1024
        private const val SOURCE_LIMIT = 6L * 1024 * 1024
        private fun dataUri(bytes: ByteArray) = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        private fun jpeg(bitmap: Bitmap, quality: Int): ByteArray {
            val out = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out))
            return out.toByteArray()
        }

        private fun decode(data: ByteArray, max: Int): Bitmap? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, opts)
            if (minOf(opts.outWidth, opts.outHeight) < 64) return null
            opts.inJustDecodeBounds = false
            while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 2 * max) {
                opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
            }
            return BitmapFactory.decodeByteArray(data, 0, data.size, opts)
        }

        fun load(path: File): ReserveCover? = runCatching {
            require(path.length() in 1L..LIMIT)
            val jpg = path.readBytes()
            require(jpg.size >= 4 && jpg[0] == 0xff.toByte() && jpg[1] == 0xd8.toByte() &&
                jpg[jpg.lastIndex - 1] == 0xff.toByte() && jpg.last() == 0xd9.toByte())
            val source = decode(jpg, 120) ?: return null
            val small = Bitmap.createScaledBitmap(source, 120, 120, true)
            val thumb = jpeg(small, 76)
            if (small !== source) small.recycle()
            source.recycle()
            ReserveCover(path, jpg.size.toLong(), dataUri(jpg), dataUri(thumb))
        }.getOrNull()

        suspend fun fetch(urls: List<String>, path: File, network: Network): ReserveCover? {
            // O socket fica preso ao Wi-Fi mesmo se a conexão padrão mudar.
            val http = DiscNet.client.newBuilder().socketFactory(network.socketFactory).build()
            val tmp = File(path.parentFile, path.name + ".tmp")
            for (url in urls.distinct()) {
                currentCoroutineContext().ensureActive()
                if (!url.startsWith("https://") && !url.startsWith("http://")) continue
                try {
                    val req = Request.Builder().url(url).build()
                    val raw = http.newCall(req).execute().use { response ->
                        val body = response.body ?: return@use null
                        if (response.code != 200 || body.contentLength() > SOURCE_LIMIT ||
                            body.source().request(SOURCE_LIMIT + 1)) return@use null
                        body.bytes()
                    } ?: continue
                    currentCoroutineContext().ensureActive()
                    val src = decode(raw, PlayerArtwork.MAX_SIDE) ?: continue
                    val video = url.contains("ytimg.com") || url.contains("img.youtube.com")
                    if (video && src.width <= 160) { src.recycle(); continue }
                    val square = PlayerArtwork.squareThumb(src, video)
                    if (square !== src) src.recycle()
                    val jpg = try {
                        listOf(88, 72, 50).firstNotNullOfOrNull { q -> jpeg(square, q).takeIf { it.size <= LIMIT } }
                    } finally { square.recycle() }
                    if (jpg == null) continue
                    currentCoroutineContext().ensureActive()
                    tmp.writeBytes(jpg)
                    if (tmp.renameTo(path)) return load(path)
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { /* tenta a próxima fonte, sem invalidar o áudio */ }
                finally { tmp.delete() }
            }
            return null
        }
    }
}

internal fun ReserveFile.coverPath(folder: File) = File(folder, name.substringBeforeLast('.') + ".jpg")
