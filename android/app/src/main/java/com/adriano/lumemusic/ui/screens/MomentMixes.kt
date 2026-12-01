package com.adriano.lumemusic.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.audio.QueueShareCodec
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.engine.SmartRadio
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.HRow
import com.adriano.lumemusic.ui.PrismChip
import com.adriano.lumemusic.ui.QrMatrix
import com.adriano.lumemusic.ui.SectionHeader
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.stage.LockArtRender
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar

// MARK: - 6.0 · Mixes Inteligentes por Hora do Dia & Humor

enum class MomentMixKind(
    val titleKey: String,
    val subtitleKey: String,
    val icon: String,
    val colors: List<Color>,
    val queries: List<String>,
) {
    MORNING(
        "Manhã Leve",
        "Acústico e energia suave",
        "sun.max.fill",
        listOf(Color(0xFFF59E0B), Color(0xFFF97316), Color(0xFF7C2D12)),
        listOf("mpb acustico manha leve", "acoustic morning chill"),
    ),
    FOCUS(
        "Foco",
        "Fluxo contínuo sem distração",
        "brain.head.profile",
        listOf(Color(0xFF38BDF8), Color(0xFF6366F1), Color(0xFF1E1B4B)),
        listOf("lofi beats study focus", "instrumental chill piano focus"),
    ),
    WORKOUT(
        "Treino",
        "Ritmo alto para acelerar",
        "flame.fill",
        listOf(Color(0xFFF43F5E), Color(0xFFD946EF), Color(0xFF4C0519)),
        listOf("treino academia energia hits", "workout motivation pop hip hop"),
    ),
    LATE_NIGHT(
        "Madrugada",
        "Clima calmo e envolvente",
        "moon.stars.fill",
        listOf(Color(0xFF8B5CF6), Color(0xFF312E81), Color(0xFF09090F)),
        listOf("r&b chill madrugada acustico", "late night chill vibes"),
    );

    companion object {
        fun current(): MomentMixKind {
            val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            return when {
                h in 5..11 -> MORNING
                h in 12..16 -> FOCUS
                h in 17..21 -> WORKOUT
                else -> LATE_NIGHT
            }
        }

        fun orderedForNow(): List<MomentMixKind> {
            val now = current()
            return listOf(now) + entries.filter { it != now }
        }
    }
}

object MomentMixLauncher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + com.adriano.lumemusic.engine.LumeCoroutineHandler)
    private var loading: MomentMixKind? = null

    fun launch(kind: MomentMixKind, openPlayer: Boolean = true) {
        if (loading == kind) return
        loading = kind
        Haptics.medium()
        AppModel.showToast(L("Preparando mix “{0}”…", L(kind.titleKey)))
        scope.launch {
            try {
                val fresh = mutableListOf<Track>()
                for (q in kind.queries) {
                    val found = withContext(Dispatchers.IO) { MusicEngine.searchSongs(q, 12) }
                    fresh += found
                    if (fresh.size >= 16) break
                }
                val personal = (LibraryStore.favoriteTracks + LibraryStore.mostPlayedTracks)
                    .distinctBy { it.id }.take(8).shuffled()
                val queue = mutableListOf<Track>()
                val seen = HashSet<String>()
                fun add(tr: Track) {
                    val k = "${tr.title.lowercase().trim()}|${tr.artist.lowercase().trim()}"
                    if (k.length > 1 && seen.add(k)) queue += tr
                }
                if (kind == MomentMixKind.WORKOUT || kind == MomentMixKind.MORNING) {
                    val maxN = maxOf(fresh.size, personal.size)
                    for (i in 0 until maxN) {
                        if (i < fresh.size) add(fresh[i])
                        if (i < personal.size && i % 2 == 0) add(personal[i])
                    }
                } else {
                    for (tr in fresh) add(tr)
                    if (queue.size < 8) for (tr in personal) add(tr)
                }
                if (queue.isEmpty()) {
                    queue += (LibraryStore.recentTracks + LibraryStore.favoriteTracks + (AppModel.feed?.topBrazil ?: emptyList()))
                        .distinctBy { it.id }.take(20).shuffled()
                }
                val first = queue.firstOrNull()
                if (first == null) {
                    AppModel.showToast(L("Não foi possível carregar este mix agora"))
                    return@launch
                }
                for (tr in queue) LibraryStore.register(tr)
                AudioPlayer.autoplayRadio = true
                AudioPlayer.play(first, queue, "Mix · ${L(kind.titleKey)}")
                if (openPlayer && !AppModel.showCarMode) AppModel.showPlayer = true
            } finally {
                loading = null
            }
        }
    }
}

@Composable
fun MomentMixesSection() {
    val now = remember { MomentMixKind.current() }
    val items = remember { MomentMixKind.orderedForNow() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(L("Mixes do momento"), L("Trilha certa para cada hora do dia"))
        HRow(spacing = 12.dp) {
            items(items, key = { it.name }) { kind ->
                val isNow = kind == now
                val shape = RoundedCornerShape(22.dp)
                Box(
                    Modifier
                        .width(168.dp)
                        .height(132.dp)
                        .clip(shape)
                        .background(Brush.linearGradient(kind.colors))
                        .border(if (isNow) 1.4.dp else 0.8.dp, Color.White.copy(if (isNow) 0.45f else 0.2f), shape)
                        .pressable(0.96f) { MomentMixLauncher.launch(kind) }
                        .padding(14.dp),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(sf(kind.icon), null, tint = Color.White, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.weight(1f))
                            if (isNow) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Color.White.copy(0.24f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(L("AGORA"), style = Theme.font(10f, FontWeight.ExtraBold, Color.White))
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Text(L(kind.titleKey), style = Theme.font(17f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(L(kind.subtitleKey), style = Theme.font(12f, FontWeight.Medium, Color.White.copy(0.84f)), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

// MARK: - 6.0 · Compartilhar Fila via QR Code & Link

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueShareSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val q = AudioPlayer.queue
    val cur = AudioPlayer.currentIndex.coerceIn(0, (q.size - 1).coerceAtLeast(0))
    val now = AudioPlayer.currentTrack
    val slice = remember(q, cur, now) { if (q.isEmpty()) listOfNotNull(now) else q.drop(cur).take(15) }
    // Link compacto que sempre cabe no QR (antes, 15 faixas com capa passavam do limite e aparecia "fila vazia").
    val link = remember(slice) {
        QueueShareCodec.shareLink(slice, AudioPlayer.contextLabel().ifEmpty { L("Jam no Lume Music") })
    }
    val shareUrl = link?.first
    val matrix = remember(shareUrl) { shareUrl?.let { QrMatrix.build(it) } }
    var copied by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Theme.canvas,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        contentColor = Theme.text,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp).padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(L("Compartilhar fila · Jam Rápida"), style = Theme.font(20f, FontWeight.Bold, Theme.text))
            if (shareUrl != null) {
                if (matrix != null) Box(
                    Modifier
                        .size(230.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.White)
                        .padding(16.dp),
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val rows = matrix.size
                        val cols = matrix.firstOrNull()?.size ?: 0
                        if (rows > 0 && cols > 0) {
                            val cell = minOf(size.width / cols, size.height / rows)
                            val ox = (size.width - cell * cols) / 2f
                            val oy = (size.height - cell * rows) / 2f
                            for (y in 0 until rows) {
                                for (x in 0 until cols) {
                                    if (matrix[y][x]) {
                                        drawRect(
                                            Color.Black,
                                            topLeft = Offset(ox + x * cell, oy + y * cell),
                                            size = Size(cell + 0.5f, cell + 0.5f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Text(
                    L("Jam Rápida · {0} músicas", link?.second ?: slice.size),
                    style = Theme.font(17f, FontWeight.Bold, Theme.text),
                )
                Text(
                    L("Aponte a câmera de outro celular (iPhone ou Android) com Lume Music para abrir esta fila na hora."),
                    style = Theme.font(13.5f, color = Theme.secondary),
                    textAlign = TextAlign.Center,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(50.dp)
                            .glass(RoundedCornerShape(50))
                            .pressable(0.95f) {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Lume Music Queue", shareUrl))
                                Haptics.success()
                                copied = true
                                AppModel.showToast(L("Link da fila copiado"))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(sf(if (copied) "checkmark" else "doc.on.doc"), null, tint = Theme.text, modifier = Modifier.size(17.dp))
                            Text(if (copied) L("Copiado!") else L("Copiar link"), style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text))
                        }
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(50.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Theme.prismDiagonal)
                            .pressable(0.95f) {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, L("Ouça minha fila no Lume Music:\n{0}", shareUrl))
                                }
                                runCatching { ctx.startActivity(Intent.createChooser(intent, L("Compartilhar fila"))) }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(sf("square.and.arrow.up"), null, tint = Theme.onPrism, modifier = Modifier.size(17.dp))
                            Text(L("Enviar"), style = Theme.font(14.5f, FontWeight.Bold, Theme.onPrism))
                        }
                    }
                }
            } else {
                Text(L("Comece a tocar uma música para compartilhar sua fila via QR Code."), style = Theme.font(14f, color = Theme.secondary), textAlign = TextAlign.Center)
            }
        }
    }
}

// MARK: - 6.0 · Cartão Stories 9:16 Personalizado (Capa / Vinil / Fita K7 + Verso da Letra)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareStorySheet(track: Track, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by remember { mutableStateOf("vinyl") } // cover, vinyl, cassette
    var includeLyric by remember { mutableStateOf(true) }
    var previewBmp by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }

    val lyricVerse = remember(track.id, AudioPlayer.lyrics, includeLyric) {
        if (!includeLyric) null else {
            val lyr = AudioPlayer.lyrics
            if (lyr == null || lyr.lines.isEmpty()) null else {
                val off = LibraryStore.lyricsOffset(track.id)
                val t = PlaybackClock.currentTime + 0.3 + off
                var idx = 0
                if (lyr.synced) {
                    for (i in lyr.lines.indices) {
                        if (lyr.lines[i].time <= t) idx = i else break
                    }
                }
                val l1 = lyr.lines.getOrNull(idx)?.text.orEmpty()
                val l2 = lyr.lines.getOrNull(idx + 1)?.text.orEmpty()
                listOf(l1, l2).filter { it.isNotBlank() && it != "♪" }.joinToString("\n").takeIf { it.isNotEmpty() }
            }
        }
    }

    LaunchedEffect(track.id, style, lyricVerse) {
        busy = true
        previewBmp = withContext(Dispatchers.IO) {
            renderStoryBitmap(ctx, track, style, lyricVerse)
        }
        busy = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Theme.canvas,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        contentColor = Theme.text,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(L("Cartão Stories 9:16"), style = Theme.font(20f, FontWeight.Bold, Theme.text))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrismChip(L("Capa"), style == "cover") { style = "cover" }
                PrismChip(L("Vinil"), style == "vinyl") { style = "vinyl" }
                PrismChip(L("Fita K7"), style == "cassette") { style = "cassette" }
            }

            if (AudioPlayer.lyrics?.lines?.isNotEmpty() == true) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(L("Incluir verso da letra"), style = Theme.font(14.5f, FontWeight.Medium, Theme.text), modifier = Modifier.weight(1f))
                    Switch(
                        checked = includeLyric,
                        onCheckedChange = { includeLyric = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = Theme.accent, checkedThumbColor = Color.White),
                    )
                }
            }

            Box(
                Modifier
                    .width(236.dp)
                    .aspectRatio(9f / 16f)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Color(0xFF0E0E18)),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = previewBmp
                if (bmp != null) {
                    Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                if (busy) {
                    CircularProgressIndicator(Modifier.size(28.dp), color = Theme.rose, strokeWidth = 2.5.dp)
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Theme.prismDiagonal)
                    .pressable(0.95f) {
                        val bmp = previewBmp ?: return@pressable
                        scope.launch {
                            val uri = withContext(Dispatchers.IO) { saveShareImage(ctx, bmp) }
                            if (uri != null) {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/png"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { ctx.startActivity(Intent.createChooser(intent, L("Compartilhar nos Stories"))) }
                            } else {
                                AppModel.showToast(L("Erro ao preparar imagem"))
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(sf("square.and.arrow.up"), null, tint = Theme.onPrism, modifier = Modifier.size(18.dp))
                    Text(L("Compartilhar nos Stories"), style = Theme.font(15.5f, FontWeight.Bold, Theme.onPrism))
                }
            }
        }
    }
}

private suspend fun renderStoryBitmap(ctx: Context, track: Track, artStyle: String, verse: String?): Bitmap {
    val w = 1080
    val h = 1920
    val url = AudioPlayer.currentArtwork.ifEmpty { track.artworkURL }
    val cover: Bitmap? = if (url.isNotEmpty()) {
        runCatching {
            val req = ImageRequest.Builder(ctx).data(url).size(800).allowHardware(false).build()
            ImageLoader(ctx).execute(req).image?.toBitmap()
        }.getOrNull()
    } else null

    val pal = AudioPlayer.palette
    val c1 = pal.vibrant.toArgb()
    val c2 = pal.vibrant2.toArgb()
    val dark = android.graphics.Color.rgb(12, 11, 24)

    val stageBmp: Bitmap? = if (cover != null) {
        when (artStyle) {
            "vinyl" -> LockArtRender.vinylWidget(cover, LibraryStore.vinylEdition)
            "cassette" -> LockArtRender.cassette(cover, track.title, track.artist, LibraryStore.cassetteStyle)
            else -> cover
        }
    } else null

    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)

    // Fundo gradiente líquido Prisma + paleta da capa
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), intArrayOf(c1, c2, dark), floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP)
    }
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
    val veilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(android.graphics.Color.argb(45, 0, 0, 0), android.graphics.Color.argb(145, 0, 0, 0)), null, Shader.TileMode.CLAMP)
    }
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), veilPaint)

    // Topo: marca LUME MUSIC
    val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(215, 255, 255, 255)
        textSize = 36f
        letterSpacing = 0.22f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText("LUME MUSIC", 84f, 148f, brandPaint)

    // Arte central (Capa / Vinil / K7)
    val artSize = 760f
    val artLeft = (w - artSize) / 2f
    val artTop = if (verse != null) 310f else 420f
    val artRect = RectF(artLeft, artTop, artLeft + artSize, artTop + artSize)

    if (stageBmp != null) {
        val corner = if (artStyle == "cover") 56f else 36f
        canvas.save()
        if (artStyle != "vinyl") {
            canvas.clipPath(Path().apply { addRoundRect(artRect, corner, corner, Path.Direction.CW) })
        }
        val k = maxOf(artRect.width() / stageBmp.width, artRect.height() / stageBmp.height)
        val sw = artRect.width() / k
        val sh = artRect.height() / k
        val sx = (stageBmp.width - sw) / 2f
        val sy = (stageBmp.height - sh) / 2f
        canvas.drawBitmap(
            stageBmp,
            Rect(sx.toInt(), sy.toInt(), (sx + sw).toInt(), (sy + sh).toInt()),
            artRect,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
        canvas.restore()
    }

    // Título e Artista
    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 70f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(210, 255, 255, 255)
        textSize = 46f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    val textW = w - 160
    val titleLayout = StaticLayout.Builder.obtain(track.title, 0, track.title.length, titlePaint, textW)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setMaxLines(2)
        .build()
    canvas.save()
    canvas.translate(80f, artRect.bottom + 64f)
    titleLayout.draw(canvas)
    canvas.restore()

    val artistY = artRect.bottom + 64f + titleLayout.height + 16f
    val artistLayout = StaticLayout.Builder.obtain(track.artist, 0, track.artist.length, artistPaint, textW)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setMaxLines(1)
        .build()
    canvas.save()
    canvas.translate(80f, artistY)
    artistLayout.draw(canvas)
    canvas.restore()

    // Verso opcional da letra em cartão de vidro escuro
    if (!verse.isNullOrBlank()) {
        val quote = "“$verse”"
        val qPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(242, 255, 255, 255)
            textSize = 44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val qLayout = StaticLayout.Builder.obtain(quote, 0, quote.length, qPaint, w - 220)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(3)
            .build()
        val boxTop = artistY + artistLayout.height + 54f
        val boxRect = RectF(76f, boxTop, w - 76f, boxTop + qLayout.height + 76f)
        canvas.drawRoundRect(boxRect, 42f, 42f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(80, 0, 0, 0) })
        canvas.drawRoundRect(boxRect, 42f, 42f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2.5f; color = android.graphics.Color.argb(65, 255, 255, 255)
        })
        canvas.save()
        canvas.translate(110f, boxTop + 38f)
        qLayout.draw(canvas)
        canvas.restore()
    }

    // Rodapé
    val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(215, 255, 255, 255)
        textSize = 36f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText(L("Ouvindo no Lume Music · 6.0"), 84f, h - 104f, footPaint)
    return out
}

private fun saveShareImage(ctx: Context, bmp: Bitmap): android.net.Uri? = runCatching {
    val dir = File(ctx.cacheDir, "shares").apply { mkdirs() }
    val file = File(dir, "lume_story_${System.currentTimeMillis()}.png")
    FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 96, it) }
    FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
}.getOrNull()
