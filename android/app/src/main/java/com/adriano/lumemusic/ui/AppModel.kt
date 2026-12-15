package com.adriano.lumemusic.ui

import com.adriano.lumemusic.i18n.L
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.AppTab
import com.adriano.lumemusic.data.ArtistInfo
import com.adriano.lumemusic.data.ChartCountry
import com.adriano.lumemusic.data.DiscoverFeed
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.MoodCategory
import com.adriano.lumemusic.data.MusicGenre
import com.adriano.lumemusic.data.PersonalizedMix
import com.adriano.lumemusic.data.PlayerSurfaceTab
import com.adriano.lumemusic.data.RemotePlaylist
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.DiscoveryService
import com.adriano.lumemusic.platform.Haptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface LumeRoute {
    data class Album(val album: AlbumShowcase) : LumeRoute
    data class Playlist(val id: String) : LumeRoute
    data class RemotePlaylistRoute(val playlist: RemotePlaylist) : LumeRoute
    data class Artist(val name: String, val deezerId: Long?) : LumeRoute
    data object ImportHub : LumeRoute
    data class Mood(val mood: MoodCategory) : LumeRoute
    data class Country(val country: ChartCountry) : LumeRoute
    data class Genre(val genre: MusicGenre) : LumeRoute
    data class Mix(val mix: PersonalizedMix) : LumeRoute
    data object Releases : LumeRoute
    data object GenresHub : LumeRoute
    data object Downloads : LumeRoute
    data object Replay : LumeRoute
    data object Equalizer : LumeRoute
    data object Settings : LumeRoute
    data object Terms : LumeRoute
    data object Language : LumeRoute
    data object Region : LumeRoute
    data object WorldRadio : LumeRoute
    data object Podcasts : LumeRoute
    data class PodcastDetail(val show: com.adriano.lumemusic.ui.screens.PodcastShow) : LumeRoute
    data class Tracks(val title: String, val tracks: List<Track>, val source: com.adriano.lumemusic.audio.QueueLogic.QueueSource = com.adriano.lumemusic.audio.QueueLogic.QueueSource.SINGLE) : LumeRoute
    data class Albums(val title: String, val albums: List<AlbumShowcase>) : LumeRoute
    data class Artists(val title: String, val artists: List<ArtistInfo>) : LumeRoute
}

/** Estado global de navegação e UI (porta de AppModel do RootView.swift). */
object AppModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + com.adriano.lumemusic.engine.LumeCoroutineHandler)

    var tab by mutableStateOf(AppTab.HOME)
    val stacks: Map<AppTab, androidx.compose.runtime.snapshots.SnapshotStateList<LumeRoute>> =
        AppTab.entries.associateWith { mutableStateListOf() }
    var navDirection by mutableIntStateOf(1)

    var feed by mutableStateOf<DiscoverFeed?>(null); private set
    var loadingFeed by mutableStateOf(false); private set
    var artistReleases by mutableStateOf<List<AlbumShowcase>>(emptyList()); private set

    var showPlayer by mutableStateOf(false)
    var playerTab by mutableStateOf(PlayerSurfaceTab.ARTWORK)
    var showQueue by mutableStateOf(false)
    var showSuggestions by mutableStateOf(false)
    var suggestionsTrack by mutableStateOf<Track?>(null)
    var showCoverFlow by mutableStateOf(false)
    var showCarMode by mutableStateOf(false)
    var showQueueShare by mutableStateOf(false)
    var queueShareInitialTab by mutableStateOf("show")
    var shareStoryTrack by mutableStateOf<Track?>(null)
    var playlistPickerTrack by mutableStateOf<Track?>(null)
    var menuTrack by mutableStateOf<Track?>(null)
    var menuQueue by mutableStateOf<List<Track>?>(null)
    var toast by mutableStateOf<String?>(null)
    var searchFocusToken by mutableIntStateOf(0)
    var searchLyricsToken by mutableIntStateOf(0)
    var tabletSheet by mutableStateOf<String?>(null)
    var searchPrefill by mutableStateOf("")
    var searchPrefillToken by mutableIntStateOf(0)

    private var lastFeedLoad = 0L

    /** Aparência (celular): "auto" (sistema), "light" ou "dark". */
    var replayOnboarding by mutableStateOf(false)
    var appearance by mutableStateOf("auto"); private set
    /** Aparência da TV / Fire Stick: "light" (padrão claro), "dark" (tudo escuro) ou "auto" (sistema). */
    var tvAppearance by mutableStateOf("light"); private set

    fun loadPrefs(ctx: android.content.Context) {
        val prefs = ctx.getSharedPreferences("lume_prefs", android.content.Context.MODE_PRIVATE)
        appearance = prefs.getString("appearance", "auto") ?: "auto"
        tvAppearance = prefs.getString("tv_appearance", "light") ?: "light"
    }

    fun setAppearance(ctx: android.content.Context, v: String) {
        appearance = v
        ctx.getSharedPreferences("lume_prefs", android.content.Context.MODE_PRIVATE).edit().putString("appearance", v).apply()
    }

    fun setTvAppearance(ctx: android.content.Context, v: String) {
        val normalized = when (v) { "dark", "light", "auto" -> v; else -> "light" }
        tvAppearance = normalized
        ctx.getSharedPreferences("lume_prefs", android.content.Context.MODE_PRIVATE).edit().putString("tv_appearance", normalized).apply()
    }

    val hasUnseenReleases: Boolean get() = artistReleases.any { it.id !in LibraryStore.seenReleaseIds }
    fun markReleasesSeen() { LibraryStore.markReleasesSeen(artistReleases.map { it.id }) }

    /** Estilo escolhido nos Ajustes para o palco do Tocando agora (nunca "Letra"). */
    var playerStyle: PlayerSurfaceTab
        get() = LibraryStore.playerSurface.let { if (it == PlayerSurfaceTab.LYRICS || it == PlayerSurfaceTab.WAVES) PlayerSurfaceTab.ARTWORK else it }
        set(v) { LibraryStore.playerSurface = if (v == PlayerSurfaceTab.LYRICS) PlayerSurfaceTab.ARTWORK else v; if (playerTab != PlayerSurfaceTab.LYRICS) playerTab = LibraryStore.playerSurface; AudioPlayer.refreshLockScreenArtwork() }

    val currentStack get() = stacks.getValue(tab)

    fun openCarMode() {
        Haptics.medium()
        showPlayer = false
        showCoverFlow = false
        showCarMode = true
    }

    fun push(route: LumeRoute) { navDirection = 1; currentStack.add(route) }

    fun pop(): Boolean {
        val st = currentStack
        if (st.isNotEmpty()) { navDirection = -1; st.removeAt(st.lastIndex); return true }
        return false
    }

    private var scrollJob: kotlinx.coroutines.Job? = null

    private fun runScroll(target: ScrollTopTarget?, uiScope: CoroutineScope? = null, animated: Boolean = true) {
        if (target == null) return
        scrollJob?.cancel()
        val host = uiScope ?: scope
        scrollJob = host.launch { runCatching { target.scrollToTop(animated) } }
    }

    fun select(t: AppTab, registry: ScrollTopRegistry? = null, uiScope: CoroutineScope? = null) {
        Haptics.selection()
        if (tab == t) {
            val slot = ScrollSlot(t, currentStack.size)
            if (registry != null && !registry.isAtTop(slot)) {
                runScroll(registry.target(slot), uiScope, true)
                return
            }
            val hadStack = stacks.getValue(t).isNotEmpty()
            if (hadStack) {
                stacks.getValue(t).clear()
                if (registry != null) runScroll(registry.target(ScrollSlot(t, 0)), uiScope, true)
            } else if (t == AppTab.SEARCH) {
                searchFocusToken++
            }
        } else {
            tab = t
        }
    }

    private var lastHomeTapAt = 0L

    /**
     * Toque na casinha. 1 toque: se a tela visível NÃO está no topo, rola até o topo (animado no uiScope do Compose);
     * se já está, vai para a raiz do Início e rola o Início ao topo. 2 toques em até 0,4 s: sempre raiz do Início, no topo.
     */
    fun homeTap(registry: ScrollTopRegistry, uiScope: CoroutineScope? = null) {
        Haptics.selection()
        val now = android.os.SystemClock.elapsedRealtime()
        val double = lastHomeTapAt != 0L && now - lastHomeTapAt <= 400L
        lastHomeTapAt = if (double) 0L else now
        val slot = ScrollSlot(tab, currentStack.size)
        if (!double && !registry.isAtTop(slot)) {
            val target = registry.target(slot)
            if (target != null) { runScroll(target, uiScope, true); return }
        }
        tab = AppTab.HOME
        stacks.getValue(AppTab.HOME).clear()
        runScroll(registry.target(ScrollSlot(AppTab.HOME, 0)), uiScope, true)
    }

    fun openLyricsSearch() { tab = AppTab.SEARCH; stacks.getValue(AppTab.SEARCH).clear(); searchLyricsToken++; searchFocusToken++ }

    /** Depuração (lm_debug_route): "artist:Nome", "search:texto", "library", "settings" ou "queue". */
    fun debugRoute(spec: String) {
        val kind = spec.substringBefore(':').trim().lowercase()
        val arg = if (spec.contains(':')) spec.substringAfter(':').trim() else ""
        when (kind) {
            "artist" -> if (arg.isNotEmpty()) { showPlayer = false; openArtist(arg) }
            "search" -> { showPlayer = false; tab = AppTab.SEARCH; stacks.getValue(AppTab.SEARCH).clear(); searchPrefill = arg; searchPrefillToken++ }
            "library" -> { showPlayer = false; tab = AppTab.LIBRARY; stacks.getValue(AppTab.LIBRARY).clear() }
            "settings" -> { showPlayer = false; push(LumeRoute.Settings) }
            "queue" -> showQueue = true
        }
    }

    fun navigateFromPlayer(route: LumeRoute) {
        showPlayer = false
        scope.launch { delay(300); push(route) }
    }

    fun openArtist(name: String, deezerId: Long? = null, alreadySingle: Boolean = false) =
        push(LumeRoute.Artist(if (alreadySingle) name.trim() else LibraryStore.mainArtist(name), deezerId))

    // ---------- Feed ----------

    init {
        // O feed é publicado em etapas (paradas primeiro, lançamentos depois): a UI reage a cada uma.
        DiscoveryService.onPublish = { f -> scope.launch { feed = f } }
    }

    fun setFeedIfEmpty(f: DiscoverFeed) { if (feed == null) feed = f }

    /** O país mudou: o feed antigo sai da tela (o novo chega pelas etapas do refresh). */
    fun resetFeed() { feed = null; lastFeedLoad = 0L }

    /** Mostra o cache na hora; se estiver velho (ou [force]), atualiza em segundo plano com chamadas coalescidas. */
    suspend fun loadFeed(force: Boolean = false) {
        if (feed == null) DiscoveryService.cachedFeed()?.let { feed = it }
        if (!force && System.currentTimeMillis() - lastFeedLoad < 600_000L && feed != null) return
        loadingFeed = feed == null
        val fresh = try { DiscoveryService.refresh() } catch (e: kotlinx.coroutines.CancellationException) { loadingFeed = false; throw e } catch (_: Throwable) { null }
        if (fresh != null) feed = fresh
        loadingFeed = false
        lastFeedLoad = System.currentTimeMillis()
    }

    suspend fun refreshArtistReleases() {
        var names = LibraryStore.topListenedArtists.take(12)
        if (names.isEmpty()) names = feed?.topArtists?.take(6)?.map { it.name } ?: emptyList()
        if (names.isEmpty()) return
        val found = DiscoveryService.newReleases(names)
        if (found.isNotEmpty()) artistReleases = found
    }

    // ---------- Player helpers ----------

    fun openPlayer(mode: PlayerSurfaceTab? = null) {
        if (mode != null) playerTab = mode else if (playerTab != PlayerSurfaceTab.LYRICS) playerTab = playerStyle
        if (AudioPlayer.currentTrack == null) {
            val list = feed?.topBrazil ?: emptyList()
            if (list.isNotEmpty()) AudioPlayer.playSingle(list.first(), list) else { showToast(L("Escolha uma música para começar")); return }
        }
        showPlayer = true
    }

    /** "Lume Flow": rádio infinita a partir do que você ama. */
    fun startFlow() {
        var seeds = LibraryStore.mostPlayedTracks.take(12) + LibraryStore.favoriteTracks.take(12) + LibraryStore.recentTracks.take(8)
        if (seeds.isEmpty()) seeds = (feed?.topBrazil ?: emptyList()).take(15)
        val seed = seeds.randomOrNull()
        if (seed == null) { showToast(L("Carregando as paradas… tente de novo em instantes")); return }
        AudioPlayer.autoplayRadio = true
        AudioPlayer.playSingle(seed, listOf(seed))
        showToast(L("Lume Flow ligado · rádio infinita a partir de {0}", seed.artist))
        showPlayer = true
    }

    /** [source] = de onde veio o toque: "Tocar agora" do menu segue o mesmo modo da tela (lista coerente ou única + rádio). */
    var menuSource by mutableStateOf(com.adriano.lumemusic.audio.QueueLogic.QueueSource.SINGLE); private set
    fun showTrackMenu(track: Track, queue: List<Track>? = null, source: com.adriano.lumemusic.audio.QueueLogic.QueueSource = com.adriano.lumemusic.audio.QueueLogic.QueueSource.SINGLE) { menuTrack = track; menuQueue = queue; menuSource = source }

    fun showToast(text: String) {
        toast = text
        scope.launch { delay(2800); if (toast == text) toast = null }
    }
}
