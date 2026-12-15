package com.adriano.lumemusic.engine

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import android.content.Context
import android.provider.MediaStore
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.newTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import kotlinx.coroutines.async
import java.net.URI

class ImportException(message: String) : Exception(message)

/**
 * Importador completo (paridade total com ImportService.swift do iOS):
 * - Músicas locais do aparelho (por pasta)
 * - Spotify (playlists/álbuns/faixas públicos, links curtos spotify.link e URIs spotify:)
 * - Deezer (API pública com paginação até 2000 faixas, links curtos link.deezer.com / dzr.page.link)
 * - YouTube Music / YouTube (InnerTube)
 * - Apple Music, Amazon Music e Tidal por link público
 * - Múltiplos links de uma vez (um por linha)
 * - Arquivos CSV (Exportify, TuneMyMusic, Soundiiz…), M3U e TXT
 * - Lista de texto "Artista - Música"
 */
object ImportService {
    data class ImportResult(val playlistName: String, val sourceBadge: String, val artworkURL: String, val tracks: List<Track>)

    private const val MOBILE_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
    private val linkRegex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val shortHosts = listOf(
        "spotify.link", "spotify.app.link",
        "link.deezer.com", "deezer.page.link", "dzr.page.link",
        "amzn.to", "amzn.eu", "amzn.asia", "a.co",
        "tidal.link", "apple.co", "youtu.be",
    )

    fun extractLinks(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (m in linkRegex.findAll(text)) {
            val clean = m.value.trimEnd('.', ',', ';', ')', ']', '"', '\'')
            if (clean.isNotEmpty()) out.add(clean)
        }
        // Também aceita URIs spotify:playlist:ID
        for (raw in text.lines()) {
            val t = raw.trim()
            if (t.lowercase().startsWith("spotify:")) {
                val parts = t.split(":")
                if (parts.size >= 3) out.add("https://open.spotify.com/${parts[parts.size - 2]}/${parts[parts.size - 1]}")
            }
        }
        return out.toList()
    }

    fun firstLink(text: String): String? = extractLinks(text).firstOrNull()

    fun serviceNameForLink(text: String): String? {
        val l = text.lowercase()
        return when {
            "spotify" in l -> "Spotify"
            "deezer" in l || "dzr.page" in l -> "Deezer"
            "music.youtube" in l || "youtube.com" in l || "youtu.be" in l -> "YouTube Music"
            "music.apple" in l || "apple.co" in l -> "Apple Music"
            "tidal" in l -> "Tidal"
            "amazon" in l || "amzn" in l || "a.co/" in l -> "Amazon Music"
            else -> null
        }
    }

    // Mantém o identificador de mídia, sem incluir caminhos privados nas playlists.
    fun deviceId(row: Long, title: String, artist: String, durationMs: Long) =
        "device_" + row + "_" + Track.stableId(title, "$artist|$durationMs")

    private fun scan(context: Context, row: Long? = null, titleFilter: String? = null): List<Pair<String, Track>> {
        val modern = android.os.Build.VERSION.SDK_INT >= 29
        val fields = arrayOf("title", "artist", "album", "duration", "_id",
            if (modern) "relative_path" else "_data", "_display_name", "track")
        val music = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val uri = if (row == null) music else android.content.ContentUris.withAppendedId(music, row)
        val selection = if (titleFilter == null) "is_ringtone=0 AND is_alarm=0 AND is_notification=0" else "title=?"
        val found = ArrayList<Pair<String, Track>>()
        context.contentResolver.query(uri, fields, selection, titleFilter?.let { arrayOf(it) }, "track ASC, _display_name ASC")?.use { c ->
            while (c.moveToNext()) {
                val title = c.getString(0)?.takeIf { it.isNotBlank() } ?: c.getString(6)?.substringBeforeLast('.') ?: continue
                val artist = c.getString(1)?.takeUnless { it == "<unknown>" } ?: ""
                val ms = c.getLong(3)
                val path = c.getString(5).orEmpty()
                val folder = (if (modern) path else path.substringBeforeLast('/', "")).trimEnd('/').ifBlank { L("Músicas") }
                val id = deviceId(c.getLong(4), title, artist, ms)
                found.add(folder to newTrack(id = id, title = title, artist = artist,
                    album = c.getString(2).orEmpty(), duration = ms / 1000.0, sourceService = "Aparelho"))
            }
        }
        return found
    }

    // Chamado apenas pelo carregador de mídia. A linha pode ter sido reutilizada após uma restauração.
    fun localUri(context: Context, track: Track): android.net.Uri {
        val row = track.id.removePrefix("device_").substringBefore('_').toLongOrNull()
        val candidates = scan(context, row, if (row == null) track.title else null)
        val selected = candidates.singleOrNull { (_, t) ->
            if (row != null) t.id == track.id else t.title == track.title &&
                (t.artist == track.artist || t.artist.isEmpty()) &&
                (track.duration <= 0 || kotlin.math.abs(t.duration - track.duration) < 1.0)
        }?.second ?: throw java.io.IOException("Arquivo local ausente ou ambíguo")
        return android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            selected.id.split('_')[1].toLong())
    }

    suspend fun importFromDevice(context: Context): List<ImportResult> = withContext(Dispatchers.IO) {
        val groups = scan(context).groupBy({ it.first }, { it.second })
        if (groups.isEmpty()) throw ImportException(L("Nenhum áudio encontrado no aparelho."))
        groups.map { (folder, tracks) -> ImportResult(folder, "Aparelho", "", tracks) }
            .sortedBy { it.playlistName.substringAfterLast('/').lowercase() }
    }

    // 2. Um ou vários links de uma vez
    suspend fun importMultipleURLs(rawInput: String, onProgress: ((String) -> Unit)? = null): List<ImportResult> {
        val links = extractLinks(rawInput)
        if (links.isEmpty()) throw ImportException(L("Link inválido. Cole o link completo de uma playlist ou álbum."))
        if (links.size == 1) return listOf(importFromURL(links.first(), onProgress))
        val results = mutableListOf<ImportResult>()
        var lastErr: String? = null
        for ((i, u) in links.withIndex()) {
            onProgress?.invoke(L("Importando playlist {0} de {1}…", i + 1, links.size))
            try {
                results.add(importFromURL(u, onProgress))
            } catch (e: ImportException) {
                lastErr = e.message
            } catch (_: Exception) {
                lastErr = L("Não foi possível ler um dos links.")
            }
        }
        if (results.isEmpty()) throw ImportException(lastErr ?: L("Não foi possível importar os links informados."))
        return results
    }

    suspend fun importFromURL(rawURL: String, onProgress: ((String) -> Unit)? = null): ImportResult {
        var trimmed = firstLink(rawURL) ?: rawURL.trim()
        if (trimmed.lowercase().startsWith("spotify:")) {
            val parts = trimmed.split(":")
            if (parts.size >= 3) trimmed = "https://open.spotify.com/${parts[parts.size - 2]}/${parts[parts.size - 1]}"
        }
        var uri = try { URI(trimmed) } catch (_: Exception) { null }
        var host = uri?.host?.lowercase() ?: throw ImportException(L("Link inválido. Cole o link completo de uma playlist ou álbum."))

        // Links curtos (spotify.link, link.deezer.com, amzn.to…): segue o redirecionamento real.
        if (shortHosts.any { host == it || host.endsWith(".$it") }) {
            onProgress?.invoke(L("Abrindo link…"))
            val resolved = resolveRedirect(trimmed)
            if (resolved != null) {
                val rUri = try { URI(resolved) } catch (_: Exception) { null }
                if (rUri?.host != null) {
                    uri = rUri
                    host = rUri.host.lowercase()
                    trimmed = resolved
                }
            }
        }

        val finalUri = uri ?: throw ImportException(L("Link inválido. Cole o link completo de uma playlist ou álbum."))
        onProgress?.invoke(L("Lendo a playlist…"))
        return when {
            host.contains("spotify.com") -> importSpotify(finalUri, onProgress)
            host.contains("deezer.com") || host.contains("deezer.page.link") -> importDeezer(finalUri, onProgress)
            host.contains("youtube.com") || host.contains("youtu.be") -> importYouTube(finalUri, onProgress)
            host.contains("music.apple.com") -> importAppleMusicURL(finalUri)
            host.contains("tidal.com") -> importGenericMusicPage(trimmed, "Tidal")
            host.contains("amazon.") -> importGenericMusicPage(trimmed, "Amazon Music")
            else -> importGenericMusicPage(trimmed, N("Importada"))
        }
    }

    private suspend fun resolveRedirect(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(url).header("User-Agent", DiscNet.BROWSER_UA).get().build()
            DiscNet.client.newCall(req).execute().use { resp -> resp.request.url.toString() }
        } catch (_: Exception) {
            null
        }
    }

    // 3. Texto / M3U
    private val leadingIndexRegex = Regex("""^(?:\d{1,4}[.)\-:\s]+|[•\-*\u2022]+\s+)""")

    fun importFromText(text: String, name: String): ImportResult {
        if (looksLikeCSV(text)) {
            val csvRes = importFromCSV(text, name)
            if (csvRes.tracks.isNotEmpty()) return csvRes
        }
        val tracks = mutableListOf<Track>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#EXTM3U")) continue
            var clean = line
            if (clean.startsWith("#EXTINF:")) {
                val comma = clean.indexOf(',')
                if (comma < 0) continue
                clean = clean.substring(comma + 1).trim()
            } else if (clean.startsWith("#") || clean.startsWith("http")) continue
            clean = leadingIndexRegex.replace(clean, "").trim()
            if (clean.isEmpty()) continue
            if ('\t' in clean) {
                val parts = clean.split('\t').map { it.trim() }
                if (parts.size >= 2 && parts[0].isNotEmpty()) {
                    tracks.add(newTrack(title = parts[0], artist = parts[1], album = parts.getOrNull(2).orEmpty(), sourceService = "Lista"))
                    continue
                }
            }
            val bySep = listOf(" by ", " por ").map { clean.indexOf(it, ignoreCase = true) to it }.firstOrNull { it.first > 0 }
            if (bySep != null) {
                val t = clean.substring(0, bySep.first).trim()
                val a = clean.substring(bySep.first + bySep.second.length).trim()
                if (t.isNotEmpty() && a.isNotEmpty()) {
                    tracks.add(newTrack(title = t, artist = a, sourceService = "Lista"))
                    continue
                }
            }
            val sep = listOf(" - ", " – ", " — ").map { clean.indexOf(it) to it }.firstOrNull { it.first >= 0 }
            if (sep != null) {
                val a = clean.substring(0, sep.first).trim()
                val b = clean.substring(sep.first + sep.second.length).trim()
                tracks.add(newTrack(title = b, artist = a, sourceService = "Lista"))
            } else tracks.add(newTrack(title = clean, artist = "", sourceService = "Lista"))
        }
        return ImportResult(name.ifEmpty { L("Playlist Importada") }, N("Importada"), "", tracks)
    }

    // 4. Arquivo CSV (Exportify, TuneMyMusic, Soundiiz…), TSV, M3U ou TXT
    fun importFromFile(text: String, filename: String): ImportResult {
        if (text.isBlank()) throw ImportException(L("Não consegui ler esse arquivo. Use CSV, M3U ou TXT."))
        val base = filename.substringAfterLast('/').substringBeforeLast('.').ifBlank { L("Playlist Importada") }
        val ext = filename.substringAfterLast('.', "").lowercase()
        val result = if (ext == "csv" || ext == "tsv" || (ext != "m3u" && ext != "m3u8" && looksLikeCSV(text))) {
            importFromCSV(text, base)
        } else {
            importFromText(text, base)
        }
        if (result.tracks.isEmpty()) {
            throw ImportException(L("Não encontrei músicas nesse arquivo. Ele precisa ter uma música por linha (Artista - Música) ou um CSV com título e artista."))
        }
        return ImportResult(result.playlistName, N("Arquivo"), "", result.tracks)
    }

    private fun stripExcelSepPreamble(text: String): Pair<String, Char?> {
        val norm = text.replace("\r\n", "\n").replace("\r", "\n").removePrefix("\uFEFF")
        val nl = norm.indexOf('\n')
        if (nl > 0) {
            val first = norm.substring(0, nl).trim()
            if (first.lowercase().startsWith("sep=") && first.length == 5) {
                return norm.substring(nl + 1) to first[4]
            }
        }
        return norm to null
    }

    fun isTable(text: String) = text.contains('\n') && looksLikeCSV(text)

    private fun looksLikeCSV(text: String): Boolean {
        val (body, explicit) = stripExcelSepPreamble(text)
        if (explicit != null) return true
        val first = body.lineSequence().firstOrNull()?.lowercase() ?: return false
        return (',' in first || ';' in first || '\t' in first) &&
            listOf("title", "título", "titulo", "track", "artist", "nome", "artista", "música", "musica", "faixa", "song").any { it in first }
    }

    private fun importFromCSV(text: String, name: String): ImportResult {
        val (body, explicitDelim) = stripExcelSepPreamble(text)
        val firstLine = body.lineSequence().firstOrNull() ?: ""
        val delimiter = explicitDelim ?: run {
            val cTab = firstLine.count { it == '\t' }
            val cSemi = firstLine.count { it == ';' }
            val cComma = firstLine.count { it == ',' }
            when {
                cTab >= cSemi && cTab > cComma -> '\t'
                cSemi > cComma -> ';'
                else -> ','
            }
        }
        val rows = parseCSV(body, delimiter)
        val header = rows.firstOrNull() ?: return ImportResult(name, N("Arquivo"), "", emptyList())
        val h = header.map { it.lowercase().trim() }

        fun col(keys: List<String>, exclude: List<String> = emptyList()): Int? {
            for ((i, n) in h.withIndex()) if (keys.any { n == it }) return i
            for ((i, n) in h.withIndex()) if (keys.any { it in n } && exclude.none { it in n }) return i
            return null
        }
        val titleCol = col(
            listOf("song title", "track title", "track name", "title", "título", "titulo", "song", "track", "faixa", "música", "musica", "nome da faixa", "name", "nome"),
            listOf("artist", "album", "uri", "id", "playlist", "number", "count", "type", "date", "asin", "isrc", "duration", "image", "url", "href", "link"),
        )
        val artistCol = col(
            listOf("artist name(s)", "artist name", "artists", "artist", "artista", "artistas", "cantor", "intérprete", "interprete"),
            listOf("uri", "id", "asin", "image", "url", "href", "link", "date", "count"),
        )
        val albumCol = col(
            listOf("album name", "album", "álbum"),
            listOf("artist", "date", "uri", "id", "image", "url", "asin", "count"),
        )
        val typeCol = col(listOf("type", "tipo", "kind"), listOf("mime", "content"))
        val durCol = col(listOf("duration (ms)", "duration_ms", "duration", "duração", "duracao"))

        val tracks = mutableListOf<Track>()
        if (titleCol != null) {
            for (row in rows.drop(1)) {
                if (titleCol >= row.size) continue
                if (typeCol != null && typeCol < row.size) {
                    val kind = row[typeCol].trim().lowercase()
                    if (kind.isNotEmpty() && kind in setOf("artist", "album", "playlist", "artista", "álbum")) continue
                }
                val title = row[titleCol].trim()
                if (title.isEmpty()) continue
                val artist = (artistCol?.takeIf { it < row.size }?.let { row[it] } ?: "").trim().replace(";", ", ")
                val album = (albumCol?.takeIf { it < row.size }?.let { row[it] } ?: "").trim()
                val rawDur = durCol?.takeIf { it < row.size }?.let { row[it].trim().toDoubleOrNull() } ?: 0.0
                val dur = if (rawDur > 10_000.0) rawDur / 1000.0 else rawDur
                tracks.add(newTrack(title = title, artist = artist, album = album, duration = dur, sourceService = "Arquivo"))
            }
        } else {
            for (row in rows) {
                val a = row.getOrNull(0)?.trim().orEmpty()
                if (a.isEmpty()) continue
                val b = row.getOrNull(1)?.trim().orEmpty()
                tracks.add(newTrack(title = a, artist = b, sourceService = "Arquivo"))
            }
        }
        return ImportResult(name, N("Arquivo"), "", tracks)
    }

    internal fun parseCSV(text: String, delimiter: Char = ','): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        val norm = text.replace("\r\n", "\n").replace("\r", "\n").removePrefix("\uFEFF")
        var i = 0
        while (i < norm.length) {
            val c = norm[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < norm.length && norm[i + 1] == '"') { field.append('"'); i++ } else inQuotes = false
                } else field.append(c)
            } else when (c) {
                '"' -> inQuotes = true
                delimiter -> { row.add(field.toString()); field.clear() }
                '\n' -> {
                    row.add(field.toString()); field.clear()
                    if (!(row.size == 1 && row[0].isEmpty())) rows.add(row)
                    row = mutableListOf()
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows
    }

    // ---- Deezer (API pública com paginação) ----

    private suspend fun importDeezer(uri: URI, onProgress: ((String) -> Unit)?): ImportResult {
        val comps = uri.path.split("/").filter { it.isNotEmpty() }
        val idx = comps.indexOfFirst { it == "playlist" || it == "album" || it == "track" }
        val id = if (idx >= 0 && idx + 1 < comps.size) comps[idx + 1].filter { it.isDigit() }.toLongOrNull() else null
        if (idx < 0 || id == null) {
            throw ImportException(L("Use o link de uma playlist, álbum ou faixa pública do Deezer (Compartilhar › Copiar link)."))
        }
        val kind = comps[idx]

        fun mapTrack(d: JsonObject, fallbackArt: String = ""): Track? {
            val title = d["title"].str()?.takeIf { it.isNotEmpty() } ?: return null
            val artist = d["artist"]["name"].str() ?: ""
            val alb = d["album"]
            var art = alb["cover_xl"].str() ?: alb["cover_big"].str() ?: fallbackArt
            if ("/cover//" in art) art = fallbackArt
            val dur = d["duration"].dbl() ?: 0.0
            return newTrack(
                title = title, artist = artist, album = alb["title"].str() ?: "",
                duration = dur, artworkURL = art, sourceService = "Deezer",
                isExplicit = d["explicit_lyrics"].bool() ?: false,
            )
        }

        if (kind == "track") {
            val d = DiscNet.json("https://api.deezer.com/track/$id", 10, retries = 1).obj()
            if (d == null || d["error"] != null) throw ImportException(L("Não consegui abrir essa faixa do Deezer."))
            val t = mapTrack(d) ?: throw ImportException(L("Não consegui abrir essa faixa do Deezer."))
            return ImportResult(t.title, "Deezer", t.artworkURL, listOf(t))
        }

        val isAlbum = kind == "album"
        val meta = DiscNet.json("https://api.deezer.com/$kind/$id", 10, retries = 1).obj()
        if (meta == null || meta["error"] != null) {
            throw ImportException(L("Playlist privada ou indisponível no Deezer. Deixe-a pública para importar."))
        }
        val title = meta["title"].str() ?: if (isAlbum) L("Álbum Deezer") else L("Playlist Deezer")
        val cover = meta["cover_xl"].str() ?: meta["picture_xl"].str() ?: meta["cover_big"].str() ?: meta["picture_big"].str() ?: ""
        onProgress?.invoke(L("Lendo {0}…", title))

        val tracks = mutableListOf<Track>()
        var index = 0
        val pageSize = 100
        while (index < 50_000) {
            val page = DiscNet.json("https://api.deezer.com/$kind/$id/tracks?index=$index&limit=$pageSize", 12, retries = 1).obj() ?: break
            val data = page["data"].objs()
            if (data.isEmpty()) break
            for (d in data) mapTrack(d, if (isAlbum) cover else "")?.let { tracks.add(it) }
            index += data.size
            onProgress?.invoke(L("{0} · {1} músicas", title, tracks.size))
            if (page["next"] == null) break
        }
        if (tracks.isEmpty()) throw ImportException(L("Nenhuma faixa encontrada nessa lista do Deezer."))
        return ImportResult(title, "Deezer", cover, tracks)
    }

    // ---- Spotify (Embed + Paginação Pathfinder sem limite de 100 faixas) ----

    private const val SPOTIFY_PLAYLIST_HASH = "b39f62e9b566aa849b1780927de1450f47e02c54abf1e66e513f96e849591e41"
    private const val SPOTIFY_ALBUM_HASH = "46ae954ef2d2fe7732b4b2b4022157b2e18b7ea84f70591ceb164e4de1b5d5d3"

    internal data class SpotifyPathfinderPage(
        val tracks: List<Track>,
        val rawCount: Int,
        val totalCount: Int,
        val name: String? = null,
        val cover: String? = null,
    )

    internal fun extractSpotifyAccessToken(html: String): String {
        val tag = Regex("""<script\b[^>]*\bid\s*=\s*["']__NEXT_DATA__["'][^>]*>""", RegexOption.IGNORE_CASE).find(html)
        val start = tag?.range?.last?.plus(1) ?: return ""
        val end = html.indexOf("</script>", start, ignoreCase = true)
        if (end < 0) return ""
        val root = DiscNet.parse(html.substring(start, end)) ?: return ""
        return root["props"]["pageProps"]["state"]["settings"]["session"]["accessToken"].str().orEmpty()
    }

    internal fun parseSpotifyPathfinderPlaylistPage(root: JsonElement): SpotifyPathfinderPage {
        val pl = root["data"]["playlistV2"].obj() ?: return SpotifyPathfinderPage(emptyList(), 0, 0)
        val content = pl["content"].obj() ?: return SpotifyPathfinderPage(emptyList(), 0, 0)
        val name = pl["name"].str()
        val cover = pl["images"]["items"].objs().firstOrNull()?.get("sources")?.objs()?.firstOrNull()?.get("url")?.str()
        val totalCount = content["totalCount"].int() ?: 0
        val items = content["items"].objs()
        val tracks = ArrayList<Track>(items.size)
        for (row in items) {
            val item = row["itemV2"]["data"].obj() ?: continue
            val t = item["name"].str()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val artist = item["artists"]["items"].objs()
                .mapNotNull { it["profile"]["name"].str() }
                .joinToString(", ")
                .replace('\u00A0', ' ')
            val album = item["albumOfTrack"]["name"].str().orEmpty()
            val ms = item["trackDuration"]["totalMilliseconds"].dbl() ?: 0.0
            val explicit = item["contentRating"]["label"].str()?.equals("EXPLICIT", ignoreCase = true) == true
            val tid = item["uri"].str()?.substringAfter("spotify:track:", "")
                ?.takeIf { it.matches(Regex("[A-Za-z0-9]{22}")) }?.let { "sp_$it" }
            // Nunca carimba a capa da playlist do Spotify nas faixas: cada música recebe sua própria capa HD atualizada.
            tracks.add(newTrack(
                id = tid, title = t, artist = artist, album = album,
                duration = ms / 1000.0, artworkURL = "", sourceService = "Spotify", isExplicit = explicit,
            ))
        }
        return SpotifyPathfinderPage(tracks, items.size, totalCount, name, cover)
    }

    internal fun parseSpotifyPathfinderAlbumPage(root: JsonElement, albumTitle: String): SpotifyPathfinderPage {
        val au = root["data"]["albumUnion"].obj() ?: return SpotifyPathfinderPage(emptyList(), 0, 0)
        val block = au["tracksV2"].obj() ?: au["tracks"].obj() ?: return SpotifyPathfinderPage(emptyList(), 0, 0)
        val totalCount = block["totalCount"].int() ?: 0
        val items = block["items"].objs()
        val tracks = ArrayList<Track>(items.size)
        for (row in items) {
            val item = row["track"].obj() ?: row
            val t = item["name"].str()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val artist = item["artists"]["items"].objs()
                .mapNotNull { it["profile"]["name"].str() }
                .joinToString(", ")
                .replace('\u00A0', ' ')
            val ms = item["duration"]["totalMilliseconds"].dbl() ?: 0.0
            val explicit = item["contentRating"]["label"].str()?.equals("EXPLICIT", ignoreCase = true) == true
            val tid = item["uri"].str()?.substringAfter("spotify:track:", "")
                ?.takeIf { it.matches(Regex("[A-Za-z0-9]{22}")) }?.let { "sp_$it" }
            tracks.add(newTrack(
                id = tid, title = t, artist = artist, album = albumTitle,
                duration = ms / 1000.0, artworkURL = "", sourceService = "Spotify", isExplicit = explicit,
            ))
        }
        return SpotifyPathfinderPage(tracks, items.size, totalCount)
    }

    private suspend fun fetchSpotifyPathfinder(operationName: String, variablesJson: String, sha256Hash: String, token: String): JsonElement? {
        val extJson = """{"persistedQuery":{"version":1,"sha256Hash":"$sha256Hash"}}"""
        val url = "https://api-partner.spotify.com/pathfinder/v1/query" +
            "?operationName=${DiscNet.enc(operationName)}" +
            "&variables=${DiscNet.enc(variablesJson)}" +
            "&extensions=${DiscNet.enc(extJson)}"
        val headers = mapOf("Authorization" to "Bearer $token", "Accept" to "application/json")
        val res = DiscNet.json(url, timeout = 18, headers = headers, retries = 1)
        if (res != null && res["errors"] == null) return res
        return null
    }

    private suspend fun importSpotify(uri: URI, onProgress: ((String) -> Unit)? = null): ImportResult {
        val comps = uri.path.split("/").filter { it.isNotEmpty() }
        if (comps.size < 2) throw ImportException(L("Use o link de uma playlist ou álbum público do Spotify."))
        val idx = comps.indexOfFirst { it == "playlist" || it == "album" || it == "track" }
        val kind: String
        val id: String
        if (idx >= 0 && idx + 1 < comps.size) { kind = comps[idx]; id = comps[idx + 1] } else { kind = "playlist"; id = comps.last() }
        val html = DiscNet.text("https://open.spotify.com/embed/$kind/$id", 15, mapOf("User-Agent" to MOBILE_UA)).orEmpty()
        val embed = parseSpotify(html, kind)
        val token = extractSpotifyAccessToken(html)
        if (token.isEmpty() || (kind != "playlist" && kind != "album") || embed.tracks.size < 100) {
            return embed
        }

        var title = embed.playlistName
        var cover = embed.artworkURL
        if (kind == "playlist") {
            val full = mutableListOf<Track>()
            var offset = 0
            val pageSize = 500
            var total = 0
            var pages = 0
            while (pages < 100) {
                val vars = """{"uri":"spotify:playlist:$id","offset":$offset,"limit":$pageSize,"enableWatchFeedEntrypoint":false}"""
                val json = fetchSpotifyPathfinder("fetchPlaylist", vars, SPOTIFY_PLAYLIST_HASH, token) ?: break
                val page = parseSpotifyPathfinderPlaylistPage(json)
                if (pages == 0) {
                    if (!page.name.isNullOrEmpty()) title = page.name
                    if (cover.isEmpty() && !page.cover.isNullOrEmpty()) cover = page.cover
                }
                if (page.totalCount > total) total = page.totalCount
                if (page.rawCount == 0) break
                full.addAll(page.tracks)
                offset += page.rawCount
                pages++
                onProgress?.invoke(L("{0} · {1} músicas", title, full.size))
                if (total > 0 && offset >= total) break
            }
            if (full.size >= embed.tracks.size && full.isNotEmpty()) {
                return ImportResult(title, "Spotify", cover, full)
            }
        } else if (kind == "album") {
            val full = mutableListOf<Track>()
            var offset = 0
            val pageSize = 300
            var total = 0
            var pages = 0
            while (pages < 50) {
                val vars = """{"uri":"spotify:album:$id","locale":"","offset":$offset,"limit":$pageSize}"""
                val json = fetchSpotifyPathfinder("getAlbum", vars, SPOTIFY_ALBUM_HASH, token) ?: break
                val page = parseSpotifyPathfinderAlbumPage(json, title)
                if (page.totalCount > total) total = page.totalCount
                if (page.rawCount == 0) break
                full.addAll(page.tracks)
                offset += page.rawCount
                pages++
                onProgress?.invoke(L("{0} · {1} músicas", title, full.size))
                if (total > 0 && offset >= total) break
            }
            if (full.size >= embed.tracks.size && full.isNotEmpty()) {
                return ImportResult(title, "Spotify", cover, full)
            }
        }
        return embed
    }

    internal fun parseSpotify(html: String, kind: String): ImportResult {
        val tag = Regex("""<script\b[^>]*\bid\s*=\s*["']__NEXT_DATA__["'][^>]*>""", RegexOption.IGNORE_CASE).find(html)
        val start = tag?.range?.last?.plus(1) ?: -1
        val end = if (start >= 0) html.indexOf("</script>", start, ignoreCase = true) else -1
        if (end < 0) throw ImportException(L("O Spotify não liberou a lista por link. Importe o arquivo CSV da playlist."))
        val root = DiscNet.parse(html.substring(start, end)) ?: throw ImportException(L("Não foi possível extrair as faixas do Spotify."))
        val entity = root["props"]["pageProps"]["state"]["data"]["entity"].obj()
            ?: throw ImportException(L("Não foi possível extrair as faixas do Spotify."))
        val title = entity["name"].str() ?: entity["title"].str() ?: L("Playlist Spotify")
        val cover = entity["visualIdentity"]["image"].objs().firstOrNull()?.get("url").str()
            ?: entity["coverArt"]["sources"].objs().firstOrNull()?.get("url").str() ?: ""
        val tracks = mutableListOf<Track>()
        val list = entity["trackList"].objs().ifEmpty { entity["tracks"]["items"].objs().map { it["track"].obj() ?: it } }
        if (list.isNotEmpty()) {
            for (item in list) {
                val t = (item["title"].str() ?: item["name"].str())?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val artist = (item["subtitle"].str() ?: item["artists"].objs().mapNotNull { it["name"].str() }.joinToString(", ")).replace('\u00A0', ' ')
                // Nunca carimba a capa da playlist do Spotify nas faixas: cada música recebe sua própria capa HD atualizada.
                tracks.add(newTrack(
                    id = item["uri"].str()?.substringAfter("spotify:track:", "")?.takeIf { it.matches(Regex("[A-Za-z0-9]{22}")) }?.let { "sp_$it" },
                    title = t, artist = artist, album = if (kind == "album") title else "",
                    duration = (item["duration"].dbl() ?: 0.0) / 1000.0, artworkURL = "", sourceService = "Spotify",
                ))
            }
        } else if (kind == "track") {
            val t = entity["name"].str()
            if (t != null) {
                val artist = entity["artists"].objs().mapNotNull { it["name"].str() }.joinToString(", ")
                tracks.add(newTrack(title = t, artist = artist, artworkURL = "", sourceService = "Spotify"))
            }
        }
        if (tracks.isEmpty()) throw ImportException(L("O Spotify não enviou faixas. Importe a lista completa por arquivo CSV."))

        // Capas individuais sob demanda, sem bloquear o salvamento da playlist.
        val playlistCover = cover
        return ImportResult(title, "Spotify", playlistCover, tracks)
    }

    // ---- YouTube (Com paginação completa via continuation) ----

    private suspend fun importYouTube(uri: URI, onProgress: ((String) -> Unit)? = null): ImportResult {
        val listId = (uri.rawQuery ?: "").split("&").map { it.split("=", limit = 2) }
            .firstOrNull { it[0] == "list" && it.size == 2 }?.get(1)
        if (!listId.isNullOrEmpty()) {
            val (name, tracks) = MusicEngine.fetchYTMPlaylist(listId, onProgress)
            if (tracks.isEmpty()) throw ImportException(L("Playlist do YouTube Music vazia ou privada. Deixe-a pública ou não listada."))
            return ImportResult(name, "YouTube Music", tracks.first().artworkURL, tracks)
        }
        throw ImportException(L("Cole um link de playlist do YouTube Music contendo '?list=...'."))
    }

    // ---- Apple Music ----

    private suspend fun importAppleMusicURL(uri: URI): ImportResult {
        val last = uri.path.split("/").lastOrNull { it.isNotEmpty() }
        if (last != null && last.toLongOrNull() != null && uri.path.contains("/album/")) {
            val obj = Itunes.query { c -> "https://itunes.apple.com/lookup?id=$last&entity=song&country=$c&limit=200" }.second
            val items = obj["results"].objs()
            if (items.isNotEmpty()) {
                val albTitle = items.first()["collectionName"].str() ?: L("Álbum Apple Music")
                val albArt = (items.first()["artworkUrl100"].str() ?: "").replace("100x100bb", "1400x1400bb")
                val tracks = items.mapNotNull { it ->
                    if (it["wrapperType"].str() != "track") return@mapNotNull null
                    val n = it["trackName"].str() ?: return@mapNotNull null
                    newTrack(
                        title = n, artist = it["artistName"].str() ?: "", album = albTitle,
                        duration = (it["trackTimeMillis"].dbl() ?: 0.0) / 1000.0,
                        artworkURL = (it["artworkUrl100"].str() ?: albArt).replace("100x100bb", "1400x1400bb"),
                        sourceService = "Apple Music",
                    )
                }
                if (tracks.isNotEmpty()) return ImportResult(albTitle, "Apple Music", albArt, tracks)
            }
        }
        return importGenericMusicPage(uri.toString(), "Apple Music")
    }

    // ---- Página genérica (JSON-LD / og:) ----

    private val reOgTitle = Regex("""<meta[^>]+property="og:title"[^>]+content="([^"]+)"""")
    private val reOgImage = Regex("""<meta[^>]+property="og:image"[^>]+content="([^"]+)"""")
    private val reLd = Regex("""<script[^>]+type="application/ld\+json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    private suspend fun importGenericMusicPage(url: String, badge: String): ImportResult {
        val html = DiscNet.text(url, 12, mapOf("User-Agent" to InnerTube.WEB_UA))
            ?: throw ImportException(L("Não foi possível abrir essa página."))
        var playlistTitle = L("Playlist {0}", badge)
        var cover = ""
        reOgTitle.find(html)?.let { playlistTitle = it.groupValues[1].replace(" no Apple Music", "").replace(" on Apple Music", "") }
        reOgImage.find(html)?.let { cover = it.groupValues[1] }
        val tracks = mutableListOf<Track>()
        fun extractObj(obj: JsonObject) {
            for (g in obj["@graph"].objs()) extractObj(g)
            val list = obj["track"].objs().ifEmpty { obj["itemListElement"].objs() }
            if (list.isNotEmpty()) obj["name"].str()?.takeIf { it.isNotEmpty() }?.let { playlistTitle = it }
            for (rawItem in list) {
                val item = rawItem["item"].obj() ?: rawItem
                val name = item["name"].str()?.takeIf { it.isNotEmpty() } ?: continue
                val by = item["byArtist"]
                val artist = when (by) {
                    is JsonObject -> by["name"].str() ?: ""
                    is JsonArray -> by.objs().mapNotNull { it["name"].str() }.joinToString(", ")
                    else -> by.str() ?: ""
                }
                tracks.add(newTrack(title = name, artist = artist, album = playlistTitle, artworkURL = cover, sourceService = badge))
            }
        }
        for (m in reLd.findAll(html)) {
            when (val el = DiscNet.parse(m.groupValues[1])) {
                is JsonObject -> extractObj(el)
                is JsonArray -> for (o in el.objs()) extractObj(o)
                else -> {}
            }
        }
        // Apple Music SSR (`serialized-server-data`) frequentemente entrega mais faixas do que o JSON-LD resumido.
        val ssrTag = Regex("""<script\b[^>]*\bid\s*=\s*["']serialized-server-data["'][^>]*>""", RegexOption.IGNORE_CASE).find(html)
        if (ssrTag != null) {
            val sStart = ssrTag.range.last + 1
            val sEnd = html.indexOf("</script>", sStart, ignoreCase = true)
            if (sEnd > sStart) {
                val parsed = DiscNet.parse(html.substring(sStart, sEnd))
                if (parsed != null) {
                    val ssrTracks = mutableListOf<Track>()
                    val seenKeys = HashSet<String>()
                    parsed.walk { obj ->
                        if (obj["contentDescriptor"]["kind"].str() == "song") {
                            val title = obj["title"].str()?.trim()?.takeIf { it.isNotEmpty() }
                            if (title != null) {
                                val artist = obj["subtitleLinks"].objs().mapNotNull { it["title"].str() }.joinToString(", ")
                                    .ifEmpty { obj["artistName"].str().orEmpty() }
                                val dur = (obj["duration"].dbl() ?: 0.0) / 1000.0
                                if (seenKeys.add("${title.lowercase()}|${artist.lowercase()}")) {
                                    ssrTracks.add(newTrack(title = title, artist = artist, album = playlistTitle, duration = dur, artworkURL = cover, sourceService = badge))
                                }
                            }
                        }
                        false
                    }
                    if (ssrTracks.size > tracks.size) {
                        tracks.clear()
                        tracks.addAll(ssrTracks)
                    }
                }
            }
        }
        if (tracks.isEmpty()) {
            throw ImportException(L("O {0} não deixa o Lume ler esse link automaticamente. Sem problema: exporte em CSV (Exportify / TuneMyMusic) e escolha “Arquivo”, ou cole na lista de texto.", badge))
        }
        return ImportResult(playlistTitle, badge, cover, tracks)
    }
}
