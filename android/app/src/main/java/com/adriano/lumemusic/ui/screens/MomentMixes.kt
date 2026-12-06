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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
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
    val blockedTerms: List<String>,
) {
    MORNING(
        "Manhã Leve",
        "Acústico e energia suave",
        "sun.max.fill",
        listOf(Color(0xFFF59E0B), Color(0xFFF97316), Color(0xFF7C2D12)),
        listOf("mpb acustico leve", "acoustic morning indie chill", "bossa nova cafe morning", "soft acoustic pop"),
        listOf("heavy metal", "phonk", "hardstyle", "brega", "funk proibid", "treino", "academia"),
    ),
    FOCUS(
        "Foco",
        "Fluxo contínuo sem distração",
        "brain.head.profile",
        listOf(Color(0xFF38BDF8), Color(0xFF6366F1), Color(0xFF1E1B4B)),
        listOf("lofi hip hop study beats", "instrumental piano focus", "ambient chill study music", "deep focus instrumental"),
        listOf("sertanejo", "sofrencia", "funk", "forro", "piseiro", "arrocha", "pagode", "brega", "heavy metal", "workout", "treino", "academia"),
    ),
    WORKOUT(
        "Treino",
        "Ritmo alto para acelerar",
        "flame.fill",
        listOf(Color(0xFFF43F5E), Color(0xFFD946EF), Color(0xFF4C0519)),
        listOf("gym workout motivation songs", "workout pop dance hits", "phonk gym workout", "hip hop workout energy"),
        listOf("sertanejo", "sofrencia", "modao", "pagode", "samba", "gospel", "louvor", "adoracao", "arrocha", "brega", "forro", "piseiro", "bossa nova", "dormir", "ninar", "meditacao", "relaxar", "calmo", "acustico", "lofi", "lo-fi", "piano solo", "chuva"),
    ),
    LATE_NIGHT(
        "Madrugada",
        "Clima calmo e envolvente",
        "moon.stars.fill",
        listOf(Color(0xFF8B5CF6), Color(0xFF312E81), Color(0xFF09090F)),
        listOf("r&b slow jam late night", "chill midnight indie", "soft jazz late night", "acoustic chill night"),
        listOf("heavy metal", "phonk", "hardstyle", "treino", "academia", "workout", "forro", "piseiro", "arrocha"),
    );

    fun accepts(track: Track): Boolean {
        if (track.duration > 600.0) return false
        if (track.duration > 0.0 && track.duration < 75.0) return false
        val hay = java.text.Normalizer.normalize("${track.title} ${track.artist} ${track.album}", java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").lowercase()
        val commonLong = listOf("1 hour", "2 hour", "3 hour", "full album", "megamix", "nonstop", "non-stop", "dj set", "playlist completa", "ao vivo completo", "podcast", "entrevista", "audiobook")
        for (term in commonLong) if (hay.contains(term)) return false
        for (term in blockedTerms) if (hay.contains(term)) return false
        return true
    }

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
                    val found = withContext(Dispatchers.IO) { MusicEngine.searchSongs(q, 14) }
                    fresh += found.filter { kind.accepts(it) }
                    if (fresh.size >= 40) break
                }
                val queue = mutableListOf<Track>()
                val seen = HashSet<String>()
                val perArtist = HashMap<String, Int>()
                fun add(tr: Track) {
                    val k = "${tr.title.lowercase().trim()}|${tr.artist.lowercase().trim()}"
                    if (k.length <= 1 || !seen.add(k)) return
                    val ak = LibraryStore.mainArtist(tr.artist).lowercase()
                    if (ak.isNotEmpty() && (perArtist[ak] ?: 0) >= 2) return
                    if (ak.isNotEmpty()) perArtist[ak] = (perArtist[ak] ?: 0) + 1
                    queue += tr
                }
                for (tr in fresh.shuffled()) {
                    add(tr)
                    if (queue.size >= 32) break
                }
                if (queue.isEmpty()) {
                    queue += (LibraryStore.recentTracks + LibraryStore.favoriteTracks + (AppModel.feed?.topBrazil ?: emptyList()))
                        .distinctBy { it.id }.filter { kind.accepts(it) }.take(24).shuffled()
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
            items(items, key = { it.name }) { kind -> MomentMixCard(kind, kind == now) }
        }
    }
}

/** Cartão de mix do momento (6.4: [width] nulo ocupa a largura toda, para a grade da folha "Mixes"). */
@Composable
fun MomentMixCard(kind: MomentMixKind, isNow: Boolean, width: androidx.compose.ui.unit.Dp? = 168.dp) {
    val shape = RoundedCornerShape(22.dp)
    val glow = kind.colors.first()
    Box(
        (if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .height(132.dp)
            .shadow(14.dp, shape, ambientColor = glow.copy(if (isNow) 0.36f else 0.18f), spotColor = glow.copy(if (isNow) 0.36f else 0.18f))
            .clip(shape)
            .background(Brush.linearGradient(kind.colors))
            .drawBehind {
                val c = androidx.compose.ui.geometry.Offset(size.width - 34.dp.toPx(), 25.dp.toPx())
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(0.20f), Color.Transparent), center = c, radius = 70.dp.toPx()), radius = 70.dp.toPx(), center = c)
            }
            .border(if (isNow) 1.4.dp else 0.8.dp, Color.White.copy(if (isNow) 0.45f else 0.2f), shape)
            .pressable(0.96f) { MomentMixLauncher.launch(kind) }
            .padding(14.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(sf(kind.icon), null, tint = Color.White, modifier = Modifier.size(24.dp))
                Spacer(Modifier.weight(1f))
                if (isNow) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(0.24f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
                        Text(L("AGORA"), style = Theme.font(10f, FontWeight.ExtraBold, Color.White, letterSpacing = androidx.compose.ui.unit.TextUnit(0.8f, androidx.compose.ui.unit.TextUnitType.Sp)))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Text(L(kind.titleKey), style = Theme.font(17f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(L(kind.subtitleKey), style = Theme.font(12f, FontWeight.Medium, Color.White.copy(0.84f)), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

// MARK: - 6.0 · Compartilhar Fila via QR Code & Link

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueShareSheet(initialTab: String = "show", onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val q = AudioPlayer.queue
    val cur = AudioPlayer.currentIndex.coerceIn(0, (q.size - 1).coerceAtLeast(0))
    val now = AudioPlayer.currentTrack
    val slice = remember(q, cur, now) { if (q.isEmpty()) listOfNotNull(now) else q.drop(cur).take(15) }
    val link = remember(slice) {
        QueueShareCodec.shareLink(slice, AudioPlayer.contextLabel().ifEmpty { L("Jam no Lume Music") })
    }
    val shareUrl = link?.first
    val matrix = remember(shareUrl) { shareUrl?.let { QrMatrix.build(it) } }
    var tab by remember(initialTab) { mutableStateOf(initialTab) }
    var copied by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf<Pair<String, List<Track>>?>(null) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var hasCamera by remember {
        mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    val camLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted -> hasCamera = granted }

    fun handleIncoming(raw: String) {
        val trimmed = raw.trim()
        val idx = trimmed.indexOf("lumemusic://queue", ignoreCase = true)
        val candidate = if (idx >= 0) trimmed.substring(idx).split(Regex("\\s+")).firstOrNull() ?: trimmed else trimmed
        val decoded = QueueShareCodec.decode(android.net.Uri.parse(candidate))
        if (decoded != null && decoded.second.isNotEmpty()) {
            Haptics.success()
            scanError = null
            scanned = decoded
        } else {
            scanError = L("QR Code ou link não é uma fila válida do Lume Music.")
        }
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(L("Jam por QR Code"), style = Theme.font(20f, FontWeight.Bold, Theme.text))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrismChip(L("Mostrar QR"), tab == "show") { tab = "show" }
                PrismChip(L("Ler QR / Link"), tab == "scan") { tab = "scan" }
            }

            if (tab == "show") {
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
                        L("No outro celular, abra o Lume Music → Biblioteca (ou Fila) → ícone QR → Ler QR e aponte a câmera para cá."),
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
                    Text(
                        L("Comece a tocar uma música para mostrar seu QR Code, ou toque em “Ler QR / Link” acima para importar de um amigo."),
                        style = Theme.font(14f, color = Theme.secondary),
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                val rec = scanned
                if (rec != null) {
                    val (jamName, jamTracks) = rec
                    Column(
                        Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(sf("checkmark"), null, tint = Theme.ok, modifier = Modifier.size(34.dp))
                        Text(jamName, style = Theme.font(19f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center)
                        Text(L("{0} músicas recebidas", jamTracks.size), style = Theme.font(13.5f, FontWeight.SemiBold, Theme.secondary))
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.fill).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            jamTracks.take(6).forEach { tr ->
                                Text("${tr.title} — ${tr.artist}", style = Theme.font(13.5f, FontWeight.Medium, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (jamTracks.size > 6) {
                                Text(L("+ {0} outras músicas", jamTracks.size - 6), style = Theme.font(12f, FontWeight.SemiBold, Theme.tertiary))
                            }
                        }
                        Box(
                            Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(50)).background(Theme.prismDiagonal)
                                .pressable(0.95f) {
                                    for (tr in jamTracks) LibraryStore.register(tr)
                                    AudioPlayer.play(jamTracks.first(), jamTracks, jamName)
                                    Haptics.success()
                                    AppModel.showToast(L("Tocando “{0}” ({1} músicas)", jamName, jamTracks.size))
                                    onDismiss()
                                    AppModel.showPlayer = true
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(L("Tocar fila agora"), style = Theme.font(15.5f, FontWeight.Bold, Theme.onPrism))
                        }
                        Box(
                            Modifier.fillMaxWidth().height(48.dp).glass(RoundedCornerShape(50))
                                .pressable(0.95f) {
                                    val pl = LibraryStore.createPlaylist(jamName, sourceBadge = "QR Jam", tracks = jamTracks)
                                    Haptics.success()
                                    AppModel.showToast(L("Playlist “{0}” salva na Biblioteca!", pl.name))
                                    onDismiss()
                                    AppModel.select(com.adriano.lumemusic.data.AppTab.LIBRARY)
                                    AppModel.push(com.adriano.lumemusic.ui.LumeRoute.Playlist(pl.id))
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(L("Salvar como playlist"), style = Theme.font(15f, FontWeight.Bold, Theme.text))
                        }
                        Box(
                            Modifier.fillMaxWidth().height(46.dp).glass(RoundedCornerShape(50))
                                .pressable(0.95f) {
                                    for (tr in jamTracks) {
                                        LibraryStore.register(tr)
                                        AudioPlayer.addToQueue(tr)
                                    }
                                    Haptics.success()
                                    AppModel.showToast(L("{0} músicas adicionadas à sua fila", jamTracks.size))
                                    onDismiss()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(L("Adicionar à minha fila"), style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text))
                        }
                        Box(Modifier.pressable(0.94f) { scanned = null; scanError = null }.padding(6.dp)) {
                            Text(L("Ler outro QR Code"), style = Theme.font(13.5f, FontWeight.SemiBold, Theme.secondary))
                        }
                    }
                } else {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(270.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.Black.copy(0.35f))
                            .border(1.5.dp, Theme.hairline, RoundedCornerShape(24.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (hasCamera) {
                            QrCameraScannerView(Modifier.fillMaxSize()) { code ->
                                if (scanned == null) handleIncoming(code)
                            }
                            Box(
                                Modifier.size(175.dp).border(2.5.dp, Color.White.copy(0.85f), RoundedCornerShape(18.dp)),
                            )
                        } else {
                            Column(
                                Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(sf("qrcode"), null, tint = Theme.accent, modifier = Modifier.size(44.dp))
                                Text(
                                    L("Aponte a câmera para o QR Code do celular do seu amigo"),
                                    style = Theme.font(14f, FontWeight.Medium, Theme.secondary),
                                    textAlign = TextAlign.Center,
                                )
                                Box(
                                    Modifier.height(44.dp).clip(RoundedCornerShape(50)).background(Theme.prismDiagonal)
                                        .pressable(0.95f) { camLauncher.launch(android.Manifest.permission.CAMERA) }
                                        .padding(horizontal = 22.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(L("Ativar câmera"), style = Theme.font(14.5f, FontWeight.Bold, Theme.onPrism))
                                }
                            }
                        }
                    }

                    scanError?.let { err ->
                        Text(err, style = Theme.font(13f, FontWeight.SemiBold, Theme.danger), textAlign = TextAlign.Center)
                    }

                    Box(
                        Modifier.fillMaxWidth().height(48.dp).glass(RoundedCornerShape(50))
                            .pressable(0.95f) {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                                if (clip.isNotBlank()) handleIncoming(clip)
                                else scanError = L("Copie um link lumemusic://queue primeiro para colar aqui.")
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(sf("doc.on.doc"), null, tint = Theme.text, modifier = Modifier.size(17.dp))
                            Text(L("Colar link da fila"), style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text))
                        }
                    }

                    Text(
                        L("Funciona entre iPhone e Android — depois de ler, você escolhe se quer tocar na hora ou salvar como playlist."),
                        style = Theme.font(12.5f, color = Theme.secondary),
                        textAlign = TextAlign.Center,
                    )
                }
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
    var verseOffset by remember { mutableStateOf(0) }
    var previewBmp by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }

    val cleanLines = remember(AudioPlayer.lyrics) {
        AudioPlayer.lyrics?.lines?.filter {
            val s = it.text.trim()
            s.isNotEmpty() && s != "♪" && !com.adriano.lumemusic.engine.LyricsService.looksLikeCodeOrCss(s)
        } ?: emptyList()
    }

    val lyricVerse = remember(track.id, cleanLines, includeLyric, verseOffset) {
        if (!includeLyric || cleanLines.isEmpty()) null else {
            val lyr = AudioPlayer.lyrics
            val off = LibraryStore.lyricsOffset(track.id)
            val t = PlaybackClock.currentTime + 0.3 + off
            var baseIdx = 0
            if (lyr?.synced == true) {
                for (i in cleanLines.indices) {
                    if (cleanLines[i].time <= t) baseIdx = i else break
                }
            }
            val idx = (baseIdx + verseOffset) % cleanLines.size
            val l1 = cleanLines.getOrNull(idx)?.text?.trim().orEmpty()
            val l2 = cleanLines.getOrNull(idx + 1)?.text?.trim().orEmpty()
            listOf(l1, l2).filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotEmpty() }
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

            if (cleanLines.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(L("Incluir verso da letra"), style = Theme.font(14.5f, FontWeight.Medium, Theme.text), modifier = Modifier.weight(1f))
                    if (includeLyric && cleanLines.size > 2) {
                        PrismChip(L("Outro verso"), false) { verseOffset = (verseOffset + 2) % cleanLines.size }
                    }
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
