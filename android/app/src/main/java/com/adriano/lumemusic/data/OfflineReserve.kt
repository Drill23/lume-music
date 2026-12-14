package com.adriano.lumemusic.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlayerArtwork
import com.adriano.lumemusic.i18n.L
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Arquivos temporários, nunca adicionados aos downloads ou ao backup da conta. */
object OfflineReserve {
    private lateinit var app: Context
    private val folder by lazy { File(app.cacheDir, "LumeOfflineReserve") }
    private val index get() = File(folder, "index.json")
    private val prefs by lazy { app.getSharedPreferences("lume_offline_reserve", Context.MODE_PRIVATE) }
    private val manager by lazy { requireNotNull(app.getSystemService(ConnectivityManager::class.java)) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val retryAfter = mutableMapOf<String, Long>()
    private val coverRetries = mutableMapOf<String, Long>()
    private val covers = mutableStateMapOf<String, ReserveCover>()
    var coverRevision = 0L
        private set
    private var watcher: Job? = null
    private var worker: Job? = null
    private var loaded = false
    private var files by mutableStateOf(emptyList<ReserveFile>())
    private var wifi by mutableStateOf<Network?>(null)
    var enabled by mutableStateOf(false)
        private set
    var disconnected by mutableStateOf(false)
        private set
    var preparing by mutableStateOf(false)
        private set
    val tracks get() = files.map { it.track }.filterNot(MusicStyle::hidden)
    val summary: String get() {
        val songs = tracks
        if (songs.isEmpty()) return L("Nenhuma música pronta")
        val count = if (songs.size == 1) L("1 música") else L("{0} músicas", songs.size)
        val min = (songs.sumOf { it.duration } / 60).toInt().coerceAtLeast(1)
        return count + " · " + if (min < 60) "$min min" else "${min/60} h ${min%60} min"
    }
    val status: String get() = when {
        disconnected -> L("Sem internet")
        LibraryStore.offlineMode -> L("Modo Offline")
        wifi == null -> L("Aguardando Wi-Fi")
        preparing -> L("Preparando músicas…")
        tracks.isNotEmpty() -> L("Disponível sem internet")
        retryAfter.isNotEmpty() -> L("Não foi possível preparar as faixas. Vamos tentar de novo mais tarde.")
        else -> L("Ouça músicas para formar sua reserva.")
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { scope.launch { checkNetwork() } }
        override fun onLost(network: Network) { scope.launch { checkNetwork() } }
    }

    fun init(context: Context) {
        app = context.applicationContext
        if (prefs.getBoolean("enabled", false)) toggle(true)
    }

    fun toggle(value: Boolean) {
        if (enabled == value) return
        enabled = value
        prefs.edit().putBoolean("enabled", value).apply()
        if (!value) {
            watcher?.cancel()
            cancelFill()
            runCatching { manager.unregisterNetworkCallback(networkCallback) }
            disconnected = false
            wifi = null
            loaded = false
            files = emptyList()
            covers.clear()
            coverRetries.clear()
            coversChanged()
            retryAfter.clear()
            scope.launch(disk) { folder.deleteRecursively() }
            return
        }
        runCatching { manager.registerDefaultNetworkCallback(networkCallback) }
        checkNetwork()
        watcher = scope.launch {
            val (audio, images) = withContext(disk) {
                val restored = runCatching { Json.decodeFromString<List<ReserveFile>>(index.readText()) }
                    .getOrDefault(emptyList()).filter { it.valid(folder) }
                val keep = restored.flatMap { listOf(it.name, it.coverPath(folder).name) }.toSet() + index.name
                folder.listFiles()?.filterNot { it.name in keep }?.forEach { it.deleteRecursively() }
                restored to restored.mapNotNull { f -> ReserveCover.load(f.coverPath(folder))?.let { f.name to it } }.toMap()
            }
            files = audio
            covers.putAll(images)
            if (images.isNotEmpty()) coversChanged()
            loaded = true
            launch {
                snapshotFlow { Triple(LibraryStore.recentIds, LibraryStore.playCounts, LibraryStore.downloadedIds) }
                    .collectLatest { delay(2000); refresh() }
            }
            snapshotFlow { LibraryStore.offlineMode }.collect { refresh() }
        }
    }

    private fun checkNetwork() {
        if (!enabled) return
        val network = manager.activeNetwork
        val caps = manager.getNetworkCapabilities(network)
        disconnected = caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val allowed = network?.takeIf {
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
        if (wifi != allowed) { cancelFill(); wifi = allowed; refresh() }
    }

    internal fun cover(track: Track): ReserveCover? {
        if (!enabled || covers.isEmpty() || track.deviceAudio || track.sourceService == "Podcast" || track.sourceService == "Radio") return null
        val match = files.firstOrNull { f ->
            val song = f.track
            if (!song.videoId.isNullOrEmpty() && !track.videoId.isNullOrEmpty()) song.videoId == track.videoId
            else song.id == track.id || (song.title.equals(track.title, true) && song.artist.equals(track.artist, true))
        }
        return match?.let { covers[it.name] }
    }

    private fun coversChanged() {
        coverRevision++
        AudioPlayer.reserveArtworkChanged()
    }

    private suspend fun loadCover(f: ReserveFile, network: Network) {
        val track = f.track
        val stored = LibraryStore.tracksById[track.id]?.artworkURL.orEmpty()
        if (ArtworkStore.remoteUrl(track).isEmpty() && stored.isEmpty()) ArtworkStore.ensure(track)
        currentCoroutineContext().ensureActive()
        if (wifi != network || LibraryStore.offlineMode) return
        val urls = listOf(ArtworkStore.remoteUrl(track), stored) + PlayerArtwork.candidates(track, "")
        val image = withContext(Dispatchers.IO) { ReserveCover.fetch(urls, f.coverPath(folder), network) }
        if (image == null) {
            coverRetries[f.name] = System.currentTimeMillis() + 180_000
            return
        }
        if (f !in files) { image.file.delete(); return }
        covers[f.name] = image
        coversChanged()
    }

    fun file(track: Track): File? {
        if (!enabled || track.deviceAudio || track.sourceService == "Radio" || track.sourceService == "Podcast") return null
        val match = files.firstOrNull { ReservePolicy.same(it.track, track) } ?: return null
        return if (match.valid(folder)) match.path(folder) else null
    }

    fun discard(file: File) {
        if (enabled) replace(files.filterNot { it.path(folder) == file })
    }

    private fun replace(next: List<ReserveFile>) {
        if (next == files) return
        val removed = files - next.toSet()
        files = next
        if (removed.isNotEmpty()) {
            removed.forEach { covers.remove(it.name); coverRetries.remove(it.name) }
            coversChanged()
        }
        scope.launch(disk) {
            removed.forEach { it.path(folder).delete(); it.coverPath(folder).delete() }
            runCatching {
                folder.mkdirs()
                val tmp = File(folder, "index.tmp")
                tmp.writeText(Json.encodeToString(next))
                tmp.renameTo(index)
            }
        }
    }

    private fun picks() = ReservePolicy.picks(
        LibraryStore.recentTracks.filterNot { LibraryStore.isDownloaded(it) }, LibraryStore.playCounts
    )

    private fun cancelFill() {
        worker?.cancel()
        worker = null
        preparing = false
    }

    fun refresh() {
        if (!enabled || !loaded) return
        replace(files.filter { !LibraryStore.isDownloaded(it.track) && !MusicStyle.hidden(it.track) && it.valid(folder) })
        if (LibraryStore.recentIds.isEmpty()) replace(emptyList())
        val lost = covers.filterValues { it.file.length() != it.bytes }.keys
        if (lost.isNotEmpty()) {
            lost.forEach { covers.remove(it); coverRetries.remove(it) }
            coversChanged()
        }
        val network = wifi
        if (network == null || LibraryStore.offlineMode) { cancelFill(); return }
        if (worker?.isActive == true) return
        worker = scope.launch {
            try { fill(network) } finally { if (isActive) preparing = false }
        }
    }

    private suspend fun fill(network: Network) {
        retryAfter.entries.removeAll { it.value <= System.currentTimeMillis() }
        coverRetries.entries.removeAll { it.value <= System.currentTimeMillis() }
        val attempted = hashSetOf<String>()
        while (enabled && wifi == network && !LibraryStore.offlineMode) {
            currentCoroutineContext().ensureActive()
            val targets = picks()
            val ordered = targets.mapNotNull { t -> files.firstOrNull { ReservePolicy.same(t, it.track) } }.distinct()
            replace(ordered + (files - ordered.toSet()))
            // Também repara a reserva de builds anteriores sem baixar áudios já prontos.
            val missing = ordered.firstOrNull { it.name !in covers && it.name !in coverRetries }
            if (missing != null) {
                preparing = true
                loadCover(missing, network)
                continue
            }
            val track = targets.firstOrNull { it.id !in attempted && it.id !in retryAfter && file(it) == null } ?: break
            attempted.add(track.id)
            if (app.cacheDir.usableSpace < 150L * 1024 * 1024) break
            preparing = true
            val work = File(folder, UUID.randomUUID().toString())
            try {
                val entry = withContext(Dispatchers.IO) { prepare(track, work, network) }
                val rank = picks().indexOfFirst { it.id == track.id }
                if (entry == null || rank < 0 || file(entry.track) != null || wifi != network || LibraryStore.offlineMode) {
                    retryAfter[track.id] = System.currentTimeMillis() + 900_000
                    continue
                }
                val next = ReservePolicy.insert(files, entry, rank) { covers[it.name]?.bytes ?: ReserveCover.LIMIT }
                if (entry in next && entry.path(work).renameTo(entry.path(folder))) replace(next)
                else retryAfter[track.id] = System.currentTimeMillis() + 3_600_000
            } finally {
                scope.launch(disk) { work.deleteRecursively() }
            }
        }
    }

    private suspend fun prepare(track: Track, work: File, network: Network): ReserveFile? {
        try {
            val vid = MusicEngine.resolveVideoId(track) ?: return null
            currentCoroutineContext().ensureActive()
            val stream = MusicEngine.resolveStream(vid) ?: return null
            currentCoroutineContext().ensureActive()
            if (!work.mkdirs()) return null
            val raw = File(work, work.name + ".mp4")
            DownloadManager.fetchToFile(stream.url, stream.headers, raw, network) {}
            currentCoroutineContext().ensureActive()
            val audio = AudioRemux.stripVideoTrack(raw)
            if (!AudioRemux.hasAudioTrack(audio)) return null
            val retriever = MediaMetadataRetriever()
            val durationMs = try {
                retriever.setDataSource(audio.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } finally { retriever.release() }
            if (durationMs == null || durationMs <= 0L) return null
            val entry = ReserveFile(track.copy(videoId = vid, duration = durationMs / 1000.0), audio.name, audio.length())
            return entry.takeIf { it.valid(work) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { return null }
    }
}
