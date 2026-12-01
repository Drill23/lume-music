import Foundation

/// Sugestões do "Tocando agora": mais músicas do mesmo artista e músicas parecidas (mesmo estilo de verdade).
/// Fonte: API pública do Deezer (top do artista + "radio" do artista = mix de artistas semelhantes).
struct TrackSuggestions: Equatable {
  let artistName: String
  let moreFromArtist: [Track]
  let similar: [Track]
  var isEmpty: Bool { moreFromArtist.isEmpty && similar.isEmpty }
}

actor SuggestionsService {
  static let shared = SuggestionsService()

  /// Faixa Deezer já com o artista (id + nome) para filtrar "parecidas" sem depender de texto.
  /// (Interna: o SmartRadio da rádio automática reaproveita o mesmo código do Deezer.)
  struct Item {
    let track: Track
    let artistId: Int?
    let artistName: String
  }
  private struct Raw {
    let top: [Item]
    let radio: [Item]
    let at: Date
  }

  private let ttl: TimeInterval = 30 * 60
  private var rawByArtist: [Int: Raw] = [:]
  private var artistIdByKey: [String: Int] = [:]

  func suggestions(for track: Track) async -> TrackSuggestions? {
    guard let data = await rawData(for: track), !Task.isCancelled else { return nil }
    let (artistId, main, raw) = data

    let curTitle = DiscText.normalize(track.title)
    // "Mais de <Artista>": sem a faixa atual, sem repetir título.
    var seenTitles = Set<String>([curTitle])
    var more: [Track] = []
    for it in raw.top {
      let key = DiscText.normalize(it.track.title)
      guard !key.isEmpty, seenTitles.insert(key).inserted else { continue }
      more.append(it.track)
      if more.count >= 15 { break }
    }

    // "Parecidas": outros artistas, no máximo 2 faixas por artista.
    var seenSimilar = Set<String>([curTitle + "|" + DiscText.normalize(main)])
    var perArtist: [String: Int] = [:]
    var similar: [Track] = []
    for it in raw.radio {
      if let id = it.artistId, id == artistId { continue }
      if DiscText.artistMatches(it.artistName, main) { continue }
      let titleKey = DiscText.normalize(it.track.title)
      let artistKey = it.artistId.map { "id\($0)" } ?? DiscText.normalize(it.artistName)
      guard !titleKey.isEmpty, !artistKey.isEmpty, titleKey != curTitle || !DiscText.artistMatches(it.artistName, track.artist) else { continue }
      guard seenSimilar.insert(titleKey + "|" + artistKey).inserted else { continue }
      guard perArtist[artistKey, default: 0] < 2 else { continue }
      perArtist[artistKey, default: 0] += 1
      similar.append(it.track)
      if similar.count >= 15 { break }
    }

    let result = TrackSuggestions(artistName: main, moreFromArtist: more, similar: similar)
    return result.isEmpty ? nil : result
  }

  /// Recomendações no estilo Spotify ("Com base no que está nesta playlist"):
  /// mistura faixas populares dos artistas da playlist + artistas semelhantes do mesmo estilo,
  /// excluindo tudo o que já está na playlist.
  func playlistRecommendations(
    tracks: [Track],
    playlistName: String,
    fallbackSeeds: [Track] = [],
    excluding: Set<String> = [],
    seedOffset: Int = 0
  ) async -> [Track] {
    var excludedIds = Set(tracks.map(\.id))
    var excludedNorm = excluding
    for t in tracks {
      let norm = Self.normTrackKey(t)
      if !norm.isEmpty { excludedNorm.insert(norm) }
    }

    func accept(_ t: Track, into seen: inout Set<String>) -> Bool {
      if excludedIds.contains(t.id) { return false }
      let norm = Self.normTrackKey(t)
      guard !norm.isEmpty, !excludedNorm.contains(norm) else { return false }
      return seen.insert(norm).inserted
    }

    // Playlist vazia: tenta primeiro pelo título da playlist (ex: "Maroon 5", "Pagode", "Treino").
    if tracks.isEmpty {
      let cleanName = playlistName.trimmingCharacters(in: .whitespacesAndNewlines)
      let lowerName = DiscText.normalize(cleanName)
      let genericNames: Set<String> = ["", "playlist", "nova playlist", "minha playlist", "sem titulo", "favoritas", "musicas"]
      if cleanName.count >= 2, !genericNames.contains(lowerName) {
        let found = await fetchItems("https://api.deezer.com/search?q=\(DiscNet.enc(cleanName))&limit=28", fallbackArtist: "")
        var seen = Set<String>()
        var list = found.map(\.track).filter { accept($0, into: &seen) }
        if list.count >= 4 {
          if seedOffset > 0 && list.count > 8 {
            let shift = (seedOffset * 4) % list.count
            list = Array(list[shift...]) + Array(list[..<shift])
          }
          return Array(list.prefix(28))
        }
      }
      if fallbackSeeds.isEmpty {
        let chart = await fetchItems("https://api.deezer.com/chart/0/tracks?limit=28", fallbackArtist: "")
        var seen = Set<String>()
        var list = chart.map(\.track).filter { accept($0, into: &seen) }
        if seedOffset > 0 && list.count > 8 {
          let shift = (seedOffset * 4) % list.count
          list = Array(list[shift...]) + Array(list[..<shift])
        }
        return Array(list.prefix(28))
      }
    }

    let sourceTracks = tracks.isEmpty ? Array(fallbackSeeds.prefix(12)) : tracks
    // Agrupa por artista principal e prioriza os artistas mais presentes na playlist.
    struct ArtistGroup {
      let key: String
      var count: Int
      var latestIdx: Int
      var sample: Track
    }
    var groupsByKey: [String: ArtistGroup] = [:]
    for (idx, t) in sourceTracks.enumerated() {
      let main = LibraryStore.mainArtist(t.artist)
      let key = DiscText.normalize(main)
      guard !key.isEmpty else { continue }
      if var g = groupsByKey[key] {
        g.count += 1
        g.latestIdx = idx
        g.sample = t
        groupsByKey[key] = g
      } else {
        groupsByKey[key] = ArtistGroup(key: key, count: 1, latestIdx: idx, sample: t)
      }
    }
    var ordered = groupsByKey.values.sorted {
      if $0.count != $1.count { return $0.count > $1.count }
      return $0.latestIdx > $1.latestIdx
    }
    if ordered.count > 4 && seedOffset > 0 {
      let shift = (seedOffset * 2) % ordered.count
      ordered = Array(ordered[shift...]) + Array(ordered[..<shift])
    }
    let seeds = Array(ordered.prefix(4).map(\.sample))
    guard !seeds.isEmpty else { return [] }

    let fetched: [(Int, Int, String, Raw)] = await withTaskGroup(of: (Int, (Int, String, Raw)?).self) { group in
      for (i, seed) in seeds.enumerated() {
        group.addTask { (i, await self.rawData(for: seed)) }
      }
      var out: [(Int, Int, String, Raw)] = []
      for await (i, res) in group {
        if let res { out.append((i, res.0, res.1, res.2)) }
      }
      return out.sorted { $0.0 < $1.0 }
    }
    guard !Task.isCancelled, !fetched.isEmpty else { return [] }

    let seedArtistIds = Set(fetched.map(\.1))
    let seedArtistMains = fetched.map(\.2)
    let maxSamePerArtist = fetched.count == 1 ? 6 : 3

    var seen = Set<String>()
    var samePool: [Track] = []
    for (_, _, _, raw) in fetched {
      var addedForArtist = 0
      var topTracks = raw.top.map(\.track)
      if seedOffset > 0 && topTracks.count > 4 {
        let shift = (seedOffset * 2) % topTracks.count
        topTracks = Array(topTracks[shift...]) + Array(topTracks[..<shift])
      }
      for tr in topTracks {
        guard accept(tr, into: &seen) else { continue }
        samePool.append(tr)
        addedForArtist += 1
        if addedForArtist >= maxSamePerArtist { break }
      }
    }

    // Faixas de artistas semelhantes (rádio dos artistas semente), priorizando consenso entre sementes.
    var similarCounts: [String: Int] = [:]
    var rawSimilar: [Item] = []
    for (_, _, _, raw) in fetched {
      var items = raw.radio
      if seedOffset > 0 && items.count > 6 {
        let shift = (seedOffset * 4) % items.count
        items = Array(items[shift...]) + Array(items[..<shift])
      }
      for it in items {
        if let id = it.artistId, seedArtistIds.contains(id) { continue }
        if seedArtistMains.contains(where: { DiscText.artistMatches(it.artistName, $0) }) { continue }
        let k = Self.normTrackKey(it.track)
        if !k.isEmpty { similarCounts[k, default: 0] += 1 }
        rawSimilar.append(it)
      }
    }
    let rankedSimilar = rawSimilar.sorted { a, b in
      let ca = similarCounts[Self.normTrackKey(a.track)] ?? 1
      let cb = similarCounts[Self.normTrackKey(b.track)] ?? 1
      return ca > cb
    }
    var perArtist: [String: Int] = [:]
    var similarPool: [Track] = []
    for it in rankedSimilar {
      let artistKey = it.artistId.map { "id\($0)" } ?? DiscText.normalize(it.artistName)
      guard !artistKey.isEmpty, perArtist[artistKey, default: 0] < 2 else { continue }
      guard accept(it.track, into: &seen) else { continue }
      perArtist[artistKey, default: 0] += 1
      similarPool.append(it.track)
      if similarPool.count >= 24 { break }
    }

    // Intercala ~40% mesmo artista + ~60% artistas parecidos (igual ao Spotify).
    var result: [Track] = []
    var si = 0, ri = 0
    while result.count < 30 && (si < samePool.count || ri < similarPool.count) {
      if si < samePool.count { result.append(samePool[si]); si += 1 }
      if ri < similarPool.count && result.count < 30 { result.append(similarPool[ri]); ri += 1 }
      if ri < similarPool.count && result.count < 30 { result.append(similarPool[ri]); ri += 1 }
    }
    return result
  }

  nonisolated static func normTrackKey(_ t: Track) -> String {
    let title = DiscText.normalize(DiscText.searchTitle(t.title))
    let artist = DiscText.normalize(LibraryStore.mainArtist(t.artist))
    guard !title.isEmpty else { return "" }
    return "\(title)|\(artist)"
  }

  private func rawData(for track: Track) async -> (Int, String, Raw)? {
    let main = LibraryStore.mainArtist(track.artist)
    guard !main.isEmpty, !track.title.isEmpty else { return nil }
    guard let artistId = await deezerArtistId(for: track, mainArtist: main), !Task.isCancelled else { return nil }

    if let hit = rawByArtist[artistId], Date().timeIntervalSince(hit.at) < ttl {
      return (artistId, main, hit)
    }
    async let topTask = fetchItems("https://api.deezer.com/artist/\(artistId)/top?limit=15", fallbackArtist: main)
    async let radioTask = fetchItems("https://api.deezer.com/artist/\(artistId)/radio?limit=40", fallbackArtist: main)
    let (top, radio) = await (topTask, radioTask)
    guard !Task.isCancelled else { return nil }
    var radioItems = radio
    let otherArtistCount = radioItems.filter { it in
      if let id = it.artistId, id == artistId { return false }
      return !DiscText.artistMatches(it.artistName, main)
    }.count
    if otherArtistCount < 4 {
      radioItems += await relatedFallback(artistId: artistId, main: main)
    }
    guard !Task.isCancelled else { return nil }
    let raw = Raw(top: top, radio: radioItems, at: Date())
    if !top.isEmpty || !radioItems.isEmpty { rawByArtist[artistId] = raw }
    return (artistId, main, raw)
  }

  // MARK: Achar o artista no Deezer

  /// Acha o artista no Deezer (id). Cache em memória por artista+título. Também usado pelo SmartRadio.
  func deezerArtistId(for track: Track, mainArtist: String) async -> Int? {
    let key = DiscText.normalize(mainArtist) + "|" + DiscText.normalize(track.title)
    if let hit = artistIdByKey[key] { return hit }

    // 1) Busca precisa por artista + título (aspas internas removidas para não quebrar a consulta).
    let a = mainArtist.replacingOccurrences(of: "\"", with: " ")
    let t = DiscText.searchTitle(track.title).replacingOccurrences(of: "\"", with: " ")
    let q = DiscNet.enc("artist:\"\(a)\" track:\"\(t)\"")
    if let obj = await DiscNet.json("https://api.deezer.com/search?q=\(q)&limit=5") as? [String: Any],
       let data = obj["data"] as? [[String: Any]] {
      let hit = data.first { d in
        let art = d["artist"] as? [String: Any]
        return DiscText.artistMatches((art?["name"] as? String) ?? "", mainArtist)
          && DiscText.titleLooselyMatches((d["title"] as? String) ?? "", track.title)
      }
      if let art = hit?["artist"] as? [String: Any], let id = Self.int(art["id"]) {
        artistIdByKey[key] = id
        return id
      }
    }
    guard !Task.isCancelled else { return nil }

    // 1b) Busca livre por artista + título, exigindo match de artista E título aproximado.
    let freeQ = DiscNet.enc("\(a) \(t)")
    if let obj = await DiscNet.json("https://api.deezer.com/search?q=\(freeQ)&limit=8") as? [String: Any],
       let data = obj["data"] as? [[String: Any]] {
      let hit = data.first { d in
        let art = d["artist"] as? [String: Any]
        return DiscText.artistMatches((art?["name"] as? String) ?? "", mainArtist)
          && DiscText.titleLooselyMatches((d["title"] as? String) ?? "", track.title)
      }
      if let art = hit?["artist"] as? [String: Any], let id = Self.int(art["id"]) {
        artistIdByKey[key] = id
        return id
      }
    }
    guard !Task.isCancelled else { return nil }

    // 2) Reserva: busca de artista, só nome normalizado IGUAL (sem match frouxo).
    let name = DiscText.searchArtist(mainArtist)
    if let obj = await DiscNet.json("https://api.deezer.com/search/artist?q=\(DiscNet.enc(name))&limit=5") as? [String: Any],
       let data = obj["data"] as? [[String: Any]] {
      let target = DiscText.normalize(name)
      if !target.isEmpty,
         let hit = data.first(where: { DiscText.normalize(($0["name"] as? String) ?? "") == target }),
         let id = Self.int(hit["id"]) {
        artistIdByKey[key] = id
        return id
      }
    }
    return nil
  }

  // MARK: Busca de faixas

  func fetchItems(_ url: String, fallbackArtist: String) async -> [Item] {
    guard let obj = await DiscNet.json(url, timeout: 8, retries: 1) as? [String: Any],
          let data = obj["data"] as? [[String: Any]] else { return [] }
    return data.compactMap { d in
      guard let tr = DiscoveryService.deezerTrack(d, fallbackArtist: fallbackArtist) else { return nil }
      let art = d["artist"] as? [String: Any]
      return Item(track: tr, artistId: Self.int(art?["id"]), artistName: (art?["name"] as? String) ?? tr.artist)
    }
  }

  /// Reserva quando o radio vem vazio: 6 artistas relacionados + as 3 mais tocadas de cada.
  private func relatedFallback(artistId: Int, main: String) async -> [Item] {
    guard let obj = await DiscNet.json("https://api.deezer.com/artist/\(artistId)/related?limit=6", timeout: 8, retries: 1) as? [String: Any],
          let data = obj["data"] as? [[String: Any]] else { return [] }
    let ids = data.compactMap { Self.int($0["id"]) }.filter { $0 != artistId }.prefix(6)
    let lists: [(Int, [Item])] = await withTaskGroup(of: (Int, [Item]).self) { group in
      for (i, id) in ids.enumerated() {
        group.addTask { (i, await self.fetchItems("https://api.deezer.com/artist/\(id)/top?limit=3", fallbackArtist: "")) }
      }
      var out: [(Int, [Item])] = []
      for await r in group { out.append(r) }
      return out
    }
    return lists.sorted { $0.0 < $1.0 }.flatMap { $0.1 }
  }

  static func int(_ v: Any?) -> Int? {
    if let i = v as? Int { return i }
    if let s = v as? String { return Int(s) }
    if let d = v as? Double, d.isFinite { return Int(d) }
    return nil
  }
}
