package com.adriano.lumemusic.audio

import com.adriano.lumemusic.i18n.L
import android.app.Application
import android.content.ComponentName
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.core.net.toUri
import android.os.SystemClock
import android.util.Log
import com.adriano.lumemusic.data.ArtworkStore
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.OfflineReserve
import com.adriano.lumemusic.data.ReservePolicy
import com.adriano.lumemusic.data.LyricsBundle
import com.adriano.lumemusic.data.RepeatMode
import com.adriano.lumemusic.data.SleepTimerOption
import com.adriano.lumemusic.data.SoundProfile
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.LyricsService
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.engine.SmartRadio
import com.adriano.lumemusic.data.MusicStyle
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.theme.ArtworkColors
import com.adriano.lumemusic.ui.theme.ArtworkPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/** Relógio isolado de reprodução: só as telas que mostram o tempo recompõem. */
object PlaybackClock {
    var currentTime by mutableDoubleStateOf(0.0)
    var duration by mutableDoubleStateOf(0.0)
}

/**
 * Controlador principal de reprodução (porta de AudioPlayer.swift): fila, aleatório, repetir, crossfade,
 * EQ, velocidade, timer de dormir, rádio automático, letras sincronizadas e tela de bloqueio (MediaSession).
 * A fila é do Lume; o ExoPlayer toca um item por vez.
 */
object AudioPlayer {
    private const val LONG_PAUSE_MS = 5 * 60_000L
    private const val SAVE_EVERY_MS = 15_000L
    private lateinit var app: Application
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + com.adriano.lumemusic.engine.LumeCoroutineHandler)
    private val player get() = PlayerHolder.player

    var currentTrack by mutableStateOf<Track?>(null); private set
    var queue by mutableStateOf<List<Track>>(emptyList()); private set
    var currentIndex by mutableIntStateOf(0); private set
    var isPlaying by mutableStateOf(false); private set
    var isLoading by mutableStateOf(false); private set
    private var shuffleState by mutableStateOf(false)
    /** Aleatório de verdade: ligar reordena a fila (já tocadas + resto embaralhado); desligar restaura a ordem original. */
    var shuffleEnabled: Boolean
        get() = shuffleState
        set(v) { setShuffle(v) }
    var repeatMode by mutableStateOf(RepeatMode.OFF)
    var autoplayRadio by mutableStateOf(true)
    var playbackRate by mutableFloatStateOf(1f); private set
    var errorToast by mutableStateOf<String?>(null)

    var palette by mutableStateOf(ArtworkPalette.Fallback); private set
    var currentAnimatedArtURL by mutableStateOf<String?>(null); private set
    var lyrics by mutableStateOf<LyricsBundle?>(null); private set
    var isLoadingLyrics by mutableStateOf(false); private set
    var isTranslatingLyrics by mutableStateOf(false); private set
    var showTranslation by mutableStateOf(false)
    var currentBitrateLabel by mutableStateOf("AAC"); private set
    var liveRadioNowPlaying by mutableStateOf<String?>(null); private set
    var currentArtwork by mutableStateOf(""); private set
    var contextTitle by mutableStateOf(""); private set

    var sleepTimerOption by mutableStateOf(SleepTimerOption.OFF); private set
    var sleepRemainingSeconds by mutableIntStateOf(0); private set
    var sessionHistory by mutableStateOf<List<Track>>(emptyList()); private set

    var varispeed = 1f; private set
    private var pollJob: Job? = null
    private var sleepJob: Job? = null
    private var lyricsJob: Job? = null
    private var artJob: Job? = null
    private var prefetchJob: Job? = null
    private var advanceJob: Job? = null
    private var fadeJob: Job? = null
    private var radioJob: Job? = null
    private var radioMetadataJob: Job? = null
    @Volatile private var lastExoMetaAtMs = 0L
    private var radioJobGen = 0
    private var fetchingGeneration: Int? = null
    /** A música que a pessoa escolheu para começar (modo "única + rádio"): ancora o estilo da rádio. Null = fila de lista (a âncora vira a última da lista). */
    private var radioAnchor: Track? = null
    /** A rádio está buscando faixas agora (a Fila mostra "Buscando músicas parecidas…"). */
    var radioLoading by mutableStateOf(false); private set
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    /** Geração de reprodução: sobe a cada faixa iniciada. Tarefas assíncronas antigas (rádio, avanço, fade) são descartadas se ela mudou. */
    private var playGeneration = 0
    private var crossfadeTriggered = false
    private var bufferingSince = 0L
    private var stallRetries = 0
    private var lastGoodPlaybackMs = 0L
    private val startup = StartupWatch(com.adriano.lumemusic.BuildConfig.TV_EDITION)
    private var shouldFadeInNext = false
    private var crossfadeMixJob: Job? = null
    private var auxPrewarmedTrackId: String? = null
    /** ID resolvido em LibraryStore quando a faixa atual está tocando de arquivo local offline. */
    private var playingLocalTrackId: String? = null
    private var playingReserve: File? = null
    private var reserveQueue = false
    private val localOnly get() = LibraryStore.offlineMode || OfflineReserve.disconnected
    private fun availableLocally(t: Track) = t.deviceAudio || LibraryStore.isDownloaded(t) || OfflineReserve.file(t) != null
    private var auxCrossfading = false
    private var started = false

    // P1/P2/P4: histórico real do "voltar", fila original do aleatório, crédito de "ouvida de verdade", sessão restaurada
    private val history = QueueLogic.PlayHistory()
    private var originalQueue: List<Track> = emptyList()
    private val playedKeys = LinkedHashSet<String>()
    private var playOrigin = QueueLogic.Origin.EXPLICIT
    private var listenedSec = 0.0
    private var playRecorded = false
    private var lastTickAtMs = 0L
    private var restoredPositionMs = 0L
    private var pausedAtMs = 0L
    private var lastSaveAtMs = 0L
    private val earlyEndRetries = HashMap<String, Int>()
    private val errorRetries = HashMap<String, Int>()
    private var artBytesJob: Job? = null
    private var baseArtBytes: ByteArray? = null
    private var baseArtTrackId: String? = null
    private var baseArtUrl: String = ""

    /** Faixas que realmente começaram a tocar (a mais recente por último). */
    val playHistory: List<Track> get() = history.snapshot()

    private var television = false
    fun init(application: Application) {
        if (started) return
        started = true
        app = application
        television = com.adriano.lumemusic.link.LumeLink.isTvDevice(application)
        PlayerHolder.init(application)
        AudioPrefs.init(application)
        LoudnessStore.init(application)
        StreamResolver.onResolved = { trackId, vid, bitrate, itag, loudnessDb ->
            scope.launch {
                if (loudnessDb != null) {
                    LoudnessStore.put(trackId, loudnessDb)
                    if (currentTrack?.id == trackId) { currentLoudnessDb = loudnessDb; updateGain() }
                }
                LibraryStore.updateVideoId(vid, trackId)
                if (currentTrack?.id == trackId) {
                    currentTrack = currentTrack?.copy(videoId = vid)
                    val idx = queue.indexOfFirst { it.id == trackId }
                    if (idx >= 0) queue = queue.toMutableList().also { it[idx] = it[idx].copy(videoId = vid) }
                    currentBitrateLabel = if (itag == 140) L("AAC · Áudio puro") else L("AAC · Estéreo")
                }
            }
        }
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { syncState(); if (state == Player.STATE_ENDED) onEnded() }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && auxCrossfading) { cancelDualDeckCrossfade(); applyVolume(); crossfadeTriggered = false }
                syncState()
            }
            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) { syncState() }
            override fun onIsPlayingChanged(isPlaying: Boolean) { syncState() }
            override fun onPlayerError(error: PlaybackException) { handleError(error) }
            override fun onMetadata(metadata: Metadata) { handleRadioMetadata(metadata) }
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) { handleRadioMediaMetadata(mediaMetadata) }
        })
        applyVolume()
        applyAudioPrefs()
        restoreLastSession()
    }

    /** Conecta a sessão de mídia sob demanda no primeiro play (em vez de disparar no Application.onCreate). */
    private fun ensureMediaSession() {
        if (controllerFuture != null) return
        try {
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            controllerFuture = MediaController.Builder(app, token).buildAsync()
        } catch (_: Exception) {}
    }

    // ---------------- Volume igual / limitador / pular silêncio ----------------

    var karaokeEnabled by mutableStateOf(false); private set

    private var currentLoudnessDb: Double? = null
    private var silenceJob: Job? = null
    private var silenceEpoch = -1
    private var silenceOrigin = 0.0
    private var silencePendingEpoch = -1
    private var silencePendingSinceMs = 0L

    fun setNormalizeVolume(on: Boolean) { AudioPrefs.updateNormalize(on); updateGain() }

    fun setSkipSilence(on: Boolean) { AudioPrefs.updateSkipSilence(on); applyAudioPrefs() }

    fun refreshAudioPrefs() { applyAudioPrefs() }

    fun toggleKaraoke() {
        karaokeEnabled = !karaokeEnabled
        PlayerHolder.processor.setKaraoke(karaokeEnabled)
        Haptics.selection()
    }

    private fun applyAudioPrefs() {
        updateGain()
        AudioSpectrum.setEQGains(LibraryStore.effectiveEQGains)
        applyVolume()
        val smartXf = LibraryStore.crossfadeSeconds < 0.0
        PlayerHolder.processor.setSilenceWatch(AudioPrefs.skipSilence || smartXf)
        if (AudioPrefs.skipSilence) {
            if (silenceJob?.isActive != true) {
                silenceEpoch = -1; silencePendingEpoch = -1
                silenceJob = scope.launch { while (isActive) { delay(if (isPlaying) 100L else 1000L); try { silenceTick() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {} } }
            }
        } else { silenceJob?.cancel(); silenceJob = null }
    }

    /** Ganho = -loudnessDb limitado a [-12, +6] dB (0 dB sem dado ou com o recurso desligado). */
    private fun updateGain() {
        val db = if (AudioPrefs.normalize) AudioDsp.normalizationGainDb(currentLoudnessDb) else 0.0
        PlayerHolder.processor.setNormalizationGainDb(db)
    }

    /**
     * "Pular silêncio": o processador de áudio só MEDE (variáveis @Volatile); a decisão fica aqui, a cada 100 ms,
     * e só vale para o começo e o fim da faixa (ver [SilencePolicy]) — pausas no meio da música nunca são tocadas.
     */
    private fun silenceTick() {
        if (!AudioPrefs.skipSilence || crossfadeTriggered) return
        val p = player
        if (p.mediaItemCount == 0 || !p.isPlaying) return
        val m = PlayerHolder.processor.silence
        val pos = p.currentPosition / 1000.0
        val epoch = m.epoch
        if (silencePendingEpoch >= 0) {
            // acabamos de pular: ignora as medidas antigas até o medidor recomeçar (flush do seek)
            if (epoch == silencePendingEpoch && System.currentTimeMillis() - silencePendingSinceMs < 1500) return
            silencePendingEpoch = -1
        }
        if (epoch != silenceEpoch) { silenceEpoch = epoch; silenceOrigin = pos; return }
        val dur = p.duration.takeIf { it > 0 && it != androidx.media3.common.C.TIME_UNSET }?.let { it / 1000.0 } ?: return
        when (val d = SilencePolicy.decide(pos, dur, m.silentRunSec, m.processedSec, silenceOrigin)) {
            SilenceDecision.None -> {}
            is SilenceDecision.SkipTo -> {
                silencePendingEpoch = epoch; silencePendingSinceMs = System.currentTimeMillis()
                PlaybackClock.currentTime = d.seconds
                p.seekTo((d.seconds * 1000).toLong())
            }
            SilenceDecision.NextTrack -> finishTrackEarly()
        }
    }

    /** Fim em silêncio: segue o mesmo caminho do fim natural (timer de dormir, repetir 1, crossfade, fila, rádio). */
    private fun finishTrackEarly() {
        if (crossfadeTriggered) return
        crossfadeTriggered = true
        when {
            sleepTimerOption == SleepTimerOption.END_OF_TRACK -> {
                sleepTimerOption = SleepTimerOption.OFF; sleepRemainingSeconds = 0
                player.pause(); syncState()
            }
            repeatMode == RepeatMode.ONE -> { crossfadeTriggered = false; silenceEpoch = -1; player.seekTo(0); player.play() }
            else -> {
                val hasNext = currentIndex + 1 < queue.size || repeatMode == RepeatMode.ALL || autoplayRadio
                if (LibraryStore.crossfadeSeconds > 0 && hasNext) shouldFadeInNext = true
                advance(QueueLogic.Origin.AUTO)
            }
        }
    }

    // ---------------- Estado ----------------

    private fun syncState() {
        val p = player
        val playing = p.playWhenReady &&
            p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)
        val wasPlaying = isPlaying
        if (isPlaying != playing) isPlaying = playing
        if (wasPlaying && !playing && currentTrack != null && p.mediaItemCount > 0) {
            if (!p.playWhenReady) pausedAtMs = SystemClock.elapsedRealtime()
            saveSession()
        }
        val loading = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady
        if (!playing) startup.reset()
        if (!loading) bufferingSince = 0L
        else if (bufferingSince == 0L) bufferingSince = SystemClock.elapsedRealtime()
        if (isLoading != loading && currentTrack != null) isLoading = loading
        if (p.isPlaying) startPolling() else if (!playing) stopPolling()
        else startPolling()
        val d = p.duration
        if (d > 1000) PlaybackClock.duration = d / 1000.0
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            val interval = if (television) 250L else 150L
            while (isActive) {
                // Um erro num tick não pode parar a barra de progresso para sempre (o handler do escopo mataria o laço).
                try { tick() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {}
                delay(interval)
            }
        }
    }

    private fun stopPolling() { pollJob?.cancel(); pollJob = null; tick(); lastTickAtMs = 0L }

    private fun baseVolume(): Float = if (LibraryStore.soundProfile == SoundProfile.NIGHT) 0.72f else 1f
    private fun applyVolume() { try { player.volume = baseVolume() } catch (_: Exception) {} }

    private fun tick() {
        val p = player
        if (p.mediaItemCount == 0) return
        val sec = p.currentPosition / 1000.0
        if (sec.isFinite() && sec >= 0) PlaybackClock.currentTime = sec
        val d = p.duration
        if (d > 1000) PlaybackClock.duration = d / 1000.0
        currentTrack?.let { tr ->
            if (tr.sourceService == "Podcast" && isPlaying && PlaybackClock.duration > 15.0) {
                com.adriano.lumemusic.ui.screens.PodcastStore.recordProgress(tr.id, PlaybackClock.currentTime, PlaybackClock.duration)
            }
        }
        val current = currentTrack
        // Alguns dispositivos deixam o relógio do áudio local avançar após o fim
        // sem sinalizar STATE_ENDED. Nunca usar a duração estimada do catálogo.
        if (playingReserve != null && !auxCrossfading && p.isPlaying &&
            p.currentMediaItem?.mediaId == current?.id && ReservePolicy.exceededEnd(p.currentPosition, d)) {
            p.pause()
            onEnded()
            return
        }
        val activeSong = current != null && p.playWhenReady &&
            p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            p.currentMediaItem?.mediaId == current.id && !auxCrossfading &&
            current.sourceService != "Podcast" && current.sourceService != "Radio" &&
            !current.deviceAudio && playingLocalTrackId == null && playingReserve == null && !localOnly
        val now = SystemClock.elapsedRealtime()
        if (activeSong && p.isPlaying) {
            if (lastGoodPlaybackMs == 0L) lastGoodPlaybackMs = now
            else if (stallRetries > 0 && now - lastGoodPlaybackMs > 20_000L) stallRetries = 0
        } else if (!activeSong || p.playbackState != Player.STATE_READY) {
            lastGoodPlaybackMs = 0L
        }
        val clockFrozen = startup.stalled(now, p.currentPosition, activeSong &&
            (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING))
        if (current != null && activeSong && (clockFrozen ||
            (bufferingSince > 0 && p.playbackState == Player.STATE_BUFFERING && now - bufferingSince > 15_000L))) {
            bufferingSince = 0L
            lastGoodPlaybackMs = 0L
            if (stallRetries >= 2) {
                p.stop()
                failPlayback()
            } else {
                stallRetries++
                current.videoId?.let { MusicEngine.reportStreamFailed(it) }
                beginPlayback(current, p.currentPosition.coerceAtLeast(0))
            }
            return
        }
        creditListening(p)
        if (sleepTimerOption == SleepTimerOption.END_OF_TRACK) {
            sleepRemainingSeconds = maxOf(0, (PlaybackClock.duration - PlaybackClock.currentTime).toInt())
        }
        val rawXf = LibraryStore.crossfadeSeconds
        val smartXf = rawXf < 0.0
        val xf = if (smartXf) 4.5 else rawXf
        val dur = PlaybackClock.duration
        if (xf > 0 && repeatMode != RepeatMode.ONE && sleepTimerOption != SleepTimerOption.END_OF_TRACK && dur > xf + 2 && p.isPlaying && current?.sourceService !in listOf("Radio", "Podcast")) {
            val rem = dur - PlaybackClock.currentTime
            val base = baseVolume()
            val canAdvance = nextTrackForCrossfade() != null
            val m = PlayerHolder.processor.silence
            // Lume Seamless Mix (6.5): pré-aquece a próxima faixa no segundo deck ExoPlayer ~12s antes da transição!
            if (rem <= xf + 12.0 && !crossfadeTriggered && canAdvance) {
                prewarmAuxNextTrack()
            }
            val triggerSmart = smartXf && rem <= 16.0 && rem > xf && !crossfadeTriggered && canAdvance && (m.quietRunSec >= 0.75 || m.silentRunSec >= 0.75)
            val triggerWindow = rem <= xf && rem > 0.25 && !crossfadeTriggered && canAdvance
            if (triggerSmart || triggerWindow) {
                crossfadeTriggered = true
                val mixDur = minOf(xf, maxOf(1.5, rem))
                startDualDeckCrossfade(mixDur, base)
            } else if (!crossfadeTriggered && !auxCrossfading && sleepRemainingSeconds == 0 && fadeJob?.isActive != true) {
                p.volume = base
            }
        }
    }

    private fun nextTrackForCrossfade(): Track? = when {
        currentIndex + 1 < queue.size -> queue[currentIndex + 1]
        repeatMode == RepeatMode.ALL && queue.isNotEmpty() -> queue[0]
        else -> null
    }

    private fun cancelDualDeckCrossfade() {
        crossfadeMixJob?.cancel(); crossfadeMixJob = null
        auxCrossfading = false
        auxPrewarmedTrackId = null
        runCatching {
            PlayerHolder.auxPlayer?.let { aux ->
                aux.pause()
                aux.clearMediaItems()
            }
        }
    }

    private fun prewarmAuxNextTrack() {
        val next = nextTrackForCrossfade() ?: return
        if (next.sourceService == "Radio" || next.sourceService == "Podcast") return
        if (auxPrewarmedTrackId == next.id) return
        auxPrewarmedTrackId = next.id
        runCatching {
            val aux = PlayerHolder.ensureAuxPlayer()
            aux.setMediaItem(buildItem(next), 0L)
            aux.volume = 0f
            aux.playWhenReady = false
            aux.prepare()
        }
    }

    /**
     * Lume Seamless Mix (Android 6.5): crossfade sobreposto real em 2 decks ExoPlayer com curva equal-power (cos/sin) a 30 Hz.
     * Deck A (`player`) continua tocando enquanto Deck B (`auxPlayer`) entra suave e sem silêncio, transferindo ao final.
     */
    private fun startDualDeckCrossfade(mixDurSec: Double, base: Float) {
        val next = nextTrackForCrossfade()
        if (next == null || next.sourceService == "Radio" || next.sourceService == "Podcast") {
            return
        }
        crossfadeMixJob?.cancel()
        val gen = playGeneration
        auxCrossfading = true
        crossfadeMixJob = scope.launch {
            try {
                val aux = PlayerHolder.ensureAuxPlayer()
                if (auxPrewarmedTrackId != next.id || aux.mediaItemCount == 0) {
                    auxPrewarmedTrackId = next.id
                    aux.setMediaItem(buildItem(next), 0L)
                    aux.volume = 0.001f
                    aux.prepare()
                }
                aux.volume = 0.001f
                aux.playbackParameters = player.playbackParameters
                aux.playWhenReady = true
                // Aguarda deck B ficar pronto (máx 2s) enquanto deck A continua tocando normalmente!
                val waitStart = SystemClock.elapsedRealtime()
                while (gen == playGeneration && !aux.isPlaying && aux.playerError == null && SystemClock.elapsedRealtime() - waitStart < 2000L) {
                    delay(30)
                }
                if (gen != playGeneration) return@launch

                if (!aux.isPlaying || !player.playWhenReady || nextTrackForCrossfade()?.id != next.id) {
                    throw IllegalStateException("Próxima faixa indisponível")
                }
                val remaining = (player.duration - player.currentPosition) / 1000.0 / player.playbackParameters.speed
                val clamped = minOf(remaining, mixDurSec).coerceIn(0.2, 12.0)
                val steps = maxOf(6, (clamped * 30.0).toInt())
                val stepMs = maxOf(16L, ((clamped * 1000.0) / steps).toLong())
                val startVolA = player.volume.coerceIn(0.05f, base)
                for (step in 1..steps) {
                    delay(stepMs)
                    if (gen != playGeneration) return@launch
                    if (!aux.isPlaying || nextTrackForCrossfade()?.id != next.id || !player.playWhenReady) throw IllegalStateException("Transição interrompida")
                    val p = step.toDouble() / steps.toDouble()
                    val angle = p * (kotlin.math.PI / 2.0)
                    player.volume = (startVolA * kotlin.math.cos(angle)).toFloat().coerceAtLeast(0f)
                    aux.volume = (base * kotlin.math.sin(angle)).toFloat().coerceIn(0f, base)
                }
                if (gen != playGeneration) return@launch
                val handoffPos = aux.currentPosition.coerceAtLeast(0L)
                // Transfere a faixa B já em andamento para o deck principal na posição exata
                shouldFadeInNext = false
                if (currentIndex + 1 < queue.size) currentIndex++ else currentIndex = 0
                startCurrentTrack(QueueLogic.Origin.AUTO, resumeMs = handoffPos)
                val handoffGen = playGeneration
                // O deck auxiliar cobre o preparo do principal, sem sobrepor os dois no volume máximo.
                player.volume = 0f
                val start = SystemClock.elapsedRealtime()
                while (!player.isPlaying && playGeneration == handoffGen && player.playWhenReady &&
                    SystemClock.elapsedRealtime() - start < 1500L) delay(20)
                if (playGeneration != handoffGen) return@launch
                // Compensa o tempo gasto para abrir a mídia enquanto o auxiliar continua tocando.
                if (aux.isPlaying && aux.currentPosition - player.currentPosition > 100L && player.playWhenReady) {
                    val target = aux.currentPosition + (180L * aux.playbackParameters.speed).toLong()
                    player.seekTo(target)
                    val syncStart = SystemClock.elapsedRealtime()
                    while (playGeneration == handoffGen && player.playWhenReady && aux.isPlaying &&
                        SystemClock.elapsedRealtime() - syncStart < 850L &&
                        (!player.isPlaying || player.currentPosition > aux.currentPosition + 50)) delay(15)
                }
                if (playGeneration != handoffGen) return@launch
                if (com.adriano.lumemusic.BuildConfig.DEBUG) Log.i("LumeAudio", "Transição: diferença de posição = ${aux.currentPosition - player.currentPosition} ms")
                aux.pause()
                aux.clearMediaItems()
                auxPrewarmedTrackId = null
                auxCrossfading = false
                applyVolume()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                auxCrossfading = false
                auxPrewarmedTrackId = null
                PlayerHolder.auxPlayer?.let { it.pause(); it.clearMediaItems() }
                applyVolume()
                if (gen == playGeneration && player.playbackState == Player.STATE_ENDED && player.playWhenReady) advance(QueueLogic.Origin.AUTO)
            }
        }
    }

    // ---------------- Comandos ----------------

    fun displayArtwork(t: Track): String = ArtworkStore.url(t)

    /** Escolha explícita da pessoa (toque, carro, widget): conta como ouvida na hora. Não apaga o histórico do "voltar". */
    /**
     * Toque numa música de uma lista MISTURADA: ela toca sozinha e a rádio (parecida com ELA) é pedida na hora, em paralelo com o áudio,
     * para a "próxima" sair instantânea. Sem rádio (desligada ou modo offline) cai no comportamento de lista.
     */
    fun playSingle(track: Track, fallbackList: List<Track>? = null, context: String? = null) {
        if (MusicStyle.hidden(track)) { errorToast = L("Artista bloqueado"); return }
        reserveQueue = false
        if (track.deviceAudio || !autoplayRadio || localOnly) {
            val localList = if (OfflineReserve.enabled && localOnly) fallbackList?.filter(::availableLocally) else fallbackList
            play(track, localList, context)
            return
        }
        val seed = track.copy(radioGenre = null)
        LibraryStore.register(seed)
        contextTitle = context ?: ("Parecidas com " + seed.title)   // chave em português, traduzida na tela (contextLabel)
        radioAnchor = seed
        queue = listOf(seed); originalQueue = queue; currentIndex = 0
        startCurrentTrack(QueueLogic.Origin.EXPLICIT, resumeMs = LibraryStore.consumeLinkPosition(seed))
    }

    /** Escolhe o modo pela origem do toque: listas coerentes seguem a lista; as misturadas viram "única + rádio". */
    fun playFrom(track: Track, queue: List<Track>?, source: QueueLogic.QueueSource, context: String? = null) {
        if (track.radioGenre != null && !queue.isNullOrEmpty() && autoplayRadio && repeatMode == RepeatMode.OFF && !localOnly && !track.deviceAudio) {
            play(track, SmartRadio.opening(track, queue), context)
        } else if (source.continuesList) play(track, queue, context) else playSingle(track, queue, context)
    }

    fun play(track: Track, list: List<Track>? = null, context: String? = null, reserve: Boolean = false, linkResumeMs: Long = 0L) {
        if (MusicStyle.hidden(track)) { errorToast = L("Artista bloqueado"); return }
        reserveQueue = reserve
        radioAnchor = track.takeIf { it.radioGenre != null }
        if (context != null) contextTitle = context else if (list == null || list.size == 1) contextTitle = ""
        LibraryStore.register(track)
        if (!list.isNullOrEmpty()) {
            LibraryStore.registerAll(list)
            // sem repetidas (por id e por título|artista); a faixa escolhida sempre fica
            val chart = !reserve && !localOnly && track.radioGenre != null
            val clean = QueueLogic.dedupe(if (list.any { it.id == track.id }) list else listOf(track) + list, track)
                .filter { !MusicStyle.hidden(it) && (!chart || it.radioGenre == track.radioGenre) }
            originalQueue = clean
            if (shuffleState) {
                queue = QueueLogic.shuffledFresh(clean, track)
                currentIndex = 0
            } else {
                queue = clean
                currentIndex = clean.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
            }
        } else {
            val idx = queue.indexOfFirst { it.id == track.id }
            if (idx >= 0) currentIndex = idx else { queue = listOf(track); currentIndex = 0; originalQueue = queue }
        }
        startCurrentTrack(QueueLogic.Origin.EXPLICIT, resumeMs = linkResumeMs)
    }

    fun playNextInQueue(track: Track, remote:Boolean=false) {
        if(track.sourceService=="Radio" || track.videoId?.startsWith("radio:")==true || currentTrack?.id==track.id) return
        if(remote && currentTrack?.sourceService=="Radio") return
        if (MusicStyle.hidden(track)) { errorToast = L("Artista bloqueado"); return }
        LibraryStore.register(track)
        if(!remote) {
            com.adriano.lumemusic.link.LumeLink.record(track)
            com.adriano.lumemusic.ui.AppModel.showToast(L("Toca a seguir: {0}", track.title))
        }
        if (queue.isEmpty()) {
            if(!remote) play(track)
            else { queue=listOf(track); originalQueue=queue; currentIndex=0; currentTrack=track; saveSession() }
            return
        }
        val (updated,index)=QueueLogic.moveNext(queue,currentIndex,track)
        queue=updated
        currentIndex=index
        scheduleNextTrackPrefetch()
        saveSession()
        if (!remote) Haptics.light()
    }

    fun addToQueue(track: Track) {
        if (MusicStyle.hidden(track)) { errorToast = L("Artista bloqueado"); return }
        LibraryStore.register(track)
        if (queue.isEmpty()) { play(track); return }
        if (QueueLogic.freshOnly(queue, listOf(track)).isNotEmpty()) queue = queue + track
        Haptics.light()
    }

    fun refreshArtistBlock() {
        cancelDualDeckCrossfade()
        val old = currentIndex
        val here = currentTrack
        val before = queue.take(old.coerceAtLeast(0)).count { !MusicStyle.hidden(it) }
        queue = queue.filterNot(MusicStyle::hidden)
        originalQueue = originalQueue.filterNot(MusicStyle::hidden)
        currentIndex = before.coerceAtMost(queue.lastIndex)
        if (here != null && MusicStyle.hidden(here)) {
            val resume = player.playWhenReady
            playGeneration++
            player.pause()
            player.clearMediaItems()
            currentTrack = null
            if (resume && before in queue.indices) startCurrentTrack(QueueLogic.Origin.AUTO)
            else { currentIndex = -1; syncState() }
        }
    }

    fun togglePlayPause() {
        val cur = currentTrack
        if (player.mediaItemCount == 0) {
            if (cur != null) {
                // Sessão restaurada (ou player vazio): resolve o stream de novo e continua da posição salva.
                val resume = restoredPositionMs
                restoredPositionMs = 0L
                if (queue.getOrNull(currentIndex)?.id != cur.id) {
                    val i = queue.indexOfFirst { it.id == cur.id }
                    if (i >= 0) currentIndex = i else { queue = listOf(cur); currentIndex = 0; originalQueue = queue }
                }
                startCurrentTrack(QueueLogic.Origin.EXPLICIT, resumeMs = resume)
            } else LibraryStore.recentTracks.takeIf { it.isNotEmpty() }?.let { playSingle(it.first(), it, L("Recentes")) }
            return
        }
        Haptics.light()
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE) {
            player.pause()
            pausedAtMs = SystemClock.elapsedRealtime()
        } else {
            val posMs = (PlaybackClock.currentTime * 1000).toLong().coerceAtLeast(0L)
            if (player.playbackState == Player.STATE_IDLE && cur != null) {
                // O item falhou/expirou: resolve o stream de novo e continua da posição (nunca outra música).
                errorRetries.remove(cur.id); earlyEndRetries.remove(cur.id)
                cur.videoId?.let { MusicEngine.invalidateStream(it) }
                startCurrentTrack(QueueLogic.Origin.EXPLICIT, resumeMs = posMs)
                return
            }
            val longPause = pausedAtMs > 0 && SystemClock.elapsedRealtime() - pausedAtMs > LONG_PAUSE_MS
            if (longPause && cur != null && player.playbackState != Player.STATE_ENDED && !availableLocally(cur)) {
                // Pausada há mais de 5 min: o endereço do áudio pode ter expirado; reabre no mesmo ponto (usa o cache se ainda vale).
                beginPlayback(cur, posMs)
                pausedAtMs = 0L
                return
            }
            pausedAtMs = 0L
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
        syncState()
    }

    /** "Continuar ouvindo": o cartão da última sessão. Pausada/restaurada → toca da posição salva; já tocando → abre o Tocando agora. */
    fun continueSession() {
        if (currentTrack == null) return
        if (player.mediaItemCount == 0 || !isPlaying) togglePlayPause() else AppModel.openPlayer()
    }

    fun seek(seconds: Double) {
        cancelDualDeckCrossfade(); crossfadeTriggered = false; applyVolume()
        val max = if (PlaybackClock.duration > 0) PlaybackClock.duration else seconds
        val c = seconds.coerceIn(0.0, max)
        PlaybackClock.currentTime = c
        if (player.mediaItemCount == 0 && currentTrack != null) { restoredPositionMs = (c * 1000).toLong(); return }   // sessão restaurada, ainda pausada
        player.seekTo((c * 1000).toLong())
    }

    /** Botão "próxima" (e controles externos): conta como ouvida só depois de 30 s ou metade da faixa. */
    fun nextTrack() = advance(QueueLogic.Origin.MANUAL_SKIP)

    /** Próxima faixa. A ordem já está na fila (aleatório = fila reordenada): nunca sorteia índice da fila inteira. */
    private fun advance(origin: QueueLogic.Origin) {
        if (queue.isEmpty()) return
        if (origin != QueueLogic.Origin.AUTO) Haptics.light()
        if (currentIndex + 1 < queue.size) { currentIndex += 1; startCurrentTrack(origin) }
        else if (repeatMode == RepeatMode.ALL) {
            if (shuffleState && queue.size > 1) {
                val r = QueueLogic.reshuffleForRepeat(queue, currentTrack?.id)
                queue = r.queue; currentIndex = r.index
            } else currentIndex = 0
            startCurrentTrack(origin)
        }
        else if (autoplayRadio && !reserveQueue && !localOnly) {
            val cur = currentTrack
            if (cur != null && !cur.deviceAudio && cur.sourceService != "Podcast" && cur.sourceService != "Radio") {
                // Um avanço pendente por vez (crossfade + fim natural da faixa não podem disparar dois), e só vale
                // se nenhuma outra faixa foi iniciada enquanto a rádio buscava (senão pularia a música que o usuário escolheu).
                if (advanceJob?.isActive == true) return
                val gen = playGeneration
                advanceJob = scope.launch {
                    if (radioJob?.isActive == true && radioJobGen == gen) {
                        try { radioJob?.join() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {}
                    }
                    if (gen != playGeneration) return@launch
                    if (currentIndex + 1 >= queue.size) appendRadio(cur, gen)
                    if (gen != playGeneration) return@launch
                    if (currentIndex + 1 < queue.size) { currentIndex += 1; startCurrentTrack(origin) }
                    else { player.pause(); syncState() }
                }
            } else { player.pause(); syncState() }
        } else { player.pause(); syncState() }
    }

    /** "Voltar": reinicia a faixa se já passou de 3,5 s; senão volta para a música que REALMENTE tocou antes (pilha de até 100). */
    fun previousTrack() {
        Haptics.light()
        if (PlaybackClock.currentTime > QueueLogic.PREVIOUS_RESTART_SEC) { seek(0.0); return }
        if (queue.isEmpty()) return
        val prev = history.pop(currentTrack)
        if (prev != null) {
            val r = QueueLogic.jumpBack(queue, currentIndex, prev)
            queue = r.queue
            currentIndex = r.index
            startCurrentTrack(QueueLogic.Origin.MANUAL_SKIP, fromBack = true)
            return
        }
        // pilha vazia: comportamento antigo
        if (currentIndex > 0) { currentIndex -= 1; startCurrentTrack(QueueLogic.Origin.MANUAL_SKIP, fromBack = true) }
        else if (repeatMode == RepeatMode.ALL) { currentIndex = queue.size - 1; startCurrentTrack(QueueLogic.Origin.MANUAL_SKIP, fromBack = true) }
        else seek(0.0)
    }

    // ---------------- Aleatório ----------------

    private fun setShuffle(on: Boolean) {
        if (on == shuffleState) return
        shuffleState = on
        if (queue.isEmpty()) { originalQueue = emptyList(); return }
        val curId = currentTrack?.id
        if (on) {
            originalQueue = queue
            val ci = queue.indexOfFirst { it.id == curId }.takeIf { it >= 0 } ?: currentIndex
            queue = QueueLogic.shuffleAfter(queue, ci)
            currentIndex = ci.coerceIn(0, queue.lastIndex)
        } else {
            val r = QueueLogic.unshuffle(originalQueue, queue, curId)
            queue = r.queue; currentIndex = r.index
            originalQueue = emptyList()
        }
        if (currentTrack != null) scheduleNextTrackPrefetch()
    }

    /** Título do contexto no idioma atual (o que fica guardado/restaurado é a chave em português). */
    fun contextLabel(): String {
        val c = contextTitle
        if (c.isEmpty()) return ""
        if (c.startsWith("Rádio · ")) return L("Rádio · {0}", c.removePrefix("Rádio · "))
        if (c.startsWith("Busca: ")) return L("Busca: {0}", c.removePrefix("Busca: "))
        if (c.startsWith("Parecidas com ")) return L("Parecidas com {0}", c.removePrefix("Parecidas com "))
        return L(c)
    }

    fun startRadio(track: Track) {
        if (MusicStyle.hidden(track)) { errorToast = L("Artista bloqueado"); return }
        autoplayRadio = true
        playSingle(track, listOf(track), "Rádio · " + LibraryStore.mainArtist(track.artist))   // guardado em português; traduzido na tela (contextLabel)
        AppModel.showToast(L("Rádio de {0} ligada", track.title))
    }

    fun moveQueue(from: Int, to: Int) {
        if (from !in queue.indices) return
        val q = queue.toMutableList()
        val clampedTo = to.coerceIn(0, q.size - 1)
        if (from == clampedTo) return
        val item = q.removeAt(from)
        q.add(clampedTo, item)
        queue = q
        currentIndex = when {
            currentIndex == from -> clampedTo
            from < currentIndex && clampedTo >= currentIndex -> currentIndex - 1
            from > currentIndex && clampedTo <= currentIndex -> currentIndex + 1
            else -> currentIndex
        }
    }

    fun removeFromQueue(index: Int) {
        if (index !in queue.indices || index == currentIndex) return
        queue = queue.toMutableList().also { it.removeAt(index) }
        if (index < currentIndex) currentIndex -= 1
    }

    fun leaveTvProfile() {
        cancelDualDeckCrossfade()
        listOf(lyricsJob,artJob,prefetchJob,advanceJob,fadeJob,radioJob,radioMetadataJob).forEach { it?.cancel() }
        player.stop()
        player.clearMediaItems()
        currentTrack = null
        currentIndex = 0
        currentArtwork = ""
        queue = emptyList()
        originalQueue = emptyList()
        sessionHistory = emptyList()
        radioAnchor = null
        SessionStore.forget(app)
    }

    fun clearUpcoming() {
        val cur = currentTrack ?: return
        queue = listOf(cur); currentIndex = 0
    }

    /** Fader de pitch do toca-discos: varispeed (tempo e tom mudam juntos). */
    fun setVarispeed(rate: Float) {
        varispeed = rate
        playbackRate = rate
        player.playbackParameters = PlaybackParameters(rate, rate)
    }

    fun setRate(rate: Float) {
        varispeed = 1f
        playbackRate = rate
        player.playbackParameters = PlaybackParameters(rate, 1f)
    }

    fun reloadLyrics() {
        val track = currentTrack ?: return
        lyricsJob?.cancel()
        lyricsJob = scope.launch {
            isLoadingLyrics = true
            LyricsService.forgetMiss(track)
            val fetched = LyricsService.fetchLyrics(track)
            if (currentTrack?.id != track.id) return@launch
            lyrics = fetched; isLoadingLyrics = false
        }
    }

    fun jumpToQueueIndex(i: Int) { if (i in queue.indices) { currentIndex = i; startCurrentTrack(QueueLogic.Origin.EXPLICIT) } }

    fun applySoundProfile(profile: SoundProfile, fromAutoRoute: Boolean = false) {
        LibraryStore.soundProfile = profile
        AudioSpectrum.setEQGains(LibraryStore.effectiveEQGains)
        applyVolume()
        if (!fromAutoRoute) {
            AudioRouteManager.recordProfile(profile)
            Haptics.selection()
        }
    }

    fun applyCustomEQ(gains: List<Float>) {
        LibraryStore.customEQGains = gains
        LibraryStore.soundProfile = SoundProfile.CUSTOM
        AudioSpectrum.setEQGains(gains)
        applyVolume()
    }

    // ---------------- Timer de dormir ----------------

    fun setSleepTimer(option: SleepTimerOption) {
        sleepJob?.cancel(); sleepJob = null
        sleepTimerOption = option
        when (option) {
            SleepTimerOption.OFF -> { sleepRemainingSeconds = 0; applyVolume() }
            SleepTimerOption.END_OF_TRACK -> sleepRemainingSeconds = maxOf(1, (PlaybackClock.duration - PlaybackClock.currentTime).toInt())
            else -> {
                sleepRemainingSeconds = option.minutes * 60
                sleepJob = scope.launch {
                    while (isActive) {
                        delay(1000)
                        if (!isPlaying) continue
                        if (sleepRemainingSeconds <= 1) {
                            sleepTimerOption = SleepTimerOption.OFF; sleepRemainingSeconds = 0
                            player.pause(); applyVolume(); syncState()
                            break
                        } else {
                            sleepRemainingSeconds -= 1
                            if (sleepRemainingSeconds <= 5) player.volume = baseVolume() * (sleepRemainingSeconds / 5f)
                        }
                    }
                }
            }
        }
        Haptics.selection()
    }

    // ---------------- Pipeline de início de faixa ----------------

    // Arte composta (vinil / fita K7) da tela de bloqueio: a capa simples vai primeiro, esta troca quando ficar pronta.
    private var lockArtJob: Job? = null
    private var lockArtBytes: ByteArray? = null
    private var lockArtTrackId: String? = null

    /** Sempre com a IMAGEM (JPEG ≤ 512 px), nunca só a URL: arte composta → capa já carregada → arte padrão do Lume. */
    private fun buildMetadata(track: Track): MediaMetadata {
        val md = MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).setAlbumTitle(track.album.ifEmpty { null })
        val bytes = lockArtBytes?.takeIf { lockArtTrackId == track.id }
            ?: baseArtBytes?.takeIf { baseArtTrackId == track.id }
            ?: PlayerArtwork.cachedBytes(track, currentArtwork)
            ?: if (television) null else PlayerArtwork.defaultBytes(track)
        if (bytes != null) md.setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        return md.build()
    }

    private fun buildItem(track: Track): MediaItem {
        val liveRadioUrl = if (track.sourceService == "Radio" && track.videoId?.startsWith("radio:") == true) track.videoId.removePrefix("radio:") else null
        val podcastUrl = if (track.sourceService == "Podcast" && track.videoId?.startsWith("podcast:") == true) track.videoId.removePrefix("podcast:") else null
        val resolvedDlId = if (liveRadioUrl == null) LibraryStore.resolvedDownloadedId(track) else null
        val localFile = resolvedDlId?.let { LibraryStore.localAudioFile(it) }
        val local = localFile != null && localFile.exists() && localFile.length() > 4096L
        val cached = if (local) null else OfflineReserve.file(track)
        val uri = when {
            track.deviceAudio -> StreamResolver.uriFor(track)
            liveRadioUrl != null -> android.net.Uri.parse(liveRadioUrl)
            local -> File(localFile!!.path).toUri()
            cached != null -> cached.toUri()
            podcastUrl != null -> android.net.Uri.parse(podcastUrl)
            else -> StreamResolver.uriFor(track)
        }
        return MediaItem.Builder().setMediaId(track.id).setUri(uri).setTag(if (!local && cached == null && !track.deviceAudio && liveRadioUrl == null && podcastUrl == null) "online-song" else "other").setMediaMetadata(buildMetadata(track)).build()
    }

    /** Atualiza apenas metadados/capa mantendo a URI atual do ExoPlayer (nunca reinicia a música se ela acabou de ser baixada). */
    private fun updateCurrentMetadata(track: Track) {
        try {
            val curItem = player.currentMediaItem ?: return
            if (player.mediaItemCount > 0 && curItem.mediaId == track.id) {
                player.replaceMediaItem(0, curItem.buildUpon().setMediaMetadata(buildMetadata(track)).build())
            }
        } catch (_: Exception) {}
    }

    /** Carrega a capa como imagem (resolvida → capa da faixa → miniatura do vídeo → padrão) e troca no sistema quando chegar. */
    internal fun reserveArtworkChanged() {
        val track = currentTrack ?: return
        val url = ArtworkStore.url(track)
        if (url == currentArtwork) return
        currentArtwork = url
        loadBaseArtwork(track)
        scheduleLockArtwork(track)
    }

    private fun loadBaseArtwork(track: Track) {
        val url = currentArtwork
        if (baseArtTrackId == track.id && baseArtUrl == url && baseArtBytes != null) return
        artBytesJob?.cancel()
        artBytesJob = scope.launch {
            if (television) delay(1200)
            val bytes = PlayerArtwork.load(app, track, url, maxSide = if (television) 320 else PlayerArtwork.MAX_SIDE)
            if (currentTrack?.id != track.id) return@launch
            baseArtBytes = bytes; baseArtTrackId = track.id; baseArtUrl = url
            updateCurrentMetadata(track)
        }
    }

    /** Redesenha a arte da tela de bloqueio (ex.: o estilo mudou nos Ajustes). */
    fun refreshLockScreenArtwork() { currentTrack?.let { scheduleLockArtwork(it) } }

    /** Desenhada uma vez por faixa+estilo, fora da thread principal; nunca atrasa o início da música. */
    private fun scheduleLockArtwork(track: Track) {
        lockArtJob?.cancel()
        if (television) return
        val style = LibraryStore.resolvedLockArtStyle
        // sem capa resolvida, a composição usa a capa da faixa ou a miniatura do vídeo (a padrão fica como base)
        val cover = currentArtwork.ifEmpty { ArtworkStore.url(track) }.ifEmpty { track.artworkURL }
            .ifEmpty { track.videoId?.takeIf { it.length == 11 }?.let { PlayerArtwork.videoThumb(it) } ?: "" }
        lockArtJob = scope.launch {
            val bytes = if (style == com.adriano.lumemusic.data.LockArtStyle.COVER) null else LockScreenArtwork.image(app, track, cover, style)
            if (currentTrack?.id != track.id) return@launch
            if (bytes == null && lockArtBytes == null) return@launch
            lockArtBytes = bytes; lockArtTrackId = if (bytes != null) track.id else null
            updateCurrentMetadata(track)
        }
    }

    /**
     * Começa a faixa do índice atual. [origin] decide quando ela vira "ouvida"; [fromBack] = a troca veio do "voltar"
     * (a faixa de antes NÃO é empilhada de novo); [resumeMs] > 0 = continuar de um ponto (sessão restaurada / stream expirado).
     */
    private fun startCurrentTrack(origin: QueueLogic.Origin = QueueLogic.Origin.EXPLICIT, fromBack: Boolean = false, resumeMs: Long = 0L) {
        if (currentIndex !in queue.indices) return
        val track = queue[currentIndex]
        if (MusicStyle.hidden(track)) { refreshArtistBlock(); return }
        val previous = currentTrack
        if (!fromBack && previous != null && previous.id != track.id) history.push(previous)
        playedKeys.add(QueueLogic.key(track))
        if (playedKeys.size > 600) playedKeys.iterator().let { it.next(); it.remove() }
        playOrigin = origin
        listenedSec = 0.0
        playRecorded = resumeMs > 0     // continuar de onde parou não conta de novo
        lastTickAtMs = 0L
        pausedAtMs = 0L
        restoredPositionMs = 0L
        playGeneration++
        advanceJob?.cancel(); advanceJob = null
        fadeJob?.cancel(); fadeJob = null
        if (origin != QueueLogic.Origin.AUTO || !auxCrossfading) cancelDualDeckCrossfade()
        radioJob?.cancel(); radioJob = null
        radioLoading = false
        radioMetadataJob?.cancel(); radioMetadataJob = null
        liveRadioNowPlaying = null
        lastExoMetaAtMs = 0L
        currentTrack = track
        isLoading = true
        isPlaying = false
        PlaybackClock.currentTime = resumeMs / 1000.0
        PlaybackClock.duration = track.duration
        errorToast = null
        bufferingSince = 0L; stallRetries = 0; lastGoodPlaybackMs = 0L; startup.reset()
        lyrics = null
        showTranslation = LibraryStore.autoTranslateLyrics
        currentAnimatedArtURL = track.animatedArtworkURL
        crossfadeTriggered = false
        if (QueueLogic.shouldRecord(origin, 0.0, track.duration, playRecorded)) recordListened(track)
        sessionHistory = (listOf(track) + sessionHistory.filter { it.id != track.id }).take(40)
        lyricsJob?.cancel(); artJob?.cancel(); prefetchJob?.cancel(); lockArtJob?.cancel()
        artBytesJob?.cancel()
        lockArtBytes = null; lockArtTrackId = null
        errorRetries.remove(track.id); earlyEndRetries.remove(track.id)
        currentArtwork = ArtworkStore.url(track)
        // Ao trocar de faixa já coloca a capa em memória da nova (ou a padrão); nunca fica a da faixa antiga nem vazia.
        baseArtBytes = PlayerArtwork.cachedBytes(track, currentArtwork) ?: if (television) null else PlayerArtwork.defaultBytes(track)
        baseArtTrackId = track.id; baseArtUrl = "\u0000"   // sentinela: força carregar a imagem real (mesmo sem URL, usa a miniatura do vídeo)
        loadBaseArtwork(track)
        currentLoudnessDb = LoudnessStore.get(track.id)   // do cache/download; o stream atualiza ao resolver
        updateGain()
        silenceEpoch = -1; silencePendingEpoch = -1

        // Checa modo offline ANTES de disparar rede de capa/letra.
        playingLocalTrackId = null
        val resolvedDlId = if (!track.deviceAudio && track.sourceService != "Radio") LibraryStore.resolvedDownloadedId(track) else null
        val localFile = resolvedDlId?.let { LibraryStore.localAudioFile(it) }
        val hasLocalFile = localFile != null && localFile.exists() && localFile.length() > 4096L
        if (resolvedDlId != null && !hasLocalFile) {
            LibraryStore.removeDownload(resolvedDlId)
        }
        playingReserve = if (hasLocalFile) null else OfflineReserve.file(track)
        if (track.deviceAudio) {
            currentBitrateLabel = L("Arquivo do aparelho")
        } else if (hasLocalFile) {
            playingLocalTrackId = resolvedDlId
            currentBitrateLabel = if (track.sourceService == "Podcast") L("Offline · Podcast") else L("Offline · AAC")
        } else if (playingReserve != null) {
            currentBitrateLabel = L("Reserva offline")
        } else {
            if (localOnly) {
                isLoading = false; isPlaying = false
                errorToast = if (OfflineReserve.enabled) L("Esta faixa está fora da reserva e dos downloads.")
                    else L("Modo offline ativo. Baixe “{0}” para ouvir sem internet.", track.title)
                player.stop()
                player.clearMediaItems()
                return
            }
            currentBitrateLabel = if (track.sourceService == "Radio") track.album.ifEmpty { L("Ao vivo · Rádio") } else "AAC"
        }

        // 1. Capa real + paleta ambiente + capa animada
        artJob = scope.launch {
            if (television) delay(1400)
            ArtworkStore.ensure(track)
            if (currentTrack?.id != track.id) return@launch
            val art = ArtworkStore.url(track)
            if (art != currentArtwork) { currentArtwork = art; loadBaseArtwork(track) }
            if (art.isNotEmpty()) {
                val pal = ArtworkColors.palette(app, art)
                if (currentTrack?.id != track.id) return@launch
                if (pal != palette) palette = pal
            }
            // arte composta (vinil/K7) também quando a capa só existe como miniatura do vídeo
            scheduleLockArtwork(track)
            if (!television && LibraryStore.animatedArtEnabled && track.animatedArtworkURL == null) {
                val anim = MusicEngine.fetchAnimatedArtwork(track.title, track.artist, track.album)
                if (anim != null) {
                    LibraryStore.updateAnimatedArt(anim, track.id)
                    if (currentTrack?.id == track.id) currentAnimatedArtURL = anim
                }
            }
        }

        // 2. Letras sincronizadas (pula em emissoras de rádio ao vivo)
        if (track.sourceService != "Radio") {
        lyricsJob = scope.launch {
            isLoadingLyrics = true
            if (television) delay(750)
            var fetched = kotlinx.coroutines.withContext(Dispatchers.Default) { LyricsService.fetchLyrics(track) }
            if (fetched == null && track.videoId == null && !track.deviceAudio) {
                for (i in 0 until 16) {
                    if (currentTrack?.id != track.id) return@launch
                    val vid = currentTrack?.videoId
                    if (vid != null) {
                        val withVid = track.copy(videoId = vid)
                        LyricsService.forgetMiss(withVid)
                        fetched = LyricsService.fetchLyrics(withVid)
                        break
                    }
                    delay(500)
                }
            }
            if (currentTrack?.id != track.id) return@launch
            lyrics = fetched
            isLoadingLyrics = false
            if (LibraryStore.autoTranslateLyrics && fetched != null) translateCurrentLyrics(fetched)
        }
        }

        // 3. Áudio: arquivo offline ou stream (resolvido pela fonte de dados do ExoPlayer)
        ensureMediaSession()
        val effectiveResumeMs = when {
            track.sourceService == "Radio" -> 0L
            track.sourceService == "Podcast" && resumeMs == 0L -> com.adriano.lumemusic.ui.screens.PodcastStore.savedPositionMs(track.id)
            else -> resumeMs
        }
        beginPlayback(track, effectiveResumeMs)
        if (track.sourceService == "Radio" && track.videoId?.startsWith("radio:") == true) {
            startRadioMetadataPolling(track, playGeneration)
        }
        saveSession()
        if (track.sourceService != "Radio" && track.sourceService != "Podcast") {
            if (!track.deviceAudio && autoplayRadio && !localOnly && !reserveQueue && repeatMode == RepeatMode.OFF && queue.size - currentIndex - 1 <= 8) {
                val gen = playGeneration
                radioJobGen = gen
                radioJob = scope.launch {
                    while (playGeneration == gen && (isLoading || !player.isPlaying)) delay(500)
                    if (playGeneration == gen) appendRadio(track, gen)
                }
            }
            scheduleNextTrackPrefetch()
        }
    }

    private fun handleRadioMetadata(metadata: Metadata) {
        val tr = currentTrack ?: return
        if (tr.sourceService != "Radio") return
        var title: String? = null
        var artist: String? = null
        for (i in 0 until metadata.length()) {
            when (val e = metadata.get(i)) {
                is IcyInfo -> if (!e.title.isNullOrBlank()) title = e.title
                is TextInformationFrame -> {
                    val v = e.values.firstOrNull()?.trim()
                    if (!v.isNullOrEmpty()) {
                        if (e.id == "TIT2" && title == null) title = v
                        else if (e.id == "TPE1" && artist == null) artist = v
                    }
                }
            }
        }
        val combined = when {
            !artist.isNullOrBlank() && !title.isNullOrBlank() && !title.contains(artist, ignoreCase = true) -> "$artist - $title"
            !title.isNullOrBlank() -> title
            else -> null
        }
        val clean = com.adriano.lumemusic.ui.screens.IcyMetadataReader.sanitize(combined, tr.title) ?: return
        lastExoMetaAtMs = SystemClock.elapsedRealtime()
        if (liveRadioNowPlaying != clean) liveRadioNowPlaying = clean
    }

    private fun handleRadioMediaMetadata(mediaMetadata: MediaMetadata) {
        val tr = currentTrack ?: return
        if (tr.sourceService != "Radio") return
        val raw = mediaMetadata.title?.toString() ?: mediaMetadata.displayTitle?.toString() ?: return
        val clean = com.adriano.lumemusic.ui.screens.IcyMetadataReader.sanitize(raw, tr.title) ?: return
        lastExoMetaAtMs = SystemClock.elapsedRealtime()
        if (liveRadioNowPlaying != clean) liveRadioNowPlaying = clean
    }

    private fun startRadioMetadataPolling(track: Track, gen: Int) {
        radioMetadataJob?.cancel()
        val rawTarget = track.videoId?.removePrefix("radio:")?.trim().orEmpty()
        if (rawTarget.isEmpty()) return
        radioMetadataJob = scope.launch {
            delay(2500)
            var directUrl: String? = if (rawTarget.startsWith("tunein:")) {
                com.adriano.lumemusic.ui.screens.RadioBrowserService.resolveTuneIn(rawTarget)
            } else rawTarget
            while (isActive && playGeneration == gen && currentTrack?.id == track.id) {
                val staleExo = SystemClock.elapsedRealtime() - lastExoMetaAtMs > 14_000L
                val u = directUrl
                if ((isPlaying || isLoading) && staleExo && !u.isNullOrEmpty()) {
                    val found = com.adriano.lumemusic.ui.screens.IcyMetadataReader.fetchStreamTitle(u, track.title)
                    if (playGeneration == gen && currentTrack?.id == track.id && !found.isNullOrEmpty()) {
                        if (liveRadioNowPlaying != found) liveRadioNowPlaying = found
                    }
                }
                delay(16_000)
            }
        }
    }

    private fun beginPlayback(track: Track, positionMs: Long) {
        startup.reset()
        bufferingSince = 0L
        val item = buildItem(track)
        playingReserve = if (playingLocalTrackId == null && item.localConfiguration?.uri?.scheme == "file") OfflineReserve.file(track) else null
        player.setMediaItem(item, positionMs)
        player.playbackParameters = PlaybackParameters(playbackRate, if (abs(varispeed - 1f) < 0.001f) 1f else varispeed)
        val base = baseVolume()
        fadeJob?.cancel(); fadeJob = null
        if (shouldFadeInNext) {
            shouldFadeInNext = false
            player.volume = base * 0.08f
            val gen = playGeneration
            fadeJob = scope.launch {
                for (step in 1..10) {
                    delay(90)
                    if (gen != playGeneration || currentTrack?.id != track.id) return@launch
                    player.volume = base * (step / 10f)
                }
            }
        } else player.volume = base
        player.prepare()
        player.playWhenReady = true
        syncState()
    }

    private fun handleError(error: PlaybackException) {
        val track = currentTrack ?: return
        Log.w("LumeAudio", "Erro de reprodução (${error.errorCodeName}): ${StreamResolver.lastError ?: error.cause?.message ?: error.message}")
        if (track.deviceAudio) {
            player.playWhenReady = false
            isLoading = false; isPlaying = false
            errorToast = L("Arquivo local indisponível. Confira a permissão de áudio e abra a pasta novamente.")
            return
        }
        val tries = errorRetries[track.id] ?: 0
        // Auto-cura offline: se o arquivo local falhou no ExoPlayer, remove o download corrompido
        // e cai automaticamente para o stream online (quando não está em modo offline).
        playingReserve?.let { bad ->
            playingReserve = null
            OfflineReserve.discard(bad)
            if (localOnly) { failPlayback(); return }
            currentBitrateLabel = "AAC"
        }
        val badLocalId = playingLocalTrackId
        if (badLocalId != null) {
            playingLocalTrackId = null
            LibraryStore.removeDownload(badLocalId)
            if (!localOnly && tries < QueueLogic.MAX_EARLY_END_RETRIES) {
                errorRetries[track.id] = tries + 1
                val pos = maxOf(player.currentPosition, (PlaybackClock.currentTime * 1000).toLong()).coerceAtLeast(0L)
                beginPlayback(track, pos)
                return
            }
            player.playWhenReady = false
            isLoading = false; isPlaying = false
            errorToast = L("Arquivo offline corrompido. Baixe novamente quando estiver online.")
            saveSession()
            return
        }
        if ((!localOnly || OfflineReserve.file(track) != null) && !LibraryStore.isDownloaded(track) && tries < QueueLogic.MAX_EARLY_END_RETRIES) {
            // Continua da POSIÇÃO atual com o stream resolvido de novo; nunca pula para a próxima por erro.
            errorRetries[track.id] = tries + 1
            track.videoId?.let { MusicEngine.reportStreamFailed(it) }
            val pos = maxOf(player.currentPosition, (PlaybackClock.currentTime * 1000).toLong()).coerceAtLeast(0L)
            beginPlayback(track, pos)
            return
        }
        failPlayback()
    }

    /** Pausa e avisa com uma mensagem amigável (o detalhe técnico só vai para o log). */
    private fun failPlayback() {
        player.playWhenReady = false
        isLoading = false; isPlaying = false
        errorToast = L("Não foi possível tocar esta música agora.")
        saveSession()
    }

    private fun onEnded() {
        if (auxCrossfading) return
        if (sleepTimerOption == SleepTimerOption.END_OF_TRACK) {
            sleepTimerOption = SleepTimerOption.OFF; sleepRemainingSeconds = 0; isPlaying = false; return
        }
        val track = currentTrack
        if (track != null) {
            val posSec = player.currentPosition / 1000.0
            val durMs = player.duration
            val durSec = if (durMs > 0 && durMs != androidx.media3.common.C.TIME_UNSET) durMs / 1000.0
                else if (PlaybackClock.duration > 0) PlaybackClock.duration else track.duration
            if (track.sourceService == "Podcast") {
                val finalDur = maxOf(durSec, posSec, 20.0)
                com.adriano.lumemusic.ui.screens.PodcastStore.recordProgress(track.id, finalDur, finalDur, forceSave = true)
            } else if (playingReserve == null && track.sourceService != "Radio" && QueueLogic.endedTooEarly(posSec, durSec)) {
                // "Fim da faixa" antes da hora (stream que expirou/caiu): não avança; resolve de novo e continua do ponto (até 2 vezes).
                val n = earlyEndRetries[track.id] ?: 0
                if (n < QueueLogic.MAX_EARLY_END_RETRIES && !LibraryStore.isDownloaded(track)) {
                    earlyEndRetries[track.id] = n + 1
                    track.videoId?.let { MusicEngine.reportStreamFailed(it) }
                    beginPlayback(track, (posSec * 1000).toLong())
                } else failPlayback()
                return
            }
        }
        if (repeatMode == RepeatMode.ONE) { player.seekTo(0); player.play() } else advance(QueueLogic.Origin.AUTO)
    }

    // ---------------- "Ouvida de verdade" e sessão ----------------

    private fun recordListened(track: Track) {
        playRecorded = true
        LibraryStore.recordPlay(track)
    }

    /** Soma o tempo REAL de reprodução (relógio, não a barra) e grava em recentes ao completar o crédito; salva a sessão a cada 15 s. */
    private fun creditListening(p: androidx.media3.exoplayer.ExoPlayer) {
        val now = SystemClock.elapsedRealtime()
        val track = currentTrack
        if (track == null || !p.isPlaying) { lastTickAtMs = 0L; return }
        if (lastTickAtMs != 0L) listenedSec += minOf(now - lastTickAtMs, 1000L) / 1000.0
        lastTickAtMs = now
        if (!playRecorded && QueueLogic.shouldRecord(playOrigin, listenedSec, if (PlaybackClock.duration > 0) PlaybackClock.duration else track.duration, false)) recordListened(track)
        if (now - lastSaveAtMs >= SAVE_EVERY_MS) saveSession()
    }

    /** Grava a última sessão (faixa, fila ≤ 150, índice, posição, contexto, aleatório). Chamado ao pausar, trocar de faixa, ir para o fundo e a cada 15 s. */
    fun saveSession() {
        if (!started) return
        val t = currentTrack ?: return
        lastSaveAtMs = SystemClock.elapsedRealtime()
        val win = QueueLogic.windowForSession(queue, currentIndex)
        val snap = SavedSession(
            track = t, queue = win.queue, index = win.index, positionSec = PlaybackClock.currentTime.coerceAtLeast(0.0),
            context = contextTitle, shuffle = shuffleState,
            originalQueue = if (shuffleState) originalQueue.take(QueueLogic.SESSION_QUEUE_MAX) else emptyList(),
            savedAt = System.currentTimeMillis(), anchor = radioAnchor,
        )
        val order = SessionStore.nextSeq()
        scope.launch(Dispatchers.Default) { SessionStore.save(app, snap, order) }
    }

    /** Restaura a última sessão PAUSADA: mini player com a música e a posição; nada toca sozinho (sem prepare nem play). */
    private fun restoreLastSession() {
        val s = SessionStore.load(app) ?: return
        val track = s.track
        if (track.title.isEmpty() || MusicStyle.hidden(track)) return
        var q = QueueLogic.dedupe(s.queue.ifEmpty { listOf(track) }, track).filterNot(MusicStyle::hidden)
        if (q.none { it.id == track.id }) q = listOf(track) + q
        val idx = q.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        LibraryStore.register(track)
        queue = q
        currentIndex = idx
        currentTrack = track
        contextTitle = s.context
        radioAnchor = s.anchor
        shuffleState = s.shuffle
        originalQueue = if (s.shuffle) s.originalQueue.filterNot(MusicStyle::hidden) else emptyList()
        val dur = track.duration
        var pos = s.positionSec.coerceAtLeast(0.0)
        if (dur > 0 && pos >= dur - 3.0) pos = 0.0
        restoredPositionMs = (pos * 1000).toLong()
        PlaybackClock.currentTime = pos
        PlaybackClock.duration = dur
        currentArtwork = ArtworkStore.url(track)
        currentAnimatedArtURL = track.animatedArtworkURL
        isPlaying = false; isLoading = false
        baseArtBytes = PlayerArtwork.cachedBytes(track, currentArtwork) ?: if (television) null else PlayerArtwork.defaultBytes(track)
        baseArtTrackId = track.id; baseArtUrl = ""
        scope.launch {
            ArtworkStore.ensure(track)
            if (currentTrack?.id != track.id) return@launch
            val art = ArtworkStore.url(track)
            if (art != currentArtwork) currentArtwork = art
            if (art.isNotEmpty()) {
                val pal = ArtworkColors.palette(app, art)
                if (currentTrack?.id == track.id && player.mediaItemCount == 0) palette = pal
            }
        }
        try { com.adriano.lumemusic.widget.LumeWidget.requestUpdate(app) } catch (_: Throwable) {}
    }

    private fun scheduleNextTrackPrefetch() {
        prefetchJob?.cancel()
        val nextIdx = currentIndex + 1
        if (nextIdx >= queue.size || localOnly || reserveQueue) return
        val next = queue[nextIdx]
        prefetchJob = scope.launch(Dispatchers.IO) {
            delay(3500)
            // Never compete with a stalled track for network or CPU.
            while (kotlinx.coroutines.withContext(Dispatchers.Main) { isLoading || !player.isPlaying || player.totalBufferedDuration < 6000 }) delay(1500)
            if (next.deviceAudio || next.sourceService in listOf("Radio", "Podcast")) return@launch
            ArtworkStore.ensure(next)
            if (!availableLocally(next) && !localOnly) {
                MusicEngine.resolveVideoId(next)?.let { vid ->
                    launch(Dispatchers.Main) { LibraryStore.updateVideoId(vid, next.id) }
                    MusicEngine.resolveStream(vid)?.loudnessDb?.let { LoudnessStore.put(next.id, it) }
                }
            }
            // As letras são solicitadas quando a faixa começa.
        }
    }

    // ---------------- Tradução ----------------

    fun toggleTranslation() {
        Haptics.selection()
        if (showTranslation) { showTranslation = false; return }
        showTranslation = true
        val cur = lyrics ?: return
        if (LyricsService.isTranslatedFor(cur)) return
        scope.launch { translateCurrentLyrics(cur) }
    }

    private suspend fun translateCurrentLyrics(bundle: LyricsBundle) {
        if (isTranslatingLyrics) return
        isTranslatingLyrics = true
        try {
            val translated = LyricsService.translate(bundle)
            if (lyrics?.trackKey == translated.trackKey) lyrics = translated
        } finally {
            isTranslatingLyrics = false
        }
    }

    // ---------------- Rádio ----------------

    /** Mix do YouTube a partir da faixa (co-escuta real da música + reserva da rádio coerente). */
    private suspend fun youtubeMix(track: Track): List<Track> {
        val vid = track.videoId ?: MusicEngine.resolveVideoId(track) ?: return emptyList()
        return MusicEngine.fetchRadioQueue(vid, 30)
    }

    private suspend fun appendRadio(track: Track, gen: Int = playGeneration) {
        if (gen != playGeneration || localOnly || reserveQueue || !autoplayRadio || repeatMode != RepeatMode.OFF) return
        if (fetchingGeneration == gen) return
        fetchingGeneration = gen
        radioLoading = true
        try {
            val anchor = radioAnchor ?: queue.lastOrNull() ?: track
            radioAnchor = anchor
            // Só usa estação de gênero amplo (stationBatch) quando a fila veio explicitamente de uma estação/parada de gênero.
            // Toques em uma música específica (Busca, Início, Feito para você, etc.) usam SEMPRE rádio coerente pela faixa/artista!
            val style = anchor.radioGenre?.takeIf { MusicStyle.station(anchor) == it }
            val more = if (style != null) {
                val snapshot = queue
                val index = currentIndex
                val recent = LibraryStore.recentTracks.take(60)
                kotlinx.coroutines.withContext(Dispatchers.Default) {
                    SmartRadio.stationBatch(style, anchor, snapshot, index, recent)
                }
            } else {
                val exclude = HashSet<String>(playedKeys.toList().takeLast(100))
                for (t in LibraryStore.recentTracks.take(60)) exclude.add(QueueLogic.key(t))
                for (t in queue.takeLast(110)) exclude.add(QueueLogic.key(t))
                val recent = history.recent(8).filter { it.id != track.id }
                val tail = queue.takeLast(3).map { QueueLogic.primaryArtistKey(it.artist) }
                // artistas da parada do país da pessoa: desempate a favor deles
                val chartKeys = HashSet<String>()
                com.adriano.lumemusic.ui.AppModel.feed?.topArtists?.forEach { chartKeys.add(QueueLogic.primaryArtistKey(it.name)) }
                com.adriano.lumemusic.ui.HomeStore.homeList?.songs?.forEach { chartKeys.add(QueueLogic.primaryArtistKey(it.artist)) }
                val candidates = SmartRadio.nextBatch(track, anchor, recent, exclude, tail, { youtubeMix(track) }, chartKeys)
                MusicStyle.followCoherent(anchor, candidates)
            }
            if (gen != playGeneration || localOnly || reserveQueue || !autoplayRadio || repeatMode != RepeatMode.OFF) return
            val fresh = SmartRadio.freshAudio(queue.drop(currentIndex.coerceAtLeast(0)), more)
            if (fresh.isEmpty()) return
            val ids = fresh.mapTo(hashSetOf()) { it.id }
            val trim = maxOf(currentIndex - 96, queue.take(currentIndex).indexOfLast { it.id in ids } + 1)
            if (trim > 0) {
                val retired = queue.take(trim).mapTo(hashSetOf()) { it.id }
                originalQueue = originalQueue.filterNot { it.id in retired }
                currentIndex -= trim
            }
            LibraryStore.registerAll(fresh)
            queue = queue.drop(trim) + fresh
            originalQueue = originalQueue + fresh
            saveSession()
            scheduleNextTrackPrefetch()
        } finally {
            if (fetchingGeneration == gen) {
                fetchingGeneration = null
                radioLoading = false
            }
        }
    }
}
