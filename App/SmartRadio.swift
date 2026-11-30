import Foundation

/// Rádio automática COERENTE (5.4.0).
///
/// O "mix" puro do YouTube vai mudando de gênero a cada faixa. Aqui só entra música de artistas parecidos com o que a pessoa
/// está ouvindo agora e nas últimas faixas: usamos os artistas relacionados e a "radio" do Deezer (API pública, já usada nas
/// sugestões do Tocando agora) como filtro, e o mix do YouTube só serve de complemento quando o artista casa.
actor SmartRadio {
  static let shared = SmartRadio()

  // MARK: Tipos

  private struct Related {
    let ids: [(id: Int, name: String)]
    let at: Date
  }
  private struct Cached<T> {
    let value: T
    let at: Date
  }
  /// Candidato já com o artista: id do Deezer (quando vem de lá) + nome normalizado.
  private struct Candidate {
    let track: Track
    let artistId: Int?
    let artistName: String
    let artistKey: String
    let fromDeezerRadio: Bool
    let fromYouTube: Bool
  }

  // MARK: Caches em memória (TTL)

  private let relatedTTL: TimeInterval = 6 * 3600
  private let radioTTL: TimeInterval = 20 * 60
  private let topTTL: TimeInterval = 60 * 60
  private let mixTTL: TimeInterval = 20 * 60
  private var relatedCache: [Int: Related] = [:]
  private var radioCache: [Int: Cached<[SuggestionsService.Item]>] = [:]
  private var topCache: [Int: Cached<[SuggestionsService.Item]>] = [:]
  private var mixCache: [String: Cached<[Track]>] = [:]

  private static let badTitleWords = ["karaok", "playback", "instrumental", "8d audio", "slowed", "sped up", "nightcore"]

  // MARK: API

  /// Próximo lote (até `limit` faixas) coerente com a semente.
  /// - seed: faixa atual · recent: últimas tocadas (mais recente primeiro) · exclude: chaves `título|artista` normalizadas
  ///   já tocadas/na fila (ver `SmartRadio.key(for:)`).
  /// - localArtists: artistas da parada do país da pessoa (desempate: +1 de pontuação, sem quebrar a coerência de estilo).
  func nextBatch(seed: Track, recent: [Track], exclude: Set<String>, localArtists: [String] = [], limit: Int = 15) async -> [Track] {
    let svc = SuggestionsService.shared
    let seedMain = LibraryStore.mainArtist(seed.artist)
    guard !seedMain.isEmpty else { return await youtubeOnly(seed: seed, exclude: exclude, limit: limit) }
    let allowBad = Self.hasBadWord(seed.title)

    // Sementes: a faixa atual + até 3 outros artistas distintos das últimas tocadas.
    var seeds: [(track: Track, main: String)] = [(seed, seedMain)]
    for r in recent {
      guard seeds.count < 4 else { break }
      let m = LibraryStore.mainArtist(r.artist)
      guard !m.isEmpty, !seeds.contains(where: { DiscText.artistMatches($0.main, m) }) else { continue }
      seeds.append((r, m))
    }

    // artistId de cada semente (em paralelo, com cache dentro do SuggestionsService).
    let ids: [Int?] = await withTaskGroup(of: (Int, Int?).self) { group in
      for (i, s) in seeds.enumerated() {
        group.addTask { (i, await svc.deezerArtistId(for: s.track, mainArtist: s.main)) }
      }
      var out = [Int?](repeating: nil, count: seeds.count)
      for await (i, id) in group { out[i] = id }
      return out
    }
    guard !Task.isCancelled else { return [] }
    let seedId = ids[0]

    // Deezer não achou o artista (indie raro etc.): reserva = as 8 primeiras do mix do YouTube.
    guard let seedArtistId = seedId else {
      return await youtubeOnly(seed: seed, exclude: exclude, limit: limit)
    }

    // Conjunto de artistas permitidos A (com pontuação).
    var points: [Int: Int] = [:]          // artistId -> pontos
    var names: [Int: String] = [:]        // artistId -> nome
    var seedNames: [String] = []          // sementes sem id (casam só por nome)
    for (i, s) in seeds.enumerated() {
      if let id = ids[i] {
        points[id, default: 0] += 3
        names[id] = s.main
      } else {
        seedNames.append(s.main)
      }
    }
    let seedIds = ids.compactMap { $0 }
    let relatedLists: [[(id: Int, name: String)]] = await withTaskGroup(of: [(id: Int, name: String)].self) { group in
      for id in seedIds { group.addTask { await self.related(of: id) } }
      var out: [[(id: Int, name: String)]] = []
      for await l in group { out.append(l) }
      return out
    }
    for list in relatedLists {
      var seen = Set<Int>()
      for r in list where seen.insert(r.id).inserted {
        points[r.id, default: 0] += 1
        if names[r.id] == nil { names[r.id] = r.name }
      }
    }
    guard !Task.isCancelled else { return [] }

    // Candidatos.
    // a) radio do Deezer do artista-semente (mais parecidas primeiro).
    async let radioTask = radio(of: seedArtistId, fallback: seedMain)
    // b) top 4 dos 8 artistas de maior pontuação (exceto a própria semente).
    let topArtists = points
      .filter { $0.key != seedArtistId }
      .sorted { ($0.value, -$0.key) > ($1.value, -$1.key) }
      .prefix(8)
      .map(\.key)
    async let topsTask: [(Int, [SuggestionsService.Item])] = withTaskGroup(of: (Int, [SuggestionsService.Item]).self) { group in
      for id in topArtists { group.addTask { (id, await self.top(of: id)) } }
      var out: [(Int, [SuggestionsService.Item])] = []
      for await r in group { out.append(r) }
      return out
    }
    // c) mix do YouTube (só entra se o artista casa com alguém de A).
    async let mixTask = youtubeMix(for: seed.videoId, limit: 40)
    let (radioItems, tops, mix) = await (radioTask, topsTask, mixTask)
    guard !Task.isCancelled else { return [] }

    var cands: [Candidate] = []
    func add(_ it: SuggestionsService.Item, radio: Bool) {
      cands.append(Candidate(track: it.track, artistId: it.artistId, artistName: it.artistName,
                             artistKey: Self.artistKey(id: it.artistId, name: it.artistName),
                             fromDeezerRadio: radio, fromYouTube: false))
    }
    for it in radioItems { add(it, radio: true) }
    let topsOrdered = tops.sorted { (points[$0.0] ?? 0, -$0.0) > (points[$1.0] ?? 0, -$1.0) }
    for (_, items) in topsOrdered { for it in items { add(it, radio: false) } }
    for t in mix {
      let main = LibraryStore.mainArtist(t.artist)
      cands.append(Candidate(track: t, artistId: nil, artistName: main, artistKey: Self.artistKey(id: nil, name: main),
                             fromDeezerRadio: false, fromYouTube: true))
    }

    let allowedNames = Array(names.values) + seedNames
    func pointsFor(_ c: Candidate) -> Int? {
      if let id = c.artistId, let p = points[id] { return p }
      let main = LibraryStore.mainArtist(c.artistName)
      for (id, n) in names where DiscText.artistMatches(main, n) { return points[id] }
      if allowedNames.contains(where: { DiscText.artistMatches(main, $0) }) { return 3 }
      return nil
    }

    // Filtros 4 e 5.
    var seenKeys = exclude
    var pool: [(c: Candidate, pts: Int?, order: Int)] = []
    for (i, c) in cands.enumerated() {
      let key = Self.key(for: c.track)
      guard !key.isEmpty, !seenKeys.contains(key) else { continue }
      if !allowBad && Self.hasBadWord(c.track.title) { continue }
      seenKeys.insert(key)
      pool.append((c, pointsFor(c), i))
    }
    var accepted = pool.filter { $0.pts != nil }
    if accepted.count < 6 {
      // Poucas do conjunto A: aceita também a radio do Deezer (mesmo estilo), nunca o mix do YouTube fora de A.
      accepted += pool.filter { $0.pts == nil && $0.c.fromDeezerRadio }
    }
    if accepted.isEmpty {
      return await youtubeOnly(seed: seed, exclude: exclude, limit: limit)
    }

    // Ordem final: pontuação do artista (desc; +1 se está na parada do país da pessoa), ordem original como desempate.
    let localKeys = Set(localArtists.map { DiscText.normalize(LibraryStore.mainArtist($0)) }.filter { !$0.isEmpty })
    func score(_ x: (c: Candidate, pts: Int?, order: Int)) -> Int {
      let base = x.pts ?? 0
      guard x.pts != nil else { return base }
      return localKeys.contains(DiscText.normalize(LibraryStore.mainArtist(x.c.artistName))) ? base + 1 : base
    }
    accepted.sort { (a, b) in
      let pa = score(a), pb = score(b)
      return pa != pb ? pa > pb : a.order < b.order
    }
    let seedKey = Self.artistKey(id: seedArtistId, name: seedMain)
    let ordered = Self.interleave(accepted.map { ($0.c.track, $0.c.artistKey) }, seedKey: seedKey, limit: limit)
    return ordered
  }

  // MARK: Chaves de repetição

  /// Chave normalizada "título|artista principal" (a mesma usada para evitar repetidas).
  nonisolated static func key(for t: Track) -> String {
    let title = DiscText.normalize(t.title)
    let artist = DiscText.normalize(LibraryStore.mainArtist(t.artist))
    guard !title.isEmpty else { return "" }
    return title + "|" + artist
  }

  private static func artistKey(id: Int?, name: String) -> String {
    if let id { return "id\(id)" }
    return "n:" + DiscText.normalize(LibraryStore.mainArtist(name))
  }

  private static func hasBadWord(_ title: String) -> Bool {
    let t = title.lowercased()
    return badTitleWords.contains { t.contains($0) }
  }

  // MARK: Intercalação (nunca o mesmo artista em sequência · máx. 2 por artista · semente no máx. 1 a cada 4)

  private static func interleave(_ items: [(Track, String)], seedKey: String, limit: Int) -> [Track] {
    var rest = items
    var out: [Track] = []
    var lastArtist: String?
    var perArtist: [String: Int] = [:]
    var lastSeedPos: Int?
    while out.count < limit, !rest.isEmpty {
      var pick: Int?
      for (i, it) in rest.enumerated() {
        if it.1 == lastArtist { continue }
        if perArtist[it.1, default: 0] >= 2 { continue }
        if it.1 == seedKey, let p = lastSeedPos, out.count - p < 4 { continue }
        pick = i
        break
      }
      guard let i = pick else { break }
      let it = rest.remove(at: i)
      out.append(it.0)
      lastArtist = it.1
      perArtist[it.1, default: 0] += 1
      if it.1 == seedKey { lastSeedPos = out.count - 1 }
    }
    return out
  }

  // MARK: Reserva: mix do YouTube (só as 8 primeiras, as mais próximas da semente)

  private func youtubeOnly(seed: Track, exclude: Set<String>, limit: Int) async -> [Track] {
    let mix = await youtubeMix(for: seed.videoId, limit: 8)
    let allowBad = Self.hasBadWord(seed.title)
    var seen = exclude
    var items: [(Track, String)] = []
    for t in mix.prefix(8) {
      let key = Self.key(for: t)
      guard !key.isEmpty, !seen.contains(key) else { continue }
      if !allowBad && Self.hasBadWord(t.title) { continue }
      seen.insert(key)
      items.append((t, Self.artistKey(id: nil, name: t.artist)))
    }
    return Self.interleave(items, seedKey: Self.artistKey(id: nil, name: LibraryStore.mainArtist(seed.artist)), limit: limit)
  }

  // MARK: Rede com cache

  private func related(of id: Int) async -> [(id: Int, name: String)] {
    if let hit = relatedCache[id], Date().timeIntervalSince(hit.at) < relatedTTL { return hit.ids }
    guard let obj = await DiscNet.json("https://api.deezer.com/artist/\(id)/related?limit=25", timeout: 8, retries: 1) as? [String: Any],
          let data = obj["data"] as? [[String: Any]] else { return relatedCache[id]?.ids ?? [] }
    let list: [(id: Int, name: String)] = data.compactMap { d in
      guard let rid = SuggestionsService.int(d["id"]), rid != id else { return nil }
      return (rid, (d["name"] as? String) ?? "")
    }
    if !list.isEmpty { relatedCache[id] = Related(ids: list, at: Date()) }
    return list
  }

  private func radio(of id: Int, fallback: String) async -> [SuggestionsService.Item] {
    if let hit = radioCache[id], Date().timeIntervalSince(hit.at) < radioTTL { return hit.value }
    let items = await SuggestionsService.shared.fetchItems("https://api.deezer.com/artist/\(id)/radio?limit=50", fallbackArtist: fallback)
    if !items.isEmpty { radioCache[id] = Cached(value: items, at: Date()) }
    return items
  }

  private func top(of id: Int) async -> [SuggestionsService.Item] {
    if let hit = topCache[id], Date().timeIntervalSince(hit.at) < topTTL { return hit.value }
    let items = await SuggestionsService.shared.fetchItems("https://api.deezer.com/artist/\(id)/top?limit=4", fallbackArtist: "")
    if !items.isEmpty { topCache[id] = Cached(value: items, at: Date()) }
    return items
  }

  private func youtubeMix(for videoId: String?, limit: Int) async -> [Track] {
    guard let vid = videoId, vid.count == 11 else { return [] }
    if let hit = mixCache[vid], Date().timeIntervalSince(hit.at) < mixTTL { return Array(hit.value.prefix(limit)) }
    let tracks = await MusicEngine.shared.fetchRadioQueue(for: vid, limit: 40)
    if !tracks.isEmpty { mixCache[vid] = Cached(value: tracks, at: Date()) }
    return Array(tracks.prefix(limit))
  }
}
