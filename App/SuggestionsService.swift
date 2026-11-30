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
    let main = LibraryStore.mainArtist(track.artist)
    guard !main.isEmpty, !track.title.isEmpty else { return nil }
    guard let artistId = await deezerArtistId(for: track, mainArtist: main), !Task.isCancelled else { return nil }

    let raw: Raw
    if let hit = rawByArtist[artistId], Date().timeIntervalSince(hit.at) < ttl {
      raw = hit
    } else {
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
      raw = Raw(top: top, radio: radioItems, at: Date())
      if !top.isEmpty || !radioItems.isEmpty { rawByArtist[artistId] = raw }
    }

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
