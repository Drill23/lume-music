package com.adriano.lumemusic.data

import com.adriano.lumemusic.i18n.L
import android.content.Context
import com.adriano.lumemusic.link.CloudEdits
import com.adriano.lumemusic.link.editClock
import com.adriano.lumemusic.link.canSync
import com.adriano.lumemusic.link.CloudLibrary
import com.adriano.lumemusic.link.CloudMark
import com.adriano.lumemusic.link.LibraryOwner
import com.adriano.lumemusic.link.LumeLink
import com.adriano.lumemusic.link.mobileOwner
import com.adriano.lumemusic.link.profileFile
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.access.AccessState
import com.adriano.lumemusic.link.CloudPrefs
import com.adriano.lumemusic.link.CloudTick
import com.adriano.lumemusic.link.LumeLinkPlaybackTransfer
import com.adriano.lumemusic.link.inAccountOrder
import com.adriano.lumemusic.link.preservePrivate
import com.adriano.lumemusic.link.safeCatalogId
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.adriano.lumemusic.platform.Haptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class PlayerStage(val mode: Int, val at: Long) {
    companion object {
        val options = linkedMapOf(0 to "Capa", 1 to "Vinil", 3 to "Cassete", 13 to "Álbum",
            15 to "CD Prisma", 16 to "CD Carpas", 17 to "Espiral", 18 to "Água-viva", 19 to "Betta", 20 to "Íris")
    }
    fun winsOver(old: PlayerStage?) = mode in options && at in 1L..(System.currentTimeMillis()+300000L) &&
        (old == null || at > old.at || (at == old.at && mode > old.mode))
    fun classic() = when (mode) {
        1 -> PlayerSurfaceTab.VINYL
        3 -> PlayerSurfaceTab.CASSETTE
        else -> PlayerSurfaceTab.ARTWORK
    }
}

/** Resumo do Lume Replay. */
data class ReplaySummary(
    val totalPlays: Int,
    val totalMinutes: Int,
    val uniqueTracks: Int,
    val uniqueArtists: Int,
    val topTracks: List<Pair<Track, Int>>,
    val topArtists: List<Pair<String, Int>>,
)

@Serializable
private data class Snapshot(
    val tracksById: Map<String, Track> = emptyMap(),
    val favoriteIds: List<String> = emptyList(),
    val recentIds: List<String> = emptyList(),
    val playlists: List<MusicPlaylist> = emptyList(),
    val downloadedIds: List<String> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val visualizerStyle: String = VisualizerStyle.ARES.raw,
    val soundProfile: String = SoundProfile.NATURAL.raw,
    val animatedArtEnabled: Boolean = true,
    val autoTranslateLyrics: Boolean = false,
    val followedArtists: List<String> = emptyList(),
    val playCounts: Map<String, Int> = emptyMap(),
    val seenReleaseIds: List<String> = emptyList(),
    val savedAlbums: List<AlbumShowcase> = emptyList(),
    val customEQGains: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val crossfadeSeconds: Double = 0.0,
    val offlineMode: Boolean = false,
    val autoDownloadFavorites: Boolean = false,
    val totalListeningSeconds: Double = 0.0,
    val turntableFinish: String = TurntableFinish.OBSIDIAN.raw,
    val vinylEdition: String = VinylEdition.CLASSIC_BLACK.raw,
    val turntable3D: Boolean = true,
    val cassetteStyle: String = CassetteStyle.SMOKED_STUDIO.raw,
    val introEnabled: Boolean = true,
    val playerSurface: String = PlayerSurfaceTab.ARTWORK.raw,
    val lyricsFontScale: Float = 1f,
    val lockArtStyle: String = LockArtStyle.AUTOMATIC.raw,
    val deletedPlaylists: List<DeletedPlaylist> = emptyList(),
    val stage: PlayerStage? = null,
    val cloudMarks:List<CloudMark> = emptyList(),
    val linkListenedAt:Long = 0L,
    val resume:LumeLinkPlaybackTransfer? = null,
    val historyClearedAt:Long = 0L,
    val cloudPrefs:CloudPrefs = CloudPrefs(),
    val profilePlayed:List<String>? = null,
)

/**
 * Biblioteca local persistente: curtidas, playlists, histórico, Replay, preferências e metadados de downloads.
 * Estado exposto via Compose snapshot state.
 */
private class Saved<T>(initial: T) : kotlin.properties.ReadWriteProperty<Any?, T> {
    private val st = mutableStateOf(initial)
    override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): T = st.value
    override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: T) {
        if (st.value != value) { st.value = value; LibraryStore.save() }
    }
}

object LibraryStore {
    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.adriano.lumemusic.engine.LumeCoroutineHandler)
    private var saveJob: Job? = null
    private var ready = false

    var tracksById by mutableStateOf<Map<String, Track>>(emptyMap()); private set
    var favoriteIds by mutableStateOf<List<String>>(emptyList()); private set
    var recentIds by mutableStateOf<List<String>>(emptyList()); private set
    var playlists by mutableStateOf<List<MusicPlaylist>>(emptyList()); private set
    var downloadedIds by mutableStateOf<Set<String>>(emptySet()); private set
    var searchHistory by mutableStateOf<List<String>>(emptyList()); private set
    var followedArtists by mutableStateOf<List<String>>(emptyList()); private set
    var playCounts by mutableStateOf<Map<String, Int>>(emptyMap()); private set
    var seenReleaseIds by mutableStateOf<Set<String>>(emptySet()); private set
    var savedAlbums by mutableStateOf<List<AlbumShowcase>>(emptyList()); private set
    var totalListeningSeconds by mutableStateOf(0.0); private set
    /** Lápides de playlists apagadas (backup da biblioteca). */
    var deletedPlaylists by mutableStateOf<List<DeletedPlaylist>>(emptyList()); private set
    var cloudMarks:List<CloudMark> = emptyList()
        private set
    private fun mark(kind:String,id:String,removed:Boolean,list:String?=null,after:Long=0):Long {
        val m=CloudMark(kind,id,0,removed,list)
        val at=editClock(after,cloudMarks.firstOrNull {it.key==m.key}?.at ?: 0)
        if(kind=="artist" || safeCatalogId(id)) cloudMarks=CloudEdits(cloudMarks,listOf(m.copy(at=at))).marks
        return at
    }
    private fun applyEdits(incoming:List<CloudMark>) {
        if(cloudMarks.isEmpty() && incoming.isEmpty()) return
        val edits=CloudEdits(cloudMarks,incoming)
        cloudMarks=edits.marks
        favoriteIds=favoriteIds.filterNot { edits.removed("favorite",it) }
        followedArtists=followedArtists.filterNot { edits.removed("artist",it) }.distinctBy {it.lowercase()}
        savedAlbums=savedAlbums.filterNot { edits.removed("album",it.id) }
        playlists=playlists.map { edits.playlist(it,tracksById) }
    }
    var offlineStorageBytes by mutableStateOf(0L); private set
    var offlineFileSizes by mutableStateOf<Map<String, Long>>(emptyMap()); private set
    @Volatile private var downloadedIdByVideoId: Map<String, String> = emptyMap()
    @Volatile private var downloadedIdByStableId: Map<String, String> = emptyMap()

    private fun rebuildDownloadIndexes() {
        val byVid = HashMap<String, String>(downloadedIds.size)
        val byStable = HashMap<String, String>(downloadedIds.size)
        for (id in downloadedIds) {
            val tr = tracksById[id]
            if (tr != null) {
                tr.videoId?.takeIf { it.isNotEmpty() }?.let { byVid[it] = id }
                val st = Track.stableId(tr.title, tr.artist)
                if (st.isNotEmpty()) byStable[st] = id
            } else {
                byVid[id] = id
            }
        }
        downloadedIdByVideoId = byVid
        downloadedIdByStableId = byStable
    }

    // Preferências
    var visualizerStyle by Saved(VisualizerStyle.ARES)
    var soundProfile by Saved(SoundProfile.NATURAL)
    var animatedArtEnabled by Saved(true)
    var autoTranslateLyrics by Saved(false)
    var customEQGains by Saved(listOf(0f, 0f, 0f, 0f, 0f))
    var crossfadeSeconds by Saved(0.0)
    var offlineMode by Saved(false)
    var autoDownloadFavorites by Saved(false)
    var turntableFinish by Saved(TurntableFinish.OBSIDIAN)
    var vinylEdition by Saved(VinylEdition.CLASSIC_BLACK)
    var turntable3D by Saved(true)
    var cassetteStyle by Saved(CassetteStyle.SMOKED_STUDIO)
    var introEnabled by Saved(true)
    var playerSurface by Saved(PlayerSurfaceTab.ARTWORK)
    var stage by Saved<PlayerStage?>(null)
        private set
    val stages get() = PlayerStage.options
    fun selectStage(mode: Int) {
        mergeStage(PlayerStage(mode, maxOf(System.currentTimeMillis(), (stage?.at ?: 0L)+1)))
    }
    fun mergeStage(next: PlayerStage?) {
        if (next == null || !next.winsOver(stage)) return
        stage = next
        com.adriano.lumemusic.ui.AppModel.playerStyle = next.classic()
    }
    var lyricsFontScale by Saved(1f)
    /** Arte da tela de bloqueio: Automático (segue o palco), Capa, Vinil ou Fita K7. */
    var lockArtStyle by Saved(LockArtStyle.AUTOMATIC)
    /** 6.5: nome pessoal do usuário (personaliza saudação e aba "Feito para [Nome]" no Explorar). */
    var userName by mutableStateOf("")
        private set

    var historyClearedAt=0L
        private set
    var cloudPrefs=CloudPrefs()
        private set
    private var applyingPrefs=false
    private var signedOut=false
    private fun capturePrefs() {
        if(!signedOut) cloudPrefs=cloudPrefs.capture(userName,crossfadeSeconds,soundProfile.raw,effectiveEQGains)
    }
    private fun applyPrefs(remote:CloudPrefs) {
        val next=cloudPrefs.merging(remote)
        if(next==cloudPrefs) return
        applyingPrefs=true
        try {
            cloudPrefs=next
            next.name?.let { if(it.value!=userName) updateUserName(it.value) }
            next.fade?.let { crossfadeSeconds=it.value }
            next.sound?.let {
                soundProfile=SoundProfile.fromRaw(it.value)
                if(soundProfile==SoundProfile.CUSTOM) customEQGains=it.gains
            }
            com.adriano.lumemusic.audio.AudioPlayer.refreshAudioPrefs()
        } finally { applyingPrefs=false }
    }
    fun pairPreferences(raw:String,seconds:Double,profile:SoundProfile,gains:List<Float>) {
        signedOut=false
        val preset=if(profile==SoundProfile.CUSTOM) gains else profile.defaultGains
        val seed=CloudPrefs().capture(raw,seconds,profile.raw,preset)
        val current=cloudPrefs
        cloudPrefs=CloudPrefs()
        applyPrefs(seed.merging(current))
    }
    fun forgetDisplayName() {
        signedOut=true
        updateUserName("")
    }
    fun updateUserName(raw: String) {
        val clean = raw.trim()
        userName = clean
        if (ready) {
            appContext.getSharedPreferences("lume_profile", Context.MODE_PRIVATE)
                .edit().putString("userName", clean).apply()
            if(!signedOut) save()
        }
    }

    /** Importa conta e biblioteca recebidas via Lume Link (QR Code) ou retorno bidirecional do Windows. */
    fun importFromLumeLink(
        favorites: List<Track>,
        recents: List<Track>,
        playlists: List<MusicPlaylist>,
        followedArtists: List<String>,
        savedAlbums: List<AlbumShowcase>,
        playCounts: Map<String, Int>,
        totalSeconds: Double,
        playlistTracks: List<Track> = emptyList(),
        deleted: List<DeletedPlaylist> = emptyList(),
        listenedAt: Long = 0L,
        playback: com.adriano.lumemusic.link.LumeLinkPlaybackTransfer? = null,
        downloads: List<Track> = emptyList(),
        edits: List<CloudMark> = emptyList(),
        canonical:Boolean = false,
        clearedAt:Long=0L,
        prefs:CloudPrefs?=null,
    ) {
        prefs?.let { applyPrefs(it) }
        if(clearedAt>historyClearedAt) resetHistory(clearedAt)
        val history=clearedAt==historyClearedAt
        val beforeCatalog=tracksById
        registerAll(playlistTracks)
        registerAll(favorites)
        registerAll(recents)
        if (favorites.isNotEmpty()) {
            val ids = favorites.map { it.id }
            favoriteIds = if (canonical) (favoriteIds + ids).distinct().inAccountOrder(ids) { it }
                else (ids + favoriteIds).distinct()
        }
        val newer = history && listenedAt > maxOf(linkListenedAt,historyClearedAt) && !com.adriano.lumemusic.audio.AudioPlayer.isPlaying
        val remote = recents.map { it.id }.toMutableList()
        if (newer) {
            linkListenedAt = listenedAt
            playback?.currentTrack?.let { t ->
                register(t)
                remote.add(0,t.id)
                remoteResume = t.id to playback.currentTime
            }
        }
        if(history) recentIds = (if (newer) remote + recentIds else recentIds + remote).distinct().take(120)
        val tomb = (deletedPlaylists + deleted).groupBy { it.id }.mapValues { it.value.maxOf { d -> d.at } }
        deletedPlaylists = tomb.map { DeletedPlaylist(it.key,it.value) }.sortedBy { it.at }.takeLast(500)
        val merged = this.playlists.associateBy { it.id }.toMutableMap()
        for (pl in playlists) {
            val prev = merged[pl.id]
            if (prev == null || prev.partial || pl.partial || pl.lastChange > prev.lastChange || (canonical && pl.lastChange==prev.lastChange))
                merged[pl.id] = preservePrivate(pl,prev,beforeCatalog)
        }
        registerAll(downloads)
        val mirror = "lume_link_downloads"
        if (downloads.isNotEmpty() && mirror !in tomb) {
            val pl = merged[mirror] ?: MusicPlaylist(id=mirror,name="Baixadas · Lume Link",sourceBadge="Lume Link")
            val ids = (pl.trackIds + downloads.map { it.id }).distinct()
            if (ids != pl.trackIds) merged[mirror] = pl.copy(trackIds=ids,updatedAt=System.currentTimeMillis())
        }
        this.playlists = merged.values.filter { (tomb[it.id] ?: -1L) < it.lastChange }
        if (canonical) this.playlists = this.playlists.inAccountOrder(playlists.map { it.id }) { it.id }
        if (followedArtists.isNotEmpty()) {
            this.followedArtists = if (canonical)
                (this.followedArtists + followedArtists).distinctBy { it.lowercase() }
                    .inAccountOrder(followedArtists.map { it.lowercase() }) { it.lowercase() }
                else (followedArtists + this.followedArtists).distinct()
        }
        if (savedAlbums.isNotEmpty()) {
            val albums = (this.savedAlbums + savedAlbums).distinctBy { it.id }
            this.savedAlbums = if (canonical) albums.inAccountOrder(savedAlbums.map { it.id }) { it.id } else albums
        }
        if (history && playCounts.isNotEmpty()) {
            val m = this.playCounts.toMutableMap()
            for ((k, v) in playCounts) m[k] = maxOf(m[k] ?: 0, v)
            this.playCounts = m
        }
        if (history && totalSeconds > totalListeningSeconds) totalListeningSeconds = totalSeconds
        applyEdits(edits)
        persistState(!canonical)
    }

    /** 6.0: ajuste fino de sincronia das letras por faixa (em segundos). */
    val lyricsOffsets = androidx.compose.runtime.mutableStateMapOf<String, Double>()

    fun lyricsOffset(trackId: String): Double = if (trackId.isEmpty()) 0.0 else (lyricsOffsets[trackId] ?: 0.0)

    fun setLyricsOffset(trackId: String, offset: Double) {
        if (trackId.isEmpty()) return
        val snapped = kotlin.math.round(offset.coerceIn(-10.0, 10.0) * 2.0) / 2.0
        if (kotlin.math.abs(snapped) < 0.05) lyricsOffsets.remove(trackId) else lyricsOffsets[trackId] = snapped
        if (ready) {
            val prefs = appContext.getSharedPreferences("lume_lyrics_offsets", Context.MODE_PRIVATE)
            prefs.edit().apply {
                if (kotlin.math.abs(snapped) < 0.05) remove(trackId) else putFloat(trackId, snapped.toFloat())
            }.apply()
        }
    }

    /** Estilo efetivo: no Automático, segue o estilo escolhido no Tocando agora (Capa, Vinil ou Fita K7). */
    val resolvedLockArtStyle: LockArtStyle
        get() = if (lockArtStyle != LockArtStyle.AUTOMATIC) lockArtStyle
        else when (playerSurface) {
            PlayerSurfaceTab.CASSETTE -> LockArtStyle.CASSETTE
            PlayerSurfaceTab.ARTWORK -> LockArtStyle.COVER
            else -> LockArtStyle.VINYL
        }

    private val storeFile get() = File(File(appContext.filesDir, "LumeMusic").also { it.mkdirs() },
        appContext.getSharedPreferences("link_profiles",0).getString("file",null) ?: "library_v1.json")

    // A primeira conta conserva o arquivo original. Após Desconectar, outra conta
    // usa seu próprio arquivo e não recebe de volta listas do dono anterior.
    @Volatile private var boundMobile:String?=null
    private fun mobileAccount(includeSaved:Boolean=false):LibraryOwner? {
        val service=Access.service
        val info=(service.state.value as? AccessState.Active)?.info
            ?: (if(includeSaved) service.savedInfo() else null) ?: return null
        if(info.code.isBlank() && !info.trial) return null
        return mobileOwner(service.deviceId(),info.code,info.lifetime,info.trial)
    }
    /** All switches run on Main, before capture. A failed archive/restore keeps sync closed. */
    internal fun prepareMobileProfile(includeSaved:Boolean=false):Boolean {
        if(!ready || LumeLink.isTvDevice(appContext))return false
        val account=mobileAccount(includeSaved) ?: return false
        if(boundMobile==account.id) return true
        boundMobile=null
        return runCatching {
            val prefs=appContext.getSharedPreferences("link_profiles",0)
            val previous=prefs.getString("active",null)
            val promote=account.promote?.takeIf { it==previous }
            selectTvProfile(account.id,promote)
            signedOut=false
            boundMobile=account.id
            if(previous!=null && previous!=account.id && promote==null) LibraryBackup.profileChanged()
            true
        }.getOrDefault(false)
    }
    internal fun mobileProfileReady():Boolean {
        val active=boundMobile ?: return false
        return mobileAccount()?.id==active
    }
    internal val activeProfile get()=boundMobile

    private val fileLock=Any()
    fun selectTvProfile(id:String,promote:String?=null) {
        val prefs=appContext.getSharedPreferences("link_profiles",0)
        val first=prefs.getString("first",null)
        val name=profileFile(id,first,promote) {prefs.getString("slot."+it,null)}
        require(name=="library_v1.json" || Regex("library_[a-f0-9]{64}(_new)?[.]json").matches(name))
        val old=storeFile
        val next=File(old.parentFile,name)
        val change=prefs.edit().putString("active",id).putString("file",name)
        if(first==null || first==promote) change.putString("first",id)
        if(promote!=null && first!=promote) {
            // Non-primary profiles need a durable alias too. Retire the old slot.
            change.putString("slot."+id,name).putString("slot."+promote,"library_"+promote+"_new.json")
        }
        if(old==next) {
            check(change.commit())
            return
        }
        val target=if(next.exists()) LumeJsonLib.decode(next.readText()) else Snapshot()
        saveJob?.cancel()
        val archive=File(old.parentFile,old.name+".switch")
        archive.writeText(LumeJsonLib.encode(snapshot().copy(profilePlayed=LumeDNAEngine.exportFingerprints())))
        synchronized(fileLock) { check(archive.renameTo(old)) }
        com.adriano.lumemusic.audio.AudioPlayer.leaveTvProfile()
        DownloadManager.cancelAll()
        check(change.commit())
        ready=false
        try {
            load(target)
            LumeDNAEngine.switchLibrary(appContext,target.profilePlayed.orEmpty())
            offlineFileSizes=emptyMap()
            offlineStorageBytes=0
            appContext.getSharedPreferences("lume_profile",0).edit().putString("userName",userName).apply()
        } finally { ready=true }
        reconcileOfflineFiles()
    }
    val offlineDir: File get() = File(appContext.filesDir, "OfflineAudio").also { it.mkdirs() }

    fun init(context: Context) {
        if (ready) return
        appContext = context.applicationContext
        MusicStyle.init(appContext)
        load()
        reconcileOfflineFiles()
        runCatching {
            userName = cloudPrefs.name?.value ?: appContext.getSharedPreferences("lume_profile", Context.MODE_PRIVATE).getString("userName", "").orEmpty()
            capturePrefs()
        }
        scope.launch(kotlinx.coroutines.Dispatchers.Default) { LumeDNAEngine.init(appContext) }
        runCatching {
            val prefs = appContext.getSharedPreferences("lume_lyrics_offsets", Context.MODE_PRIVATE)
            for ((k, v) in prefs.all) {
                if (v is Float) lyricsOffsets[k] = v.toDouble()
            }
        }
        ready = true
    }

    // ---------- Arquivos offline ----------

    private fun safeName(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    /** Resolve o ID baixado correspondente a uma faixa (por `id`, `videoId` ou `stableId(title, artist)`). */
    fun resolvedDownloadedId(track: Track): String? {
        if (track.id in downloadedIds) return track.id
        val v = track.videoId
        if (!v.isNullOrEmpty()) {
            if (v in downloadedIds) return v
            downloadedIdByVideoId[v]?.let { return it }
        }
        val st = Track.stableId(track.title, track.artist)
        if (st in downloadedIds) return st
        downloadedIdByStableId[st]?.let { return it }
        return null
    }

    fun isDownloaded(track: Track): Boolean = resolvedDownloadedId(track) != null

    fun localAudioFile(track: Track): File = localAudioFile(resolvedDownloadedId(track) ?: track.id)

    fun localAudioFile(trackId: String): File {
        val base = safeName(trackId)
        val m4a = File(offlineDir, "$base.m4a")
        if (m4a.exists()) return m4a
        val mp4 = File(offlineDir, "$base.mp4")
        if (mp4.exists()) return mp4
        val mp3 = File(offlineDir, "$base.mp3")
        if (mp3.exists()) return mp3
        return m4a
    }

    fun removeDownload(trackId: String) {
        val base = safeName(trackId)
        val prev = offlineFileSizes[trackId] ?: 0L
        offlineFileSizes = offlineFileSizes - trackId
        offlineStorageBytes = (offlineStorageBytes - prev).coerceAtLeast(0L)
        downloadedIds = downloadedIds - trackId
        rebuildDownloadIndexes()
        save()
        scope.launch {
            File(offlineDir, "$base.m4a").delete()
            File(offlineDir, "$base.mp4").delete()
            File(offlineDir, "$base.mp3").delete()
            File(offlineDir, "$base.part").delete()
        }
    }

    /** O(1) em memória (sem I/O de disco na thread de UI a cada TrackRow). */
    fun isDownloaded(trackId: String): Boolean = trackId in downloadedIds

    fun removeAllDownloads() {
        val ids = downloadedIds.toList()
        downloadedIds = emptySet()
        offlineFileSizes = emptyMap()
        offlineStorageBytes = 0L
        rebuildDownloadIndexes()
        save()
        scope.launch {
            for (id in ids) {
                val base = safeName(id)
                File(offlineDir, "$base.m4a").delete()
                File(offlineDir, "$base.mp4").delete()
                File(offlineDir, "$base.mp3").delete()
                File(offlineDir, "$base.part").delete()
            }
        }
    }

    fun fileSizeBytes(trackId: String): Long = offlineFileSizes[trackId] ?: 0L

    fun fileSizeFormatted(trackId: String): String {
        val bytes = fileSizeBytes(trackId)
        if (bytes <= 0) return ""
        return "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }

    val offlineStorageFormatted: String
        get() {
            val mb = offlineStorageBytes / (1024.0 * 1024.0)
            return if (mb >= 1024) "%.2f GB".format(mb / 1024.0) else "%.1f MB".format(mb)
        }

    private fun reconcileOfflineFiles() {
        val targetFile=storeFile
        val snapshotIds = downloadedIds
        val knownIds = snapshotIds + tracksById.keys
        scope.launch {
            val dir = offlineDir
            val valid = HashSet<String>()
            val sizes = HashMap<String, Long>()
            var total = 0L
            for (id in knownIds) {
                val f = localAudioFile(id)
                if (f.exists()) {
                    val len = f.length()
                    if (len > 4096L) {
                        valid.add(id)
                        sizes[id] = len
                        total += len
                    } else {
                        f.delete()
                    }
                }
            }
            dir.listFiles()?.forEach { if (it.name.endsWith(".part") || it.name.endsWith(".strip.tmp")) it.delete() }
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                if(storeFile!=targetFile) return@withContext
                val newlyAdded = downloadedIds - snapshotIds
                val merged = valid + newlyAdded
                var changed = false
                if (merged != downloadedIds) {
                    downloadedIds = merged
                    rebuildDownloadIndexes()
                    changed = true
                }
                // Auto Backup do Android restaura library_v1.json sem os áudios em OfflineAudio:
                // se todas as faixas baixadas sumiram do disco, desliga offlineMode para não travar o app inteiro.
                if (snapshotIds.isNotEmpty() && merged.isEmpty() && offlineMode) {
                    offlineMode = false
                    changed = true
                }
                if (changed) save()
                val mergedSizes = HashMap(sizes)
                var sum = total
                for (id in newlyAdded) {
                    val sz = offlineFileSizes[id] ?: 0L
                    if (sz > 0L) { mergedSizes[id] = sz; sum += sz }
                }
                offlineFileSizes = mergedSizes
                offlineStorageBytes = sum
            }
        }
    }

    // ---------- Faixas ----------

    fun register(track: Track) {
        val existing = tracksById[track.id]
        if (existing == null) {
            tracksById = tracksById + (track.id to track.copy(radioGenre = null))
            return
        }
        var e = existing
        if (e.videoId == null && track.videoId != null) e = e.copy(videoId = track.videoId)
        if (e.artworkURL.isEmpty() && track.artworkURL.isNotEmpty()) e = e.copy(artworkURL = track.artworkURL)
        else if (track.artworkURL.isNotEmpty() && com.adriano.lumemusic.engine.ArtworkResolver.needsUpgrade(e.artworkURL) && !com.adriano.lumemusic.engine.ArtworkResolver.needsUpgrade(track.artworkURL)) {
            e = e.copy(artworkURL = track.artworkURL)
        }
        if (e.animatedArtworkURL == null && track.animatedArtworkURL != null) e = e.copy(animatedArtworkURL = track.animatedArtworkURL)
        if (e.duration <= 0 && track.duration > 0) e = e.copy(duration = track.duration)
        if (e.album.isEmpty() && track.album.isNotEmpty()) e = e.copy(album = track.album)
        if (e != existing) tracksById = tracksById + (track.id to e)
    }

    fun registerAll(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val cur = tracksById
        var m: MutableMap<String, Track>? = null
        for (t in tracks) {
            val ex = (m ?: cur)[t.id]
            if (ex == null) {
                if (m == null) m = cur.toMutableMap()
                m[t.id] = t.copy(radioGenre = null)
            } else {
                var e = ex
                if (e.videoId == null && t.videoId != null) e = e.copy(videoId = t.videoId)
                if (e.artworkURL.isEmpty() && t.artworkURL.isNotEmpty()) e = e.copy(artworkURL = t.artworkURL)
                if (e.duration <= 0 && t.duration > 0) e = e.copy(duration = t.duration)
                if (e.album.isEmpty() && t.album.isNotEmpty()) e = e.copy(album = t.album)
                if (e != ex) {
                    if (m == null) m = cur.toMutableMap()
                    m[t.id] = e
                }
            }
        }
        if (m != null) tracksById = m
    }

    fun updateVideoId(videoId: String, trackId: String) {
        val tr = tracksById[trackId] ?: return
        if (tr.videoId == videoId) return
        tracksById = tracksById + (trackId to tr.copy(videoId = videoId)); save()
    }

    fun updateAnimatedArt(url: String, trackId: String) {
        val tr = tracksById[trackId] ?: return
        tracksById = tracksById + (trackId to tr.copy(animatedArtworkURL = url)); save()
    }

    fun updateArtwork(url: String, trackId: String) {
        val tr = tracksById[trackId] ?: return
        if (tr.artworkURL == url) return
        tracksById = tracksById + (trackId to tr.copy(artworkURL = url)); save()
    }

    fun isFavorite(trackId: String) = trackId in favoriteIds

    fun toggleFavorite(track: Track) {
        register(track)
        if (track.id in favoriteIds) {
            favoriteIds = favoriteIds - track.id
        } else {
            favoriteIds = listOf(track.id) + favoriteIds
            Haptics.success()
            if (autoDownloadFavorites && !isDownloaded(track)) DownloadManager.download(track)
        }
        mark("favorite",track.id,track.id !in favoriteIds)
        save(); LibraryBackup.markChanged()
    }

    /** Adiciona uma lista de faixas em Músicas Curtidas de uma vez (sem duplicar e com um único save). */
    fun addFavorites(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val existing = favoriteIds.toHashSet()
        val toPrepend = ArrayList<String>()
        registerAll(tracks)
        for (t in tracks) {
            if (existing.add(t.id)) toPrepend.add(t.id)
        }
        if (toPrepend.isEmpty()) return
        favoriteIds = toPrepend + favoriteIds
        val now=System.currentTimeMillis()
        val prior=cloudMarks.filter { it.kind=="favorite" }.associate { it.id to it.at }
        cloudMarks=CloudEdits(cloudMarks,toPrepend.filter(::safeCatalogId).map {
            CloudMark("favorite",it,editClock(prior[it] ?: 0,now=now),false)
        }).marks
        save(); LibraryBackup.markChanged()
    }

    var linkListenedAt: Long = 0L
    private var remoteResume: Pair<String,Double>? = null
    internal fun cloudResume()=remoteResume?.let { (id,pos) ->
        tracksById[id]?.let {LumeLinkPlaybackTransfer(currentTrack=it,currentTime=pos)}
    }
    internal fun receiveTick(t:CloudTick) {
        if(t.at<=maxOf(linkListenedAt,historyClearedAt) || !tracksById.containsKey(t.id) ||
            com.adriano.lumemusic.audio.AudioPlayer.isPlaying) return
        linkListenedAt=t.at
        remoteResume=t.id to t.seconds
        persistState(false)
    }
    fun consumeLinkPosition(track: Track): Long {
        val (id,pos) = remoteResume ?: return 0L
        if (id != track.id) return 0L
        remoteResume = null
        return if (pos > 2 && (track.duration == 0.0 || pos < track.duration - 5)) (pos*1000).toLong() else 0L
    }
    fun linkRevision() = listOf(playlists, deletedPlaylists, favoriteIds, recentIds, downloadedIds,
        followedArtists, savedAlbums, playCounts, stage, cloudMarks,historyClearedAt).hashCode()
    fun recordPlay(track: Track) {
        remoteResume = null
        linkListenedAt = editClock(linkListenedAt,historyClearedAt)
        register(track)
        recentIds = (listOf(track.id) + recentIds.filter { it != track.id }).take(120)
        playCounts = playCounts + (track.id to ((playCounts[track.id] ?: 0) + 1))
        totalListeningSeconds += if (track.duration > 0) track.duration else 195.0
        LumeDNAEngine.markPlayed(track)
        save()
    }

    val effectiveEQGains: List<Float> get() = if (soundProfile == SoundProfile.CUSTOM) customEQGains else soundProfile.defaultGains

    // ---------- Álbuns salvos ----------

    fun isAlbumSaved(id: String) = savedAlbums.any { it.id == id }

    fun toggleSaveAlbum(album: AlbumShowcase, tracks: List<Track> = emptyList()) {
        if (isAlbumSaved(album.id)) {
            savedAlbums = savedAlbums.filter { it.id != album.id }
        } else {
            var copy = album
            if (copy.tracks.isEmpty() && tracks.isNotEmpty()) copy = copy.copy(tracks = tracks)
            registerAll(copy.tracks)
            savedAlbums = listOf(copy) + savedAlbums
            Haptics.success()
        }
        mark("album",album.id,!isAlbumSaved(album.id))
        save()
    }

    // ---------- Playlists ----------

    fun createPlaylist(
        name: String, subtitle: String = "", sourceBadge: String = "Lume", artworkURL: String = "", tracks: List<Track> = emptyList(),
    ): MusicPlaylist {
        registerAll(tracks)
        val ids = tracks.map { it.id }.distinct()
        val cover = artworkURL.ifEmpty { tracks.firstOrNull { it.artworkURL.isNotEmpty() }?.artworkURL ?: "" }
        val now = System.currentTimeMillis()
        val pl = MusicPlaylist(name = name, subtitle = subtitle, artworkURL = cover, trackIds = ids, sourceBadge = sourceBadge, createdAt = now, updatedAt = now)
        playlists = listOf(pl) + playlists
        deletedPlaylists = deletedPlaylists.filter { it.id != pl.id }
        save(); LibraryBackup.markChanged()
        return pl
    }

    fun receiveAddition(t:Track, id:String, name:String, at:Long) {
        if (!t.canSync() || at<=0 || deletedPlaylists.any { it.id==id }) return
        val stamp=minOf(at,System.currentTimeMillis()+300_000L)
        val prior=cloudMarks.firstOrNull {it.kind=="track" && it.list==id && it.id==t.id}
        if (prior!=null && prior.at>=stamp) return
        val pl=playlists.firstOrNull { it.id==id }
        if(prior==null && pl!=null && !pl.partial && t.id !in pl.trackIds && pl.lastChange>stamp) return
        register(t)
        cloudMarks=CloudEdits(cloudMarks,listOf(CloudMark("track",t.id,stamp,false,id))).marks
        playlists=if (pl==null) playlists + MusicPlaylist(id=id,name=name,artworkURL=t.artworkURL,trackIds=listOf(t.id),
            createdAt=1L,updatedAt=stamp,partial=true)
        else playlists.map { if (it.id==id) it.copy(trackIds=(it.trackIds+t.id).distinct(),
            updatedAt=maxOf(it.lastChange,stamp),artworkURL=it.artworkURL.ifEmpty { t.artworkURL }) else it }
        save(); LibraryBackup.markChanged()
    }

    fun addTrack(track: Track, playlistId: String) {
        register(track)
        val idx = playlists.indexOfFirst { it.id == playlistId }
        if (idx < 0) return
        val pl = playlists[idx]
        if (track.id in pl.trackIds) return
        val updated = pl.copy(
            trackIds = pl.trackIds + track.id,
            artworkURL = if (pl.artworkURL.isEmpty() && track.artworkURL.isNotEmpty()) track.artworkURL else pl.artworkURL,
            updatedAt = mark("track",track.id,false,playlistId,pl.lastChange),
        )
        playlists = playlists.toMutableList().also { it[idx] = updated }
        save(); LibraryBackup.markChanged()
        com.adriano.lumemusic.link.LumeLink.record(track,updated)
    }

    fun removeTrack(trackId: String, playlistId: String) {
        val list=playlists.firstOrNull {it.id==playlistId && trackId in it.trackIds} ?: return
        val at=mark("track",trackId,true,playlistId,list.lastChange)
        playlists = playlists.map { if (it.id == playlistId) it.copy(trackIds = it.trackIds.filter { t -> t != trackId }, updatedAt = at) else it }
        save(); LibraryBackup.markChanged()
    }

    fun deletePlaylist(playlistId: String) {
        val list=playlists.firstOrNull { it.id==playlistId } ?: return
        val prior=deletedPlaylists.filter { it.id==playlistId }.maxOfOrNull { it.at } ?: 0L
        val at=editClock(list.lastChange,prior)
        playlists = playlists.filter { it.id != playlistId }
        deletedPlaylists = (deletedPlaylists.filter { it.id != playlistId } + DeletedPlaylist(playlistId, at)).takeLast(500)
        save(); LibraryBackup.markChanged()
    }

    fun renamePlaylist(playlistId: String, name: String) {
        val clean=name.trim()
        val list=playlists.firstOrNull { it.id==playlistId } ?: return
        if(clean.isEmpty()) return
        val now=editClock(list.lastChange,cloudMarks.firstOrNull {it.kind=="rename" && it.id==playlistId}?.at ?: 0L)
        cloudMarks=CloudEdits(cloudMarks,listOf(CloudMark("rename",playlistId,now,false,name=clean))).marks
        playlists = playlists.map { if (it.id == playlistId) it.copy(name = clean, updatedAt = now) else it }
        save(); LibraryBackup.markChanged()
    }

    fun reorderPlaylist(playlistId: String, from: Int, to: Int) {
        playlists = playlists.map {
            if (it.id != playlistId) it else {
                val ids = it.trackIds.toMutableList()
                if (from !in ids.indices) return@map it
                val item = ids.removeAt(from)
                ids.add(to.coerceIn(0, ids.size), item)
                it.copy(trackIds = ids, updatedAt = editClock(it.lastChange))
            }
        }
        save(); LibraryBackup.markChanged()
    }

    fun markDownloaded(track: Track, fileSize: Long = -1L) {
        register(track)
        downloadedIds = downloadedIds + track.id
        rebuildDownloadIndexes()
        if (fileSize > 0L) {
            val prev = offlineFileSizes[track.id] ?: 0L
            offlineFileSizes = offlineFileSizes + (track.id to fileSize)
            offlineStorageBytes = (offlineStorageBytes - prev + fileSize).coerceAtLeast(0L)
        } else {
            scope.launch {
                val len = localAudioFile(track.id).takeIf { it.exists() }?.length() ?: 0L
                if (len > 0L) {
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        val prev = offlineFileSizes[track.id] ?: 0L
                        offlineFileSizes = offlineFileSizes + (track.id to len)
                        offlineStorageBytes = (offlineStorageBytes - prev + len).coerceAtLeast(0L)
                    }
                }
            }
        }
        save()
    }

    // ---------- Backup da biblioteca (contrato 5.2 A) ----------

    private fun videoIdOf(t: Track): String? = t.videoId?.takeIf { it.isNotBlank() }

    private fun lbTrack(t: Track, vid: String) = LbTrack(
        videoId = vid, title = t.title, artist = t.artist, album = t.album.ifEmpty { null },
        durationSec = if (t.duration > 0) Math.round(t.duration).toInt() else null, artworkUrl = t.artworkURL.ifEmpty { null },
    )

    /** Biblioteca no formato LibraryV1. Faixas sem videoId (arquivos do aparelho) não entram. */
    fun exportLibrary(): LibraryV1 {
        fun tracksOf(ids: List<String>): List<LbTrack> {
            val seen = HashSet<String>()
            return ids.mapNotNull { id -> tracksById[id]?.let { t -> videoIdOf(t)?.takeIf { seen.add(it) }?.let { vid -> lbTrack(t, vid) } } }
        }
        return LibraryV1(
            exportedAt = System.currentTimeMillis(), platform = "android", app = com.adriano.lumemusic.access.AccessConfig.APP_VERSION,
            playlists = playlists.map { LbPlaylist(it.id, it.name, it.createdAt, it.lastChange, tracksOf(it.trackIds)) },
            liked = tracksOf(favoriteIds),
            followed = followedArtists,
            deletedPlaylists = deletedPlaylists.map { LbDeleted(it.id, it.at) },
        )
    }

    /**
     * Aplica uma biblioteca JÁ MESCLADA (LibraryMerge) sem apagar nada local: faixas sem videoId continuam nas playlists,
     * a ordem local é mantida e o que vem de fora entra no fim. Devolve true se algo mudou.
     */
    fun applyMerged(m: LibraryV1): Boolean {
        val before = listOf(playlists, favoriteIds, followedArtists, deletedPlaylists)
        val byVid = HashMap<String, String>()
        for (t in tracksById.values) videoIdOf(t)?.let { byVid.putIfAbsent(it, t.id) }
        fun localId(lt: LbTrack): String {
            byVid[lt.videoId]?.let { return it }
            if (tracksById.containsKey(lt.videoId)) { byVid[lt.videoId] = lt.videoId; return lt.videoId }
            val t = newTrack(
                videoId = lt.videoId, title = lt.title, artist = lt.artist, album = lt.album ?: "",
                duration = (lt.durationSec ?: 0).toDouble(), artworkURL = lt.artworkUrl ?: "",
            )
            register(t); byVid[lt.videoId] = t.id
            return t.id
        }
        fun cover(ids: List<String>) = ids.firstNotNullOfOrNull { tracksById[it]?.artworkURL?.takeIf { u -> u.isNotEmpty() } } ?: ""

        val mergedById = m.playlists.associateBy { it.id }
        val localIds = playlists.map { it.id }.toSet()
        val out = ArrayList<MusicPlaylist>()
        for (lp in playlists) {
            val mp = mergedById[lp.id] ?: continue   // apagada por lápide mais nova
            if (mp.updated > lp.lastChange) {
                val keepLocal = lp.trackIds.filter { id -> tracksById[id]?.let { videoIdOf(it) == null } ?: false }
                val ids = (mp.tracks.map(::localId) + keepLocal).distinct()
                out += lp.copy(name = mp.name.ifEmpty { lp.name }, trackIds = ids, createdAt = mp.created.takeIf { it > 0 } ?: lp.createdAt,
                    updatedAt = mp.updated, artworkURL = lp.artworkURL.ifEmpty { cover(ids) })
            } else out += lp
        }
        for (mp in m.playlists) if (mp.id !in localIds) {
            val ids = mp.tracks.map(::localId).distinct()
            out += MusicPlaylist(id = mp.id, name = mp.name.ifEmpty { L("Playlist") }, artworkURL = cover(ids), trackIds = ids,
                createdAt = mp.created.takeIf { it > 0 } ?: mp.updated, updatedAt = mp.updated)
        }
        playlists = out
        deletedPlaylists = m.deletedPlaylists.map { DeletedPlaylist(it.id, it.at) }.takeLast(500)

        val fav = favoriteIds.toMutableList(); val favSet = fav.toHashSet()
        for (lt in m.liked) { val id = localId(lt); if (favSet.add(id)) fav.add(id) }
        favoriteIds = fav

        val fol = followedArtists.toMutableList()
        for (f in m.followed) if (fol.none { it.equals(f, ignoreCase = true) }) fol.add(f)
        followedArtists = fol

        applyEdits(emptyList())
        val changed = before != listOf(playlists, favoriteIds, followedArtists, deletedPlaylists)
        if (changed) save()
        return changed
    }

    // ---------- Artistas ----------

    fun isFollowing(artist: String) = followedArtists.any { ArtistAliases.key(it) == ArtistAliases.key(artist) }

    fun toggleFollow(artist: String) {
        val clean = artist.trim()
        if (clean.isEmpty()) return
        if (isFollowing(clean)) followedArtists = followedArtists.filter { ArtistAliases.key(it) != ArtistAliases.key(clean) }
        else { followedArtists = listOf(clean) + followedArtists; Haptics.success() }
        mark("artist",clean,!isFollowing(clean))
        save(); LibraryBackup.markChanged()
    }

    fun markReleasesSeen(ids: Collection<String>) { seenReleaseIds = seenReleaseIds + ids; save() }

    fun addSearchTerm(q: String) {
        val clean = q.trim()
        if (clean.isEmpty()) return
        searchHistory = (listOf(clean) + searchHistory.filter { !it.equals(clean, ignoreCase = true) }).take(12)
        save()
    }

    fun clearSearchHistory() { searchHistory = emptyList(); save() }

    private fun resetHistory(at:Long) {
        historyClearedAt=at
        recentIds=emptyList()
        playCounts=emptyMap()
        totalListeningSeconds=0.0
        linkListenedAt=0L
        remoteResume=null
    }
    fun clearListeningHistory() { resetHistory(editClock(linkListenedAt,historyClearedAt)); save() }

    // ---------- Derivados ----------

    val favoriteTracks: List<Track> get() = favoriteIds.mapNotNull { tracksById[it] }
    val recentTracks: List<Track> get() = recentIds.mapNotNull { tracksById[it] }
    val downloadedTracks: List<Track>
        get() = downloadedIds.mapNotNull { if (isDownloaded(it)) tracksById[it] else null }
            .sortedBy { it.title.lowercase() }

    fun tracks(playlist: MusicPlaylist): List<Track> = playlist.trackIds.mapNotNull { tracksById[it] }

    val mostPlayedTracks: List<Track>
        get() = playCounts.entries.sortedByDescending { it.value }.mapNotNull { tracksById[it.key] }

    val replaySummary: ReplaySummary
        get() {
            val totalPlays = playCounts.values.sum()
            val mins = maxOf(Math.round(totalListeningSeconds / 60.0).toInt(), totalPlays * 3)
            val topTracks = playCounts.entries.sortedByDescending { it.value }
                .mapNotNull { e -> tracksById[e.key]?.let { it to e.value } }.take(10)
            val score = HashMap<String, Pair<String, Int>>()
            for ((id, n) in playCounts) {
                val t = tracksById[id] ?: continue
                val main = mainArtist(t.artist)
                if (main.isEmpty() || main == "Artista") continue
                val key = main.lowercase()
                score[key] = main to ((score[key]?.second ?: 0) + n)
            }
            val topArtists = score.values.sortedByDescending { it.second }.take(10)
            return ReplaySummary(totalPlays, mins, playCounts.size, score.size, topTracks, topArtists)
        }

    val topListenedArtists: List<String>
        get() {
            val score = HashMap<String, Int>()
            val display = HashMap<String, String>()
            for ((id, n) in playCounts) {
                val t = tracksById[id] ?: continue
                val main = mainArtist(t.artist)
                if (main.isEmpty() || main == "Artista") continue
                score[main.lowercase()] = (score[main.lowercase()] ?: 0) + n
                display[main.lowercase()] = main
            }
            for (id in favoriteIds) {
                val t = tracksById[id] ?: continue
                val main = mainArtist(t.artist)
                if (main.isEmpty() || main == "Artista") continue
                score[main.lowercase()] = (score[main.lowercase()] ?: 0) + 2
                display[main.lowercase()] = main
            }
            val ranked = score.entries.sortedByDescending { it.value }.mapNotNull { display[it.key] }
            val out = followedArtists.toMutableList()
            for (a in ranked) if (out.none { it.equals(a, ignoreCase = true) }) out.add(a)
            return out
        }

    private val mainArtistSeps = listOf(",", " feat", " ft.", " x ", " part.", " (", " com ")

    fun mainArtist(s: String): String {
        var out = s
        for (sep in mainArtistSeps) {
            val i = out.indexOf(sep, ignoreCase = true)
            if (i >= 0) out = out.substring(0, i)
        }
        return out.replace(" - Topic", "").trim()
    }

    // ---------- Persistência ----------

    private fun load(selected: Snapshot? = null) {
        try {
            val snap = selected ?: if (storeFile.exists()) LumeJsonLib.decode(storeFile.readText()) else return
            tracksById = snap.tracksById
            favoriteIds = snap.favoriteIds
            recentIds = snap.recentIds
            playlists = snap.playlists
            downloadedIds = snap.downloadedIds.toSet()
            searchHistory = snap.searchHistory
            visualizerStyle = VisualizerStyle.fromRaw(snap.visualizerStyle)
            soundProfile = SoundProfile.fromRaw(snap.soundProfile)
            animatedArtEnabled = snap.animatedArtEnabled
            autoTranslateLyrics = snap.autoTranslateLyrics
            followedArtists = snap.followedArtists
            playCounts = snap.playCounts
            seenReleaseIds = snap.seenReleaseIds.toSet()
            savedAlbums = snap.savedAlbums
            customEQGains = snap.customEQGains.let { if (it.size == 5) it else listOf(0f, 0f, 0f, 0f, 0f) }
            crossfadeSeconds = snap.crossfadeSeconds
            offlineMode = snap.offlineMode
            autoDownloadFavorites = snap.autoDownloadFavorites
            totalListeningSeconds = snap.totalListeningSeconds
            turntableFinish = TurntableFinish.fromRaw(snap.turntableFinish)
            vinylEdition = VinylEdition.fromRaw(snap.vinylEdition)
            turntable3D = snap.turntable3D
            cassetteStyle = CassetteStyle.fromRaw(snap.cassetteStyle)
            introEnabled = snap.introEnabled
            playerSurface = PlayerSurfaceTab.fromRaw(snap.playerSurface)
            stage = snap.stage?.takeIf { it.winsOver(null) } ?: when (playerSurface) {
                PlayerSurfaceTab.VINYL -> PlayerStage(1,2)
                PlayerSurfaceTab.CASSETTE -> PlayerStage(3,2)
                else -> null
            }
            lyricsFontScale = snap.lyricsFontScale
            lockArtStyle = LockArtStyle.fromRaw(snap.lockArtStyle)
            deletedPlaylists = snap.deletedPlaylists
            cloudMarks=snap.cloudMarks
            historyClearedAt=snap.historyClearedAt
            cloudPrefs=snap.cloudPrefs
            userName=cloudPrefs.name?.value.orEmpty()
            linkListenedAt=snap.linkListenedAt
            remoteResume=snap.resume?.let { p->p.currentTrack?.let { it.id to p.currentTime } }
            applyEdits(emptyList())
            rebuildDownloadIndexes()
        } catch (e: Exception) { if(selected!=null) throw e }
    }

    /** Keep every user-referenced track intact; drop unbounded transient browse entries above 600 tracks. */
    internal fun prunedTracks(all: Map<String, Track>, extraKeep: Collection<String> = emptyList()): Map<String, Track> {
        if (all.size <= 600) return all
        val keep = HashSet<String>(favoriteIds.size + recentIds.size + downloadedIds.size + playCounts.size + 64)
        keep.addAll(favoriteIds)
        keep.addAll(recentIds)
        keep.addAll(downloadedIds)
        keep.addAll(playCounts.keys)
        for (pl in playlists) keep.addAll(pl.trackIds)
        for (al in savedAlbums) for (tr in al.tracks) keep.add(tr.id)
        keep.addAll(extraKeep)
        val filtered = LinkedHashMap<String, Track>(minOf(all.size, keep.size + 16))
        for ((id, tr) in all) if (id in keep) filtered[id] = tr
        return filtered
    }

    /** Salva com debounce de 160 ms (como no iOS). Preferências chamam save() direto das telas. */
    private fun snapshot(): Snapshot {
        val activeIds = buildList {
            com.adriano.lumemusic.audio.AudioPlayer.currentTrack?.id?.let { add(it) }
            for (t in com.adriano.lumemusic.audio.AudioPlayer.queue) add(t.id)
            for (t in com.adriano.lumemusic.audio.AudioPlayer.sessionHistory) add(t.id)
        }
        val persistedTracks = prunedTracks(tracksById, activeIds)
        return Snapshot(
            persistedTracks, favoriteIds, recentIds, playlists, downloadedIds.toList(), searchHistory,
            visualizerStyle.raw, soundProfile.raw, animatedArtEnabled, autoTranslateLyrics, followedArtists, playCounts,
            seenReleaseIds.toList(), savedAlbums, customEQGains, crossfadeSeconds, offlineMode, autoDownloadFavorites,
            totalListeningSeconds, turntableFinish.raw, vinylEdition.raw, turntable3D, cassetteStyle.raw, introEnabled,
            playerSurface.raw, lyricsFontScale, lockArtStyle.raw, deletedPlaylists, stage, cloudMarks, linkListenedAt, cloudResume(),historyClearedAt,cloudPrefs,
        )
    }

    fun save() = persistState(true)
    private fun persistState(notifyCloud:Boolean) {
        if (!ready || applyingPrefs) return
        capturePrefs()
        if(notifyCloud) CloudLibrary.changed()
        val snap = snapshot()
        val destination = storeFile
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(160)
            try {
                val tmp = File.createTempFile(destination.name, ".tmp",destination.parentFile)
                try {
                    tmp.writeText(LumeJsonLib.encode(snap))
                    val job=kotlinx.coroutines.currentCoroutineContext()[Job]
                    synchronized(fileLock) { if (job?.isActive == true) tmp.renameTo(destination) }
                } finally {tmp.delete()}
            } catch (_: Exception) {}
        }
    }

    private object LumeJsonLib {
        fun decode(s: String): Snapshot = com.adriano.lumemusic.engine.LumeJson.decodeFromString(Snapshot.serializer(), s)
        fun encode(s: Snapshot): String = com.adriano.lumemusic.engine.LumeJson.encodeToString(Snapshot.serializer(), s)
    }
}
