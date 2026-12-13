import Foundation

// MARK: - Modelos

struct ArtistInfo: Identifiable, Codable, Hashable {
  var id: String          // ex. "dz_27"
  var name: String
  var pictureURL: String
  var deezerId: Int?
  var fans: Int?
  var rank: Int?
}

// Only reviewed provider IDs are joined. Keep remote track, release and artwork IDs intact.
enum ArtistAliases {
  static let groups = [[301436251, 274150501]]
  static func members(_ id: Int) -> [Int] { groups.first { $0.contains(id) } ?? [id] }
  static func key(_ name: String) -> String {
    let n = name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    return n == "後藤真希" ? "maki goto" : n
  }
  static func unique(_ items: [ArtistInfo]) -> [ArtistInfo] {
    var seen = Set<Int>()
    return items.filter { a in
      guard let id = a.deezerId else { return true }
      return seen.insert(members(id)[0]).inserted
    }
  }
}

struct ArtistDetail: Codable, Hashable {
  var artist: ArtistInfo
  var topTracks: [Track]
  var albums: [AlbumShowcase]      // mais recente primeiro
  var related: [ArtistInfo]
}

struct DiscoverFeed: Codable {
  var updatedAt: Date
  var newReleases: [AlbumShowcase]     // lançamentos mundiais recentes (mais novo primeiro)
  // 5.4.0: os campos "Brazil/Brasil" mantêm o nome (compatibilidade do cache) mas guardam o conteúdo do PAÍS DA PESSOA.
  var brazilReleases: [AlbumShowcase]  // lançamentos/álbuns recentes do país (localReleases)
  var topBrazil: [Track]               // mais tocadas no país (topLocal)
  var topGlobal: [Track]               // mais tocadas no mundo
  var topArtists: [ArtistInfo]         // cantores mais ouvidos no país
  var trending: [Track]                // em alta (YouTube Music do país)
  var topAlbumsBrazil: [AlbumShowcase]? = nil
  var topAlbumsGlobal: [AlbumShowcase]? = nil
  var globalTopArtists: [ArtistInfo]? = nil
  /// Playlist "Top <país>" (Deezer Charts), quando existe: música realmente do país, ao contrário da parada da Apple que traz muitos hits gringos.
  var brazilianHits: [Track]? = nil
  /// País (ISO-2 minúsculo ou "world") para o qual o feed foi montado.
  var region: String? = nil
}

// MARK: - Serviço

/// Motor de descoberta: lançamentos, paradas, artistas (Deezer + Apple + YouTube Music), com cache em disco.
actor DiscoveryService {
  static let shared = DiscoveryService()

  private var albumsMemo: [Int: Task<[AlbumShowcase], Never>] = [:]
  private var memoryFeed: DiscoverFeed?
  private var memoryRegion: String?

  /// Cache separado por país (Brasil mantém o arquivo antigo, que já tem o mesmo formato).
  private static func feedURL(_ region: String) -> URL {
    region == "br" ? DiscNet.caches("lume_discover_feed_v2.json") : DiscNet.caches("lume_discover_feed_v3_\(region).json")
  }
  private var refreshTask: Task<DiscoverFeed, Never>?
  private var refreshRegion: String?

  /// Publicada a cada etapa da atualização (Home/Explorar podem reagir sem esperar tudo terminar).
  static let feedUpdated = Notification.Name("lume.discover.feedUpdated")

  private static var ytContext: [String: Any] { YTContext.context }
  /// Lojas para procurar um álbum: a do país da pessoa, depois EUA e Brasil (ids antigos), sem repetir.
  private static func storeFallbacks() -> [String] {
    var out: [String] = []
    for c in [RegionService.storefront, "us", "br"] where !out.contains(c) { out.append(c) }
    return out
  }
  private static let ytHeaders = ["Origin": "https://music.youtube.com", "Referer": "https://music.youtube.com/"]

  // Playlists oficiais "Deezer Charts" (auditadas): Top Brasil e Top Worldwide.
  private static let deezerTopBrasil = 1111141961
  private static let deezerTopWorldwide = 3155776842

  // MARK: Feed

  func cachedFeed() -> DiscoverFeed? {
    let region = RegionService.current
    if memoryRegion == region, let m = memoryFeed { return m }
    guard let data = try? Data(contentsOf: Self.feedURL(region)),
          let feed = try? JSONDecoder().decode(DiscoverFeed.self, from: data) else {
      if memoryRegion != region { memoryFeed = nil; memoryRegion = region }
      return nil
    }
    memoryFeed = feed
    memoryRegion = region
    return feed
  }

  func feed(maxAge: TimeInterval = 3 * 3600) async -> DiscoverFeed {
    if let c = cachedFeed(), Date().timeIntervalSince(c.updatedAt) < maxAge { return c }
    return await refresh()
  }

  /// Atualização coalescida: chamadas simultâneas (Home, Explorar, RootView) compartilham a mesma busca.
  func refresh() async -> DiscoverFeed {
    let region = RegionService.current
    if let t = refreshTask, refreshRegion == region { return await t.value }
    let t = Task<DiscoverFeed, Never> { await self.runRefresh(region: region) }
    refreshTask = t
    refreshRegion = region
    let f = await t.value
    if refreshRegion == region { refreshTask = nil }
    return f
  }

  private func publish(_ feed: DiscoverFeed, region: String) {
    let anyData = !(feed.newReleases.isEmpty && feed.brazilReleases.isEmpty && feed.topBrazil.isEmpty
      && feed.topGlobal.isEmpty && feed.topArtists.isEmpty && feed.trending.isEmpty)
    guard anyData else { return }
    var feed = feed
    feed.region = region
    if let data = try? JSONEncoder().encode(feed) { try? data.write(to: Self.feedURL(region), options: .atomic) }
    // Se a pessoa trocou de país no meio da atualização, grava no cache daquele país mas não mostra.
    guard region == RegionService.current else { return }
    memoryFeed = feed
    memoryRegion = region
    NotificationCenter.default.post(name: Self.feedUpdated, object: nil, userInfo: ["feed": feed])
  }

  private func runRefresh(region: String) async -> DiscoverFeed {
    albumsMemo.removeAll()
    let place = ChartPlace.place(id: region) ?? .world
    let old = cachedFeed().flatMap { $0.region == nil || $0.region == region ? $0 : nil }
    // Loja da Apple do país (Global → EUA).
    let store = place.isGlobal ? "us" : (place.apple ?? region)

    // ETAPA 1 (rápida, tudo em paralelo): paradas, artistas e álbuns mais ouvidos.
    async let localPL: ChartParsers.DeezerPlaylistData? = {
      guard let id = place.deezerPlaylist else { return nil }
      return await ChartParsers.deezerPlaylistTracks(id)
    }()
    async let wwPL = ChartParsers.deezerPlaylistTracks(Self.deezerTopWorldwide)
    async let tbApple = place.isGlobal ? [] : fetchAppleTracks(country: store)
    async let alocal = appleAlbums(country: store)
    async let aus = appleAlbums(country: "us")
    async let agb = appleAlbums(country: "gb")
    let (lpl, ww, topAppleLocal, albLocal, albUS, albGB) = await (localPL, wwPL, tbApple, alocal, aus, agb)

    // "Mais tocadas no país" = parada da Apple Music do país (inclui hits internacionais);
    // reserva = playlist "Top <país>" do Deezer (se existir); no Global = "Top Worldwide".
    var topLocal = topAppleLocal.isEmpty ? (lpl?.tracks ?? []) : topAppleLocal
    if topLocal.isEmpty && place.isGlobal { topLocal = ww?.tracks ?? [] }
    let topG = ww?.tracks ?? []
    // Artistas: da playlist do país; senão dos artistas da parada local (achados no Deezer pelo nome).
    var localArtists = Array((lpl?.artists ?? (place.isGlobal ? (ww?.artists ?? []) : [])).prefix(30))
    if localArtists.isEmpty { localArtists = await artistsFromTracks(topLocal, limit: 24) }
    if localArtists.isEmpty && region == "br" { localArtists = await fetchTopArtistsFallback() }
    let worldArtists = Array((ww?.artists ?? []).prefix(30))

    var feed = DiscoverFeed(
      updatedAt: Date(),
      newReleases: old?.newReleases ?? [],
      brazilReleases: old?.brazilReleases ?? [],
      topBrazil: topLocal.isEmpty ? (old?.topBrazil ?? []) : topLocal,
      topGlobal: topG.isEmpty ? (old?.topGlobal ?? []) : topG,
      topArtists: localArtists.isEmpty ? (old?.topArtists ?? []) : localArtists,
      trending: old?.trending ?? [],
      topAlbumsBrazil: albLocal.isEmpty ? old?.topAlbumsBrazil : Array(albLocal.prefix(25)),
      topAlbumsGlobal: albUS.isEmpty ? old?.topAlbumsGlobal : Array(albUS.prefix(25)),
      globalTopArtists: worldArtists.isEmpty ? old?.globalTopArtists : worldArtists,
      brazilianHits: (lpl?.tracks.isEmpty ?? true) ? old?.brazilianHits : lpl?.tracks,
      region: region
    )
    publish(feed, region: region)

    // ETAPA 2 (mais lenta: dezenas de consultas ao Deezer): lançamentos do mundo e do país.
    async let nr = buildNewReleases(worldArtists: worldArtists, apple: albUS + albGB)
    async let lr = buildLocalReleases(localArtists: localArtists, apple: albLocal, isBrazil: region == "br")
    async let tr = fetchTrending(ytmCode: place.isGlobal ? "ZZ" : place.ytm, isBrazil: region == "br")
    let (newR, locR, trend) = await (nr, lr, tr)
    if !trend.isEmpty { feed.trending = trend }
    // Reserva 2: sem parada da Apple nem do Deezer, usa o YouTube Music do país.
    if feed.topBrazil.isEmpty && !trend.isEmpty { feed.topBrazil = trend }
    feed.newReleases = newR.isEmpty ? feed.newReleases : newR
    feed.brazilReleases = locR.isEmpty ? feed.brazilReleases : locR
    feed.updatedAt = Date()
    publish(feed, region: region)
    return feed
  }

  // MARK: Artista

  func artistDetail(name: String, deezerId: Int?) async -> ArtistDetail? {
    var info: ArtistInfo?
    if let id = deezerId, let obj = await DiscNet.json("https://api.deezer.com/artist/\(id)") as? [String: Any] {
      info = Self.artistInfo(obj)
    }
    if info == nil { info = await resolveArtist(name: name) }
    guard let artist = info, let id = artist.deezerId else { return nil }

    let members = ArtistAliases.members(id)
    async let catalogue = mergedReleases(members, name: artist.name)
    async let rel = DiscNet.json("https://api.deezer.com/artist/\(id)/related?limit=12")
    let (both, relObj) = await (catalogue, rel)
    let (topTracks, albums) = both
    let related = ((relObj as? [String: Any])?["data"] as? [[String: Any]] ?? []).compactMap { Self.artistInfo($0) }
    let today = Self.dayString(daysAgo: 0)
    let sorted = albums
      .filter { ($0.releaseDate ?? "") <= today }
      .sorted { ($0.releaseDate ?? "") > ($1.releaseDate ?? "") }
    return ArtistDetail(artist: artist, topTracks: topTracks, albums: sorted, related: ArtistAliases.unique(related.filter { !members.contains($0.deezerId ?? -1) }))
  }

  func newReleases(forArtists names: [String], withinDays: Int = 45) async -> [AlbumShowcase] {
    var seen = Set<String>()
    var unique: [String] = []
    for n in names {
      let k = DiscText.normalize(n)
      if k.isEmpty || seen.contains(k) { continue }
      seen.insert(k)
      unique.append(n)
      if unique.count >= 12 { break }
    }
    let cutoff = Self.dayString(daysAgo: withinDays)
    let today = Self.dayString(daysAgo: 0)
    let lists: [[AlbumShowcase]] = await withTaskGroup(of: [AlbumShowcase].self) { group in
      for n in unique {
        group.addTask { [self] in
          guard let a = await resolveArtist(name: n), let id = a.deezerId else { return [] }
          return await recentAlbums(artistId: id, artistName: a.name)
            .filter { ($0.releaseDate ?? "") >= cutoff && ($0.releaseDate ?? "") <= today }
        }
      }
      var all: [[AlbumShowcase]] = []
      for await l in group { all.append(l) }
      return all
    }
    return Self.dedupe(lists.flatMap { $0 }).sorted { ($0.releaseDate ?? "") > ($1.releaseDate ?? "") }
  }

  // MARK: Faixas de álbum

  func albumTracks(_ album: AlbumShowcase) async -> [Track] {
    func finish(_ tracks: [Track]) -> [Track] {
      tracks.map { t in
        var t = t
        t.artworkURL = album.artworkURL.isEmpty ? t.artworkURL : album.artworkURL
        t.album = album.title
        return t
      }
    }
    if let dz = album.deezerId {
      let tracks = await deezerAlbumTracks(id: dz, album: album)
      if !tracks.isEmpty { return finish(tracks) }
    }
    // Apple
    var itunesId = album.itunesId
    if itunesId == nil, album.id.hasPrefix("alb_") { itunesId = Int(album.id.dropFirst(4)) }
    if itunesId == nil {
      let term = DiscNet.enc("\(album.title) \(album.artist)")
      if let obj = await DiscNet.json("https://itunes.apple.com/search?term=\(term)&entity=album&country=\(RegionService.storefront)&limit=8") as? [String: Any],
         let results = obj["results"] as? [[String: Any]] {
        let hit = results.first {
          DiscText.artistMatches(($0["artistName"] as? String) ?? "", album.artist)
            && DiscText.titleLooselyMatches(($0["collectionName"] as? String) ?? "", album.title)
        }
        itunesId = Self.int(hit?["collectionId"])
      }
    }
    if let id = itunesId {
      for country in Self.storeFallbacks() {
        if let obj = await DiscNet.json("https://itunes.apple.com/lookup?id=\(id)&entity=song&country=\(country)&limit=200") as? [String: Any],
           let results = obj["results"] as? [[String: Any]] {
          let tracks: [Track] = results.compactMap { r in
            guard (r["wrapperType"] as? String) == "track", let title = r["trackName"] as? String else { return nil }
            return Track(
              title: title,
              artist: (r["artistName"] as? String) ?? album.artist,
              album: album.title,
              duration: ((r["trackTimeMillis"] as? Double) ?? 0) / 1000,
              artworkURL: album.artworkURL,
              sourceService: "Apple",
              isExplicit: (r["trackExplicitness"] as? String) == "explicit")
          }
          if !tracks.isEmpty { return finish(tracks) }
        }
      }
    }
    // Último recurso: achar o álbum no Deezer
    if album.deezerId == nil {
      let q = DiscNet.enc("\(album.title) \(album.artist)")
      if let obj = await DiscNet.json("https://api.deezer.com/search/album?q=\(q)&limit=5") as? [String: Any],
         let data = obj["data"] as? [[String: Any]],
         let hit = data.first(where: {
           DiscText.titleLooselyMatches(($0["title"] as? String) ?? "", album.title)
             && DiscText.artistMatches((($0["artist"] as? [String: Any])?["name"] as? String) ?? "", album.artist)
         }),
         let id = Self.int(hit["id"]) {
        return finish(await deezerAlbumTracks(id: id, album: album))
      }
    }
    return []
  }

  private func deezerAlbumTracks(id: Int, album: AlbumShowcase) async -> [Track] {
    guard let obj = await DiscNet.json("https://api.deezer.com/album/\(id)/tracks?limit=200") as? [String: Any],
          let data = obj["data"] as? [[String: Any]] else { return [] }
    return data.compactMap { d in
      guard var t = Self.deezerTrack(d, fallbackArtist: album.artist) else { return nil }
      t.album = album.title
      t.artworkURL = album.artworkURL
      return t
    }
  }

  // MARK: Construção das listas

  private func fetchAppleTracks(country: String) async -> [Track] {
    ChartParsers.appleSongs(await ChartParsers.appleChart(country, kind: "songs", limit: 50), label: "Apple")
  }

  /// Reserva: ranking de artistas do Deezer (varia com o país do IP; só usado se a playlist Top Brasil falhar).
  private func fetchTopArtistsFallback() async -> [ArtistInfo] {
    guard let obj = await DiscNet.json("https://api.deezer.com/chart/0/artists?limit=30") as? [String: Any],
          let data = obj["data"] as? [[String: Any]] else { return [] }
    return data.enumerated().compactMap { i, d in
      guard var a = Self.artistInfo(d) else { return nil }
      a.rank = i + 1
      return a
    }
  }

  /// "Em alta": vídeos de música em alta no YouTube Music do país (sem reserva de outro país, para o rótulo ser verdadeiro).
  private func fetchTrending(ytmCode: String, isBrazil: Bool) async -> [Track] {
    var tracks = await fetchYTMTrending(ytmCode: ytmCode, isBrazil: isBrazil)
    if tracks.isEmpty { return [] }
    // thumbnails de vídeo → capas reais
    let upgraded: [Int: String] = await withTaskGroup(of: (Int, String?).self) { group in
      for (i, t) in tracks.enumerated() where ArtworkResolver.needsUpgrade(t.artworkURL) {
        group.addTask {
          (i, await ArtworkResolver.shared.albumCover(title: t.title, artist: t.artist, album: t.album))
        }
      }
      var out: [Int: String] = [:]
      for await (i, url) in group { if let url { out[i] = url } }
      return out
    }
    for (i, url) in upgraded { tracks[i].artworkURL = url }
    return tracks
  }

  /// Palavras (vários idiomas) que marcam a prateleira "em alta / trending" nos charts do YouTube Music.
  static let trendingWords = ["em alta", "trending", "tendencia", "tendência", "tendance", "trend", "в тренде", "тренд",
                                      "趋势", "趨勢", "급상승", "急上昇", "الرائج", "ट्रेंड", "xu hướng", "thịnh hành", "ยอดนิยม"]

  /// YouTube Music: charts do país (selectedValues [CC]) → playlist "em alta" → faixas.
  /// A playlist fixa "Brasil: 20 vídeos em alta" só serve quando o país é o Brasil.
  private func fetchYTMTrending(ytmCode: String, isBrazil: Bool) async -> [Track] {
    var playlistId: String? = isBrazil ? "VLOLAK5uy_nxSJNrV0WQ9XbKv_4R9Y98EYwJnZBgkfg" : nil   // "Brasil: 20 vídeos em alta"
    let chartBody: [String: Any] = [
      "context": Self.ytContext, "browseId": "FEmusic_charts", "formData": ["selectedValues": [ytmCode]],
    ]
    if let charts = await DiscNet.postJSON("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
                                           body: chartBody, headers: Self.ytHeaders) {
      var found: String?
      var firstPlaylist: String?
      func walk(_ n: Any) {
        if found != nil { return }
        if let d = n as? [String: Any] {
          if let r = d["musicTwoRowItemRenderer"] as? [String: Any],
             let runs = (r["title"] as? [String: Any])?["runs"] as? [[String: Any]],
             let text = runs.first?["text"] as? String,
             let bid = ((r["navigationEndpoint"] as? [String: Any])?["browseEndpoint"] as? [String: Any])?["browseId"] as? String,
             bid.hasPrefix("VL") {
            let low = text.lowercased()
            if Self.trendingWords.contains(where: { low.contains($0) }) { found = bid; return }
            if firstPlaylist == nil { firstPlaylist = bid }
          }
          for v in d.values { walk(v) }
        } else if let a = n as? [Any] { for v in a { walk(v) } }
      }
      walk(charts)
      if let f = found { playlistId = f }
      else if playlistId == nil, let f = firstPlaylist { playlistId = f }
    }
    guard let playlistId else { return [] }
    let body: [String: Any] = ["context": Self.ytContext, "browseId": playlistId]
    guard let obj = await DiscNet.postJSON("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
                                           body: body, headers: Self.ytHeaders) else { return [] }
    var tracks: [Track] = []
    func walk(_ n: Any) {
      if let d = n as? [String: Any] {
        if let r = d["musicResponsiveListItemRenderer"] as? [String: Any], let t = Self.ytmTrack(r) {
          tracks.append(t)
          return
        }
        for v in d.values { walk(v) }
      } else if let a = n as? [Any] { for v in a { walk(v) } }
    }
    walk(obj)
    var seen = Set<String>()
    return tracks.filter { seen.insert($0.id).inserted }
  }

  private static func ytmTrack(_ r: [String: Any]) -> Track? {
    guard let videoId = (r["playlistItemData"] as? [String: Any])?["videoId"] as? String,
          let cols = r["flexColumns"] as? [[String: Any]], cols.count >= 2 else { return nil }
    func text(_ i: Int) -> String {
      let runs = ((cols[i]["musicResponsiveListItemFlexColumnRenderer"] as? [String: Any])?["text"] as? [String: Any])?["runs"] as? [[String: Any]] ?? []
      return runs.compactMap { $0["text"] as? String }.joined()
    }
    let title = text(0), artist = text(1)
    guard !title.isEmpty else { return nil }
    var thumb = ""
    if let th = (((r["thumbnail"] as? [String: Any])?["musicThumbnailRenderer"] as? [String: Any])?["thumbnail"] as? [String: Any])?["thumbnails"] as? [[String: Any]] {
      thumb = (th.last?["url"] as? String) ?? ""
    }
    return Track(videoId: videoId, title: title, artist: artist, artworkURL: thumb, sourceService: "YouTube Music")
  }

  /// Lançamentos do mundo: álbuns recentes dos maiores artistas da parada global + álbuns novos mais ouvidos nos EUA/Reino Unido.
  private func buildNewReleases(worldArtists: [ArtistInfo], apple: [AlbumShowcase]) async -> [AlbumShowcase] {
    let cutoff = Self.dayString(daysAgo: 120)
    let today = Self.dayString(daysAgo: 0)
    let pairs = worldArtists.prefix(14).compactMap { a -> (Int, String)? in
      guard let id = a.deezerId else { return nil }
      return (id, a.name)
    }
    let deezer = await recentForArtists(Array(pairs))
    let recent = (deezer + apple).filter { ($0.releaseDate ?? "") >= cutoff && ($0.releaseDate ?? "") <= today }
    return Array(Self.dedupe(recent).sorted { ($0.releaseDate ?? "") > ($1.releaseDate ?? "") }.prefix(40))
  }

  /// Lançamentos do país: álbuns recentes dos artistas da parada local + os álbuns recentes da parada da Apple do país.
  /// No Brasil só entra o que for de artista da parada brasileira ou de gênero tipicamente brasileiro (a Apple BR traz muitos hits gringos).
  private func buildLocalReleases(localArtists: [ArtistInfo], apple: [AlbumShowcase], isBrazil: Bool) async -> [AlbumShowcase] {
    let pairs = localArtists.prefix(16).compactMap { a -> (Int, String)? in
      guard let id = a.deezerId else { return nil }
      return (id, a.name)
    }
    let deezer = await recentForArtists(Array(pairs))
    let cutoffDz = Self.dayString(daysAgo: 150)
    let cutoffAp = Self.dayString(daysAgo: 90)
    let today = Self.dayString(daysAgo: 0)
    let dzRecent = deezer.filter { ($0.releaseDate ?? "") >= cutoffDz && ($0.releaseDate ?? "") <= today }
    let localNames = Set(localArtists.map { DiscText.normalize($0.name) })
    let brGenres = ["sertanej", "mpb", "pagode", "samba", "funk", "forro", "axe", "brasil", "piseiro", "arrocha",
                    "bossa", "tropicalia", "choro", "frevo"]
    func isLocal(_ a: AlbumShowcase) -> Bool {
      if !isBrazil { return true }     // a Apple do país já é a parada local
      let g = DiscText.normalize(a.genre)
      if brGenres.contains(where: { g.contains($0) }) { return true }
      return DiscText.splitArtists(a.artist).contains { localNames.contains($0) }
    }
    let apRecent = apple.filter { ($0.releaseDate ?? "") >= cutoffAp && ($0.releaseDate ?? "") <= today && isLocal($0) }
    return Array(Self.dedupe(dzRecent + apRecent).sorted { ($0.releaseDate ?? "") > ($1.releaseDate ?? "") }.prefix(40))
  }

  /// Artistas da parada local sem playlist do Deezer: acha cada nome no Deezer (em lotes) e mantém a ordem da parada.
  private func artistsFromTracks(_ tracks: [Track], limit: Int) async -> [ArtistInfo] {
    var names: [String] = []
    var seen = Set<String>()
    for t in tracks {
      let n = LibraryStore.mainArtist(t.artist)
      let k = DiscText.normalize(n)
      if !k.isEmpty, seen.insert(k).inserted { names.append(n) }
      if names.count >= limit { break }
    }
    var out: [(Int, ArtistInfo)] = []
    var i = 0
    while i < names.count {
      let slice = Array(names[i..<min(i + 6, names.count)].enumerated())
      let base = i
      let part: [(Int, ArtistInfo)] = await withTaskGroup(of: (Int, ArtistInfo?).self) { group in
        for (j, n) in slice { group.addTask { [self] in (base + j, await resolveArtist(name: n)) } }
        var r: [(Int, ArtistInfo)] = []
        for await (idx, a) in group { if let a { r.append((idx, a)) } }
        return r
      }
      out += part
      i += 6
    }
    return out.sorted { $0.0 < $1.0 }.enumerated().map { rank, e in
      var a = e.1
      a.rank = rank + 1
      return a
    }
  }

  private func appleAlbums(country: String) async -> [AlbumShowcase] {
    ChartParsers.appleAlbums(await ChartParsers.appleChart(country, kind: "albums", limit: 50), size: 1000)
  }

  /// Álbuns recentes de vários artistas, com concorrência limitada (Deezer limita ~50 req/5s).
  private func recentForArtists(_ artists: [(Int, String)]) async -> [AlbumShowcase] {
    var result: [AlbumShowcase] = []
    var i = 0
    let batch = 8
    while i < artists.count {
      let slice = Array(artists[i..<min(i + batch, artists.count)])
      let parts: [[AlbumShowcase]] = await withTaskGroup(of: [AlbumShowcase].self) { group in
        for (id, name) in slice {
          group.addTask { [self] in await recentAlbums(artistId: id, artistName: name) }
        }
        var out: [[AlbumShowcase]] = []
        for await p in group { out.append(p) }
        return out
      }
      result += parts.flatMap { $0 }
      i += batch
    }
    return result
  }

  private func recentAlbums(artistId: Int, artistName: String) async -> [AlbumShowcase] {
    if let t = albumsMemo[artistId] { return await t.value }
    let task = Task<[AlbumShowcase], Never> { [self] in
      await artistAlbums(id: artistId, artistName: artistName, limit: 40)
    }
    albumsMemo[artistId] = task
    return await task.value
  }

  private func mergedReleases(_ ids: [Int], name: String) async -> ([Track], [AlbumShowcase]) {
    var tracks = [Track](), albums = [AlbumShowcase]()
    var seenTracks = Set<Int>(), seenAlbums = Set<String>()
    for id in ids {
      async let rows = DiscNet.json("https://api.deezer.com/artist/\(id)/top?limit=20")
      async let releases = artistAlbums(id: id, artistName: name, limit: 50)
      let (res, records) = await (rows, releases)
      for row in (res as? [String: Any])?["data"] as? [[String: Any]] ?? [] {
        if let tid = Self.int(row["id"]), !seenTracks.insert(tid).inserted { continue }
        if let t = Self.deezerTrack(row, fallbackArtist: name) { tracks.append(t) }
      }
      albums += records.filter { seenAlbums.insert($0.id).inserted }
    }
    return (tracks, albums)
  }

  private func artistAlbums(id: Int, artistName: String, limit: Int) async -> [AlbumShowcase] {
    guard let obj = await DiscNet.json("https://api.deezer.com/artist/\(id)/albums?limit=\(limit)") as? [String: Any],
          let data = obj["data"] as? [[String: Any]] else { return [] }
    return data.compactMap { Self.deezerAlbum($0, artist: artistName) }
  }

  private func resolveArtist(name: String) async -> ArtistInfo? {
    let clean = DiscText.searchArtist(name)
    guard let obj = await DiscNet.json("https://api.deezer.com/search/artist?q=\(DiscNet.enc(clean))&limit=5") as? [String: Any],
          let data = obj["data"] as? [[String: Any]] else { return nil }
    let target = DiscText.normalize(clean)
    let hit = data.first { DiscText.normalize(($0["name"] as? String) ?? "") == target }
      ?? data.first { DiscText.artistMatches(($0["name"] as? String) ?? "", clean) }
    return hit.flatMap { Self.artistInfo($0) }
  }

  // MARK: Parsers

  fileprivate static func int(_ v: Any?) -> Int? {
    if let i = v as? Int { return i }
    if let s = v as? String { return Int(s) }
    if let d = v as? Double { return Int(d) }
    return nil
  }

  private static func upscaleApple(_ url: String) -> String {
    var u = url
    if let r = u.range(of: #"\d{2,4}x\d{2,4}(bb|cc)"#, options: .regularExpression) {
      u.replaceSubrange(r, with: "1200x1200bb")
    }
    return u
  }

  private static func artistInfo(_ d: [String: Any]) -> ArtistInfo? {
    guard let id = int(d["id"]), let name = d["name"] as? String else { return nil }
    var pic = (d["picture_xl"] as? String) ?? (d["picture_big"] as? String) ?? ""
    if pic.contains("/images/artist//") { pic = "" }
    return ArtistInfo(id: "dz_\(id)", name: name, pictureURL: pic, deezerId: id,
                      fans: int(d["nb_fan"]), rank: nil)
  }

  static func deezerTrack(_ d: [String: Any], fallbackArtist: String) -> Track? {
    guard let title = d["title"] as? String, !title.isEmpty else { return nil }
    let artistName = ((d["artist"] as? [String: Any])?["name"] as? String) ?? fallbackArtist
    let album = d["album"] as? [String: Any]
    var cover = (album?["cover_xl"] as? String) ?? (album?["cover_big"] as? String) ?? ""
    if cover.contains("/cover//") { cover = "" }
    return Track(
      title: title, artist: artistName, album: (album?["title"] as? String) ?? "",
      duration: Double(int(d["duration"]) ?? 0), artworkURL: cover, sourceService: "Deezer",
      isExplicit: (d["explicit_lyrics"] as? Bool) ?? false)
  }

  private static func deezerAlbum(_ d: [String: Any], artist: String) -> AlbumShowcase? {
    guard let id = int(d["id"]), let title = d["title"] as? String else { return nil }
    let date = d["release_date"] as? String
    let kind: String
    switch (d["record_type"] as? String)?.lowercased() {
    case "single": kind = "Single"
    case "ep": kind = "EP"
    default: kind = "Álbum"
    }
    let cover = (d["cover_xl"] as? String) ?? (d["cover_big"] as? String) ?? ""
    return AlbumShowcase(
      id: "dzalb_\(id)", title: title, artist: artist, artworkURL: cover,
      year: DiscText.year(from: date), genre: "", tracks: [],
      releaseDate: date, kind: kind, deezerId: id, itunesId: nil)
  }

  private static func appleSongs(_ results: [[String: Any]]) -> [Track] {
    results.compactMap { r in
      guard let title = r["name"] as? String else { return nil }
      return Track(
        title: title, artist: (r["artistName"] as? String) ?? "",
        artworkURL: upscaleApple((r["artworkUrl100"] as? String) ?? ""),
        sourceService: "Apple",
        isExplicit: ((r["contentAdvisoryRating"] as? String) ?? "").lowercased().hasPrefix("explic"))
    }
  }

  /// Remove duplicatas (título+artista normalizados), preenchendo ids que faltem.
  private static func dedupe(_ albums: [AlbumShowcase]) -> [AlbumShowcase] {
    var index: [String: Int] = [:]
    var out: [AlbumShowcase] = []
    for a in albums {
      let key = DiscText.normalize(a.title) + "|" + DiscText.normalize(DiscText.splitArtists(a.artist).first ?? a.artist)
      if let i = index[key] {
        if out[i].deezerId == nil { out[i].deezerId = a.deezerId }
        if out[i].itunesId == nil { out[i].itunesId = a.itunesId }
        if out[i].genre.isEmpty { out[i].genre = a.genre }
        if a.deezerId != nil, out[i].deezerId == a.deezerId, a.id.hasPrefix("dzalb_") { out[i].id = a.id }
      } else {
        index[key] = out.count
        out.append(a)
      }
    }
    return out
  }

  private static let isoDayFormatter: DateFormatter = {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.dateFormat = "yyyy-MM-dd"
    return f
  }()

  private static func dayString(daysAgo: Int) -> String {
    let date = Date().addingTimeInterval(-Double(daysAgo) * 86400)
    return isoDayFormatter.string(from: date)
  }
}
