import Foundation
import MediaPlayer

/// Progresso de uma importação, para a interface mostrar "importando 132 de 240…".
struct ImportProgress: Sendable, Equatable {
  /// Texto curto da etapa atual ("Lendo a biblioteca", nome da playlist…).
  var phase: String
  var done: Int
  /// 0 = indeterminado.
  var total: Int
  var fraction: Double? { total > 0 ? min(1, Double(done) / Double(total)) : nil }
}

typealias ImportProgressHandler = @Sendable (ImportProgress) -> Void

/// Importador de músicas e playlists com suporte a:
/// - Apple Music da biblioteca deste iPhone (MediaPlayer)
/// - Spotify (playlists/álbuns públicos via embed, sem login nem chave de API; links curtos spotify.link e URIs spotify:)
/// - Deezer (API pública: playlists, álbuns e faixas, com paginação; links curtos link.deezer.com)
/// - YouTube Music / YouTube (InnerTube)
/// - Apple Music e Amazon Music por link público (JSON-LD / metadados)
/// - Tidal (página pública, quando legível)
/// - Arquivos CSV (Exportify, TuneMyMusic, Soundiiz…), M3U e TXT
/// - Lista de texto "Artista - Música"
actor ImportService {
  static let shared = ImportService()

  struct ImportResult: Sendable {
    let playlistName: String
    let sourceBadge: String
    let artworkURL: String
    let tracks: [Track]
  }

  private static let mobileUA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
  private static let desktopUA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"

  private func fail(_ code: Int, _ msg: String) -> NSError {
    NSError(domain: "LumeMusic", code: code, userInfo: [NSLocalizedDescriptionKey: msg])
  }

  // MARK: - 1. Local Apple Music Library on iPhone

  func importFromLocalAppleMusic(progress: ImportProgressHandler? = nil) async throws -> [ImportResult] {
#if os(iOS)
    let status = await withCheckedContinuation { cont in
      MPMediaLibrary.requestAuthorization { st in cont.resume(returning: st) }
    }
    guard status == .authorized else {
      throw fail(1, L("Permita o acesso à Biblioteca de Mídia nos Ajustes do iPhone para importar do Apple Music."))
    }

    let collections = MPMediaQuery.playlists().collections ?? []
    let songItems = MPMediaQuery.songs().items ?? []
    let grandTotal = collections.reduce(0) { $0 + $1.count } + songItems.count
    var processed = 0
    progress?(ImportProgress(phase: L("Lendo a biblioteca do Apple Music"), done: 0, total: grandTotal))

    var results: [ImportResult] = []
    for pl in collections {
      let name = (pl.value(forProperty: MPMediaPlaylistPropertyName) as? String) ?? L("Playlist Apple Music")
      let tracks = pl.items.compactMap { item -> Track? in
        guard let title = item.title, !title.isEmpty else { return nil }
        return Track(
          id: item.assetURL != nil && !item.hasProtectedAsset && !item.isCloudItem ? "ipod_\(item.persistentID)" : nil,
          title: title,
          artist: item.artist ?? item.albumArtist ?? L("Artista"),
          album: item.albumTitle ?? "",
          duration: item.playbackDuration,
          artworkURL: "",
          sourceService: "Apple Music"
        )
      }
      processed += pl.count
      progress?(ImportProgress(phase: name, done: processed, total: grandTotal))
      if !tracks.isEmpty {
        results.append(ImportResult(playlistName: name, sourceBadge: "Apple Music", artworkURL: "", tracks: tracks))
      }
      await Task.yield()
    }

    // Todas as músicas da biblioteca, como uma coleção unificada.
    let songTracks = songItems.compactMap { item -> Track? in
      guard let title = item.title, !title.isEmpty else { return nil }
      return Track(
        id: item.assetURL != nil && !item.hasProtectedAsset && !item.isCloudItem ? "ipod_\(item.persistentID)" : nil,
        title: title,
        artist: item.artist ?? item.albumArtist ?? L("Artista"),
        album: item.albumTitle ?? "",
        duration: item.playbackDuration,
        artworkURL: "",
        sourceService: "Apple Music"
      )
    }
    if !songTracks.isEmpty {
      results.insert(ImportResult(playlistName: L("Minha Biblioteca Apple Music"), sourceBadge: "Apple Music", artworkURL: "", tracks: songTracks), at: 0)
    }
    progress?(ImportProgress(phase: L("Biblioteca lida"), done: grandTotal, total: grandTotal))

    if results.isEmpty {
      throw fail(2, L("Nenhuma música encontrada na biblioteca local do Apple Music neste iPhone. Você também pode colar o link de uma playlist pública do Apple Music, Spotify ou Deezer."))
    }
    return results
#else
    return []
#endif
  }

  // MARK: - 2. Import by URL (Spotify, Deezer, YouTube Music, Apple Music, Amazon Music, Tidal)

  func importMultipleURLs(_ rawInput: String, progress: ImportProgressHandler? = nil) async throws -> [ImportResult] {
    let links = Self.extractLinks(in: rawInput)
    guard !links.isEmpty else {
      throw fail(3, L("Link inválido. Cole o link completo de uma playlist ou álbum."))
    }
    if links.count == 1 {
      return [try await importFromURL(links[0], progress: progress)]
    }
    var results: [ImportResult] = []
    var lastErr: Error?
    for (i, link) in links.enumerated() {
      guard !Task.isCancelled else { break }
      progress?(ImportProgress(phase: L("Importando playlist {0} de {1}…", i + 1, links.count), done: i, total: links.count))
      do {
        results.append(try await importFromURL(link, progress: progress))
      } catch {
        lastErr = error
      }
    }
    guard !results.isEmpty else {
      throw lastErr ?? fail(3, L("Não foi possível importar os links informados."))
    }
    return results
  }

  func importFromURL(_ rawURL: String, progress: ImportProgressHandler? = nil) async throws -> ImportResult {
    var trimmed = rawURL.trimmingCharacters(in: .whitespacesAndNewlines)
    // Texto de compartilhamento costuma vir com frase + link: pega só o primeiro link.
    if let found = Self.firstLink(in: trimmed) { trimmed = found }

    // URI do Spotify: spotify:playlist:ID
    if trimmed.lowercased().hasPrefix("spotify:") {
      let parts = trimmed.split(separator: ":").map(String.init)
      if parts.count >= 3 { trimmed = "https://open.spotify.com/\(parts[parts.count - 2])/\(parts[parts.count - 1])" }
    }

    guard var url = URL(string: trimmed), var host = url.host?.lowercased() else {
      throw fail(3, L("Link inválido. Cole o link completo de uma playlist ou álbum."))
    }

    // Links curtos (spotify.link, link.deezer.com, amzn.to, a.co…): segue o redirecionamento.
    let shortHosts = ["spotify.link", "spotify.app.link", "link.deezer.com", "deezer.page.link", "dzr.page.link", "amzn.to", "amzn.eu", "amzn.asia", "a.co", "music.youtube.com/s", "tidal.link", "apple.co"]
    if shortHosts.contains(where: { host == $0 || host.hasSuffix(".\($0)") }) {
      progress?(ImportProgress(phase: L("Abrindo o link"), done: 0, total: 0))
      if let resolved = await resolveRedirect(url) {
        url = resolved
        host = resolved.host?.lowercased() ?? host
      }
    }

    progress?(ImportProgress(phase: L("Lendo a playlist"), done: 0, total: 0))
    if host.contains("spotify.com") { return try await importSpotify(url: url, progress: progress) }
    if host.contains("deezer.com") || host.contains("deezer.page.link") { return try await importDeezer(url: url, progress: progress) }
    if host.contains("youtube.com") || host.contains("youtu.be") { return try await importYouTube(url: url, progress: progress) }
    if host.contains("music.apple.com") { return try await importAppleMusicURL(url: url) }
    if host.contains("tidal.com") { return try await importGenericMusicPage(url: url, badge: "Tidal") }
    if host.contains("amazon.") { return try await importGenericMusicPage(url: url, badge: "Amazon Music") }
    return try await importGenericMusicPage(url: url, badge: N("Importada"))
  }

  /// Extrai todos os links `http(s)://…` e URIs `spotify:` únicos presentes em um texto.
  nonisolated static func extractLinks(in text: String) -> [String] {
    var out: [String] = []
    var seen = Set<String>()
    if let detector = try? NSDataDetector(types: NSTextCheckingResult.CheckingType.link.rawValue) {
      let range = NSRange(text.startIndex..., in: text)
      for m in detector.matches(in: text, range: range) {
        if let u = m.url, let scheme = u.scheme?.lowercased(), scheme == "http" || scheme == "https" {
          let s = u.absoluteString
          if seen.insert(s).inserted { out.append(s) }
        }
      }
    }
    for raw in text.components(separatedBy: .newlines) {
      let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
      if t.lowercased().hasPrefix("spotify:") {
        let parts = t.split(separator: ":").map(String.init)
        if parts.count >= 3 {
          let s = "https://open.spotify.com/\(parts[parts.count - 2])/\(parts[parts.count - 1])"
          if seen.insert(s).inserted { out.append(s) }
        }
      }
    }
    return out
  }

  /// Primeiro `http(s)://…` encontrado em um texto (ou nil).
  nonisolated static func firstLink(in text: String) -> String? {
    extractLinks(in: text).first
  }

  /// Qual serviço parece ser o link (para mostrar o selo certo antes de importar).
  nonisolated static func serviceName(forLink text: String) -> String? {
    let l = text.lowercased()
    if l.contains("spotify") { return "Spotify" }
    if l.contains("deezer") || l.contains("dzr.page") { return "Deezer" }
    if l.contains("music.youtube") || l.contains("youtube.com") || l.contains("youtu.be") { return "YouTube Music" }
    if l.contains("music.apple") { return "Apple Music" }
    if l.contains("tidal") { return "Tidal" }
    if l.contains("amazon") || l.contains("amzn") || l.contains("a.co/") { return "Amazon Music" }
    return nil
  }

  private func resolveRedirect(_ url: URL) async -> URL? {
    var req = URLRequest(url: url)
    req.setValue(Self.desktopUA, forHTTPHeaderField: "User-Agent")
    req.timeoutInterval = 10
    guard let (_, resp) = try? await URLSession.shared.data(for: req) else { return nil }
    return resp.url
  }

  // MARK: - 3. Import from Plain Text / M3U

  private nonisolated static let leadingIndexRegex = try? NSRegularExpression(pattern: #"^(?:\d{1,4}[\.\)\-:\s]+|[•\-\*\u2022]+\s+)"#)

  func importFromText(_ text: String, name: String) -> ImportResult {
    if Self.looksLikeCSV(text) {
      let csvRes = importFromCSV(text, name: name)
      if !csvRes.tracks.isEmpty { return csvRes }
    }
    var tracks: [Track] = []
    for raw in text.components(separatedBy: .newlines) {
      let line = raw.trimmingCharacters(in: .whitespacesAndNewlines)
      if line.isEmpty || line.hasPrefix("#EXTM3U") { continue }
      var clean = line
      if clean.hasPrefix("#EXTINF:") {
        if let comma = clean.firstIndex(of: ",") {
          clean = String(clean[clean.index(after: comma)...]).trimmingCharacters(in: .whitespaces)
        } else { continue }
      } else if clean.hasPrefix("#") || clean.hasPrefix("http") {
        continue
      }
      // Remove numeração ou marcadores no início ("1. ", "01) ", "• ")
      if let rx = Self.leadingIndexRegex {
        let range = NSRange(clean.startIndex..., in: clean)
        clean = rx.stringByReplacingMatches(in: clean, range: range, withTemplate: "").trimmingCharacters(in: .whitespaces)
      }
      guard !clean.isEmpty else { continue }

      if clean.contains("\t") {
        let parts = clean.split(separator: "\t", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
        if parts.count >= 2 && !parts[0].isEmpty {
          tracks.append(Track(title: parts[0], artist: parts[1], album: parts.count > 2 ? parts[2] : "", sourceService: "Lista"))
          continue
        }
      }
      // "Música by Artista" / "Música por Artista"
      if let byRange = clean.range(of: " by ", options: .caseInsensitive) ?? clean.range(of: " por ", options: .caseInsensitive) {
        let titlePart = String(clean[..<byRange.lowerBound]).trimmingCharacters(in: .whitespaces)
        let artistPart = String(clean[byRange.upperBound...]).trimmingCharacters(in: .whitespaces)
        if !titlePart.isEmpty && !artistPart.isEmpty {
          tracks.append(Track(title: titlePart, artist: artistPart, sourceService: "Lista"))
          continue
        }
      }
      // Split "Artist - Title"
      if let sep = clean.range(of: " - ") ?? clean.range(of: " – ") ?? clean.range(of: " — ") {
        let a = String(clean[..<sep.lowerBound]).trimmingCharacters(in: .whitespaces)
        let b = String(clean[sep.upperBound...]).trimmingCharacters(in: .whitespaces)
        tracks.append(Track(title: b, artist: a, sourceService: "Lista"))
      } else {
        tracks.append(Track(title: clean, artist: "", sourceService: "Lista"))
      }
    }
    return ImportResult(playlistName: name.isEmpty ? L("Playlist Importada") : name, sourceBadge: N("Importada"), artworkURL: "", tracks: tracks)
  }

  // MARK: - 4. Arquivo (CSV / M3U / TXT)

  /// Lê um arquivo exportado (CSV do Exportify/TuneMyMusic/Soundiiz, TSV, M3U ou TXT) e devolve a playlist.
  func importFromFile(data: Data, filename: String) throws -> ImportResult {
    let text = String(data: data, encoding: .utf8)
      ?? String(data: data, encoding: .utf16)
      ?? String(data: data, encoding: .isoLatin1)
      ?? ""
    guard !text.isEmpty else { throw fail(11, L("Não consegui ler esse arquivo. Use CSV, M3U ou TXT.")) }

    let base = (filename as NSString).deletingPathExtension
    let name = base.isEmpty ? L("Playlist Importada") : base
    let ext = (filename as NSString).pathExtension.lowercased()

    var result: ImportResult
    if ext == "csv" || ext == "tsv" || (ext != "m3u" && ext != "m3u8" && Self.looksLikeCSV(text)) {
      result = importFromCSV(text, name: name)
    } else {
      result = importFromText(text, name: name)
    }
    guard !result.tracks.isEmpty else {
      throw fail(12, L("Não encontrei músicas nesse arquivo. Ele precisa ter uma música por linha (Artista - Música) ou um CSV com colunas de título e artista."))
    }
    result = ImportResult(playlistName: result.playlistName, sourceBadge: N("Arquivo"), artworkURL: "", tracks: result.tracks)
    return result
  }

  private nonisolated static func stripExcelSepPreamble(_ text: String) -> (body: String, explicitDelimiter: Character?) {
    var s = text.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
    if s.hasPrefix("\u{FEFF}") { s.removeFirst() }
    if let nl = s.firstIndex(of: "\n") {
      let first = s[..<nl].trimmingCharacters(in: .whitespaces)
      if first.lowercased().hasPrefix("sep="), first.count == 5 {
        let ch = first.last!
        return (String(s[s.index(after: nl)...]), ch)
      }
    }
    return (s, nil)
  }

  nonisolated static func looksLikeCSV(_ text: String) -> Bool {
    let (body, explicit) = stripExcelSepPreamble(text)
    if explicit != nil { return true }
    guard let first = body.split(whereSeparator: \.isNewline).first else { return false }
    let l = first.lowercased()
    return (l.contains(",") || l.contains(";") || l.contains("\t")) &&
      (l.contains("title") || l.contains("título") || l.contains("titulo") || l.contains("track") || l.contains("artist") || l.contains("nome") || l.contains("artista") || l.contains("música") || l.contains("musica") || l.contains("faixa") || l.contains("song"))
  }

  private func importFromCSV(_ text: String, name: String) -> ImportResult {
    let (body, explicitDelim) = Self.stripExcelSepPreamble(text)
    let firstLine = body.split(whereSeparator: \.isNewline).first.map(String.init) ?? ""
    let delimiter: Character
    if let explicitDelim {
      delimiter = explicitDelim
    } else {
      let cTab = firstLine.filter { $0 == "\t" }.count
      let cSemi = firstLine.filter { $0 == ";" }.count
      let cComma = firstLine.filter { $0 == "," }.count
      if cTab >= cSemi && cTab > cComma { delimiter = "\t" }
      else if cSemi > cComma { delimiter = ";" }
      else { delimiter = "," }
    }
    let rows = Self.parseCSV(body, delimiter: delimiter)
    guard let header = rows.first else { return ImportResult(playlistName: name, sourceBadge: N("Arquivo"), artworkURL: "", tracks: []) }
    let h = header.map { $0.lowercased().trimmingCharacters(in: .whitespaces) }

    func col(_ keys: [String], exclude: [String] = []) -> Int? {
      for (i, name) in h.enumerated() where keys.contains(where: { name == $0 }) { return i }
      for (i, name) in h.enumerated() where keys.contains(where: { name.contains($0) }) && !exclude.contains(where: { name.contains($0) }) { return i }
      return nil
    }
    let titleCol = col(
      ["song title", "track title", "track name", "title", "título", "titulo", "song", "track", "faixa", "música", "musica", "nome da faixa", "name", "nome"],
      exclude: ["artist", "album", "uri", "id", "playlist", "number", "count", "type", "date", "asin", "isrc", "duration", "image", "url", "href", "link"]
    )
    let artistCol = col(
      ["artist name(s)", "artist name", "artists", "artist", "artista", "artistas", "cantor", "intérprete", "interprete"],
      exclude: ["uri", "id", "asin", "image", "url", "href", "link", "date", "count"]
    )
    let albumCol = col(
      ["album name", "album", "álbum"],
      exclude: ["artist", "date", "uri", "id", "image", "url", "asin", "count"]
    )
    let typeCol = col(["type", "tipo", "kind"], exclude: ["mime", "content"])
    let durCol = col(["duration (ms)", "duration_ms", "duration", "duração", "duracao"])

    var tracks: [Track] = []
    if let titleCol {
      for row in rows.dropFirst() {
        guard titleCol < row.count else { continue }
        if let typeCol, typeCol < row.count {
          let kind = row[typeCol].trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
          if !kind.isEmpty && ["artist", "album", "playlist", "artista", "álbum"].contains(kind) { continue }
        }
        let title = row[titleCol].trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty else { continue }
        var artist = (artistCol.flatMap { $0 < row.count ? row[$0] : nil } ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        // Exportify separa vários artistas por ";" — usa todos, separados por vírgula.
        artist = artist.replacingOccurrences(of: ";", with: ", ")
        let album = (albumCol.flatMap { $0 < row.count ? row[$0] : nil } ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        var dur = 0.0
        if let durCol, durCol < row.count, let ms = Double(row[durCol].trimmingCharacters(in: .whitespaces)) { dur = ms > 10_000 ? ms / 1000 : ms }
        tracks.append(Track(title: title, artist: artist, album: album, duration: dur, sourceService: "Arquivo"))
      }
    } else {
      // Sem cabeçalho reconhecível: assume colunas Música, Artista.
      for row in rows where row.count >= 1 {
        let a = row[0].trimmingCharacters(in: .whitespacesAndNewlines)
        guard !a.isEmpty else { continue }
        let b = row.count > 1 ? row[1].trimmingCharacters(in: .whitespacesAndNewlines) : ""
        tracks.append(Track(title: a, artist: b, sourceService: "Arquivo"))
      }
    }
    return ImportResult(playlistName: name, sourceBadge: N("Arquivo"), artworkURL: "", tracks: tracks)
  }

  /// Parser CSV com aspas ("a, b", "" escapado) e quebras de linha dentro de campos.
  nonisolated static func parseCSV(_ text: String, delimiter: Character = ",") -> [[String]] {
    var rows: [[String]] = []
    var row: [String] = []
    var field = ""
    var inQuotes = false
    var chars = Array(text.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n"))
    if chars.first == "\u{FEFF}" { chars.removeFirst() }
    var i = 0
    while i < chars.count {
      let c = chars[i]
      if inQuotes {
        if c == "\"" {
          if i + 1 < chars.count, chars[i + 1] == "\"" { field.append("\""); i += 1 } else { inQuotes = false }
        } else { field.append(c) }
      } else if c == "\"" {
        inQuotes = true
      } else if c == delimiter {
        row.append(field); field = ""
      } else if c == "\n" {
        row.append(field); field = ""
        if !(row.count == 1 && row[0].isEmpty) { rows.append(row) }
        row = []
      } else {
        field.append(c)
      }
      i += 1
    }
    if !field.isEmpty || !row.isEmpty { row.append(field); rows.append(row) }
    return rows
  }

  // MARK: - Deezer (API pública)

  private func importDeezer(url: URL, progress: ImportProgressHandler?) async throws -> ImportResult {
    let comps = url.pathComponents.filter { $0 != "/" }
    guard let idx = comps.firstIndex(where: { ["playlist", "album", "track"].contains($0) }), idx + 1 < comps.count,
          let id = Int(comps[idx + 1].filter(\.isNumber)) ?? Int(comps[idx + 1]) else {
      throw fail(13, L("Use o link de uma playlist, álbum ou faixa pública do Deezer (Compartilhar > Copiar link)."))
    }
    let kind = comps[idx]

    func get(_ path: String) async -> [String: Any]? {
      await DiscNet.json("https://api.deezer.com/\(path)", timeout: 10, retries: 1) as? [String: Any]
    }
    func map(_ d: [String: Any], fallbackArt: String = "") -> Track? {
      guard let title = d["title"] as? String, !title.isEmpty else { return nil }
      let artist = ((d["artist"] as? [String: Any])?["name"] as? String) ?? ""
      let album = d["album"] as? [String: Any]
      var art = (album?["cover_xl"] as? String) ?? (album?["cover_big"] as? String) ?? fallbackArt
      if art.contains("/cover//") { art = fallbackArt }
      let dur = (d["duration"] as? Double) ?? Double((d["duration"] as? Int) ?? 0)
      return Track(title: title, artist: artist, album: (album?["title"] as? String) ?? "", duration: dur,
                   artworkURL: art, sourceService: "Deezer", isExplicit: (d["explicit_lyrics"] as? Bool) ?? false)
    }

    if kind == "track" {
      guard let d = await get("track/\(id)"), d["error"] == nil, let t = map(d) else {
        throw fail(14, L("Não consegui abrir essa faixa do Deezer. Ela pode ser privada ou ter sido removida."))
      }
      return ImportResult(playlistName: t.title, sourceBadge: "Deezer", artworkURL: t.artworkURL, tracks: [t])
    }

    let isAlbum = kind == "album"
    guard let meta = await get("\(kind)/\(id)"), meta["error"] == nil else {
      throw fail(14, L("Playlist privada ou indisponível no Deezer. Deixe-a pública para importar."))
    }
    let title = (meta["title"] as? String) ?? (isAlbum ? L("Álbum Deezer") : L("Playlist Deezer"))
    let cover = (meta["cover_xl"] as? String) ?? (meta["picture_xl"] as? String) ?? (meta["cover_big"] as? String) ?? (meta["picture_big"] as? String) ?? ""
    let declared = (meta["nb_tracks"] as? Int) ?? 0
    progress?(ImportProgress(phase: title, done: 0, total: declared))

    var tracks: [Track] = []
    var index = 0
    let pageSize = 100
    while index < 50_000, !Task.isCancelled {
      guard let page = await get("\(kind)/\(id)/tracks?index=\(index)&limit=\(pageSize)"),
            let data = page["data"] as? [[String: Any]], !data.isEmpty else { break }
      for d in data { if let t = map(d, fallbackArt: isAlbum ? cover : "") { tracks.append(t) } }
      index += data.count
      progress?(ImportProgress(phase: title, done: tracks.count, total: max(declared, tracks.count)))
      if page["next"] == nil { break }
    }
    guard !tracks.isEmpty else { throw fail(15, L("Nenhuma faixa encontrada nessa lista do Deezer.")) }
    return ImportResult(playlistName: title, sourceBadge: "Deezer", artworkURL: cover, tracks: tracks)
  }

  // MARK: - Spotify Embed + Pathfinder Paginated Parser (Sem limite de 100 faixas)

  private static let spotifyPlaylistQueryHash = "b39f62e9b566aa849b1780927de1450f47e02c54abf1e66e513f96e849591e41"
  private static let spotifyAlbumQueryHash = "46ae954ef2d2fe7732b4b2b4022157b2e18b7ea84f70591ceb164e4de1b5d5d3"

  nonisolated static func parseSpotifyPathfinderPlaylistPage(_ root: [String: Any]) -> (tracks: [Track], rawCount: Int, totalCount: Int, name: String?, cover: String?) {
    guard let data = root["data"] as? [String: Any],
          let pl = data["playlistV2"] as? [String: Any],
          let content = pl["content"] as? [String: Any] else {
      return ([], 0, 0, nil, nil)
    }
    let name = pl["name"] as? String
    let cover = (((pl["images"] as? [String: Any])?["items"] as? [[String: Any]])?.first?["sources"] as? [[String: Any]])?.first?["url"] as? String
    let totalCount = (content["totalCount"] as? Int) ?? 0
    let items = (content["items"] as? [[String: Any]]) ?? []
    var tracks: [Track] = []
    tracks.reserveCapacity(items.count)
    for row in items {
      guard let itemV2 = row["itemV2"] as? [String: Any],
            let item = itemV2["data"] as? [String: Any],
            let t = item["name"] as? String, !t.isEmpty else { continue }
      let artists = (((item["artists"] as? [String: Any])?["items"] as? [[String: Any]]) ?? [])
        .compactMap { ($0["profile"] as? [String: Any])?["name"] as? String }
        .joined(separator: ", ")
        .replacingOccurrences(of: "\u{00A0}", with: " ")
      let album = ((item["albumOfTrack"] as? [String: Any])?["name"] as? String) ?? ""
      let ms = ((item["trackDuration"] as? [String: Any])?["totalMilliseconds"] as? Double)
        ?? Double(((item["trackDuration"] as? [String: Any])?["totalMilliseconds"] as? Int) ?? 0)
      let explicit = ((item["contentRating"] as? [String: Any])?["label"] as? String)?.uppercased() == "EXPLICIT"
      let uri = (item["uri"] as? String) ?? ""
      let tid = uri.range(of: "^spotify:track:[A-Za-z0-9]{22}$", options: .regularExpression) != nil ? "sp_" + String(uri.suffix(22)) : nil
      // Nunca carimba a capa da playlist do Spotify nas faixas: cada música recebe sua própria capa HD atualizada.
      tracks.append(Track(id: tid, title: t, artist: artists, album: album, duration: ms / 1000.0, artworkURL: "", sourceService: "Spotify", isExplicit: explicit))
    }
    return (tracks, items.count, totalCount, name, cover)
  }

  nonisolated static func parseSpotifyPathfinderAlbumPage(_ root: [String: Any], albumTitle: String) -> (tracks: [Track], rawCount: Int, totalCount: Int) {
    guard let data = root["data"] as? [String: Any],
          let au = data["albumUnion"] as? [String: Any],
          let block = (au["tracksV2"] as? [String: Any]) ?? (au["tracks"] as? [String: Any]) else {
      return ([], 0, 0)
    }
    let totalCount = (block["totalCount"] as? Int) ?? 0
    let items = (block["items"] as? [[String: Any]]) ?? []
    var tracks: [Track] = []
    tracks.reserveCapacity(items.count)
    for row in items {
      guard let item = (row["track"] as? [String: Any]) ?? row as [String: Any]?,
            let t = item["name"] as? String, !t.isEmpty else { continue }
      let artists = (((item["artists"] as? [String: Any])?["items"] as? [[String: Any]]) ?? [])
        .compactMap { ($0["profile"] as? [String: Any])?["name"] as? String }
        .joined(separator: ", ")
        .replacingOccurrences(of: "\u{00A0}", with: " ")
      let ms = ((item["duration"] as? [String: Any])?["totalMilliseconds"] as? Double)
        ?? Double(((item["duration"] as? [String: Any])?["totalMilliseconds"] as? Int) ?? 0)
      let explicit = ((item["contentRating"] as? [String: Any])?["label"] as? String)?.uppercased() == "EXPLICIT"
      let uri = (item["uri"] as? String) ?? ""
      let tid = uri.range(of: "^spotify:track:[A-Za-z0-9]{22}$", options: .regularExpression) != nil ? "sp_" + String(uri.suffix(22)) : nil
      tracks.append(Track(id: tid, title: t, artist: artists, album: albumTitle, duration: ms / 1000.0, artworkURL: "", sourceService: "Spotify", isExplicit: explicit))
    }
    return (tracks, items.count, totalCount)
  }

  private func fetchSpotifyPathfinderJSON(operationName: String, variables: [String: Any], sha256Hash: String, token: String) async -> [String: Any]? {
    guard let varData = try? JSONSerialization.data(withJSONObject: variables),
          let varStr = String(data: varData, encoding: .utf8),
          let extData = try? JSONSerialization.data(withJSONObject: ["persistedQuery": ["version": 1, "sha256Hash": sha256Hash]]),
          let extStr = String(data: extData, encoding: .utf8) else { return nil }
    var comps = URLComponents(string: "https://api-partner.spotify.com/pathfinder/v1/query")
    comps?.queryItems = [
      URLQueryItem(name: "operationName", value: operationName),
      URLQueryItem(name: "variables", value: varStr),
      URLQueryItem(name: "extensions", value: extStr)
    ]
    guard let url = comps?.url else { return nil }
    var req = URLRequest(url: url)
    req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
    req.setValue("application/json", forHTTPHeaderField: "Accept")
    req.setValue(Self.desktopUA, forHTTPHeaderField: "User-Agent")
    req.timeoutInterval = 18
    for attempt in 0..<2 {
      if let (data, resp) = try? await URLSession.shared.data(for: req),
         (resp as? HTTPURLResponse)?.statusCode == 200,
         let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
         obj["errors"] == nil {
        return obj
      }
      if attempt == 0, !Task.isCancelled {
        try? await Task.sleep(for: .milliseconds(350))
      }
    }
    return nil
  }

  private func importSpotify(url: URL, progress: ImportProgressHandler?) async throws -> ImportResult {
    let comps = url.pathComponents.filter { $0 != "/" }
    guard comps.count >= 2 else {
      throw fail(4, L("Use o link de uma playlist ou álbum público do Spotify."))
    }
    let kind: String
    let id: String
    if let idx = comps.firstIndex(where: { $0 == "playlist" || $0 == "album" || $0 == "track" }), idx + 1 < comps.count {
      kind = comps[idx]
      id = comps[idx + 1]
    } else {
      kind = "playlist"
      id = comps.last!
    }

    guard let embedURL = URL(string: "https://open.spotify.com/embed/\(kind)/\(id)") else {
      throw fail(4, L("Não foi possível ler esse link do Spotify."))
    }
    var req = URLRequest(url: embedURL)
    req.setValue(Self.mobileUA, forHTTPHeaderField: "User-Agent")
    req.timeoutInterval = 15
    let (data, _) = try await URLSession.shared.data(for: req)
    guard let html = String(data: data, encoding: .utf8),
          let r1 = html.range(of: #"<script\b[^>]*\bid\s*=\s*["']__NEXT_DATA__["'][^>]*>"#, options: [.regularExpression, .caseInsensitive]),
          let r2 = html.range(of: "</script>", range: r1.upperBound..<html.endIndex) else {
      throw fail(5, L("O Spotify não liberou a lista por link. Importe o arquivo CSV da playlist."))
    }
    let jsonStr = String(html[r1.upperBound..<r2.lowerBound])
    guard let jdata = jsonStr.data(using: .utf8),
          let root = try JSONSerialization.jsonObject(with: jdata) as? [String: Any],
          let props = root["props"] as? [String: Any],
          let pageProps = props["pageProps"] as? [String: Any],
          let state = pageProps["state"] as? [String: Any],
          let sdata = state["data"] as? [String: Any],
          let entity = sdata["entity"] as? [String: Any] else {
      throw fail(6, L("Não foi possível extrair as faixas do Spotify."))
    }
    let accessToken = ((state["settings"] as? [String: Any])?["session"] as? [String: Any])?["accessToken"] as? String ?? ""
    var title = (entity["name"] as? String) ?? (entity["title"] as? String) ?? L("Playlist Spotify")
    var cover = (((entity["visualIdentity"] as? [String: Any])?["image"] as? [[String: Any]])?.first?["url"] as? String)
      ?? ((entity["coverArt"] as? [String: Any])?["sources"] as? [[String: Any]])?.first?["url"] as? String ?? ""

    var embedTracks: [Track] = []
    let alternate = (entity["tracks"] as? [String: Any])?["items"] as? [[String: Any]] ?? []
    var list = entity["trackList"] as? [[String: Any]] ?? []
    if list.isEmpty { list = alternate.map { $0["track"] as? [String: Any] ?? $0 } }
    if !list.isEmpty {
      for item in list {
        guard let t = (item["title"] ?? item["name"]) as? String, !t.isEmpty else { continue }
        let artists = (item["artists"] as? [[String: Any]])?.compactMap { $0["name"] as? String }.joined(separator: ", ") ?? ""
        let artist = ((item["subtitle"] as? String) ?? artists).replacingOccurrences(of: "\u{00A0}", with: " ")
        let ms = (item["duration"] as? Double) ?? 0
        // Nunca carimba a capa da playlist do Spotify nas faixas: cada música recebe sua própria capa HD atualizada.
        let uri = item["uri"] as? String ?? ""
        let tid = uri.range(of: "^spotify:track:[A-Za-z0-9]{22}$", options: .regularExpression) != nil ? "sp_" + String(uri.suffix(22)) : nil
        embedTracks.append(Track(id: tid, title: t, artist: artist, album: kind == "album" ? title : "", duration: ms / 1000.0, artworkURL: "", sourceService: "Spotify"))
      }
    } else if kind == "track", let t = entity["name"] as? String {
      let artist = ((entity["artists"] as? [[String: Any]])?.compactMap { $0["name"] as? String }.joined(separator: ", ")) ?? ""
      embedTracks.append(Track(title: t, artist: artist, artworkURL: "", sourceService: "Spotify"))
    }

    var tracks = embedTracks

    // Paginação completa via Pathfinder (500 faixas/página) para superar o teto de 100 do embed!
    if !accessToken.isEmpty && (kind == "playlist" || kind == "album") && (embedTracks.count >= 100 || embedTracks.isEmpty) {
      if kind == "playlist" {
        var full: [Track] = []
        var offset = 0
        let pageSize = 500
        var total = 0
        var pages = 0
        while pages < 100, !Task.isCancelled {
          guard let obj = await fetchSpotifyPathfinderJSON(
            operationName: "fetchPlaylist",
            variables: ["uri": "spotify:playlist:\(id)", "offset": offset, "limit": pageSize, "enableWatchFeedEntrypoint": false],
            sha256Hash: Self.spotifyPlaylistQueryHash,
            token: accessToken
          ) else { break }
          let parsed = Self.parseSpotifyPathfinderPlaylistPage(obj)
          if pages == 0 {
            if let n = parsed.name, !n.isEmpty { title = n }
            if cover.isEmpty, let c = parsed.cover, !c.isEmpty { cover = c }
          }
          if parsed.totalCount > total { total = parsed.totalCount }
          if parsed.rawCount == 0 { break }
          full.append(contentsOf: parsed.tracks)
          offset += parsed.rawCount
          pages += 1
          progress?(ImportProgress(phase: title, done: full.count, total: max(total, full.count)))
          if total > 0 && offset >= total { break }
        }
        if full.count >= embedTracks.count && !full.isEmpty {
          tracks = full
        }
      } else if kind == "album" {
        var full: [Track] = []
        var offset = 0
        let pageSize = 300
        var total = 0
        var pages = 0
        while pages < 50, !Task.isCancelled {
          guard let obj = await fetchSpotifyPathfinderJSON(
            operationName: "getAlbum",
            variables: ["uri": "spotify:album:\(id)", "locale": "", "offset": offset, "limit": pageSize],
            sha256Hash: Self.spotifyAlbumQueryHash,
            token: accessToken
          ) else { break }
          let parsed = Self.parseSpotifyPathfinderAlbumPage(obj, albumTitle: title)
          if parsed.totalCount > total { total = parsed.totalCount }
          if parsed.rawCount == 0 { break }
          full.append(contentsOf: parsed.tracks)
          offset += parsed.rawCount
          pages += 1
          progress?(ImportProgress(phase: title, done: full.count, total: max(total, full.count)))
          if total > 0 && offset >= total { break }
        }
        if full.count >= embedTracks.count && !full.isEmpty {
          tracks = full
        }
      }
    }

    guard !tracks.isEmpty else {
      throw fail(7, L("O Spotify não enviou faixas. Importe a lista completa por arquivo CSV."))
    }
    progress?(ImportProgress(phase: title, done: tracks.count, total: tracks.count))
    return ImportResult(playlistName: title, sourceBadge: "Spotify", artworkURL: cover, tracks: tracks)
  }

  // MARK: - YouTube Music Playlist Parser (Com paginação completa via continuation)

  private func importYouTube(url: URL, progress: ImportProgressHandler?) async throws -> ImportResult {
    let comps = URLComponents(url: url, resolvingAgainstBaseURL: false)
    if let listId = comps?.queryItems?.first(where: { $0.name == "list" })?.value, !listId.isEmpty {
      let (name, tracks) = await MusicEngine.shared.fetchYTMPlaylist(listId: listId, progress: progress)
      guard !tracks.isEmpty else {
        throw fail(8, L("Playlist do YouTube Music vazia ou privada. Deixe-a pública ou não listada para importar."))
      }
      return ImportResult(playlistName: name, sourceBadge: "YouTube Music", artworkURL: tracks.first?.artworkURL ?? "", tracks: tracks)
    }
    throw fail(8, L("Cole um link de playlist do YouTube Music contendo '?list=...'."))
  }

  // MARK: - Apple Music Public Link Parser

  private func importAppleMusicURL(url: URL) async throws -> ImportResult {
    // Check if it's an album with numeric ID we can fetch cleanly via iTunes Lookup API
    if let last = url.pathComponents.last, Int(last) != nil, url.path.contains("/album/") {
      if let lookupURL = URL(string: "https://itunes.apple.com/lookup?id=\(last)&entity=song&country=br&limit=200") {
        let (data, _) = try await URLSession.shared.data(from: lookupURL)
        if let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
           let items = root["results"] as? [[String: Any]] {
          let albTitle = (items.first?["collectionName"] as? String) ?? L("Álbum Apple Music")
          let albArt = ((items.first?["artworkUrl100"] as? String) ?? "").replacingOccurrences(of: "100x100bb", with: "1400x1400bb")
          let tracks = items.compactMap { it -> Track? in
            guard (it["wrapperType"] as? String) == "track", let n = it["trackName"] as? String else { return nil }
            let a = (it["artistName"] as? String) ?? ""
            let ms = (it["trackTimeMillis"] as? Double) ?? 0
            let art = ((it["artworkUrl100"] as? String) ?? albArt).replacingOccurrences(of: "100x100bb", with: "1400x1400bb")
            return Track(title: n, artist: a, album: albTitle, duration: ms / 1000.0, artworkURL: art, sourceService: "Apple Music")
          }
          if !tracks.isEmpty {
            return ImportResult(playlistName: albTitle, sourceBadge: "Apple Music", artworkURL: albArt, tracks: tracks)
          }
        }
      }
    }
    return try await importGenericMusicPage(url: url, badge: "Apple Music")
  }

  // MARK: - Generic JSON-LD / Meta Music Page Parser (Apple Music Playlists, Amazon Music, Tidal)

  private func importGenericMusicPage(url: URL, badge: String) async throws -> ImportResult {
    var req = URLRequest(url: url)
    req.setValue(Self.desktopUA, forHTTPHeaderField: "User-Agent")
    req.timeoutInterval = 15
    let (data, _) = try await URLSession.shared.data(for: req)
    guard let html = String(data: data, encoding: .utf8) else {
      throw fail(9, L("Não foi possível abrir essa página."))
    }

    var tracks: [Track] = []
    var playlistTitle = L("Playlist {0}", badge)
    var cover = ""

    // Try og:title & og:image
    if let t = firstCapture(in: html, pattern: #"<meta[^>]+property="og:title"[^>]+content="([^"]+)""#) {
      playlistTitle = t.replacingOccurrences(of: " no Apple Music", with: "").replacingOccurrences(of: " on Apple Music", with: "")
    }
    if let img = firstCapture(in: html, pattern: #"<meta[^>]+property="og:image"[^>]+content="([^"]+)""#) {
      cover = img
    }

    // Parse application/ld+json MusicPlaylist / MusicAlbum (suporta objeto, array, @graph e itemListElement)
    let ldPattern = #"<script[^>]+type="application/ld\+json"[^>]*>(.*?)</script>"#
    if let regex = try? NSRegularExpression(pattern: ldPattern, options: [.dotMatchesLineSeparators]) {
      func extractFromObj(_ obj: [String: Any]) {
        if let graph = obj["@graph"] as? [[String: Any]] {
          for g in graph { extractFromObj(g) }
        }
        if let name = obj["name"] as? String, !name.isEmpty, obj["track"] != nil || obj["itemListElement"] != nil {
          playlistTitle = name
        }
        let rawList: [[String: Any]] = (obj["track"] as? [[String: Any]])
          ?? (obj["itemListElement"] as? [[String: Any]])
          ?? []
        for rawItem in rawList {
          let item = (rawItem["item"] as? [String: Any]) ?? rawItem
          guard let name = item["name"] as? String, !name.isEmpty else { continue }
          var artist = ""
          if let by = item["byArtist"] as? [String: Any] { artist = (by["name"] as? String) ?? "" }
          else if let byArr = item["byArtist"] as? [[String: Any]] { artist = byArr.compactMap { $0["name"] as? String }.joined(separator: ", ") }
          else if let byStr = item["byArtist"] as? String { artist = byStr }
          tracks.append(Track(title: name, artist: artist, album: playlistTitle, artworkURL: cover, sourceService: badge))
        }
      }
      let matches = regex.matches(in: html, range: NSRange(html.startIndex..., in: html))
      for m in matches {
        if let range = Range(m.range(at: 1), in: html),
           let jdata = String(html[range]).data(using: .utf8),
           let parsed = try? JSONSerialization.jsonObject(with: jdata) {
          if let obj = parsed as? [String: Any] {
            extractFromObj(obj)
          } else if let arr = parsed as? [[String: Any]] {
            for obj in arr { extractFromObj(obj) }
          }
        }
      }
    }

    // Apple Music SSR (`serialized-server-data`) frequentemente traz mais faixas do que o JSON-LD resumido.
    if let r1 = html.range(of: #"<script\b[^>]*\bid\s*=\s*["']serialized-server-data["'][^>]*>"#, options: [.regularExpression, .caseInsensitive]),
       let r2 = html.range(of: "</script>", range: r1.upperBound..<html.endIndex),
       let sdata = String(html[r1.upperBound..<r2.lowerBound]).data(using: .utf8),
       let parsed = try? JSONSerialization.jsonObject(with: sdata) {
      var ssrTracks: [Track] = []
      var seenKeys = Set<String>()
      func walkSSR(_ node: Any) {
        if let dict = node as? [String: Any] {
          if let desc = dict["contentDescriptor"] as? [String: Any], (desc["kind"] as? String) == "song",
             let t = dict["title"] as? String, !t.isEmpty {
            let artist = (dict["subtitleLinks"] as? [[String: Any]])?.compactMap { $0["title"] as? String }.joined(separator: ", ")
              ?? (dict["artistName"] as? String) ?? ""
            let dur = ((dict["duration"] as? Double) ?? 0) / 1000.0
            let key = "\(t.lowercased())|\(artist.lowercased())"
            if seenKeys.insert(key).inserted {
              ssrTracks.append(Track(title: t, artist: artist, album: playlistTitle, duration: dur, artworkURL: cover, sourceService: badge))
            }
            return
          }
          for (_, v) in dict { walkSSR(v) }
        } else if let arr = node as? [Any] {
          for x in arr { walkSSR(x) }
        }
      }
      walkSSR(parsed)
      if ssrTracks.count > tracks.count {
        tracks = ssrTracks
      }
    }

    guard !tracks.isEmpty else {
      throw fail(10, L("O {0} não deixa o Lume ler esse link automaticamente. Sem problema: exporte a playlist em CSV (o site gratuito TuneMyMusic ou Soundiiz faz isso em 1 minuto) e escolha “Arquivo”, ou cole os nomes na lista de texto.", badge))
    }
    return ImportResult(playlistName: playlistTitle, sourceBadge: badge, artworkURL: cover, tracks: tracks)
  }

  private func firstCapture(in text: String, pattern: String) -> String? {
    guard let regex = try? NSRegularExpression(pattern: pattern),
          let m = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
          let r = Range(m.range(at: 1), in: text) else { return nil }
    return String(text[r])
  }
}
