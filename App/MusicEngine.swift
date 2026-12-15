import Foundation

/// 7.0.7 — duração real (segundos) de cada faixa do YouTube, por videoId, gravada quando o stream é resolvido.
/// Guardada no aparelho (como o LoudnessStore) para valer também nas músicas baixadas, sem internet.
final class StreamDurationStore: @unchecked Sendable {
  static let shared = StreamDurationStore()
  private let lock = NSLock()
  private let key = "lume.stream.realDuration.v1"
  private var map: [String: Double]

  private init() {
    map = (UserDefaults.standard.dictionary(forKey: key) as? [String: Double]) ?? [:]
  }

  func record(seconds: Double, videoId: String) {
    guard seconds.isFinite, seconds > 5, videoId.count == 11 else { return }
    lock.lock()
    if let old = map[videoId], abs(old - seconds) < 0.01 { lock.unlock(); return }
    map[videoId] = seconds
    if map.count > 4000 { for k in map.keys.prefix(800) where k != videoId { map.removeValue(forKey: k) } }
    let snapshot = map
    lock.unlock()
    UserDefaults.standard.set(snapshot, forKey: key)
  }

  func seconds(for videoId: String?) -> Double? {
    guard let videoId, videoId.count == 11 else { return nil }
    lock.lock(); defer { lock.unlock() }
    return map[videoId]
  }
}

/// Core music discovery, search, live charts, stream resolution, autoplay radio,
/// and official Apple Music animated artwork (.m3u8) fetcher.
actor MusicEngine {
  static let shared = MusicEngine()

  static let androidUserAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
  static let iosUserAgent = "com.google.ios.youtube/21.02.3 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
  private static let webUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"

  struct ResolvedStream: Sendable {
    let url: URL
    let headers: [String: String]
    let bitrate: Int
    let expiresAt: Date
    /// true = só áudio (itag 140, AAC 128k): ~3,4x menos dados que o MP4 com vídeo.
    var audioOnly: Bool = false
    /// Alternativa já resolvida (MP4 progressivo itag 18) caso o AVPlayer recuse o áudio puro.
    var fallbackURL: URL? = nil
    /// Sonoridade da faixa (YouTube `playerConfig.audioConfig.loudnessDb`; positivo = mais alta que a referência).
    var loudnessDb: Double? = nil
  }

  private var streamCache: [String: ResolvedStream] = [:]
  private var videoIdCache: [String: String] = [:]
  private var animatedCache: [String: String] = [:] // key -> m3u8 URL or "" for none
  private var animatedLoaded = false

  private let session: URLSession = {
    let cfg = URLSessionConfiguration.default
    cfg.timeoutIntervalForRequest = 7
    cfg.timeoutIntervalForResource = 16
    cfg.urlCache = URLCache(memoryCapacity: 40 * 1024 * 1024, diskCapacity: 150 * 1024 * 1024)
    return URLSession(configuration: cfg)
  }()

  // MARK: - Persistent animated artwork cache

  private var animatedCacheURL: URL {
    let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
    return base.appendingPathComponent("lume_music_animated_art.json")
  }

  private func loadAnimatedCacheIfNeeded() {
    guard !animatedLoaded else { return }
    animatedLoaded = true
    if let data = try? Data(contentsOf: animatedCacheURL),
       let map = try? JSONDecoder().decode([String: String].self, from: data) {
      animatedCache = map
    }
  }

  private func saveAnimatedCache() {
    if let data = try? JSONEncoder().encode(animatedCache) {
      try? data.write(to: animatedCacheURL, options: .atomic)
    }
  }

  // MARK: - Live Charts & New Releases (Auto-updated daily)

  struct HomeFeed: Codable, Sendable {
    let topBrazil: [Track]
    let newAlbums: [AlbumShowcase]
    let globalHits: [Track]
  }

  private var feedCacheURL: URL {
    FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
      .appendingPathComponent("lume_music_home_feed.json")
  }

  func cachedHomeFeed() -> HomeFeed? {
    guard let data = try? Data(contentsOf: feedCacheURL),
          let saved = try? JSONDecoder().decode(HomeFeed.self, from: data),
          !saved.topBrazil.isEmpty else { return nil }
    return saved
  }

  func fetchHomeFeed() async -> HomeFeed {
    async let brSongs = fetchITunesTopSongsBR()
    async let brAlbums = fetchITunesNewAlbumsBR()
    async let dzAlbums = fetchDeezerTopAlbums()
    async let deezer = fetchDeezerTopTracks()
    let (s, a, da, d) = await (brSongs, brAlbums, dzAlbums, deezer)

    var mergedAlbums = a
    var seenKeys = Set(a.map { $0.title.lowercased() })
    for item in da where !seenKeys.contains(item.title.lowercased()) {
      seenKeys.insert(item.title.lowercased())
      mergedAlbums.append(item)
    }

    let feed = HomeFeed(
      topBrazil: s.isEmpty ? d : s,
      newAlbums: mergedAlbums,
      globalHits: d.isEmpty ? s : d
    )
    if !feed.topBrazil.isEmpty, let data = try? JSONEncoder().encode(feed) {
      try? data.write(to: feedCacheURL, options: .atomic)
    }
    return feed
  }

  private func fetchITunesTopSongsBR() async -> [Track] {
    guard let url = URL(string: "https://rss.marketingtools.apple.com/api/v2/\(RegionService.storefront)/music/most-played/25/songs.json") else { return [] }
    do {
      let (data, _) = try await session.data(from: url)
      guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
            let feed = root["feed"] as? [String: Any],
            let results = feed["results"] as? [[String: Any]] else { return [] }
      return results.compactMap { item -> Track? in
        guard let name = item["name"] as? String, let artist = item["artistName"] as? String else { return nil }
        let rawArt = (item["artworkUrl100"] as? String) ?? ""
        let art = rawArt.replacingOccurrences(of: "100x100bb", with: "1400x1400bb")
        let explicit = (item["contentAdvisoryRating"] as? String)?.lowercased().contains("expl") == true
        return Track(title: name, artist: artist, album: "", duration: 0, artworkURL: art, sourceService: "Top Brasil", isExplicit: explicit)
      }
    } catch { return [] }
  }

  private func fetchITunesNewAlbumsBR() async -> [AlbumShowcase] {
    guard let url = URL(string: "https://rss.marketingtools.apple.com/api/v2/\(RegionService.storefront)/music/most-played/15/albums.json") else { return [] }
    do {
      let (data, _) = try await session.data(from: url)
      guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
            let feed = root["feed"] as? [String: Any],
            let results = feed["results"] as? [[String: Any]] else { return [] }
      return results.compactMap { item -> AlbumShowcase? in
        guard let name = item["name"] as? String,
              let artist = item["artistName"] as? String else { return nil }
        let idStr = (item["id"] as? String) ?? (item["id"] as? Int).map(String.init) ?? Track.stableId(title: name, artist: artist)
        let rawArt = (item["artworkUrl100"] as? String) ?? ""
        let art = rawArt.replacingOccurrences(of: "100x100bb", with: "1400x1400bb")
        let release = String(((item["releaseDate"] as? String) ?? "").prefix(4))
        let genre = ((item["genres"] as? [[String: Any]])?.first?["name"] as? String) ?? "Lançamento"
        return AlbumShowcase(id: "alb_\(idStr)", title: name, artist: artist, artworkURL: art, animatedArtworkURL: nil, year: release, genre: genre, tracks: [])
      }
    } catch { return [] }
  }

  private func fetchDeezerTopAlbums() async -> [AlbumShowcase] {
    guard let url = URL(string: "https://api.deezer.com/chart/0/albums?limit=14") else { return [] }
    do {
      let (data, _) = try await session.data(from: url)
      guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
            let items = root["data"] as? [[String: Any]] else { return [] }
      return items.compactMap { it -> AlbumShowcase? in
        guard let title = it["title"] as? String,
              let artistObj = it["artist"] as? [String: Any],
              let artist = artistObj["name"] as? String else { return nil }
        let idStr = (it["id"] as? Int).map(String.init) ?? Track.stableId(title: title, artist: artist)
        let art = (it["cover_xl"] as? String) ?? (it["cover_big"] as? String) ?? ""
        return AlbumShowcase(id: "dzalb_\(idStr)", title: title, artist: artist, artworkURL: art, animatedArtworkURL: nil, year: "2026", genre: "Em Alta", tracks: [])
      }
    } catch { return [] }
  }

  func fetchAlbumTracks(albumTitle: String, artist: String, fallbackArtwork: String) async -> [Track] {
    let q = DiscNet.enc("\(albumTitle) \(artist)")
    guard let url = URL(string: "https://itunes.apple.com/search?term=\(q)&entity=album&country=\(RegionService.storefront)&limit=1") else { return [] }
    do {
      let (data, _) = try await session.data(from: url)
      guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
            let results = root["results"] as? [[String: Any]],
            let cid = results.first?["collectionId"] as? Int,
            let lookupURL = URL(string: "https://itunes.apple.com/lookup?id=\(cid)&entity=song&country=\(RegionService.storefront)") else {
        return await searchSongs(query: "\(albumTitle) \(artist)", limit: 12)
      }
      let (ldata, _) = try await session.data(from: lookupURL)
      guard let lroot = try JSONSerialization.jsonObject(with: ldata) as? [String: Any],
            let items = lroot["results"] as? [[String: Any]] else { return [] }
      let songs = items.compactMap { it -> Track? in
        guard (it["wrapperType"] as? String) == "track",
              let name = it["trackName"] as? String,
              let artName = it["artistName"] as? String else { return nil }
        let ms = (it["trackTimeMillis"] as? Double) ?? 0
        let rawArt = (it["artworkUrl100"] as? String) ?? fallbackArtwork
        let art = rawArt.replacingOccurrences(of: "100x100bb", with: "1400x1400bb")
        let alb = (it["collectionName"] as? String) ?? albumTitle
        return Track(title: name, artist: artName, album: alb, duration: ms / 1000.0, artworkURL: art, sourceService: "Álbum")
      }
      if !songs.isEmpty { return songs }
      return await searchSongs(query: "\(albumTitle) \(artist)", limit: 12)
    } catch {
      return await searchSongs(query: "\(albumTitle) \(artist)", limit: 12)
    }
  }

  private func fetchDeezerTopTracks() async -> [Track] {
    guard let url = URL(string: "https://api.deezer.com/chart/0/tracks?limit=25") else { return [] }
    do {
      let (data, _) = try await session.data(from: url)
      guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
            let items = root["data"] as? [[String: Any]] else { return [] }
      return items.compactMap { it -> Track? in
        guard let title = it["title"] as? String,
              let artistObj = it["artist"] as? [String: Any],
              let artist = artistObj["name"] as? String else { return nil }
        let albumObj = it["album"] as? [String: Any]
        let album = (albumObj?["title"] as? String) ?? ""
        let art = (albumObj?["cover_xl"] as? String) ?? (albumObj?["cover_big"] as? String) ?? ""
        let dur = (it["duration"] as? Double) ?? 0
        let exp = (it["explicit_lyrics"] as? Bool) ?? false
        return Track(title: title, artist: artist, album: album, duration: dur, artworkURL: art, sourceService: "Chart", isExplicit: exp)
      }
    } catch { return [] }
  }

  // MARK: - YouTube Music InnerTube Search & Radio

  func searchSongs(query: String, limit: Int = 20) async -> [Track] {
    let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty,
          let url = URL(string: "https://music.youtube.com/youtubei/v1/search?prettyPrint=false") else { return [] }
    let payload: [String: Any] = [
      "context": YTContext.context,
      "query": trimmed,
      "params": "EgWKAQIIAWoMEAMQBBAJEAoQBRAV" // Songs filter
    ]
    var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
    req.httpMethod = "POST"
    req.setValue("application/json", forHTTPHeaderField: "Content-Type")
    req.setValue(Self.webUserAgent, forHTTPHeaderField: "User-Agent")
    req.setValue("https://music.youtube.com", forHTTPHeaderField: "Origin")
    req.httpBody = try? JSONSerialization.data(withJSONObject: payload)

    do {
      let (data, _) = try await session.data(for: req)
      guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
      let parsed = Self.extractResponsiveListTracks(from: json, source: "YouTube Music")
      if !parsed.isEmpty { return Array(parsed.prefix(limit)) }
    } catch {}
    // Fallback without strict songs filter
    return await searchSongsBroad(query: trimmed, limit: limit)
  }

  private func searchSongsBroad(query: String, limit: Int) async -> [Track] {
    guard let url = URL(string: "https://music.youtube.com/youtubei/v1/search?prettyPrint=false") else { return [] }
    let payload: [String: Any] = [
      "context": YTContext.parsingContext,
      "query": query
    ]
    var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
    req.httpMethod = "POST"
    req.setValue("application/json", forHTTPHeaderField: "Content-Type")
    req.setValue(Self.webUserAgent, forHTTPHeaderField: "User-Agent")
    req.setValue("https://music.youtube.com", forHTTPHeaderField: "Origin")
    req.httpBody = try? JSONSerialization.data(withJSONObject: payload)
    do {
      let (data, _) = try await session.data(for: req)
      guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
      return Array(Self.extractResponsiveListTracks(from: json, source: "YouTube Music").prefix(limit))
    } catch { return [] }
  }

  func fetchRadioQueue(for videoId: String, limit: Int = 20) async -> [Track] {
    guard let url = URL(string: "https://music.youtube.com/youtubei/v1/next?prettyPrint=false") else { return [] }
    let payload: [String: Any] = [
      "videoId": videoId,
      "playlistId": "RDAMVM\(videoId)",
      "isAudioOnly": true,
      "context": YTContext.context
    ]
    var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
    req.httpMethod = "POST"
    req.setValue("application/json", forHTTPHeaderField: "Content-Type")
    req.setValue(Self.webUserAgent, forHTTPHeaderField: "User-Agent")
    req.setValue("https://music.youtube.com", forHTTPHeaderField: "Origin")
    req.httpBody = try? JSONSerialization.data(withJSONObject: payload)
    do {
      let (data, _) = try await session.data(for: req)
      guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
      let tracks = Self.extractPanelVideoTracks(from: json).filter { $0.videoId != videoId }
      return Array(tracks.prefix(limit))
    } catch { return [] }
  }

  func fetchYTMPlaylist(listId: String, progress: ImportProgressHandler? = nil) async -> (name: String, tracks: [Track]) {
    let browseId = listId.hasPrefix("VL") ? listId : "VL\(listId)"
    guard let url = URL(string: "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false") else { return ("Playlist", []) }
    func postBrowse(_ payload: [String: Any]) async -> [String: Any]? {
      var req = URLRequest(url: url)
      req.httpMethod = "POST"
      req.setValue("application/json", forHTTPHeaderField: "Content-Type")
      req.setValue(Self.webUserAgent, forHTTPHeaderField: "User-Agent")
      req.setValue("https://music.youtube.com", forHTTPHeaderField: "Origin")
      req.timeoutInterval = 18
      req.httpBody = try? JSONSerialization.data(withJSONObject: payload)
      guard let (data, _) = try? await session.data(for: req),
            let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
      return json
    }

    guard let firstJson = await postBrowse(["browseId": browseId, "context": YTContext.context]) else {
      return ("YouTube Music", [])
    }
    let title = Self.extractFirstTitle(from: firstJson) ?? L("Playlist Importada")
    var tracks: [Track] = []
    var seenVideoIds = Set<String>()
    func appendUnique(_ list: [Track]) -> Int {
      var added = 0
      for t in list {
        let key = t.videoId ?? t.id
        if seenVideoIds.insert(key).inserted {
          tracks.append(t)
          added += 1
        }
      }
      return added
    }

    _ = appendUnique(Self.extractResponsiveListTracks(from: firstJson, source: "YouTube Music"))
    progress?(ImportProgress(phase: title, done: tracks.count, total: 0))

    var nextToken = Self.extractPlaylistContinuation(from: firstJson)
    var seenTokens = Set<String>()
    var page = 1
    while let token = nextToken, !token.isEmpty, seenTokens.insert(token).inserted, page < 200, !Task.isCancelled {
      var nextJson = await postBrowse(["continuation": token, "context": YTContext.context])
      if nextJson == nil && !Task.isCancelled {
        try? await Task.sleep(for: .milliseconds(350))
        nextJson = await postBrowse(["continuation": token, "context": YTContext.context])
      }
      guard let contJson = nextJson else { break }
      let added = appendUnique(Self.extractResponsiveListTracks(from: contJson, source: "YouTube Music"))
      progress?(ImportProgress(phase: title, done: tracks.count, total: 0))
      nextToken = Self.extractPlaylistContinuation(from: contJson)
      page += 1
      if added == 0 && nextToken == nil { break }
    }
    return (title, tracks)
  }

  /// Extrai o próximo token de paginação APENAS dos containers da playlist (nunca de shelves de recomendação).
  static func extractPlaylistContinuation(from obj: Any) -> String? {
    let allowedKeys: Set<String> = [
      "musicPlaylistShelfRenderer", "musicPlaylistShelfContinuation",
      "appendContinuationItemsAction", "continuationItems", "continuationContents",
      "onResponseReceivedActions", "twoColumnBrowseResultsRenderer",
      "singleColumnBrowseResultsRenderer", "secondaryContents",
      "tabs", "tabRenderer", "content", "sectionListRenderer",
      "contents", "continuations"
    ]
    func walk(_ node: Any) -> String? {
      if let dict = node as? [String: Any] {
        if let cir = dict["continuationItemRenderer"] as? [String: Any],
           let ep = cir["continuationEndpoint"] as? [String: Any],
           let cmd = ep["continuationCommand"] as? [String: Any],
           let tok = cmd["token"] as? String, !tok.isEmpty {
          return tok
        }
        if let ncd = dict["nextContinuationData"] as? [String: Any],
           let tok = ncd["continuation"] as? String, !tok.isEmpty {
          return tok
        }
        for (k, v) in dict where allowedKeys.contains(k) {
          if let found = walk(v) { return found }
        }
      } else if let arr = node as? [Any] {
        for item in arr {
          if let found = walk(item) { return found }
        }
      }
      return nil
    }
    return walk(obj)
  }

  // MARK: - VideoId + Direct Playable Audio Stream Resolver (IOS Client)

  func resolveVideoId(for track: Track) async -> String? {
    guard !track.deviceAudio else { return nil }
    if let vid = track.videoId, vid.count == 11 { return vid }
    if let cached = videoIdCache[track.id] { return cached }
    let hits = await searchSongs(query: track.searchQuery, limit: 12)
    guard !Task.isCancelled else { return nil }
    var match = Self.matchingVideoId(for: track, in: hits)
    if match == nil {
      // As participações podem dominar a consulta de um título curto.
      let concise = (DiscText.searchTitle(track.title) + " " + LibraryStore.mainArtist(track.artist)).trimmingCharacters(in: .whitespaces)
      if !concise.isEmpty && concise != track.searchQuery {
        let retry = await searchSongs(query: concise, limit: 12)
        match = Self.matchingVideoId(for: track, in: retry)
      }
    }
    // Importações de texto livre podem conter apenas uma consulta, sem metadados.
    if match == nil && (track.artist.isEmpty || ["Lista", "Arquivo"].contains(track.sourceService)) {
      match = hits.first?.videoId
    }
    guard !Task.isCancelled, let vid = match else { return nil }
    videoIdCache[track.id] = vid
    return vid
  }

  /// O primeiro resultado pode ser o maior sucesso do artista em todas as consultas.
  /// Preserve números no título (ex.: Resenha 011 e Resenha 062).
  static func matchingVideoId(for track: Track, in hits: [Track]) -> String? {
    let title = DiscText.versionless(track.title)
    var best: (id: String, score: Int)?
    for hit in hits {
      guard let id = hit.videoId, id.count == 11 else { continue }
      let exact = track.title.caseInsensitiveCompare(hit.title) == .orderedSame
      guard exact || (!title.isEmpty && title == DiscText.versionless(hit.title)) else { continue }
      let sameArtist = DiscText.artistMatches(track.artist, hit.artist)
      let sameLength = track.duration > 0 && hit.duration > 0 && abs(track.duration - hit.duration) <= 4
      guard sameArtist || track.artist.isEmpty || sameLength else { continue }
      let score = (sameArtist ? 4 : 0) + (sameLength ? 2 : 0) + (exact ? 1 : 0)
      if score > (best?.score ?? -1) { best = (id, score) }
    }
    return best?.id
  }

  func invalidateStream(videoId: String) {
    streamCache.removeValue(forKey: videoId)
  }

  struct StreamClientProfile: Codable, Sendable, Equatable {
    let id: String
    let clientName: String
    let clientVersion: String
    let userAgent: String
    var deviceMake: String? = nil
    var deviceModel: String? = nil
    var osName: String? = nil
    var osVersion: String? = nil
    var androidSdkVersion: Int? = nil

    func clientPayload() -> [String: Any] {
      var dict: [String: Any] = [
        "clientName": clientName,
        "clientVersion": clientVersion,
        "hl": RegionService.hl,
        "gl": RegionService.gl,
      ]
      if let deviceMake, !deviceMake.isEmpty { dict["deviceMake"] = deviceMake }
      if let deviceModel, !deviceModel.isEmpty { dict["deviceModel"] = deviceModel }
      if let osName, !osName.isEmpty { dict["osName"] = osName }
      if let osVersion, !osVersion.isEmpty { dict["osVersion"] = osVersion }
      if let androidSdkVersion { dict["androidSdkVersion"] = androidSdkVersion }
      return dict
    }
  }

  private struct RemoteStreamConfig: Codable {
    let schema: Int?
    let ttlMinutes: Int?
    let clients: [StreamClientProfile]
  }

  private static let defaultStreamClients: [StreamClientProfile] = [
    StreamClientProfile(
      id: "ios_producer", clientName: "IOS_PRODUCER", clientVersion: "0.147.945",
      userAgent: "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
      deviceMake: "Apple", deviceModel: "iPhone16,2", osName: "iPhone", osVersion: "18.3.2.22D82"
    ),
    StreamClientProfile(
      id: "android_20_08",
      clientName: "ANDROID",
      clientVersion: "20.08.41",
      userAgent: "com.google.android.youtube/20.08.41 (Linux; U; Android 13; en_US) gzip",
      osName: "Android",
      osVersion: "13",
      androidSdkVersion: 33
    ),
    StreamClientProfile(
      id: "android_20_05",
      clientName: "ANDROID",
      clientVersion: "20.05.46",
      userAgent: "com.google.android.youtube/20.05.46 (Linux; U; Android 14; en_US) gzip",
      osName: "Android",
      osVersion: "14",
      androidSdkVersion: 34
    ),
    StreamClientProfile(
      id: "android_v2",
      clientName: "ANDROID",
      clientVersion: "20.10.38",
      userAgent: androidUserAgent,
      osName: "Android",
      osVersion: "14",
      androidSdkVersion: 34
    ),
    StreamClientProfile(
      id: "android_20_03",
      clientName: "ANDROID",
      clientVersion: "20.03.35",
      userAgent: "com.google.android.youtube/20.03.35 (Linux; U; Android 14; en_US) gzip",
      osName: "Android",
      osVersion: "14",
      androidSdkVersion: 34
    ),
    StreamClientProfile(
      id: "android",
      clientName: "ANDROID",
      clientVersion: "21.26.364",
      userAgent: "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
      osName: "Android",
      osVersion: "11",
      androidSdkVersion: 30
    ),
    StreamClientProfile(
      id: "ios",
      clientName: "IOS",
      clientVersion: "21.02.3",
      userAgent: iosUserAgent,
      deviceMake: "Apple",
      deviceModel: "iPhone16,2",
      osName: "iPhone",
      osVersion: "18.3.2.22D82"
    ),
  ]

  private static let streamConfigURLs = [
    "https://raw.githubusercontent.com/Drill23/lume-music/main/docs/stream-config.json",
    "https://lume-music-enq.pages.dev/stream-config.json",
    "https://drill23.github.io/lume-music/stream-config.json",
  ]

  private var streamClients: [StreamClientProfile] = defaultStreamClients
  private var streamConfigLoaded = false
  private var streamConfigFetchedAt: Date = .distantPast
  private var streamConfigTTL: TimeInterval = 6 * 3600
  private var lastForceRefreshAt: Date = .distantPast
  private var preferredClientId: String?
  private var streamClientByVideoId: [String: String] = [:]
  private var demotedUntil: [String: Date] = [:]

  private var streamConfigCacheURL: URL {
    FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
      .appendingPathComponent("lume_stream_config_v2.json")
  }

  private func ensureStreamConfigLoaded() {
    guard !streamConfigLoaded else { return }
    streamConfigLoaded = true
    let prefs = UserDefaults.standard
    let key = "lume.stream.configBuild"
    if prefs.string(forKey: key) != AccessConfig.buildNumber {
      prefs.removeObject(forKey: "lume.stream.winner.v3")
      try? FileManager.default.removeItem(at: streamConfigCacheURL)
      if !FileManager.default.fileExists(atPath: streamConfigCacheURL.path) {
        prefs.set(AccessConfig.buildNumber, forKey: key)
      }
      return
    }
    preferredClientId = prefs.string(forKey: "lume.stream.winner.v3")
    if let data = try? Data(contentsOf: streamConfigCacheURL),
       let cfg = try? JSONDecoder().decode(RemoteStreamConfig.self, from: data),
       !cfg.clients.isEmpty {
      streamClients = cfg.clients
      if let ttl = cfg.ttlMinutes, ttl >= 30 { streamConfigTTL = TimeInterval(ttl * 60) }
      if let mod = (try? FileManager.default.attributesOfItem(atPath: streamConfigCacheURL.path)[.modificationDate]) as? Date {
        streamConfigFetchedAt = mod
      }
    }
  }

  private func refreshRemoteStreamConfig(force: Bool) async -> Bool {
    ensureStreamConfigLoaded()
    let now = Date()
    if force {
      if now.timeIntervalSince(lastForceRefreshAt) < 120 { return false }
      lastForceRefreshAt = now
    } else if now.timeIntervalSince(streamConfigFetchedAt) < streamConfigTTL {
      return false
    }
    for raw in Self.streamConfigURLs {
      guard let url = URL(string: raw) else { continue }
      var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 6)
      req.setValue("LumeMusic/6.1 (iOS)", forHTTPHeaderField: "User-Agent")
      if let (data, resp) = try? await session.data(for: req),
         let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
         let cfg = try? JSONDecoder().decode(RemoteStreamConfig.self, from: data),
         !cfg.clients.isEmpty {
        let changed = cfg.clients != streamClients
        streamClients = cfg.clients
        streamConfigFetchedAt = Date()
        if let ttl = cfg.ttlMinutes, ttl >= 30 { streamConfigTTL = TimeInterval(ttl * 60) }
        try? data.write(to: streamConfigCacheURL, options: .atomic)
        return changed || force
      }
    }
    return false
  }

  private static func isKnownBrokenClient(_ p: StreamClientProfile) -> Bool {
    if p.clientName == "ANDROID_MUSIC" && p.clientVersion == "8.10.52" { return true }
    if p.clientName == "IOS" && p.clientVersion == "21.26.4" { return true }
    if p.clientName == "ANDROID_VR" && (p.clientVersion == "1.65.10" || p.clientVersion == "1.61.48") { return true }
    return false
  }

  private func orderedClients() -> [StreamClientProfile] {
    ensureStreamConfigLoaded()
    // Sempre mescla os clientes embutidos saudáveis com os do config remoto (sem perfis sabidamente quebrados),
    // garantindo fallback mesmo se o config remoto estiver desatualizado.
    var seen = Set<String>()
    var base: [StreamClientProfile] = []
    for p in (Array(Self.defaultStreamClients.prefix(1)) + streamClients + Self.defaultStreamClients) {
      if Self.isKnownBrokenClient(p) { continue }
      let key = "\(p.clientName)|\(p.clientVersion)"
      if seen.insert(key).inserted { base.append(p) }
    }
    if base.isEmpty { base = Self.defaultStreamClients }
    let now = Date()
    let active = base.filter { (demotedUntil[$0.id] ?? .distantPast) <= now }
    let demoted = base.filter { (demotedUntil[$0.id] ?? .distantPast) > now }
    var list = active + demoted
    if let winner = preferredClientId, (demotedUntil[winner] ?? .distantPast) <= now,
       let idx = list.firstIndex(where: { $0.id == winner }), idx > 0 {
      let best = list.remove(at: idx)
      list.insert(best, at: 0)
    }
    return list
  }

  private func recordWinnerClient(_ id: String) {
    demotedUntil.removeValue(forKey: id)
    guard preferredClientId != id else { return }
    preferredClientId = id
    UserDefaults.standard.set(id, forKey: "lume.stream.winner.v3")
  }

  /// Chamado quando o AVPlayer falha ao abrir/tocar o stream (ex.: HTTP 403): rebaixa esse cliente por 2 min.
  func reportStreamFailed(videoId: String) {
    streamCache.removeValue(forKey: videoId)
    if let cid = streamClientByVideoId.removeValue(forKey: videoId) {
      demotedUntil[cid] = Date().addingTimeInterval(2 * 60)
      if preferredClientId == cid {
        preferredClientId = nil
        UserDefaults.standard.removeObject(forKey: "lume.stream.winner.v3")
      }
    }
  }

  func resolveStream(videoId: String) async -> ResolvedStream? {
    if let cached = streamCache[videoId], cached.expiresAt > Date().addingTimeInterval(60) {
      return cached
    }
    ensureStreamConfigLoaded()
    // Atualização silenciosa em segundo plano se o config remoto passou de 6h
    if Date().timeIntervalSince(streamConfigFetchedAt) >= streamConfigTTL {
      Task { _ = await self.refreshRemoteStreamConfig(force: false) }
    }

    // Two concurrent attempts at most. A stalled server must not block every other source.
    let profiles = orderedClients()
    typealias Match = (String, ResolvedStream)
    let match = await withTaskGroup(of: Match?.self, returning: Match?.self) { group in
      let clock = ContinuousClock()
      let deadline = clock.now.advanced(by: .seconds(10))
      group.addTask { try? await clock.sleep(until: deadline); return nil }
      var next = 0, pending = 0
      while !Task.isCancelled && clock.now < deadline {
        while next < profiles.count && pending < 2 {
          let profile = profiles[next]
          let delayBackup = next == 1 && pending == 1
          next += 1
          pending += 1
          group.addTask {
            if delayBackup { try? await Task.sleep(for: .milliseconds(800)) }
            guard !Task.isCancelled, let stream = await self.requestPlayerStream(
              videoId: videoId, client: profile.clientPayload(), userAgent: profile.userAgent
            ) else { return nil }
            return (profile.id, stream)
          }
        }
        guard pending > 0, let result = await group.next() else { break }
        if let result { group.cancelAll(); return result }
        pending -= 1
      }
      group.cancelAll()
      return nil
    }
    guard !Task.isCancelled else { return nil }
    guard let (id, stream) = match else {
      Task { _ = await self.refreshRemoteStreamConfig(force: true) }
      return nil
    }
    streamClientByVideoId[videoId] = id
    recordWinnerClient(id)
    streamCache[videoId] = stream
    return stream
  }

  private func requestPlayerStream(videoId: String, client: [String: Any], userAgent: String) async -> ResolvedStream? {
    guard let url = URL(string: "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false") else { return nil }
    let payload: [String: Any] = [
      "videoId": videoId,
      "context": ["client": client],
      "contentCheckOk": true,
      "racyCheckOk": true
    ]
    var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
    req.httpMethod = "POST"
    req.setValue("application/json", forHTTPHeaderField: "Content-Type")
    req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
    req.httpBody = try? JSONSerialization.data(withJSONObject: payload)

    do {
      let (data, _) = try await session.data(for: req)
      guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
            let sd = json["streamingData"] as? [String: Any] else { return nil }
      if let returned = (json["videoDetails"] as? [String: Any])?["videoId"] as? String, returned != videoId {
        return nil
      }
      let audioConfig = (json["playerConfig"] as? [String: Any])?["audioConfig"] as? [String: Any]
      let loudness = (audioConfig?["loudnessDb"] as? NSNumber)?.doubleValue
        ?? (audioConfig?["perceptualLoudnessDb"] as? NSNumber)?.doubleValue
      LoudnessStore.shared.record(db: loudness, key: videoId)

      // 7.0.7: duração REAL da faixa segundo o YouTube. O áudio puro (itag 140) vem em MP4 fragmentado e o AVPlayer
      // lê esse arquivo com a duração em DOBRO (a música acaba e o player fica o mesmo tempo em silêncio).
      // O AudioPlayer usa este valor para encerrar a faixa na hora certa.
      let lengthSec = Double(((json["videoDetails"] as? [String: Any])?["lengthSeconds"] as? String) ?? "") ?? 0
      func approxSeconds(_ f: [String: Any]?) -> Double {
        guard let f, let ms = Double((f["approxDurationMs"] as? String) ?? "") else { return 0 }
        return ms / 1000
      }

      // 0. Áudio puro AAC (itag 140; reserva 139 HE-AAC) — arquivo m4a progressivo: o tap de FFT funciona.
      let combined = (sd["formats"] as? [[String: Any]]) ?? []
      let adaptive = (sd["adaptiveFormats"] as? [[String: Any]]) ?? []
      let preferredProgressive = combined.first(where: { ($0["itag"] as? Int) == 18 && ($0["url"] as? String) != nil })
        ?? combined.first(where: { (($0["mimeType"] as? String) ?? "").contains("mp4") && ($0["url"] as? String) != nil })
      let progressiveURL = (preferredProgressive?["url"] as? String).flatMap(URL.init(string:))
      // 27/11/2026: testado com curl — sem PO token o itag 140 responde 403 depois de ~1 MB (a música pararia
      // por volta de 1 min). Só usamos áudio puro se não houver MP4 progressivo (que toca a faixa inteira).
      let audioFmt: [String: Any]? = progressiveURL != nil ? nil : (adaptive.first(where: { ($0["itag"] as? Int) == 140 && ($0["url"] as? String) != nil })
        ?? adaptive.first(where: {
          let mime = ($0["mimeType"] as? String) ?? ""
          return mime.hasPrefix("audio/mp4") && mime.contains("mp4a.40.2") && ($0["url"] as? String) != nil
        }))
      if let fmt = audioFmt, let urlStr = fmt["url"] as? String, let streamURL = URL(string: urlStr) {
        // Áudio adaptativo (itag 140) sem PO token pode retornar 403 após ~1 MB: exige confirmação positiva.
        if await probeStream(url: streamURL, userAgent: userAgent) == .accessible {
          let br = max(96000, (fmt["bitrate"] as? Int) ?? 128000)
          StreamDurationStore.shared.record(seconds: approxSeconds(fmt) > 1 ? approxSeconds(fmt) : lengthSec + 0.5, videoId: videoId)
          return ResolvedStream(url: streamURL, headers: ["User-Agent": userAgent], bitrate: br, expiresAt: Date().addingTimeInterval(40 * 60),
                                audioOnly: true, fallbackURL: progressiveURL, loudnessDb: loudness)
        }
      }

      // 1. Progressive formats (itag 18 MP4/AAC-LC) — toca a faixa inteira no AVPlayer sem PO-token.
      // Só reutiliza uma URL após confirmação do conteúdo.
      if let fmt = preferredProgressive, let streamURL = progressiveURL,
         await probeStream(url: streamURL, userAgent: userAgent) == .accessible {
        let br = max(96000, (fmt["bitrate"] as? Int) ?? 128000)
        StreamDurationStore.shared.record(seconds: approxSeconds(fmt) > 1 ? approxSeconds(fmt) : lengthSec + 0.5, videoId: videoId)
        return ResolvedStream(url: streamURL, headers: ["User-Agent": userAgent], bitrate: br, expiresAt: Date().addingTimeInterval(40 * 60), loudnessDb: loudness)
      }

      // 2. HLS manifest if provided
      if let hls = sd["hlsManifestUrl"] as? String, let hlsURL = URL(string: hls),
         await probeStream(url: hlsURL, userAgent: userAgent, range: "bytes=0-1023") == .accessible {
        return ResolvedStream(url: hlsURL, headers: ["User-Agent": userAgent], bitrate: 128000, expiresAt: Date().addingTimeInterval(25 * 60), loudnessDb: loudness)
      }
    } catch {}
    return nil
  }

  private enum StreamProbeResult { case accessible, blocked, networkError }

  private func probeStream(url: URL, userAgent: String, range: String = "bytes=1100000-1101023") async -> StreamProbeResult {
    guard !Task.isCancelled else { return .blocked }
    var req = URLRequest(url: url, timeoutInterval: 4)
    req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
    // Testa além de 1 MB: sem PO token, o itag 140 libera o byte 0 mas devolve 403 após ~1 MB.
    // 416 significa faixa curta (< 1 MB) acessível; 403/401/404/410 significa bloqueado.
    req.setValue(range, forHTTPHeaderField: "Range")
    do {
      let (bytes, resp) = try await session.bytes(for: req)
      if let http = resp as? HTTPURLResponse {
        if http.statusCode == 416 { return .accessible }
        if http.statusCode == 200 || http.statusCode == 206 {
          if let mime = http.mimeType, mime == "text/html" || mime.contains("json") { return .blocked }
          var cursor = bytes.makeAsyncIterator()
          return try await cursor.next() == nil ? .blocked : .accessible
        }
        if http.statusCode == 401 || http.statusCode == 403 || http.statusCode == 404 || http.statusCode == 410 { return .blocked }
      }
    } catch {}
    return .networkError
  }

  // MARK: - Official Apple Music Animated Artwork (.m3u8)

  func fetchAnimatedArtwork(title: String, artist: String, album: String) async -> String? {
    loadAnimatedCacheIfNeeded()
    let key = Track.stableId(title: album.isEmpty ? title : album, artist: artist)
    if let hit = animatedCache[key] {
      return hit.isEmpty ? nil : hit
    }
    let term = DiscNet.enc(album.isEmpty ? "\(title) \(artist)" : "\(album) \(artist)")
    guard let searchURL = URL(string: "https://itunes.apple.com/search?term=\(term)&entity=album&country=\(RegionService.storefront)&limit=1") else { return nil }
    do {
      let (sdata, _) = try await session.data(from: searchURL)
      guard let sroot = try JSONSerialization.jsonObject(with: sdata) as? [String: Any],
            let results = sroot["results"] as? [[String: Any]],
            let pageStr = results.first?["collectionViewUrl"] as? String,
            let pageURL = URL(string: pageStr) else {
        animatedCache[key] = ""
        saveAnimatedCache()
        return nil
      }
      var req = URLRequest(url: pageURL)
      req.setValue(Self.webUserAgent, forHTTPHeaderField: "User-Agent")
      let (pdata, _) = try await session.data(for: req)
      guard let html = String(data: pdata, encoding: .utf8) else { return nil }
      let pattern = #"https://mvod\.itunes\.apple\.com/[^"'\\<>]+\.m3u8"#
      if let regex = try? NSRegularExpression(pattern: pattern) {
        let range = NSRange(html.startIndex..., in: html)
        let matches = regex.matches(in: html, range: range).compactMap { m -> String? in
          Range(m.range, in: html).map { String(html[$0]) }
        }
        // Prefer standard looping artwork stream
        if let best = matches.first(where: { $0.contains("default.m3u8") }) ?? matches.first {
          animatedCache[key] = best
          saveAnimatedCache()
          return best
        }
      }
      animatedCache[key] = ""
      saveAnimatedCache()
    } catch {}
    return nil
  }

  // MARK: - InnerTube JSON Parsers (Pure, resilient traversal)

  private static func extractResponsiveListTracks(from obj: Any, source: String) -> [Track] {
    var out: [Track] = []
    var seen = Set<String>()
    func walk(_ node: Any) {
      if let dict = node as? [String: Any] {
        if let r = dict["musicResponsiveListItemRenderer"] as? [String: Any],
           let tr = parseResponsiveItem(r, source: source),
           let vid = tr.videoId, !seen.contains(vid) {
          seen.insert(vid)
          out.append(tr)
          return
        }
        for (_, v) in dict { walk(v) }
      } else if let arr = node as? [Any] {
        for item in arr { walk(item) }
      }
    }
    walk(obj)
    return out
  }

  private static func parseResponsiveItem(_ r: [String: Any], source: String) -> Track? {
    // Video ID from playlistItemData or overlay playNavigationEndpoint
    var vid = (r["playlistItemData"] as? [String: Any])?["videoId"] as? String
    if vid == nil {
      vid = findStringKey("videoId", in: r)
    }
    guard let videoId = vid, videoId.count == 11 else { return nil }

    let cols = (r["flexColumns"] as? [[String: Any]]) ?? []
    let title = textOfColumn(cols.first)
    guard !title.isEmpty else { return nil }

    let subRuns = runsOfColumn(cols.count > 1 ? cols[1] : nil)
    let joined = subRuns.joined()
    let parts = joined.contains("•") || joined.contains("·") ? joined.components(separatedBy: CharacterSet(charactersIn: "•·")) : subRuns
    let cleanParts = parts.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
      .filter { $0.contains(where: { $0.isLetter || $0.isNumber }) && !["música","song","vídeo","video"].contains($0.lowercased()) }

    var artist = ""
    var album = ""
    var duration: Double = 0
    for part in cleanParts {
      if let d = parseClock(part) {
        duration = d
      } else if part.lowercased().contains("reproduç") || part.lowercased().contains("plays") || part.lowercased().contains("visualizaç") {
        continue
      } else if artist.isEmpty {
        artist = part
      } else if album.isEmpty {
        album = part
      }
    }
    if duration == 0, let fixedCols = r["fixedColumns"] as? [[String: Any]] {
      for fc in fixedCols {
        if let d = parseClock(textOfColumn(fc)) { duration = d; break }
      }
    }

    var thumb = bestThumbnail(in: r)
    if thumb.contains("googleusercontent.com") {
      thumb = upscaleGoogleThumb(thumb)
    }
    if thumb.isEmpty {
      thumb = "https://i.ytimg.com/vi/\(videoId)/maxresdefault.jpg"
    }

    return Track(
      id: videoId,
      videoId: videoId,
      title: title,
      artist: artist.isEmpty ? "Artista" : artist,
      album: album,
      duration: duration,
      artworkURL: thumb,
      sourceService: source
    )
  }

  private static func extractPanelVideoTracks(from obj: Any) -> [Track] {
    var out: [Track] = []
    var seen = Set<String>()
    func walk(_ node: Any) {
      if let dict = node as? [String: Any] {
        if let p = dict["playlistPanelVideoRenderer"] as? [String: Any],
           let vid = p["videoId"] as? String, vid.count == 11, !seen.contains(vid) {
          seen.insert(vid)
          let title = runsText(p["title"])
          let byRuns = runsArray(p["longBylineText"] ?? p["shortBylineText"])
            .filter { $0 != "•" && $0 != "·" && !$0.trimmingCharacters(in: .whitespaces).isEmpty }
          let artist = byRuns.first ?? "Artista"
          let album = byRuns.count > 1 ? byRuns[1] : ""
          let dur = parseClock(runsText(p["lengthText"])) ?? 0
          var thumb = bestThumbnail(in: p)
          if thumb.contains("googleusercontent.com") { thumb = upscaleGoogleThumb(thumb) }
          if !title.isEmpty {
            out.append(Track(id: vid, videoId: vid, title: title, artist: artist, album: album, duration: dur, artworkURL: thumb, sourceService: "Rádio"))
          }
          return
        }
        for (_, v) in dict { walk(v) }
      } else if let arr = node as? [Any] {
        for item in arr { walk(item) }
      }
    }
    walk(obj)
    return out
  }

  private static func extractFirstTitle(from obj: Any) -> String? {
    if let dict = obj as? [String: Any] {
      if let hdr = dict["musicEditablePlaylistDetailHeaderRenderer"] ?? dict["musicDetailHeaderRenderer"] ?? dict["musicResponsiveHeaderRenderer"] {
        if let hdict = hdr as? [String: Any] {
          let t = runsText(hdict["title"])
          if !t.isEmpty { return t }
        }
      }
      for (_, v) in dict { if let found = extractFirstTitle(from: v) { return found } }
    } else if let arr = obj as? [Any] {
      for item in arr { if let found = extractFirstTitle(from: item) { return found } }
    }
    return nil
  }

  private static func textOfColumn(_ col: [String: Any]?) -> String {
    guard let col else { return "" }
    let inner = (col["musicResponsiveListItemFlexColumnRenderer"] ?? col["musicResponsiveListItemFixedColumnRenderer"]) as? [String: Any]
    return runsText(inner?["text"])
  }

  private static func runsOfColumn(_ col: [String: Any]?) -> [String] {
    guard let col else { return [] }
    let inner = col["musicResponsiveListItemFlexColumnRenderer"] as? [String: Any]
    return runsArray(inner?["text"])
  }

  private static func runsText(_ any: Any?) -> String {
    runsArray(any).joined()
  }

  private static func runsArray(_ any: Any?) -> [String] {
    guard let d = any as? [String: Any] else { return [] }
    if let runs = d["runs"] as? [[String: Any]] {
      return runs.compactMap { $0["text"] as? String }
    }
    if let simple = d["simpleText"] as? String { return [simple] }
    return []
  }

  private static func findStringKey(_ key: String, in obj: Any) -> String? {
    if let dict = obj as? [String: Any] {
      if let v = dict[key] as? String, !v.isEmpty { return v }
      for (_, v) in dict { if let f = findStringKey(key, in: v) { return f } }
    } else if let arr = obj as? [Any] {
      for item in arr { if let f = findStringKey(key, in: item) { return f } }
    }
    return nil
  }

  private static func bestThumbnail(in obj: Any) -> String {
    var bestURL = ""
    var bestW = -1
    func walk(_ node: Any) {
      if let dict = node as? [String: Any] {
        if let thumbs = dict["thumbnails"] as? [[String: Any]] {
          for t in thumbs {
            if let u = t["url"] as? String {
              let w = (t["width"] as? Int) ?? 0
              if w >= bestW { bestW = w; bestURL = u }
            }
          }
        }
        for (_, v) in dict { walk(v) }
      } else if let arr = node as? [Any] {
        for item in arr { walk(item) }
      }
    }
    walk(obj)
    return bestURL
  }

  private static func upscaleGoogleThumb(_ url: String) -> String {
    if let range = url.range(of: #"=w\d+-h\d+[^&]*"#, options: .regularExpression) {
      return url.replacingCharacters(in: range, with: "=w1200-h1200-l95-rj")
    }
    if let range = url.range(of: #"=s\d+[^&]*"#, options: .regularExpression) {
      return url.replacingCharacters(in: range, with: "=s1200")
    }
    return url
  }

  static func parseClock(_ s: String) -> Double? {
    let clean = s.trimmingCharacters(in: .whitespacesAndNewlines)
    let parts = clean.split(separator: ":").compactMap { Int($0) }
    if parts.count == 2 { return Double(parts[0] * 60 + parts[1]) }
    if parts.count == 3 { return Double(parts[0] * 3600 + parts[1] * 60 + parts[2]) }
    return nil
  }
}
