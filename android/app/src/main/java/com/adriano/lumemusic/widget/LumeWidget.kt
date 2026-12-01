package com.adriano.lumemusic.widget

import com.adriano.lumemusic.i18n.L
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import com.adriano.lumemusic.MainActivity
import com.adriano.lumemusic.R
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.ArtworkStore
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.ui.stage.LockArtRender
import com.adriano.lumemusic.ui.theme.ArtworkColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Widget 4x1: capa pequena, título, artista e anterior / tocar-pausar / próxima. */
class LumeWidget4x1 : LumeWidgetBase()

/** Widget 4x2: capa grande com os mesmos controles. */
class LumeWidget4x2 : LumeWidgetBase()

/** "Lume · Vinil": o disco (capa no selo) com os controles; 2x2, redimensionável até 4x2. */
class LumeWidgetVinyl : LumeWidgetBase()

/** "Lume · K7": a fita cassete com a capa na etiqueta e os controles (4x2). */
class LumeWidgetTape : LumeWidgetBase()

/** Recebe as atualizações do sistema e os toques nos botões (PendingIntent → AudioPlayer, o mesmo caminho do app). */
abstract class LumeWidgetBase : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) = LumeWidget.requestUpdate(context)
    override fun onEnabled(context: Context) = LumeWidget.requestUpdate(context)
    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) = LumeWidget.requestUpdate(context)

    override fun onReceive(context: Context, intent: Intent) {
        when (val a = intent.action) {
            LumeWidget.ACTION_PREV, LumeWidget.ACTION_TOGGLE, LumeWidget.ACTION_NEXT -> LumeWidget.command(context, a)
            else -> super.onReceive(context, intent)
        }
    }
}

object LumeWidget {
    const val ACTION_PREV = "com.adriano.lumemusic.widget.PREV"
    const val ACTION_TOGGLE = "com.adriano.lumemusic.widget.TOGGLE"
    const val ACTION_NEXT = "com.adriano.lumemusic.widget.NEXT"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + com.adriano.lumemusic.engine.LumeCoroutineHandler)
    private var job: Job? = null

    private enum class Kind { COVER, VINYL, TAPE }
    private class Spec(val cls: Class<*>, val kind: Kind, val layout: Int, val wideLayout: Int = layout)

    /** Todas as classes de widget: um único requestUpdate atualiza todas. */
    private val specs = listOf(
        Spec(LumeWidget4x1::class.java, Kind.COVER, R.layout.widget_4x1),
        Spec(LumeWidget4x2::class.java, Kind.COVER, R.layout.widget_4x2),
        Spec(LumeWidgetVinyl::class.java, Kind.VINYL, R.layout.widget_vinyl_compact, R.layout.widget_vinyl_wide),
        Spec(LumeWidgetTape::class.java, Kind.TAPE, R.layout.widget_tape),
    )

    private class State(val title: String, val artist: String, val playing: Boolean, val coverUrl: String, val key: String)

    /**
     * Imagens prontas (limite de memória do RemoteViews: cada bitmap ≤ 600 px ARGB_8888 ≈ 1,4 MB; aqui 512 px).
     * Guardamos só a última de cada tipo; nada é mantido no ar além disso.
     */
    private class Assets(val url: String) {
        @Volatile var cover: Bitmap? = null      // 256 px, cantos arredondados (widgets de capa)
        @Volatile var vinyl: Bitmap? = null; @Volatile var vinylKey = ""
        @Volatile var tape: Bitmap? = null; @Volatile var tapeKey = ""
        @Volatile var bg1 = DEFAULT_BG1; @Volatile var bg2 = DEFAULT_BG2
    }
    @Volatile private var assets = Assets("")

    private const val DEFAULT_BG1 = 0xFF2A2540.toInt()
    private const val DEFAULT_BG2 = 0xFF4B3F7A.toInt()
    private const val WIDE_MIN_DP = 200

    /** Música atual; sem nenhuma tocando nesta sessão, a última tocada. */
    private fun state(): State {
        val cur = AudioPlayer.currentTrack
        val t = cur ?: LibraryStore.recentTracks.firstOrNull()
            ?: return State("Lume Music", L("Toque para abrir"), false, "", "")
        val url = (if (cur != null) AudioPlayer.currentArtwork else "").ifEmpty { ArtworkStore.url(t) }.ifEmpty { t.artworkURL }
            .ifEmpty { t.videoId?.takeIf { it.length == 11 }?.let { com.adriano.lumemusic.audio.PlayerArtwork.videoThumb(it) } ?: "" }
        return State(t.title, t.artist, cur != null && AudioPlayer.isPlaying, url, t.id + "|" + t.title + "|" + t.artist)
    }

    private fun idsOf(ctx: Context, spec: Spec): IntArray = AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, spec.cls))
    private fun hasWidgets(ctx: Context, kind: Kind? = null): Boolean = specs.any { (kind == null || it.kind == kind) && idsOf(ctx, it).isNotEmpty() }

    /** Atualiza todos os widgets: texto e botões na hora, as imagens (capa, disco, fita, cores) assim que ficarem prontas. */
    fun requestUpdate(context: Context) {
        val app = context.applicationContext
        job?.cancel()
        job = scope.launch {
            if (!hasWidgets(app)) return@launch
            val s = state()
            if (assets.url != s.coverUrl && s.coverUrl.isNotEmpty()) assets = Assets(s.coverUrl)   // outra capa: as imagens antigas saem
            push(app, s, assets)
            val a = assets
            val needVinyl = hasWidgets(app, Kind.VINYL) && a.vinylKey != vinylKey()
            val needTape = hasWidgets(app, Kind.TAPE) && a.tapeKey != tapeKey(s)
            val needCover = a.cover == null && hasWidgets(app, Kind.COVER)
            if (!needVinyl && !needTape && !needCover) return@launch
            val src = (if (s.coverUrl.isNotEmpty()) loadCover(app, s.coverUrl) else null)
                ?: com.adriano.lumemusic.audio.PlayerArtwork.drawDefault(s.title, s.artist, 512)
            try {
                ensureActive()
                if (needCover) a.cover = rounded(src, 320)
                if (a.bg1 == DEFAULT_BG1) {
                    val pal = try { ArtworkColors.palette(app, s.coverUrl) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
                    if (pal != null) { a.bg1 = darken(pal.vibrant.toArgb(), 0.50f); a.bg2 = darken(pal.vibrant2.toArgb(), 0.38f) }
                }
                push(app, s, a)
                if (needVinyl) {
                    ensureActive()
                    a.vinyl = renderVinyl(src); a.vinylKey = vinylKey()
                    push(app, s, a)
                }
                if (needTape) {
                    ensureActive()
                    a.tape = renderTape(src, s); a.tapeKey = tapeKey(s)
                    push(app, s, a)
                }
            } finally { if (!src.isRecycled) src.recycle() }
        }
    }

    private fun vinylKey() = "v|" + LibraryStore.vinylEdition.raw
    private fun tapeKey(s: State) = "t|" + LibraryStore.cassetteStyle.raw + "|" + s.title + "|" + s.artist

    private fun push(ctx: Context, s: State, a: Assets) {
        val mgr = AppWidgetManager.getInstance(ctx)
        for (spec in specs) {
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, spec.cls))
            for (id in ids) {
                try {
                    val wide = spec.kind != Kind.VINYL || mgr.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250) >= WIDE_MIN_DP
                    val layout = if (wide) spec.wideLayout else spec.layout
                    mgr.updateAppWidget(id, build(ctx, spec, layout, s, a))
                } catch (_: Exception) {}
            }
        }
    }

    private fun build(ctx: Context, spec: Spec, layout: Int, s: State, a: Assets): RemoteViews = RemoteViews(ctx.packageName, layout).apply {
        val withArtist = layout != R.layout.widget_vinyl_compact
        setTextViewText(R.id.w_title, s.title)
        if (withArtist) setTextViewText(R.id.w_artist, s.artist)
        if (spec.kind == Kind.COVER) {
            val bmp = a.cover
            if (bmp != null) setImageViewBitmap(R.id.w_cover, bmp) else setImageViewResource(R.id.w_cover, R.drawable.widget_cover_placeholder)
            setImageViewResource(R.id.w_play, if (s.playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
        } else {
            // Fundo: duas cores da capa (tingindo camadas de vidro), sem bitmap grande.
            setInt(R.id.w_bg1, "setColorFilter", a.bg1)
            setInt(R.id.w_bg2, "setColorFilter", a.bg2)
            val art = if (spec.kind == Kind.VINYL) a.vinyl else a.tape
            if (art != null) setImageViewBitmap(R.id.w_art, art)
            else setImageViewResource(R.id.w_art, if (spec.kind == Kind.VINYL) R.drawable.widget_vinyl_placeholder else R.drawable.widget_tape_placeholder)
            setImageViewResource(R.id.w_play, if (s.playing) R.drawable.ic_widget_pause_w else R.drawable.ic_widget_play_w)
            setCharSequence(R.id.w_art, "setContentDescription", s.title + " · " + s.artist)
        }
        // Descrições de acessibilidade no idioma do app (setContentDescription direto só existe a partir da API 30).
        setCharSequence(R.id.w_prev, "setContentDescription", L("Anterior"))
        setCharSequence(R.id.w_play, "setContentDescription", L("Tocar ou pausar"))
        setCharSequence(R.id.w_next, "setContentDescription", L("Próxima"))
        setOnClickPendingIntent(R.id.w_prev, broadcast(ctx, spec.cls, ACTION_PREV))
        setOnClickPendingIntent(R.id.w_play, broadcast(ctx, spec.cls, ACTION_TOGGLE))
        setOnClickPendingIntent(R.id.w_next, broadcast(ctx, spec.cls, ACTION_NEXT))
        setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ))
    }

    private fun broadcast(ctx: Context, cls: Class<*>, action: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, action.hashCode() xor cls.name.hashCode(), Intent(ctx, cls).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Toque num botão (thread principal do receiver). Sem nada na fila ainda, "tocar" começa pela última música tocada. */
    fun command(ctx: Context, action: String) {
        try {
            val idle = AudioPlayer.currentTrack == null
            if (idle || action == ACTION_TOGGLE) {
                if (idle) {
                    val recent = LibraryStore.recentTracks
                    if (recent.isNotEmpty()) AudioPlayer.playSingle(recent.first(), recent, L("Recentes"))
                } else AudioPlayer.togglePlayPause()
            } else if (action == ACTION_PREV) AudioPlayer.previousTrack()
            else AudioPlayer.nextTrack()
        } catch (_: Exception) {}
        requestUpdate(ctx)
    }

    // ---------------- imagens ----------------

    /** Capa em até 800 px (a mesma base serve para o disco, a fita, a cor e a capa reduzida). */
    private suspend fun loadCover(ctx: Context, url: String): Bitmap? = try {
        val req = ImageRequest.Builder(ctx).data(url).size(Size(800, 800)).allowHardware(false).build()
        val res = SingletonImageLoader.get(ctx).execute(req) as? SuccessResult
        res?.image?.toBitmap()?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }

    /** Escurece a cor da capa até dar contraste com texto branco. */
    private fun darken(color: Int, amount: Float): Int {
        var c = ColorUtils.blendARGB(color, Color.BLACK, amount)
        var guard = 0
        while (ColorUtils.calculateLuminance(c) > 0.18 && guard++ < 6) c = ColorUtils.blendARGB(c, Color.BLACK, 0.2f)
        return c or (0xFF shl 24)
    }

    /** Disco desenhado como na tela de bloqueio (1024 px) e reduzido para 512 px com cantos arredondados. */
    private fun renderVinyl(cover: Bitmap): Bitmap {
        val full = LockArtRender.vinyl(cover, LibraryStore.vinylEdition)
        try { return scaledRounded(full, Rect(0, 0, full.width, full.height), 512, 512, 0.10f) } finally { full.recycle() }
    }

    /** Fita K7 desenhada como na tela de bloqueio; recorta a faixa da fita (sem o quadrado inteiro) e reduz a ~560 px de largura. */
    private fun renderTape(cover: Bitmap, s: State): Bitmap {
        val full = LockArtRender.cassette(cover, s.title, s.artist, LibraryStore.cassetteStyle)
        try {
            val w = (full.width * 0.92f).roundToInt()
            val h = (w / 1.50f).roundToInt()
            val left = (full.width - w) / 2
            val top = ((full.height - h) / 2 - full.height * 0.02f).roundToInt().coerceIn(0, full.height - h)
            val outW = 560
            return scaledRounded(full, Rect(left, top, left + w, top + h), outW, (outW / 1.50f).roundToInt(), 0.07f)
        } finally { full.recycle() }
    }

    private fun scaledRounded(src: Bitmap, from: Rect, outW: Int, outH: Int, radiusFrac: Float): Bitmap {
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val to = RectF(0f, 0f, outW.toFloat(), outH.toFloat())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = minOf(outW, outH) * radiusFrac
        c.drawRoundRect(to, r, r, p)
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        p.isFilterBitmap = true
        c.drawBitmap(src, from, to, p)
        return out
    }

    /** Capa reduzida (256 px), quadrada e com cantos arredondados, leve para o RemoteViews. */
    private fun rounded(src: Bitmap, size: Int): Bitmap {
        val side = minOf(src.width, src.height)
        val from = Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2)
        return scaledRounded(src, from, size, size, 0.17f)
    }
}
