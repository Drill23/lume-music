package com.adriano.lumemusic.link

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.util.Log
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.access.AccessState
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.CassetteStyle
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.LumeDNAEngine
import com.adriano.lumemusic.data.MusicPlaylist
import com.adriano.lumemusic.data.RepeatMode
import com.adriano.lumemusic.data.SoundProfile
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.TurntableFinish
import com.adriano.lumemusic.data.VinylEdition
import com.adriano.lumemusic.data.VisualizerStyle
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.engine.RegionService
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.Lang
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.adriano.lumemusic.data.PlayerStage
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.UUID

/** Alvo de pareamento extraído do QR Code `lumelink://pair?...` ou digitado como `IP:porta CODIGO`. */
data class LumeLinkTarget(
    val host: String,
    val port: Int,
    val token: String,
    val deviceName: String,
    val platform: String,
    val hosts: List<String> = emptyList(),
    val linkKey: String? = null,
) {
    val candidateHosts: List<String>
        get() = (listOf(host) + hosts).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    val localHosts: List<String> get() = candidateHosts.filter { address ->
        val parts = address.split('.')
        val ip = parts.mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
        ip.size == 4 && ip.joinToString(".") == address && (ip[0] == 10 ||
            ip[0] == 192 && ip[1] == 168 || ip[0] == 172 && ip[1] in 16..31)
    }

    val canPair: Boolean get() = linkKey?.matches(Regex("[A-Za-z0-9_-]{32,128}")) == true &&
        token.matches(Regex("[A-Za-z0-9_-]{6,64}")) && localHosts.isNotEmpty()

    companion object {
        fun parse(raw: String): LumeLinkTarget? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("lumelink:", ignoreCase = true)) {
                val u = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
                if (!u.host.equals("pair", ignoreCase = true)) return null
                val fields = u.rawQuery?.split('&') ?: return null
                fun query(name: String): String? = fields.firstOrNull { it.startsWith("$name=") }
                    ?.let { URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                val host = query("host")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                val port = query("port")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                val token = query("token")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                val platform = query("platform") ?: "windows"
                val name = (query("name") ?: if (platform == "windows") "Lume Music Windows" else "Lume Music TV")
                    .replace("+", " ")
                val extraHosts = query("hosts")
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
                return LumeLinkTarget(host, port, token, name, platform, extraHosts, query("key"))
            }
            // Entrada manual: "192.168.1.50:49821 ABCDEF123456" ou "192.168.1.50 49821 ABCDEF123456"
            val parts = trimmed.replace('|', ' ').replace(',', ' ').split(Regex("\\s+")).filter { it.isNotBlank() }
            if (parts.size >= 2 && ':' in parts[0]) {
                val hp = parts[0].split(':', limit = 2)
                val port = hp.getOrNull(1)?.toIntOrNull()
                if (hp.size == 2 && hp[0].isNotBlank() && port != null && port in 1..65535 && parts[1].isNotBlank()) {
                    return LumeLinkTarget(hp[0], port, parts[1].uppercase(), "Lume Music TV", "tv")
                }
            } else if (parts.size >= 3) {
                val port = parts[1].toIntOrNull()
                if (parts[0].isNotBlank() && port != null && port in 1..65535 && parts[2].isNotBlank()) {
                    return LumeLinkTarget(parts[0], port, parts[2].uppercase(), "Lume Music TV", "tv")
                }
            }
            return null
        }
    }
}

@Serializable
data class LumeLinkAccessTransfer(
    val lifetimeCode: String? = null,
    val lifetimeOrder: String? = null,
    val token: String? = null,
    val plan: String? = null,
    val isLifetime: Boolean = false,
    val hasAccess: Boolean = false,
    val deviceId: String = "",
)

/**
 * DTO tolerante para playlists no Lume Link: o iOS codifica `createdAt`/`updatedAt` como Double (segundos),
 * enquanto o Android usa Long (ms). Aceitar Double? elimina qualquer crash de desserialização iPhone → Fire Stick!
 */
@Serializable
data class LumeLinkPlaylistTransfer(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val subtitle: String = "",
    val artworkURL: String = "",
    val trackIds: List<String> = emptyList(),
    val sourceBadge: String = "Lume",
    val createdAt: Double? = null,
    val updatedAt: Double? = null,
    val partial: Boolean = false,
) {
    fun toMusicPlaylist(): MusicPlaylist {
        fun toEpochMs(v: Double?): Long {
            if (v == null || !v.isFinite() || v <= 0.0) return System.currentTimeMillis()
            return if (v > 10_000_000_000.0) v.toLong() else (v * 1000.0).toLong()
        }
        return MusicPlaylist(
            id = id.ifBlank { UUID.randomUUID().toString() },
            name = name.ifBlank { "Playlist" },
            subtitle = subtitle,
            artworkURL = artworkURL,
            trackIds = trackIds,
            sourceBadge = sourceBadge.ifBlank { "Lume" },
            createdAt = toEpochMs(createdAt),
            updatedAt = if (updatedAt != null && updatedAt > 0.0) toEpochMs(updatedAt) else 0L,
            partial = partial,
        )
    }

    companion object {
        fun from(p: MusicPlaylist) = LumeLinkPlaylistTransfer(
            id = p.id,
            name = p.name,
            subtitle = p.subtitle,
            artworkURL = p.artworkURL,
            trackIds = p.trackIds,
            sourceBadge = p.sourceBadge,
            createdAt = p.createdAt.toDouble(),
            updatedAt = if (p.updatedAt > 0L) p.updatedAt.toDouble() else null,
            partial = p.partial,
        )
    }
}

@Serializable
data class LumeLinkPrefsTransfer(
    val crossfadeSeconds: Double = 0.0,
    val soundProfile: String = "Natural",
    val customEQGains: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val turntableFinish: String = "Obsidiana",
    val vinylEdition: String = "Preto Clássico",
    val turntable3D: Boolean = true,
    val cassetteStyle: String = "Estúdio Fumê",
    val visualizerStyle: String = "Pulso",
    val economyMode: Boolean = false,
    val language: String = "pt-BR",
    val region: String = "br",
)

@Serializable
data class LumeLinkPlaybackTransfer(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = 0,
    val currentTime: Double = 0.0,
    val isPlaying: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: String = "off",
    val contextTitle: String = "",
)

@Serializable
data class LumeLinkPayload(
    val stage: PlayerStage? = null,
    val marks: List<CloudMark> = emptyList(),
    val historyClearedAt: Long = 0L,
    val syncKey: String? = null,
    val listenedAt: Long = 0L,
    val downloadedTracks: List<Track> = emptyList(),
    val deletedPlaylists: List<com.adriano.lumemusic.data.DeletedPlaylist> = emptyList(),
    val version: Int = 1,
    val sentAt: Double = 0.0,
    val sourceDevice: String = "",
    val userName: String = "",
    val access: LumeLinkAccessTransfer = LumeLinkAccessTransfer(),
    val favorites: List<Track> = emptyList(),
    val recentTracks: List<Track> = emptyList(),
    val playlistTracks: List<Track> = emptyList(),
    val playlists: List<LumeLinkPlaylistTransfer> = emptyList(),
    val followedArtists: List<String> = emptyList(),
    val savedAlbums: List<AlbumShowcase> = emptyList(),
    val playCounts: Map<String, Int> = emptyMap(),
    val playedFingerprints: List<String> = emptyList(),
    val onboardingGenres: List<String> = emptyList(),
    val totalListeningSeconds: Double = 0.0,
    val preferences: LumeLinkPrefsTransfer = LumeLinkPrefsTransfer(),
    val playback: LumeLinkPlaybackTransfer = LumeLinkPlaybackTransfer(),
)

/**
 * Lume Link (6.5) — Pareamento instantâneo por QR Code (Celular ↔ Windows & Android TV / Fire Stick).
 */
object LumeLink {
    private const val TAG = "LumeLink"
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        coerceInputValues = true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Detecta se estamos rodando em Android TV / Google TV / Amazon Fire TV Stick. */
    fun isTvDevice(context: Context): Boolean {
        if (com.adriano.lumemusic.BuildConfig.TV_EDITION) return true
        val uiMode = (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType
        if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val pm = context.packageManager
        if (pm.hasSystemFeature("android.software.leanback") || pm.hasSystemFeature("amazon.hardware.fire_tv")) return true
        val model = (Build.MODEL ?: "").lowercase()
        val mfg = (Build.MANUFACTURER ?: "").lowercase()
        if (mfg.contains("amazon") && (model.startsWith("aft") || model.contains("fire"))) return true
        return false
    }

    fun isTvPaired(context: Context): Boolean =
        context.getSharedPreferences("lume_link_tv", Context.MODE_PRIVATE).getBoolean("paired", false)

    fun markTvPaired(context: Context, paired: Boolean = true) {
        context.getSharedPreferences("lume_link_tv", Context.MODE_PRIVATE).edit().putBoolean("paired", paired).apply()
    }

    /** O celular mandou acesso utilizável? Vitalício (código ou flag), token ativo ou acesso liberado (múltiplos aparelhos permitidos). */
    fun payloadHasAccess(p: LumeLinkPayload): Boolean {
        val code = p.access.lifetimeCode
        if (!code.isNullOrBlank() && com.adriano.lumemusic.access.AccessService.isValidCodeFormat(code)) return true
        if (p.access.isLifetime) return true
        if (!p.access.token.isNullOrBlank()) return true
        return p.access.hasAccess
    }

    private const val TOKEN_GRANT_MS = 30L * 24L * 3600_000L

    /**
     * Portão da TV: entra quem está pareado E com acesso válido — vitalício guardado pelo pareamento
     * (mesma regra do AccessService) ou acesso/token transferido pelo celular (válido por 30 dias,
     * suportando múltiplos aparelhos simultâneos como Windows + Fire Stick + TVs).
     */
    internal fun validHandshake(version: Int, kind: String?, secret: String?): Boolean =
        version == 2 && (kind == "token" || (secret?.length ?: 0) >= 32)

    fun tvAccessValid(context: Context): Boolean {
        if (!isTvPaired(context)) return false
        val sp = context.getSharedPreferences("lume_link_tv", Context.MODE_PRIVATE)
        if (!validHandshake(sp.getInt("linkVersion",0), sp.getString("access_kind",null), sp.getString("syncKey",null))) return false
        if (Access.service.lifetimeCode() != null) return true
        val kind = sp.getString("access_kind", null)
        if (kind == "lifetime" || kind == "lifetime_grant") return true
        val at = sp.getLong("access_at", 0L)
        return kind == "token" && at > 0L && System.currentTimeMillis() - at < TOKEN_GRANT_MS
    }

    /** Desconecta a TV: tira pareamento, acesso e nome da conta deste aparelho. */
    fun disconnectTv(context: Context) {
        stopTvReceiver()
        context.getSharedPreferences("lume_link_tv", Context.MODE_PRIVATE).edit().clear().apply()
        try { Access.service.signOut() } catch (_: Exception) {}
        LibraryStore.forgetDisplayName()
    }

    private fun isPrivateLanIpv4(ip: String): Boolean {
        if (ip.startsWith("192.168.") || ip.startsWith("10.")) return true
        if (ip.startsWith("172.")) {
            val second = ip.split('.').getOrNull(1)?.toIntOrNull() ?: return false
            return second in 16..31
        }
        return false
    }

    private fun isIgnoredInterface(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("tun") || n.startsWith("tap") || n.startsWith("ppp") ||
            n.startsWith("wg") || n.startsWith("p2p") || n.startsWith("rmnet") ||
            n.startsWith("ccmni") || n.startsWith("dummy") || n.startsWith("docker") ||
            n.startsWith("virbr") || n.startsWith("veth") || n.startsWith("lo")
    }

    /**
     * Lista ordenada de IPs IPv4 LAN válidos da TV/aparelho (Wi-Fi e Ethernet reais; exclui VPN, P2P e link-local).
     * Usada tanto em `startTvReceiver` quanto em `isTvReceiverHealthy`, eliminando o loop de rotação de QR a cada 8 s.
     */
    fun resolveLanIps(context: Context? = null): List<String> {
        val ranked = LinkedHashSet<String>()
        // 1. ConnectivityManager: prioriza redes ativas Wi-Fi / Ethernet sem VPN.
        runCatching {
            val cm = context?.getSystemService(android.net.ConnectivityManager::class.java) ?: return@runCatching
            val candidates = ArrayList<Pair<Int, String>>()
            val networks = cm.allNetworks.ifEmpty { listOfNotNull(cm.activeNetwork).toTypedArray() }
            for (net in networks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue
                val isWifi = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                val isEth = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
                if (!isWifi && !isEth) continue
                val lp = cm.getLinkProperties(net) ?: continue
                for (la in lp.linkAddresses) {
                    val addr = la.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val prio = (if (isWifi) 0 else 1) + (if (isPrivateLanIpv4(ip)) 0 else 4)
                        candidates.add(prio to ip)
                    }
                }
            }
            candidates.sortedBy { it.first }.forEach { ranked.add(it.second) }
        }
        // 2. Fallback via NetworkInterface (ignora interfaces virtuais/VPN/P2P/celular).
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            val ifaceCandidates = ArrayList<Pair<Int, String>>()
            while (ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                if (!ni.isUp || ni.isLoopback || isIgnoredInterface(ni.name.orEmpty())) continue
                val ifName = ni.name.orEmpty().lowercase()
                val basePrio = when {
                    ifName.startsWith("wlan") -> 10
                    ifName.startsWith("eth") || ifName.startsWith("en") -> 11
                    else -> 20
                }
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress && !a.isLinkLocalAddress) {
                        val ip = a.hostAddress ?: continue
                        val prio = basePrio + (if (isPrivateLanIpv4(ip)) 0 else 5)
                        ifaceCandidates.add(prio to ip)
                    }
                }
            }
            ifaceCandidates.sortedBy { it.first }.forEach { ranked.add(it.second) }
        }
        return ranked.toList()
    }

    /** IP LAN real (IPv4 não-loopback) do aparelho na rede Wi-Fi/Ethernet. */
    fun localLanIp(context: Context? = null): String = resolveLanIps(context).firstOrNull() ?: "127.0.0.1"

    // ---------- MODO ENVIAR (Celular → Windows / TV) ----------

    fun buildPayload(): LumeLinkPayload {
        val favTracks = LibraryStore.favoriteIds.mapNotNull { LibraryStore.tracksById[it] }
        val recTracks = LibraryStore.recentIds.take(120).mapNotNull { LibraryStore.tracksById[it] }
        val q = AudioPlayer.queue.drop((AudioPlayer.currentIndex - 20).coerceAtLeast(0)).take(60)
        val idx = q.indexOfFirst { it.id == AudioPlayer.currentTrack?.id }.coerceAtLeast(0)
        val svc = Access.service

        // Inclui 100% das faixas referenciadas por playlists e playCounts (deduplicadas contra favoritos/recentes)
        // para que playlists importadas (ex.: 100+ faixas do Spotify) cheguem completas no Windows e na TV.
        val covered = HashSet<String>(favTracks.size + recTracks.size)
        favTracks.forEach { covered.add(it.id) }
        recTracks.forEach { covered.add(it.id) }
        val extraTracks = ArrayList<Track>()
        for (pl in LibraryStore.playlists) {
            for (tid in pl.trackIds) {
                if (covered.add(tid)) LibraryStore.tracksById[tid]?.let { extraTracks.add(it) }
            }
        }
        for (tid in LibraryStore.playCounts.keys) {
            if (covered.add(tid)) LibraryStore.tracksById[tid]?.let { extraTracks.add(it) }
        }

        return LumeLinkPayload(
            stage = LibraryStore.stage,
            marks = LibraryStore.cloudMarks,
            historyClearedAt = LibraryStore.historyClearedAt,
            downloadedTracks = LibraryStore.downloadedTracks.filterNot { it.deviceAudio },
            deletedPlaylists = LibraryStore.deletedPlaylists,
            listenedAt = if (AudioPlayer.isPlaying) editClock(LibraryStore.linkListenedAt,LibraryStore.historyClearedAt) else LibraryStore.linkListenedAt,
            sentAt = System.currentTimeMillis() / 1000.0,
            sourceDevice = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            userName = LibraryStore.userName,
            access = LumeLinkAccessTransfer(
                lifetimeCode = svc.lifetimeCode(),
                lifetimeOrder = svc.lifetimeOrder(),
                token = svc.savedToken(),
                plan = if (svc.lifetimeCode() != null) "Vitalício" else null,
                isLifetime = svc.lifetimeCode() != null,
                hasAccess = svc.lifetimeCode() != null || svc.savedToken() != null || svc.state.value is AccessState.Active || svc.state.value is AccessState.Open,
                deviceId = svc.deviceId(),
            ),
            favorites = favTracks,
            recentTracks = recTracks,
            playlistTracks = extraTracks,
            playlists = LibraryStore.playlists.map { LumeLinkPlaylistTransfer.from(it) },
            followedArtists = LibraryStore.followedArtists,
            savedAlbums = LibraryStore.savedAlbums,
            playCounts = LibraryStore.playCounts,
            playedFingerprints = LumeDNAEngine.exportFingerprints(),
            totalListeningSeconds = LibraryStore.totalListeningSeconds,
            preferences = LumeLinkPrefsTransfer(
                crossfadeSeconds = LibraryStore.crossfadeSeconds,
                soundProfile = LibraryStore.soundProfile.raw,
                customEQGains = LibraryStore.customEQGains,
                turntableFinish = LibraryStore.turntableFinish.raw,
                vinylEdition = LibraryStore.vinylEdition.raw,
                turntable3D = LibraryStore.turntable3D,
                cassetteStyle = LibraryStore.cassetteStyle.raw,
                visualizerStyle = LibraryStore.visualizerStyle.raw,
                language = Lang.resolved,
                region = RegionService.current,
            ),
            playback = LumeLinkPlaybackTransfer(
                currentTrack = AudioPlayer.currentTrack,
                queue = q,
                currentIndex = idx,
                currentTime = PlaybackClock.currentTime,
                isPlaying = AudioPlayer.isPlaying,
                shuffleEnabled = AudioPlayer.shuffleEnabled,
                repeatMode = AudioPlayer.repeatMode.name.lowercase(),
                contextTitle = AudioPlayer.contextTitle,
            ),
        )
    }

    private val linkClient by lazy {
        DiscNet.client.newBuilder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(28, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    @Serializable
    private data class Peer(val host: String, val port: Int, val secret: String)
    private lateinit var app: Context
    private val links get() = app.getSharedPreferences("lume_link_peers", Context.MODE_PRIVATE)
    private fun owner(): String? {
        val svc = Access.service
        if ((svc.state.value as? AccessState.Active)?.info?.lifetime != true || !LibraryStore.mobileProfileReady()) return null
        val code = svc.lifetimeCode() ?: return null
        return java.util.Base64.getEncoder().encodeToString(LinkWire.digest(svc.deviceId() + code))
    }
    private fun decodePeers(raw:String?):List<Peer>?=runCatching {
        raw?.let { json.decodeFromString<List<Peer>>(it) }?.takeIf { peers ->
            peers.size<=16 && peers.all { it.secret.length>=32 && it.port in 1..65535 }
        }
    }.getOrNull()
    private fun roster(context:Context,key:String)=runCatching {
        context.getSharedPreferences("lume_link_peers",0).getString(key,null)
    }.getOrNull()
    private fun peers(key:String):List<Peer> = decodePeers(roster(app,key)).orEmpty()
    private fun hashes(raw:String?,scope:String)=decodePeers(raw)?.map {
        stageHex(scope+"."+stageHex(scope+":v1:"+it.secret))
    }
    internal fun mobileIdentity(token:String,device:String,raw:String?) =
        CloudIdentity(token,device,hashes(raw,"library"))

    private var pairingEpoch=0L
    private var disconnecting=false
    internal fun retiredPeers(raw:String?)=listOf("library","stage","actions").flatMap { hashes(raw,it).orEmpty() }
    internal suspend fun disconnect(context:Context,revoke:suspend (List<String>)->Boolean) {
        val key=checkNotNull(owner())
        check(!disconnecting)
        disconnecting=true
        pairingEpoch++
        try {
            val raw=roster(context,key)
            check(revoke(retiredPeers(raw)))
            check(owner()==key && roster(context,key)==raw)
            check(context.getSharedPreferences("lume_link_peers",0).edit().remove(key).commit())
            CloudLibrary.changed()
        } finally {disconnecting=false}
    }
    private fun remember(host: String, port: Int, secret: String) {
        val key = owner() ?: return
        val list = peers(key).filterNot { it.host == host && it.port == port } + Peer(host,port,secret)
        links.edit().putString(key,json.encodeToString(list.takeLast(16))).apply()
        CloudLibrary.changed()
    }
    private fun snapshot(full: Boolean): LumeLinkPayload {
        val local = LumeLinkPlaybackTransfer(currentTrack = AudioPlayer.currentTrack,
            currentTime = PlaybackClock.currentTime, isPlaying = AudioPlayer.isPlaying)
        val pb = accountPlayback(local,LibraryStore.cloudResume(),LibraryStore.linkListenedAt,LibraryStore.historyClearedAt)
            ?: LumeLinkPlaybackTransfer()
        val at = if (pb.isPlaying) editClock(LibraryStore.linkListenedAt,LibraryStore.historyClearedAt) else LibraryStore.linkListenedAt
        if (!full) return LumeLinkPayload(playback = pb, listenedAt = at, historyClearedAt = LibraryStore.historyClearedAt)
        return buildPayload().copy(access = LumeLinkAccessTransfer(), playback = pb,
            playedFingerprints = emptyList(), preferences = LumeLinkPrefsTransfer(), sourceDevice = "", userName = "")
    }
    private fun applyLibrary(p: LumeLinkPayload) {
        LibraryStore.mergeStage(p.stage)
        LibraryStore.importFromLumeLink(p.favorites, p.recentTracks, p.playlists.map { it.toMusicPlaylist() },
            p.followedArtists, p.savedAlbums, p.playCounts, p.totalListeningSeconds, p.playlistTracks,
            p.deletedPlaylists, p.listenedAt, p.playback, p.downloadedTracks, p.marks,clearedAt=p.historyClearedAt)
    }
    private val pollClient by lazy { linkClient.newBuilder().connectTimeout(2,java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(10,java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).build() }
    private fun stageHex(s: String) = LinkWire.digest(s).joinToString("") { "%02x".format(it) }
    internal fun libraryIdentity(context:Context):CloudIdentity? {
        fun receiver(secret:String)="library."+stageHex("library:v1:"+secret)
        if(isTvDevice(context)) {
            if(!tvAccessValid(context)) return null
            val secret=context.getSharedPreferences("lume_link_tv",0).getString("syncKey",null) ?: return null
            if(secret.length<32) return null
            return CloudIdentity(receiver(secret))
        }
        val service=Access.service
        val token=service.savedToken() ?: return null
        if((service.state.value as? AccessState.Active)?.info?.token!=token || !LibraryStore.mobileProfileReady())return null
        return mobileIdentity(token,service.deviceId(),owner()?.let { roster(context,it) })
    }
    private fun mobileToken():String? {
        if(!LibraryStore.mobileProfileReady())return null
        val token=Access.service.savedToken() ?: return null
        return token.takeIf { (Access.service.state.value as? AccessState.Active)?.info?.token==it }
    }
    private fun stageToken(context: Context, tv: Boolean): String? {
        if (!tv) return mobileToken()
        if (!tvAccessValid(context)) return null
        val secret = context.getSharedPreferences("lume_link_tv",0).getString("syncKey",null) ?: return null
        return "stage." + stageHex("stage:v1:" + secret)
    }
    @Serializable private data class StageResponse(val stage: PlayerStage? = null)
    @Serializable private data class Action(val source:String, val id:String, val at:Long, val track:Track,
        val playlistId:String?=null, val playlistName:String?=null, val seq:Long=0)
    @Serializable private data class Feed(val events:List<Action>)
    private var syncingActions=false
    private fun actionToken(context:Context):String? {
        if (!isTvDevice(context)) return mobileToken()
        if (!tvAccessValid(context)) return null
        val key=context.getSharedPreferences("lume_link_tv",0).getString("syncKey",null) ?: return null
        return "actions."+stageHex("actions:v1:"+key)
    }
    fun record(t:Track, pl:MusicPlaylist?=null) {
        if (!::app.isInitialized || t.deviceAudio || t.sourceService=="Radio" || t.videoId?.startsWith("radio:")==true) return
        val token=actionToken(app) ?: return
        val d=app.getSharedPreferences("actions_"+stageHex(token),0)
        val source=d.getString("source",null) ?: java.util.UUID.randomUUID().toString()
        val a=Action(source,java.util.UUID.randomUUID().toString(),pl?.lastChange ?: System.currentTimeMillis(),t,pl?.id,pl?.name)
        val pending=json.decodeFromString<List<Action>>(d.getString("pending",null) ?: "[]")
        d.edit().putString("source",source).putString("pending",json.encodeToString(pending+a)).apply()
        scope.launch(Dispatchers.Main) { runCatching { syncActions(app) } }
    }

    suspend fun syncActions(context:Context) {
        if (syncingActions || LibraryStore.offlineMode) return
        val token=actionToken(context) ?: return
        val d=context.getSharedPreferences("actions_"+stageHex(token),0)
        fun pending()=json.decodeFromString<List<Action>>(d.getString("pending",null) ?: "[]")
        syncingActions=true
        try {
            repeat(10) {
                val first=pending().firstOrNull()
                val body=org.json.JSONObject().put("cursor",d.getLong("cursor",0L))
                if (first!=null) {
                    val event=org.json.JSONObject(json.encodeToString(first))
                    if(first.playlistId==null) { event.remove("playlistId"); event.remove("playlistName") }
                    body.put("action",event)
                }
                if (!isTvDevice(context)) {
                    body.put("device",Access.service.deviceId()).put("platform","android")
                    owner()?.let { key ->
                        hashes(roster(context,key),"actions")?.let {body.put("peers",org.json.JSONArray(it))}
                    }
                }
                val response=withContext(Dispatchers.IO) {
                    val req=Request.Builder().url("https://lume-music-painel.adriano-s-almeida.chatgpt.site/api/library/actions")
                        .header("Authorization","Bearer $token").post(body.toString().toRequestBody("application/json".toMediaType())).build()
                    pollClient.newCall(req).execute().use { r ->
                        when(r.code) { 200 -> json.decodeFromString<Feed>(r.body!!.string()); 400 -> Feed(emptyList()); else -> null }
                    }
                } ?: return
                if (token!=actionToken(context)) return
                for (a in response.events) {
                    if (a.source!=d.getString("source",null)) {
                        if (a.playlistId!=null && a.playlistName!=null) LibraryStore.receiveAddition(a.track,a.playlistId,a.playlistName,a.at)
                        else AudioPlayer.playNextInQueue(a.track,remote=true)
                    }
                    d.edit().putLong("cursor",a.seq).apply()
                }
                if(first!=null) d.edit().putString("pending",json.encodeToString(pending().drop(1))).apply()
                if (pending().isEmpty() && response.events.size<50) return
            }
        } finally { syncingActions=false }
    }

    suspend fun syncStage(context: Context) {
        if (LibraryStore.offlineMode) return
        val tv = isTvDevice(context)
        val token = stageToken(context,tv) ?: return
        val body = org.json.JSONObject()
        if (!tv) {
            body.put("device",Access.service.deviceId()).put("platform","android")
            owner()?.let { key ->
                hashes(roster(context,key),"stage")?.let {body.put("peers",org.json.JSONArray(it))}
            }
        }
        LibraryStore.stage?.let { body.put("stage",org.json.JSONObject().put("mode",it.mode).put("at",it.at)) }
        val response = withContext(Dispatchers.IO) {
            val request = Request.Builder().url("https://lume-music-painel.adriano-s-almeida.chatgpt.site/api/library/stage")
                .header("Authorization","Bearer $token").post(body.toString().toRequestBody("application/json".toMediaType())).build()
            pollClient.newCall(request).execute().use { r ->
                if (r.isSuccessful) json.decodeFromString<StageResponse>(r.body!!.string()).stage else null
            }
        }
        if (stageToken(context,tv)==token) LibraryStore.mergeStage(response)
    }

    suspend fun monitor(context: Context) {
        app = context.applicationContext
        val tv = isTvDevice(app)
        val acknowledged = mutableMapOf<String,Int>()
        val remoteRevision = mutableMapOf<String,String>()
        while (true) {
            try {
                if (tv) {
                    if (tvAccessValid(app)) fetchLinkedDownload()
                    if (tvAccessValid(app) && activeSession == null &&
                        app.getSharedPreferences("lume_link_tv",0).contains("syncKey")) {
                        withContext(Dispatchers.IO) { if (activeSession == null) startTvReceiver(app, true) {} }
                    }
                } else if (!LibraryStore.offlineMode) {
                    val key = owner()
                    if (key != null) for (peer in peers(key)) {
                        if (disconnecting || owner()!=key || !peers(key).contains(peer)) break
                        val rev = LibraryStore.linkRevision()
                        val full = acknowledged[peer.secret] != rev
                        val p = if (full || AudioPlayer.isPlaying) snapshot(full) else null
                        try {
                            val result = withContext(Dispatchers.IO) {
                                val raw = if (p == null) "{}" else json.encodeToString(p)
                                val wire = LinkWire.seal(raw,peer.secret,"sync")
                                val req = Request.Builder().url("http://${peer.host}:${peer.port}/lume-link/sync")
                                    .header("X-Lume-Secure","1").header("X-Lume-Revision",remoteRevision[peer.secret].orEmpty()).post(wire.toRequestBody(null)).build()
                                pollClient.newCall(req).execute().use { response ->
                                    check(response.isSuccessful)
                                    val reply = LinkWire.open(response.body!!.string(),peer.secret,"reply:" + wire.take(16))
                                    json.decodeFromString<PairResponseEnvelope>(reply).syncBack to response.header("X-Lume-Revision").orEmpty()
                                }
                            }
                            if (!disconnecting && owner() == key && peers(key).contains(peer)) {
                                result.first?.let { applyLibrary(it) }
                                remoteRevision[peer.secret] = result.second
                                acknowledged[peer.secret] = rev
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { acknowledged.remove(peer.secret) }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { /* Rede indisponível. A biblioteca local continua intacta. */ }
            kotlinx.coroutines.delay(if (tv) 3000L else 15000L)
        }
    }

    // One new file at a time, only over an unmetered network. Never revive
    // downloads the user removed here or claim a file is available before it exists.
    private fun fetchLinkedDownload() {
        val dm = com.adriano.lumemusic.data.DownloadManager
        if (LibraryStore.offlineMode || dm.pendingCount > 0 || AudioPlayer.isPlaying) return
        val pl = LibraryStore.playlists.firstOrNull { it.id == "lume_link_downloads" } ?: return
        val network = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        if (network.isActiveNetworkMetered || network.activeNetwork == null || LibraryStore.offlineDir.usableSpace < 640L*1024*1024) return
        val tried = links.getStringSet("downloaded",emptySet()).orEmpty()
        val track = pl.trackIds.asSequence().filterNot { it in tried }.mapNotNull { LibraryStore.tracksById[it] }
            .firstOrNull { !it.deviceAudio && it.sourceService !in listOf("Radio","Podcast") &&
                it.id.matches(Regex("[a-zA-Z0-9_-]{1,128}")) && !LibraryStore.isDownloaded(it) } ?: return
        links.edit().putStringSet("downloaded",tried + track.id).apply()
        dm.download(track)
    }

    private val seenRequests = LinkedHashSet<String>()
    @Synchronized private fun fresh(nonce: String): Boolean {
        if (!seenRequests.add(nonce)) return false
        if (seenRequests.size > 1024) seenRequests.remove(seenRequests.first())
        return true
    }
    @Serializable
    private data class PairResponseEnvelope(
        val ok: Boolean = false,
        val syncBack: LumeLinkPayload? = null,
    )

    suspend fun sendToTarget(target: LumeLinkTarget): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val key = target.linkKey ?: error(L("Use o link completo de pareamento."))
            check(target.canPair) { L("Endereço de pareamento inválido.") }
            val sender=withContext(Dispatchers.Main) {
                check(!disconnecting && LibraryStore.prepareMobileProfile())
                Triple(owner(),pairingEpoch,LibraryStore.activeProfile)
            }
            fun currentSender() = !disconnecting && sender.first==owner() && sender.second==pairingEpoch &&
                sender.third==LibraryStore.activeProfile && LibraryStore.mobileProfileReady()
            val secret = if (sender.first != null) UUID.randomUUID().toString() + UUID.randomUUID().toString() else null
            val raw = json.encodeToString(withContext(Dispatchers.Main) {
                check(currentSender())
                val p = buildPayload()
                check(!p.access.isLifetime || secret != null) { L("Confirme o acesso no celular antes de parear.") }
                if (secret != null) p.copy(syncKey=secret,access=p.access.copy(token=null)) else p
            })
            val hosts = target.localHosts
            if (hosts.isEmpty()) error(L("Endereço de pareamento inválido."))
            var lastErr: Throwable? = null
            for (attempt in 1..2) {
                for (candidateHost in hosts) {
                    withContext(Dispatchers.Main) {check(currentSender())}
                    // A retry after a lost reply must have its own nonce.
                    val payloadJson = LinkWire.seal(raw, key, "pair")
                    val bodyBytes = payloadJson.toByteArray(Charsets.UTF_8)
                    val req = Request.Builder()
                        .url("http://$candidateHost:${target.port}/lume-link/pair?token=${target.token}")
                        .header("X-Lume-Token", target.token)
                        .header("X-Lume-Secure", "1")
                        .header("Connection", "close")
                        .post(bodyBytes.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    try {
                        linkClient.newCall(req).execute().use { resp ->
                            val respBody = resp.body?.string().orEmpty()
                            if (resp.isSuccessful) {
                                // Sincronia bidirecional: importa de volta playlists/curtidas criadas no Windows/TV.
                                val reply = LinkWire.open(respBody, key, "reply:" + payloadJson.take(16))
                                val back = json.decodeFromString<PairResponseEnvelope>(reply).syncBack
                                withContext(Dispatchers.Main) {
                                    check(currentSender())
                                    if (back != null) applyLibrary(back)
                                    if (secret != null) {
                                        remember(candidateHost,target.port,secret)
                                        scope.launch(Dispatchers.Main) { runCatching { syncStage(app) } }
                                    }
                                }
                                return@runCatching L("Conta e reprodução enviadas para {0}!", target.deviceName)
                            }
                            val msg = respBody.trim()
                            error(msg.ifBlank { L("Falha ao conectar ({0}). Verifique se ambos estão no mesmo Wi-Fi.", resp.code) })
                        }
                    } catch (e: IllegalStateException) {
                        throw e
                    } catch (e: Throwable) {
                        lastErr = e
                    }
                }
                if (attempt < 2) kotlinx.coroutines.delay(500)
            }
            throw java.io.IOException(L("QR reconhecido. Sem resposta de {0}. Confira o Wi-Fi e o firewall da rede privada no PC.", target.deviceName), lastErr)
        }
    }

    // ---------- MODO RECEBER (Android TV / Fire Stick ← Celular) ----------

    data class TvServerSession(val qrUrl: String, val host: String, val port: Int, val token: String)

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    @Volatile private var activeSession: TvServerSession? = null
    private val applyScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Verifica se o receptor LAN da TV ainda está vivo e com um IP válido na rede atual. */
    fun isTvReceiverHealthy(context: Context? = null): Boolean {
        val ss = serverSocket ?: return false
        val sess = activeSession ?: return false
        if (ss.isClosed) return false
        val ips = resolveLanIps(context).filter { isPrivateLanIpv4(it) }
        if (ips.isEmpty()) return sess.host == "127.0.0.1"
        return sess.host in ips
    }

    private fun writeHttp(out: java.io.OutputStream, status: String, body: String, contentType: String = "application/json; charset=utf-8", revision: String? = null) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: *\r\n")
            if (revision != null) append("X-Lume-Revision: $revision\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.US_ASCII))
        if (bytes.isNotEmpty()) out.write(bytes)
        out.flush()
    }

    private fun readChunkedBody(input: BufferedInputStream, maxBytes: Int): ByteArray {
        val result = ByteArrayOutputStream()
        fun readLine(): String {
            val line = ByteArrayOutputStream()
            var prev = -1
            while (true) {
                val b = input.read()
                if (b < 0) break
                if (b == '\n'.code && prev == '\r'.code) {
                    val raw = line.toByteArray()
                    return String(raw, 0, (raw.size - 1).coerceAtLeast(0), Charsets.US_ASCII)
                }
                line.write(b)
                prev = b
            }
            return line.toString("US-ASCII")
        }
        while (true) {
            val sizeLine = readLine().trim().substringBefore(';').trim()
            val chunkSize = sizeLine.toIntOrNull(16) ?: break
            if (chunkSize <= 0) break
            if (result.size() + chunkSize > maxBytes) error("Payload maior que o limite")
            val buf = ByteArray(chunkSize)
            var got = 0
            while (got < chunkSize) {
                val n = input.read(buf, got, chunkSize - got)
                if (n < 0) break
                got += n
            }
            result.write(buf, 0, got)
            readLine() // CRLF pós-chunk
        }
        return result.toByteArray()
    }

    fun startTvReceiver(context: Context, syncOnly: Boolean = false, onPaired: (LumeLinkPayload) -> Unit): TvServerSession {
        stopTvReceiver()
        val appCtx = context.applicationContext
        val token = UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
        val qrKey = UUID.randomUUID().toString() + UUID.randomUUID().toString()
        val settings = appCtx.getSharedPreferences("lume_link_tv",0)
        val lanIps = resolveLanIps(appCtx).filter { isPrivateLanIpv4(it) }
        val ip = lanIps.firstOrNull() ?: "127.0.0.1"
        val wildcard = java.net.InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
        val ss = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(wildcard, 49821), 16)
            }
        }.getOrElse {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(wildcard, 0), 16)
            }
        }
        serverSocket = ss
        val port = ss.localPort
        val extraHostsParam = if (lanIps.size > 1) "&hosts=${lanIps.drop(1).take(3).joinToString(",")}" else ""
        val qrUrl = "lumelink://pair?host=$ip&port=$port&token=$token&platform=tv&key=$qrKey$extraHostsParam"
        val session = TvServerSession(qrUrl, ip, port, token)
        activeSession = session
        Log.i(TAG, "Receptor Lume Link TV ativo em $ip:$port (candidatos=$lanIps)")

        serverJob = scope.launch {
            while (!ss.isClosed) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                launch {
                    try {
                        client.soTimeout = 25_000
                        val input = BufferedInputStream(client.getInputStream(), 32 * 1024)
                        val out = client.getOutputStream()

                        // Lê cabeçalho HTTP completo até \r\n\r\n
                        val headerBuf = ByteArrayOutputStream()
                        var prev = 0
                        var crlfCount = 0
                        while (true) {
                            val b = input.read()
                            if (b < 0) break
                            headerBuf.write(b)
                            if (b == '\n'.code && prev == '\r'.code) crlfCount++ else if (b != '\r'.code) crlfCount = 0
                            prev = b
                            if (crlfCount == 2 || headerBuf.size() > 32768) break
                        }
                        val headerText = headerBuf.toString("UTF-8")
                        val lines = headerText.split("\r\n")
                        val firstLine = lines.firstOrNull().orEmpty()
                        val parts = firstLine.split(" ")
                        val method = parts.getOrNull(0).orEmpty().uppercase()
                        val rawPath = parts.getOrNull(1).orEmpty()
                        val pathOnly = rawPath.substringBefore('?')
                        val queryToken = runCatching { Uri.parse("http://localhost$rawPath").getQueryParameter("token") }.getOrNull().orEmpty()
                        val headers = lines.drop(1).mapNotNull {
                            val idx = it.indexOf(':')
                            if (idx > 0) it.substring(0, idx).trim().lowercase() to it.substring(idx + 1).trim() else null
                        }.toMap()

                        if (method == "OPTIONS") {
                            writeHttp(out, "204 No Content", "")
                            return@launch
                        }

                        if (method == "GET" && (pathOnly == "/lume-link/ping" || pathOnly == "/ping")) {
                            writeHttp(out, "200 OK", """{"ok":true,"platform":"tv","host":"$ip","port":$port}""")
                            return@launch
                        }

                        val rxToken = headers["x-lume-token"].orEmpty().ifBlank { queryToken }
                        val sync = pathOnly == "/lume-link/sync"
                        val secure = headers["x-lume-secure"] == "1"
                        if (method != "POST" || (if (syncOnly) !sync else pathOnly != "/lume-link/pair")) {
                            writeHttp(out, "404 Not Found", """{"error":"Rota não encontrada"}""")
                            return@launch
                        }
                        if (!secure) {
                            writeHttp(out,"426 Upgrade Required","Atualize o Lume Music no celular e leia o QR com a câmera do app.","text/plain; charset=utf-8")
                            return@launch
                        }
                        if (if (sync) !tvAccessValid(appCtx) else rxToken != token) {
                            writeHttp(out, "401 Unauthorized", "QR Code expirado ou atualizado na TV. Leia o novo QR na tela da TV.", "text/plain; charset=utf-8")
                            return@launch
                        }

                        // Suporte a Expect: 100-continue (enviado pelo iOS/OkHttp em payloads grandes)
                        if (headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
                            out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            out.flush()
                        }

                        val isChunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
                        val bodyBytes: ByteArray = if (isChunked) {
                            readChunkedBody(input, 48_000_000)
                        } else {
                            val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
                            if (contentLen <= 0 || contentLen > 48_000_000) {
                                writeHttp(out, "400 Bad Request", "Dados de pareamento inválidos (tamanho $contentLen).", "text/plain; charset=utf-8")
                                return@launch
                            }
                            val buf = ByteArray(contentLen)
                            var read = 0
                            while (read < contentLen) {
                                val n = input.read(buf, read, contentLen - read)
                                if (n < 0) break
                                read += n
                            }
                            if (read == contentLen) buf else buf.copyOf(read)
                        }

                        val wire = String(bodyBytes, Charsets.UTF_8)
                        val key = if (sync) settings.getString("syncKey",null) ?: return@launch else qrKey
                        val bodyStr = LinkWire.open(wire,key,if (sync) "sync" else "pair")
                        if (!fresh(wire.take(16))) return@launch
                        val payload = try {
                            json.decodeFromString(LumeLinkPayload.serializer(), bodyStr)
                        } catch (e: Throwable) {
                            Log.e(TAG, "Erro ao decodificar JSON do Lume Link: ${e.message}", e)
                            writeHttp(out, "400 Bad Request", "Erro ao ler dados da conta: ${e.message?.take(120) ?: "JSON inválido"}", "text/plain; charset=utf-8")
                            return@launch
                        }

                        if (sync) {
                            val back = withContext(Dispatchers.Main) {
                                check(tvAccessValid(appCtx) && settings.getString("syncKey",null) == key)
                                if (bodyStr != "{}") applyLibrary(payload)
                                val rev = LibraryStore.linkRevision().toString()
                                val full = headers["x-lume-revision"] != rev
                                val data = if (full || AudioPlayer.isPlaying) snapshot(full) else null
                                rev to data
                            }
                            val reply = json.encodeToString(PairResponseEnvelope(true,back.second))
                            writeHttp(out,"200 OK",LinkWire.seal(reply,key,"reply:" + wire.take(16)),revision=back.first)
                            return@launch
                        }

                        if (payload.access.isLifetime && (payload.syncKey?.length ?: 0) < 32) {
                            writeHttp(out,"403 Forbidden","Confirme o acesso vitalício no celular e leia o QR novamente.","text/plain; charset=utf-8")
                            return@launch
                        }
                        if (!payloadHasAccess(payload)) {
                            Log.w(TAG, "Pareamento recusado: celular sem acesso ativo")
                            withContext(Dispatchers.Main) { onPaired(payload) }
                            writeHttp(out, "403 Forbidden", "Este celular ainda não tem acesso liberado no Lume Music.", "text/plain; charset=utf-8")
                            return@launch
                        }

                        val back=withContext(Dispatchers.Main) {
                            val previous=settings.getString("ownerId",null)
                            val device=profileDigest(payload.access.deviceId)
                            val code=if(isTvPaired(appCtx))Access.service.lifetimeCode() else null
                            val next=tvOwner(payload.access,previous,settings.getString("ownerDeviceId",null),code)
                                ?: return@withContext null
                            // Even a trial disconnected on R1 still owns its original first file.
                            val first=appCtx.getSharedPreferences("link_profiles",0).getString("first",null)
                            val legacy=if(previous==null && first==device && code==null && payload.access.isLifetime &&
                                !payload.access.lifetimeCode.isNullOrBlank()) device else null
                            LibraryStore.selectTvProfile(next.id,next.promote ?: legacy)
                            val result=snapshot(true)
                            check(settings.edit().putString("ownerId",next.id).putString("ownerDeviceId",device)
                                .putString("syncKey",payload.syncKey?.takeIf {secure && payload.access.isLifetime && it.length>=32}).commit())
                            applyReceivedPayload(appCtx,payload)
                            result
                        }
                        if(back==null) {
                            writeHttp(out,"409 Conflict","Desconecte a conta anterior na TV antes de parear.","text/plain; charset=utf-8")
                            return@launch
                        }
                        val reply=LinkWire.seal(json.encodeToString(PairResponseEnvelope(true,back)),key,"reply:"+wire.take(16))
                        // Keep the QR screen alive until the acknowledgment has been written.
                        writeHttp(out,"200 OK",reply)
                        applyScope.launch { onPaired(payload) }
                    } catch (e: Throwable) {
                        Log.e(TAG, "Falha na conexão Lume Link TV: ${e.message}", e)
                        runCatching {
                            writeHttp(client.getOutputStream(), "500 Internal Server Error", "Falha na conexão com a TV: ${e.message?.take(100) ?: "erro interno"}", "text/plain; charset=utf-8")
                        }
                    } finally {
                        runCatching { client.close() }
                    }
                }
            }
        }
        return session
    }

    fun stopTvReceiver() {
        activeSession = null
        serverJob?.cancel()
        serverJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    /** Aplica toda a conta, biblioteca, preferências, Lume DNA e música tocando agora recebidos via QR Code. */
    fun applyReceivedPayload(context: Context, p: LumeLinkPayload) {
        // Portão da TV: celular sem acesso liberado não traz conta nem música, e a TV continua no pareamento.
        if (!payloadHasAccess(p)) return
        LibraryStore.pairPreferences(p.userName,p.preferences.crossfadeSeconds,SoundProfile.fromRaw(p.preferences.soundProfile),p.preferences.customEQGains)
        applyLibrary(p)
        LumeDNAEngine.importFingerprints(p.playedFingerprints)

        LibraryStore.turntableFinish = TurntableFinish.fromRaw(p.preferences.turntableFinish)
        LibraryStore.vinylEdition = VinylEdition.fromRaw(p.preferences.vinylEdition)
        LibraryStore.turntable3D = p.preferences.turntable3D
        LibraryStore.cassetteStyle = CassetteStyle.fromRaw(p.preferences.cassetteStyle)
        LibraryStore.visualizerStyle = VisualizerStyle.fromRaw(p.preferences.visualizerStyle)
        AudioPlayer.refreshAudioPrefs()

        if (!p.access.lifetimeCode.isNullOrBlank()) {
            Access.service.rememberLifetime(p.access.lifetimeCode, p.access.lifetimeOrder)
        }
        val sp = context.getSharedPreferences("lume_link_tv", Context.MODE_PRIVATE).edit()
        when {
            Access.service.lifetimeCode() != null -> sp.putString("access_kind", "lifetime").putLong("access_at", System.currentTimeMillis())
            p.access.isLifetime -> sp.putString("access_kind", "lifetime_grant").putLong("access_at", System.currentTimeMillis())
            else -> sp.putString("access_kind", "token").putLong("access_at", System.currentTimeMillis())
        }
        sp.apply()
        try { Access.service.loadInitialState() } catch (_: Exception) {}
        context.getSharedPreferences("lume_link_tv",0).edit().putInt("linkVersion",2).apply()
        markTvPaired(context, true)
        CloudLibrary.changed()

        // Handoff imediato da música + fila + posição exata que estava tocando no celular!
        val pb = p.playback
        val tr = pb.currentTrack
        if (tr != null) {
            val q = pb.queue.ifEmpty { listOf(tr) }
            AudioPlayer.shuffleEnabled = pb.shuffleEnabled
            AudioPlayer.repeatMode = when (pb.repeatMode.lowercase()) {
                "one" -> RepeatMode.ONE
                "all" -> RepeatMode.ALL
                else -> RepeatMode.OFF
            }
            AudioPlayer.play(tr, q, pb.contextTitle.ifBlank { null }, linkResumeMs = (pb.currentTime * 1000).toLong().coerceAtLeast(0))
        }
    }
}
