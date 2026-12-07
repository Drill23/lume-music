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
import kotlinx.serialization.Serializable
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
import java.net.URLEncoder
import java.util.UUID

/** Alvo de pareamento extraído do QR Code `lumelink://pair?host=...&port=...&token=...`. */
data class LumeLinkTarget(
    val host: String,
    val port: Int,
    val token: String,
    val deviceName: String,
    val platform: String,
) {
    companion object {
        fun parse(raw: String): LumeLinkTarget? {
            val u = runCatching { Uri.parse(raw.trim()) }.getOrNull() ?: return null
            if (!u.scheme.equals("lumelink", ignoreCase = true)) return null
            val host = u.getQueryParameter("host")?.takeIf { it.isNotBlank() } ?: return null
            val port = u.getQueryParameter("port")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val token = u.getQueryParameter("token")?.takeIf { it.isNotBlank() } ?: return null
            val platform = u.getQueryParameter("platform") ?: "windows"
            val name = u.getQueryParameter("name") ?: if (platform == "windows") "Lume Music Windows" else "Lume Music TV"
            return LumeLinkTarget(host, port, token, name, platform)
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
    val version: Int = 1,
    val sentAt: Double = 0.0,
    val sourceDevice: String = "",
    val userName: String = "",
    val access: LumeLinkAccessTransfer = LumeLinkAccessTransfer(),
    val favorites: List<Track> = emptyList(),
    val recentTracks: List<Track> = emptyList(),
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
    fun tvAccessValid(context: Context): Boolean {
        if (!isTvPaired(context)) return false
        if (Access.service.lifetimeCode() != null) return true
        val sp = context.getSharedPreferences("lume_link_tv", Context.MODE_PRIVATE)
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
        LibraryStore.updateUserName("")
    }

    /** IP LAN real (IPv4 não-loopback) do aparelho na rede Wi-Fi. */
    fun localLanIp(): String {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            var fallback = "127.0.0.1"
            while (ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress) {
                        val ip = a.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) return ip
                        fallback = ip
                    }
                }
            }
            fallback
        }.getOrDefault("127.0.0.1")
    }

    // ---------- MODO ENVIAR (Celular → Windows / TV) ----------

    fun buildPayload(): LumeLinkPayload {
        val favTracks = LibraryStore.favoriteIds.mapNotNull { LibraryStore.tracksById[it] }
        val recTracks = LibraryStore.recentIds.take(80).mapNotNull { LibraryStore.tracksById[it] }
        val q = AudioPlayer.queue.take(60)
        val idx = AudioPlayer.currentIndex.coerceIn(0, (q.size - 1).coerceAtLeast(0))
        val svc = Access.service
        return LumeLinkPayload(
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

    suspend fun sendToTarget(target: LumeLinkTarget): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payloadJson = json.encodeToString(LumeLinkPayload.serializer(), buildPayload())
            val req = Request.Builder()
                .url("http://${target.host}:${target.port}/lume-link/pair")
                .header("X-Lume-Token", target.token)
                .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            DiscNet.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error(resp.body?.string()?.takeIf { it.isNotBlank() } ?: L("Falha ao conectar ({0})", resp.code))
                L("Conta e reprodução enviadas para {0}!", target.deviceName)
            }
        }
    }

    // ---------- MODO RECEBER (Android TV / Fire Stick ← Celular) ----------

    data class TvServerSession(val qrUrl: String, val host: String, val port: Int, val token: String)

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    @Volatile private var activeSession: TvServerSession? = null

    /** Verifica se o receptor LAN da TV ainda está vivo e no mesmo IP da rede atual. */
    fun isTvReceiverHealthy(): Boolean {
        val ss = serverSocket ?: return false
        val sess = activeSession ?: return false
        if (ss.isClosed) return false
        val curIp = localLanIp()
        if (curIp != "127.0.0.1" && sess.host != curIp) return false
        return true
    }

    private fun writeHttp(out: java.io.OutputStream, status: String, body: String, contentType: String = "application/json; charset=utf-8") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: *\r\n")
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

    fun startTvReceiver(context: Context, onPaired: (LumeLinkPayload) -> Unit): TvServerSession {
        stopTvReceiver()
        val token = UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        val ip = connectivity?.let { manager -> manager.activeNetwork?.let { manager.getLinkProperties(it) } }
            ?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }?.hostAddress ?: localLanIp()
        val ss = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", 49821), 16)
            }
        }.getOrElse {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", 0), 16)
            }
        }
        serverSocket = ss
        val port = ss.localPort
        val devName = URLEncoder.encode("${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Lume Music TV" }, "UTF-8")
        val qrUrl = "lumelink://pair?host=$ip&port=$port&token=$token&name=$devName&platform=tv"
        val session = TvServerSession(qrUrl, ip, port, token)
        activeSession = session
        Log.i(TAG, "Receptor Lume Link TV ativo em $ip:$port")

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
                        if (method != "POST" || pathOnly != "/lume-link/pair") {
                            writeHttp(out, "404 Not Found", """{"error":"Rota não encontrada"}""")
                            return@launch
                        }
                        if (rxToken != token) {
                            Log.w(TAG, "Token inválido recebido no pareamento TV (esperado=$token, recebido=$rxToken)")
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
                            readChunkedBody(input, 12_000_000)
                        } else {
                            val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
                            if (contentLen <= 0 || contentLen > 12_000_000) {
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

                        val bodyStr = String(bodyBytes, Charsets.UTF_8)
                        val payload = try {
                            json.decodeFromString(LumeLinkPayload.serializer(), bodyStr)
                        } catch (e: Throwable) {
                            Log.e(TAG, "Erro ao decodificar JSON do Lume Link: ${e.message}", e)
                            writeHttp(out, "400 Bad Request", "Erro ao ler dados da conta: ${e.message?.take(120) ?: "JSON inválido"}", "text/plain; charset=utf-8")
                            return@launch
                        }

                        if (!payloadHasAccess(payload)) {
                            Log.w(TAG, "Pareamento recusado: celular sem acesso ativo")
                            withContext(Dispatchers.Main) { onPaired(payload) }
                            writeHttp(out, "403 Forbidden", "Este celular ainda não tem acesso liberado no Lume Music.", "text/plain; charset=utf-8")
                            return@launch
                        }

                        withContext(Dispatchers.Main) {
                            applyReceivedPayload(context, payload)
                            onPaired(payload)
                        }
                        Log.i(TAG, "Pareamento TV concluído com sucesso de ${payload.sourceDevice} (${payload.userName})")
                        writeHttp(out, "200 OK", """{"ok":true}""")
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
        if (p.userName.isNotBlank()) LibraryStore.updateUserName(p.userName)
        LibraryStore.importFromLumeLink(
            favorites = p.favorites,
            recents = p.recentTracks,
            playlists = p.playlists.map { it.toMusicPlaylist() },
            followedArtists = p.followedArtists,
            savedAlbums = p.savedAlbums,
            playCounts = p.playCounts,
            totalSeconds = p.totalListeningSeconds,
        )
        LumeDNAEngine.importFingerprints(p.playedFingerprints)

        LibraryStore.crossfadeSeconds = p.preferences.crossfadeSeconds
        LibraryStore.soundProfile = SoundProfile.fromRaw(p.preferences.soundProfile)
        if (p.preferences.customEQGains.size >= 5) LibraryStore.customEQGains = p.preferences.customEQGains.take(5)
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
        markTvPaired(context, true)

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
            AudioPlayer.play(tr, q, pb.contextTitle.ifBlank { null })
            if (pb.currentTime > 2.0) {
                scope.launch(Dispatchers.Main) {
                    kotlinx.coroutines.delay(900)
                    AudioPlayer.seek(pb.currentTime)
                }
            }
        }
    }
}
