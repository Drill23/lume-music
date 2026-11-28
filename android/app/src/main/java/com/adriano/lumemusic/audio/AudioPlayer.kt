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
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.core.net.toUri
import com.adriano.lumemusic.data.ArtworkStore
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.LyricsBundle
import com.adriano.lumemusic.data.RepeatMode
import com.adriano.lumemusic.data.SleepTimerOption
import com.adriano.lumemusic.data.SoundProfile
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.LyricsService
import com.adriano.lumemusic.engine.MusicEngine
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
import kotlin.random.Random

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
    private lateinit var app: Application
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + com.adriano.lumemusic.engine.LumeCoroutineHandler)
    private val player get() = PlayerHolder.player

    var currentTrack by mutableStateOf<Track?>(null); private set
    var queue by mutableStateOf<List<Track>>(emptyList()); private set
    var currentIndex by mutableIntStateOf(0); private set
    var isPlaying by mutableStateOf(false); private set
    var isLoading by mutableStateOf(false); private set
    var shuffleEnabled by mutableStateOf(false)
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
    private var radioJobGen = 0
    private var radioFetching = false
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    /** Geração de reprodução: sobe a cada faixa iniciada. Tarefas assíncronas antigas (rádio, avanço, fade) são descartadas se ela mudou. */
    private var playGeneration = 0
    private var crossfadeTriggered = false
    private var shouldFadeInNext = false
    private var retriedTrackIds = HashSet<String>()
    private var started = false

    fun init(application: Application) {
        if (started) return
        started = true
        app = application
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
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { syncState() }
            override fun onIsPlayingChanged(isPlaying: Boolean) { syncState() }
            override fun onPlayerError(error: PlaybackException) { handleError(error) }
        })
        applyVolume()
        applyAudioPrefs()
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

    private var currentLoudnessDb: Double? = null
    private var silenceJob: Job? = null
    private var silenceEpoch = -1
    private var silenceOrigin = 0.0
    private var silencePendingEpoch = -1
    private var silencePendingSinceMs = 0L

    fun setNormalizeVolume(on: Boolean) { AudioPrefs.updateNormalize(on); updateGain() }

    fun setSkipSilence(on: Boolean) { AudioPrefs.updateSkipSilence(on); applyAudioPrefs() }

    private fun applyAudioPrefs() {
        updateGain()
        PlayerHolder.processor.setSilenceWatch(AudioPrefs.skipSilence)
        if (AudioPrefs.skipSilence) {
            if (silenceJob?.isActive != true) {
                silenceEpoch = -1; silencePendingEpoch = -1
                silenceJob = scope.launch { while (isActive) { delay(100); try { silenceTick() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {} } }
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
                nextTrack()
            }
        }
    }

    // ---------------- Estado ----------------

    private fun syncState() {
        val p = player
        val playing = p.playWhenReady &&
            p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)
        if (isPlaying != playing) isPlaying = playing
        val loading = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady
        if (isLoading != loading && currentTrack != null) isLoading = loading
        if (p.isPlaying) startPolling() else if (!playing) stopPolling()
        else startPolling()
        val d = p.duration
        if (d > 1000) PlaybackClock.duration = d / 1000.0
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                // Um erro num tick não pode parar a barra de progresso para sempre (o handler do escopo mataria o laço).
                try { tick() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {}
                delay(150)
            }
        }
    }

    private fun stopPolling() { pollJob?.cancel(); pollJob = null; tick() }

    private fun baseVolume(): Float = if (LibraryStore.soundProfile == SoundProfile.NIGHT) 0.72f else 1f
    private fun applyVolume() { try { player.volume = baseVolume() } catch (_: Exception) {} }

    private fun tick() {
        val p = player
        if (p.mediaItemCount == 0) return
        val sec = p.currentPosition / 1000.0
        if (sec.isFinite() && sec >= 0) PlaybackClock.currentTime = sec
        val d = p.duration
        if (d > 1000) PlaybackClock.duration = d / 1000.0
        if (sleepTimerOption == SleepTimerOption.END_OF_TRACK) {
            sleepRemainingSeconds = maxOf(0, (PlaybackClock.duration - PlaybackClock.currentTime).toInt())
        }
        val xf = LibraryStore.crossfadeSeconds
        val dur = PlaybackClock.duration
        if (xf > 0 && repeatMode != RepeatMode.ONE && sleepTimerOption != SleepTimerOption.END_OF_TRACK && dur > xf + 2 && isPlaying) {
            val rem = dur - PlaybackClock.currentTime
            val base = baseVolume()
            if (rem <= xf && rem > 0) {
                p.volume = base * (rem / xf).toFloat().coerceIn(0.05f, 1f)
                if (rem <= 0.65 && !crossfadeTriggered && (currentIndex + 1 < queue.size || repeatMode == RepeatMode.ALL || autoplayRadio)) {
                    crossfadeTriggered = true
                    shouldFadeInNext = true
                    nextTrack()
                }
            } else if (!crossfadeTriggered && sleepRemainingSeconds == 0 && fadeJob?.isActive != true) p.volume = base
        }
    }

    // ---------------- Comandos ----------------

    fun displayArtwork(t: Track): String = ArtworkStore.url(t)

    fun play(track: Track, list: List<Track>? = null, context: String? = null) {
        if (context != null) contextTitle = context else if (list == null || list.size == 1) contextTitle = ""
        LibraryStore.register(track)
        if (!list.isNullOrEmpty()) {
            LibraryStore.registerAll(list)
            queue = list
            currentIndex = list.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        } else {
            val idx = queue.indexOfFirst { it.id == track.id }
            if (idx >= 0) currentIndex = idx else { queue = listOf(track); currentIndex = 0 }
        }
        startCurrentTrack()
    }

    fun playNextInQueue(track: Track) {
        LibraryStore.register(track)
        if (queue.isEmpty()) { play(track); return }
        val cur = currentTrack?.id
        val q = queue.toMutableList()
        q.removeAll { it.id == track.id && it.id != cur }
        val ci = q.indexOfFirst { it.id == cur }.let { if (it < 0) currentIndex else it }
        q.add(minOf(q.size, ci + 1), track)
        queue = q
        currentIndex = q.indexOfFirst { it.id == cur }.coerceAtLeast(0)
        Haptics.light()
    }

    fun addToQueue(track: Track) {
        LibraryStore.register(track)
        if (queue.isEmpty()) { play(track); return }
        if (queue.none { it.id == track.id }) queue = queue + track
        Haptics.light()
    }

    fun togglePlayPause() {
        val cur = currentTrack
        if (player.mediaItemCount == 0) {
            if (cur != null) play(cur, queue)
            else LibraryStore.recentTracks.takeIf { it.isNotEmpty() }?.let { play(it.first(), it, L("Recentes")) }
            return
        }
        Haptics.light()
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_IDLE && cur != null) {
                retriedTrackIds.remove(cur.id)
                startCurrentTrack()
                return
            }
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
        syncState()
    }

    fun seek(seconds: Double) {
        val max = if (PlaybackClock.duration > 0) PlaybackClock.duration else seconds
        val c = seconds.coerceIn(0.0, max)
        PlaybackClock.currentTime = c
        player.seekTo((c * 1000).toLong())
    }

    fun nextTrack() {
        if (queue.isEmpty()) return
        Haptics.light()
        if (shuffleEnabled && queue.size > 1) {
            var n = Random.nextInt(queue.size)
            if (n == currentIndex) n = (currentIndex + 1) % queue.size
            currentIndex = n; startCurrentTrack(); return
        }
        if (currentIndex + 1 < queue.size) { currentIndex += 1; startCurrentTrack() }
        else if (repeatMode == RepeatMode.ALL) { currentIndex = 0; startCurrentTrack() }
        else if (autoplayRadio) {
            val cur = currentTrack
            if (cur != null) {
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
                    if (currentIndex + 1 < queue.size) { currentIndex += 1; startCurrentTrack() }
                    else { player.pause(); syncState() }
                }
            } else { player.pause(); syncState() }
        } else { player.pause(); syncState() }
    }

    fun previousTrack() {
        Haptics.light()
        if (PlaybackClock.currentTime > 3.5) { seek(0.0); return }
        if (queue.isEmpty()) return
        if (currentIndex > 0) { currentIndex -= 1; startCurrentTrack() }
        else if (repeatMode == RepeatMode.ALL) { currentIndex = queue.size - 1; startCurrentTrack() }
        else seek(0.0)
    }

    fun startRadio(track: Track) {
        autoplayRadio = true
        play(track, listOf(track), L("Rádio · {0}", LibraryStore.mainArtist(track.artist)))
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

    fun jumpToQueueIndex(i: Int) { if (i in queue.indices) { currentIndex = i; startCurrentTrack() } }

    fun applySoundProfile(profile: SoundProfile) {
        LibraryStore.soundProfile = profile
        AudioSpectrum.setEQGains(LibraryStore.effectiveEQGains)
        applyVolume()
        Haptics.selection()
    }

    fun applyCustomEQ(gains: List<Float>) {
        LibraryStore.customEQGains = gains
        LibraryStore.soundProfile = SoundProfile.CUSTOM
        AudioSpectrum.setEQGains(gains)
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

    private fun buildMetadata(track: Track, art: String): MediaMetadata {
        val md = MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).setAlbumTitle(track.album.ifEmpty { null })
        val composite = lockArtBytes?.takeIf { lockArtTrackId == track.id }
        if (composite != null) md.setArtworkData(composite, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        else md.setArtworkUri(if (art.isNotEmpty()) art.toUri() else null)
        return md.build()
    }

    private fun buildItem(track: Track, art: String): MediaItem {
        val local = LibraryStore.isDownloaded(track.id) && LibraryStore.localAudioFile(track.id).exists()
        val uri = if (local) File(LibraryStore.localAudioFile(track.id).path).toUri() else StreamResolver.uriFor(track)
        return MediaItem.Builder().setMediaId(track.id).setUri(uri).setMediaMetadata(buildMetadata(track, art)).build()
    }

    /** Atualiza apenas metadados/capa mantendo a URI atual do ExoPlayer (nunca reinicia a música se ela acabou de ser baixada). */
    private fun updateCurrentMetadata(track: Track, art: String) {
        try {
            val curItem = player.currentMediaItem ?: return
            if (player.mediaItemCount > 0 && curItem.mediaId == track.id) {
                player.replaceMediaItem(0, curItem.buildUpon().setMediaMetadata(buildMetadata(track, art)).build())
            }
        } catch (_: Exception) {}
    }

    /** Redesenha a arte da tela de bloqueio (ex.: o estilo mudou nos Ajustes). */
    fun refreshLockScreenArtwork() { currentTrack?.let { scheduleLockArtwork(it) } }

    /** Desenhada uma vez por faixa+estilo, fora da thread principal; nunca atrasa o início da música. */
    private fun scheduleLockArtwork(track: Track) {
        lockArtJob?.cancel()
        val style = LibraryStore.resolvedLockArtStyle
        val cover = currentArtwork.ifEmpty { ArtworkStore.url(track) }
        lockArtJob = scope.launch {
            val bytes = if (style == com.adriano.lumemusic.data.LockArtStyle.COVER) null else LockScreenArtwork.image(app, track, cover, style)
            if (currentTrack?.id != track.id) return@launch
            if (bytes == null && lockArtBytes == null) return@launch
            lockArtBytes = bytes; lockArtTrackId = if (bytes != null) track.id else null
            updateCurrentMetadata(track, currentArtwork)
        }
    }

    private fun startCurrentTrack() {
        if (currentIndex !in queue.indices) return
        val track = queue[currentIndex]
        playGeneration++
        advanceJob?.cancel(); advanceJob = null
        fadeJob?.cancel(); fadeJob = null
        radioJob?.cancel(); radioJob = null
        currentTrack = track
        isLoading = true
        isPlaying = false
        PlaybackClock.currentTime = 0.0
        PlaybackClock.duration = track.duration
        errorToast = null
        lyrics = null
        showTranslation = LibraryStore.autoTranslateLyrics
        currentAnimatedArtURL = track.animatedArtworkURL
        crossfadeTriggered = false
        LibraryStore.recordPlay(track)
        sessionHistory = (listOf(track) + sessionHistory.filter { it.id != track.id }).take(40)
        lyricsJob?.cancel(); artJob?.cancel(); prefetchJob?.cancel(); lockArtJob?.cancel()
        lockArtBytes = null; lockArtTrackId = null
        retriedTrackIds.remove(track.id)
        currentArtwork = ArtworkStore.url(track)
        currentLoudnessDb = LoudnessStore.get(track.id)   // do cache/download; o stream atualiza ao resolver
        updateGain()
        silenceEpoch = -1; silencePendingEpoch = -1

        // Checa modo offline ANTES de disparar rede de capa/letra.
        val hasLocalFile = LibraryStore.isDownloaded(track.id) && LibraryStore.localAudioFile(track.id).exists()
        if (LibraryStore.isDownloaded(track.id) && !hasLocalFile) {
            LibraryStore.removeDownload(track.id)
        }
        if (hasLocalFile) {
            currentBitrateLabel = L("Offline · AAC")
        } else {
            if (LibraryStore.offlineMode) {
                isLoading = false; isPlaying = false
                errorToast = L("Modo offline ativo. Baixe “{0}” para ouvir sem internet.", track.title)
                player.stop()
                player.clearMediaItems()
                return
            }
            currentBitrateLabel = "AAC"
        }

        // 1. Capa real + paleta ambiente + capa animada
        artJob = scope.launch {
            ArtworkStore.ensure(track)
            if (currentTrack?.id != track.id) return@launch
            val art = ArtworkStore.url(track)
            if (art != currentArtwork) currentArtwork = art
            if (art.isNotEmpty()) {
                val pal = ArtworkColors.palette(app, art)
                if (currentTrack?.id != track.id) return@launch
                palette = pal
                // atualiza capa na tela de bloqueio (troca só de metadados; não reinicia o áudio)
                updateCurrentMetadata(track, art)
                scheduleLockArtwork(track)
            }
            if (LibraryStore.animatedArtEnabled && track.animatedArtworkURL == null) {
                val anim = MusicEngine.fetchAnimatedArtwork(track.title, track.artist, track.album)
                if (anim != null) {
                    LibraryStore.updateAnimatedArt(anim, track.id)
                    if (currentTrack?.id == track.id) currentAnimatedArtURL = anim
                }
            }
        }

        // 2. Letras sincronizadas
        lyricsJob = scope.launch {
            isLoadingLyrics = true
            var fetched = LyricsService.fetchLyrics(track)
            if (fetched == null && track.videoId == null) {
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

        // 3. Áudio: arquivo offline ou stream (resolvido pela fonte de dados do ExoPlayer)
        ensureMediaSession()
        beginPlayback(track, 0L)
        if (autoplayRadio && queue.size - currentIndex <= 2) {
            val gen = playGeneration
            radioJobGen = gen
            radioJob = scope.launch { appendRadio(track, gen) }
        }
        scheduleNextTrackPrefetch()
    }

    private fun beginPlayback(track: Track, positionMs: Long) {
        player.setMediaItem(buildItem(track, currentArtwork), positionMs)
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
        if (!LibraryStore.isDownloaded(track.id) && track.id !in retriedTrackIds) {
            retriedTrackIds.add(track.id)
            track.videoId?.let { MusicEngine.invalidateStream(it) }
            val pos = player.currentPosition
            beginPlayback(track, pos)
            return
        }
        player.playWhenReady = false
        isLoading = false; isPlaying = false
        val msg = StreamResolver.lastError?.takeIf { StreamResolver.lastErrorFor == track.id } ?: (error.cause?.message ?: error.message ?: L("Falha ao reproduzir esta faixa."))
        errorToast = L("Erro no áudio: {0}", msg)
    }

    private fun onEnded() {
        if (sleepTimerOption == SleepTimerOption.END_OF_TRACK) {
            sleepTimerOption = SleepTimerOption.OFF; sleepRemainingSeconds = 0; isPlaying = false; return
        }
        if (repeatMode == RepeatMode.ONE) { player.seekTo(0); player.play() } else nextTrack()
    }

    private fun scheduleNextTrackPrefetch() {
        prefetchJob?.cancel()
        val nextIdx = currentIndex + 1
        if (nextIdx >= queue.size || LibraryStore.offlineMode) return
        val next = queue[nextIdx]
        prefetchJob = scope.launch(Dispatchers.IO) {
            delay(1500)
            ArtworkStore.ensure(next)
            if (!LibraryStore.isDownloaded(next.id)) {
                MusicEngine.resolveVideoId(next)?.let { vid ->
                    launch(Dispatchers.Main) { LibraryStore.updateVideoId(vid, next.id) }
                    MusicEngine.resolveStream(vid)?.loudnessDb?.let { LoudnessStore.put(next.id, it) }
                }
            }
            LyricsService.fetchLyrics(next)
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

    private suspend fun appendRadio(track: Track, gen: Int = playGeneration) {
        val vid = track.videoId ?: MusicEngine.resolveVideoId(track) ?: return
        if (gen != playGeneration) return
        if (radioFetching) return
        radioFetching = true
        try {
            val more = MusicEngine.fetchRadioQueue(vid, 18)
            // Se o usuário já trocou de música/fila enquanto a rádio buscava, as sugestões desta faixa não entram na fila nova.
            if (gen != playGeneration) return
            val existing = queue.map { it.id }.toSet()
            val fresh = more.filter { it.id !in existing }
            if (fresh.isNotEmpty()) { LibraryStore.registerAll(fresh); queue = queue + fresh }
        } finally { radioFetching = false }
    }
}
