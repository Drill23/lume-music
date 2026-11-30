package com.adriano.lumemusic.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import com.adriano.lumemusic.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Capa para a tela de bloqueio / central de mídia / notificação (sempre BYTES de um JPEG ≤ 512 px, nunca só a URL, porque o
 * sistema não depende de baixar nada). Ordem: arte resolvida → capa da faixa → miniatura do vídeo (cortada em quadrado) →
 * arte padrão do Lume desenhada aqui (gradiente prisma + disco + título/artista). Nunca fica vazia.
 */
object PlayerArtwork {
    const val MAX_SIDE = 512
    private const val DEFAULT_SIDE = 384

    private val cache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 8
    }
    private val defaults = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 6
    }

    fun videoThumb(videoId: String): String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    /** URLs a tentar, na ordem (sem vazias nem repetidas). */
    fun candidates(track: Track, resolved: String): List<String> {
        val thumb = track.videoId?.takeIf { it.length == 11 }?.let { videoThumb(it) }
        return listOfNotNull(resolved.ifEmpty { null }, track.artworkURL.ifEmpty { null }, thumb).distinct()
    }

    private fun key(track: Track, url: String) = track.id + "|" + url

    /** Imagem já pronta em memória para essa faixa (qualquer candidata) ou null. */
    fun cachedBytes(track: Track, resolved: String): ByteArray? = synchronized(cache) {
        candidates(track, resolved).firstNotNullOfOrNull { cache[key(track, it)] }
    }

    /** Arte padrão (desenhada, cacheada por faixa). Rápida: roda direto na chamada. */
    fun defaultBytes(track: Track): ByteArray = synchronized(defaults) {
        defaults.getOrPut(track.id) { jpeg(drawDefault(track.title, track.artist, DEFAULT_SIDE), 86) }
    }

    /** Carrega a melhor imagem disponível; se nada servir, devolve a arte padrão. Nunca lança nem devolve vazio. */
    suspend fun load(ctx: Context, track: Track, resolved: String): ByteArray {
        cachedBytes(track, resolved)?.let { return it }
        for (url in candidates(track, resolved)) {
            val bytes = try { fetch(ctx, url, cropVideoBars = url.contains("ytimg.com")) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (bytes != null) { synchronized(cache) { cache[key(track, url)] = bytes }; return bytes }
        }
        return defaultBytes(track)
    }

    private suspend fun fetch(ctx: Context, url: String, cropVideoBars: Boolean): ByteArray? {
        val req = ImageRequest.Builder(ctx).data(url).size(Size(MAX_SIDE, MAX_SIDE)).allowHardware(false).build()
        val res = SingletonImageLoader.get(ctx).execute(req) as? SuccessResult ?: return null
        return withContext(Dispatchers.Default) {
            val src = res.image.toBitmap().let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it } ?: return@withContext null
            if (src.width < 8 || src.height < 8) return@withContext null
            val sq = squareThumb(src, cropVideoBars)
            val out = jpeg(sq, 88)
            if (sq !== src) sq.recycle()
            out
        }
    }

    /** Recorte quadrado central, reduzido a no máximo [MAX_SIDE]. Miniatura de vídeo (16:9 dentro de 4:3): tira também as tarjas. */
    fun squareThumb(src: Bitmap, cropVideoBars: Boolean): Bitmap {
        var side = minOf(src.width, src.height)
        if (cropVideoBars && src.width * 3 == src.height * 4) side = (side * 3) / 4   // 480x360 → 270x270 (sem tarjas pretas)
        val left = (src.width - side) / 2
        val top = (src.height - side) / 2
        val target = minOf(side, MAX_SIDE)
        val out = Bitmap.createBitmap(target, target, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        Canvas(out).drawBitmap(src, Rect(left, top, left + side, top + side), Rect(0, 0, target, target), p)
        return out
    }

    private fun jpeg(bmp: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    // ---------------- arte padrão ----------------

    private val PRISM = intArrayOf(0xFFFFB27A.toInt(), 0xFFFF7BA9.toInt(), 0xFFAD8CFF.toInt(), 0xFF7CC8FF.toInt())

    /** Gradiente prisma + disco (sulcos, selo, furo) + título e artista. Também usada pelo widget quando não há capa. */
    fun drawDefault(title: String, artist: String, side: Int): Bitmap {
        val s = side.toFloat()
        val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRect(0f, 0f, s, s, Paint().apply { shader = LinearGradient(0f, 0f, s, s, PRISM, null, Shader.TileMode.CLAMP) })
        c.drawRect(0f, 0f, s, s, Paint().apply { color = Color.argb(70, 10, 8, 22) })   // escurece para dar contraste
        val cx = s / 2; val cy = s * 0.42f; val r = s * 0.30f
        c.drawCircle(cx, cy + s * 0.012f, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 0, 0, 0) })
        c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(255, 18, 17, 24) })
        val groove = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = Color.argb(46, 255, 255, 255) }
        var g = r * 0.96f
        while (g > r * 0.42f) { c.drawCircle(cx, cy, g, groove); g -= r * 0.065f }
        c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx - r * 0.35f, cy - r * 0.45f, r * 1.2f, intArrayOf(Color.argb(60, 255, 255, 255), Color.argb(0, 255, 255, 255)), null, Shader.TileMode.CLAMP)
        })
        val label = r * 0.36f
        c.drawCircle(cx, cy, label, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(cx - label, cy - label, cx + label, cy + label, PRISM, null, Shader.TileMode.CLAMP) })
        c.drawCircle(cx, cy, label * 0.16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(255, 18, 17, 24) })

        val pad = s * 0.08f
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textSize = s * 0.062f; setShadowLayer(s * 0.01f, 0f, 2f, Color.argb(120, 0, 0, 0)) }
        val ap = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 255, 255, 255); typeface = Typeface.DEFAULT; textSize = s * 0.046f; setShadowLayer(s * 0.01f, 0f, 2f, Color.argb(120, 0, 0, 0)) }
        val avail = s - pad * 2
        val tt = TextUtils.ellipsize(title.ifEmpty { "Lume Music" }, tp, avail, TextUtils.TruncateAt.END).toString()
        val at = TextUtils.ellipsize(artist, ap, avail, TextUtils.TruncateAt.END).toString()
        c.drawText(tt, pad, s * 0.86f, tp)
        if (at.isNotEmpty()) c.drawText(at, pad, s * 0.86f + s * 0.07f, ap)
        return bmp
    }
}
