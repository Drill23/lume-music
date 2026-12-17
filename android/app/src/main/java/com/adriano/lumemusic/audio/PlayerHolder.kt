package com.adriano.lumemusic.audio

import com.adriano.lumemusic.i18n.L
import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.engine.InnerTube
import com.adriano.lumemusic.engine.MusicEngine
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Resolve "lume://stream/<trackId>" para a URL real do áudio no momento em que o ExoPlayer abre a fonte. */
object StreamResolver {
    const val SCHEME = "lume"
    val tracks = ConcurrentHashMap<String, Track>()
    @Volatile var lastError: String? = null
    /** Faixa a que [lastError] pertence: o erro de uma resolução antiga (faixa já trocada) não pode aparecer para a faixa nova. */
    @Volatile var lastErrorFor: String? = null
    var onResolved: ((trackId: String, videoId: String, bitrate: Int, itag: Int, loudnessDb: Double?) -> Unit)? = null

    fun uriFor(track: Track): Uri {
        if (tracks.size > 300) tracks.keys.take(100).forEach { tracks.remove(it) }
        tracks[track.id] = track
        return Uri.parse("$SCHEME://stream/${Uri.encode(track.id)}")
    }

    data class ResolvedTarget(val url: String, val headers: Map<String, String>)

    @Throws(IOException::class)
    fun resolve(trackId: String): ResolvedTarget {
        val t = tracks[trackId] ?: throw IOException(L("Faixa desconhecida"))
        lastError = null; lastErrorFor = trackId
        return try { runBlocking {
            kotlinx.coroutines.withTimeoutOrNull(if (com.adriano.lumemusic.BuildConfig.TV_EDITION) 14_000L else 12_000L) {
            val vid = MusicEngine.resolveVideoId(t) ?: run { lastError = L("Áudio não encontrado para {0}.", t.title); lastErrorFor = trackId; throw IOException(lastError) }
            val rs = MusicEngine.resolveStream(vid) ?: run { lastError = L("Não foi possível conectar ao stream de áudio."); lastErrorFor = trackId; throw IOException(lastError) }
            onResolved?.invoke(trackId, vid, rs.bitrate, rs.itag, rs.loudnessDb)
            ResolvedTarget(rs.url, rs.headers)
            } ?: throw IOException(L("Não foi possível conectar ao stream de áudio."))
        } } catch (e: InterruptedException) {
            throw java.io.InterruptedIOException("Playback cancelled").apply { initCause(e) }
        }
    }
}

/** Dono do ExoPlayer único (processo todo) + processador de áudio (EQ/FFT). */
object PlayerHolder {
    @Volatile var travel = false
    // Let ExoPlayer fill its encoded sample queue while playing. No file, no second network request.
    // Leave live radio, podcasts and local media on Media3's normal loading policy.
    private class TrackBuffer(private val memoryLimit: Int, private val isTv: Boolean) : androidx.media3.exoplayer.DefaultLoadControl() {
        private val window = androidx.media3.common.Timeline.Window()
        override fun shouldStartPlayback(parameters: androidx.media3.exoplayer.LoadControl.Parameters): Boolean {
            if (!parameters.timeline.isEmpty &&
                parameters.timeline.getWindow(0, window).mediaItem.localConfiguration?.tag == "online-song") {
                // Start cleanly without waiting unnecessarily; build a strong 6s cushion after any underrun.
                return parameters.bufferedDurationUs >= (if (parameters.rebuffering) 6_000_000L else if (isTv) 1_250_000L else 1_500_000L)
            }
            return super.shouldStartPlayback(parameters)
        }
        override fun shouldContinueLoading(parameters: androidx.media3.exoplayer.LoadControl.Parameters): Boolean {
            if (!parameters.timeline.isEmpty &&
                parameters.timeline.getWindow(0, window).mediaItem.localConfiguration?.tag == "online-song") {
                if (parameters.bufferedDurationUs < 15_000_000L) return true
                return allocator.totalBytesAllocated < (if (travel) minOf(memoryLimit * 3 / 2, (Runtime.getRuntime().maxMemory()/6).toInt()) else memoryLimit)
            }
            return super.shouldContinueLoading(parameters)
        }
    }

    lateinit var player: ExoPlayer; private set
    private lateinit var appCtx: Context
    private var resolvingFactory: DataSource.Factory? = null
    /** Segundo deck ExoPlayer para Lume Seamless Mix (crossfade sobreposto real sem roubar foco de áudio). */
    var auxPlayer: ExoPlayer? = null; private set
    val processor = LumeAudioProcessor()
    val auxProcessor = LumeAudioProcessor()
    private fun audioRenderers(app: Context, processor: LumeAudioProcessor) =
        object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .apply {
                        // An encoded network queue cannot cover a pause in PCM delivery
                        // while a TV is decoding art or initializing the first screen.
                        if (com.adriano.lumemusic.link.LumeLink.isTvDevice(app)) {
                            setAudioTrackBufferSizeProvider(
                                androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider.Builder()
                                    .setMinPcmBufferDurationUs(750_000)
                                    .setMaxPcmBufferDurationUs(1_000_000)
                                    .build()
                            )
                        }
                    }
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(processor))
                    .build()
        }.setEnableDecoderFallback(true)
    @Volatile private var ready = false

    @Synchronized
    fun ensureAuxPlayer(): ExoPlayer {
        auxPlayer?.let { return it }
        val factory = resolvingFactory ?: throw IllegalStateException("PlayerHolder not initialized")
        auxProcessor.setEQGains(LibraryStore.effectiveEQGains)
        val aux = ExoPlayer.Builder(appCtx, audioRenderers(appCtx,auxProcessor))
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        aux.trackSelectionParameters = aux.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        aux.repeatMode = Player.REPEAT_MODE_OFF
        auxPlayer = aux
        return aux
    }

    /** Garante UM único ExoPlayer no processo (Application e PlaybackService chamam; só a primeira chamada constrói). */
    @Synchronized
    fun init(context: Context) {
        travel = context.getSharedPreferences("studio8", Context.MODE_PRIVATE).getBoolean("travel",false)
        if (ready) return
        val app = context.applicationContext
        appCtx = app
        val renderers = audioRenderers(app, processor)

        // callTimeout(0): o áudio é lido em streaming por minutos; cliente isolado de imagens e Radar.
        val isTv = com.adriano.lumemusic.link.LumeLink.isTvDevice(app)
        val streamClient = DiscNet.streamClient.newBuilder().callTimeout(0, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build()
        // Media3 adds the factory User-Agent *after* DataSpec headers. Preserve the
        // exact profile that passed the range probe, including on redirects/retries.
        val http = OkHttpDataSource.Factory(streamClient)
            .setDefaultRequestProperties(mapOf("User-Agent" to InnerTube.ANDROID_UA))
        val base: DataSource.Factory = DefaultDataSource.Factory(app, http)
        val resolving = ResolvingDataSource.Factory(base) resolver@{ spec: DataSpec ->
            var out = spec
            if (spec.uri.scheme == StreamResolver.SCHEME) {
                val id = spec.uri.lastPathSegment.orEmpty()
                val device = StreamResolver.tracks[id]?.takeIf { it.deviceAudio }
                if (device != null) {
                    try { return@resolver spec.withUri(com.adriano.lumemusic.engine.ImportService.localUri(app, device)) }
                    catch (e: Exception) { throw IOException("Arquivo local indisponível", e) }
                }
                val target = StreamResolver.resolve(id)
                out = spec.withUri(Uri.parse(target.url))
                val extra = LinkedHashMap<String, String>(target.headers)
                // Sem cabeçalho Range o YouTube estrangula o áudio puro; "bytes=0-" libera a velocidade total.
                if (spec.position == 0L && spec.length == C.LENGTH_UNSET.toLong()) {
                    extra["Range"] = "bytes=0-"
                }
                if (extra.isNotEmpty()) out = out.withAdditionalHeaders(extra)
            } else if (spec.uri.scheme == "tunein") {
                val presetId = spec.uri.schemeSpecificPart.orEmpty().trim()
                val resolved = runBlocking { com.adriano.lumemusic.ui.screens.RadioBrowserService.resolveTuneIn(presetId) }
                    ?: throw IOException(L("Não foi possível conectar a esta emissora agora."))
                out = spec.withUri(Uri.parse(resolved))
                    .withAdditionalHeaders(mapOf("Icy-MetaData" to "1", "User-Agent" to "LumeMusic/6.2 (Android)"))
            } else if (spec.uri.scheme == "http" || spec.uri.scheme == "https") {
                out = spec.withAdditionalHeaders(mapOf("Icy-MetaData" to "1"))
            }
            out
        }

        resolvingFactory = resolving
        player = ExoPlayer.Builder(app, renderers)
            .setLoadControl(TrackBuffer((Runtime.getRuntime().maxMemory() / 8).coerceIn(8L shl 20, 32L shl 20).toInt(), isTv))
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolving))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        player.repeatMode = Player.REPEAT_MODE_OFF
        AudioSpectrum.attach(processor)
        AudioSpectrum.setEQGains(LibraryStore.effectiveEQGains)
        ready = true
    }
}
