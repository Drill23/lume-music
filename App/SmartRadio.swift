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

  private static let badTitleWords = [
    "karaok", "playback", "instrumental", "8d audio", "slowed", "sped up", "sped-up",
    "nightcore", "parodia", "paródia", "reaction", "react ", "tutorial", "aula de ",
    "backing track", "reverb"
  ]

  // A page is a refill, not the length of the station. Rotate the catalog independently
  // of the current song and keep new matches ahead of any previously played songs.
  // Direct taps start a station immediately. The explicit play-all button keeps the chart order.
  static func opening(_ seed: Track, chart: [Track]) -> [Track] {
    guard let style = seed.radioGenre else { return [seed] }
    var artists = Set([MusicStyle.key(seed.artist)])
    var audio = Set([seed.videoId].compactMap { $0 })
    var out = [seed]
    for t in chart.shuffled() where t.radioGenre == style && t.id != seed.id {
      if let vid = t.videoId, audio.contains(vid) { continue }
      guard artists.insert(MusicStyle.key(t.artist)).inserted else { continue }
      if let vid = t.videoId { audio.insert(vid) }
      out.append(t)
      if out.count == 9 { break }
    }
    return out
  }

  private var cursor: [String: Int] = [:]
  func stationBatch(_ style: String, anchor: Track, queue: [Track], index: Int, recent: [Track]) async -> [Track] {
    let offset = cursor[style] ?? Int.random(in: 0..<1000)
    let artists = MusicStyle.artists(style, offset: offset)
    cursor[style] = offset + artists.count
    let hits = await withTaskGroup(of: [Track].self) { group in
      for artist in artists {
        group.addTask {
          guard !Task.isCancelled else { return [] }
          return await MusicEngine.shared.searchSongs(query: artist, limit: 20)
        }
      }
      var all: [Track] = []
      for await page in group { all += page }
      return all
    }
    guard !Task.isCancelled else { return [] }
    // Keep drawing from the validated chart as well, including artists outside the local vocabulary.
    var candidates = hits
    let id = style.hasPrefix("sertanejo_") ? "sertanejo" : style
    if let genre = MusicGenre.all.first(where: { $0.id == id }) {
      var chart = await ChartsService.shared.cachedGenreSongs(genre) ?? []
      if chart.isEmpty && hits.isEmpty { chart = await ChartsService.shared.genreSongs(genre) }
      candidates += chart.compactMap { MusicStyle.chartTrack($0, id, .all) }.filter { $0.radioGenre == style }
    }
    guard !Task.isCancelled else { return [] }
    return Self.stationPage(style, anchor: anchor, hits: candidates.shuffled(), queue: queue, index: index, recent: recent)
  }

  static func stationPage(_ style: String, anchor: Track, hits: [Track], queue: [Track], index: Int, recent: [Track]) -> [Track] {
    let clean = hits.filter {
      !$0.title.isEmpty && !$0.artist.isEmpty && MusicStyle.station($0) == style
        && (!hasBadWord($0.title) || hasBadWord(anchor.title))
    }
    var pool = fresh(clean, excluding: queue + recent)
    if pool.isEmpty { pool = fresh(clean, excluding: queue) }
    if pool.isEmpty {
      // Only reuse verified songs, oldest first. Never recycle the current or upcoming audio.
      let past = queue.prefix(max(0, index)).filter { MusicStyle.station($0) == style }
      pool = fresh(Array(past.prefix(30)), excluding: Array(queue.dropFirst(max(0,index))))
    }
    let items = pool.map { ($0, primaryArtistKey(for: $0.artist)) }
    let tail = queue.suffix(3).map { primaryArtistKey(for: $0.artist) }
    return interleave(items, seedKey: primaryArtistKey(for: anchor.artist), tailArtists: tail, limit: 15)
  }

  // MARK: API

  /// Os cálculos sobre o histórico e o catálogo não precisam ocupar a thread da interface.
  func recommendations(seed: Track, anchor: Track?, queue: [Track], history: [Track],
                       recent: [Track], localArtists: [String]) async -> [Track] {
    var current = seed
    // Reprodução de um download, pré-carga ou avanço antes de terminar a resolução.
    if current.videoId == nil { current.videoId = await MusicEngine.shared.resolveVideoId(for: seed) }
    guard !Task.isCancelled else { return [] }
    var exclude = Set([Self.key(for: current)])
    for list in [history, recent, queue] {
      for t in list { exclude.insert(Self.key(for: t)) }
    }
    let tail = queue.suffix(3).map { Self.primaryArtistKey(for: $0.artist) }
    let batch = await nextBatch(seed: current, anchor: anchor, recent: Array(history.suffix(8).reversed()),
                                exclude: exclude, tailArtists: tail, localArtists: localArtists)
    guard !Task.isCancelled else { return [] }
    return MusicStyle.followCoherent(anchor ?? current, batch)
  }

  nonisolated static func fresh(_ tracks: [Track], excluding queue: [Track]) -> [Track] {
    var ids = Set(queue.map(\.id))
    var keys = Set(queue.map { key(for: $0) })
    var audio = Set(queue.compactMap(\.videoId))
    return tracks.filter { track in
      let k = key(for: track)
      guard !MusicStyle.hidden(track), !ids.contains(track.id), k.isEmpty || !keys.contains(k) else { return false }
      if let vid = track.videoId, !audio.insert(vid).inserted { return false }
      ids.insert(track.id)
      keys.insert(k)
      return true
    }
  }

  /// Próximo lote (até `limit` faixas) coerente com o que a pessoa está ouvindo.
  /// - seed: faixa ATUAL (6 pontos) · anchor: a música que ela escolheu para começar (5 pontos; só muda quando ela escolhe outra)
  /// - recent: últimas tocadas (mais recente primeiro): só viram semente (2 pontos) se forem RELACIONADAS à atual/âncora
  /// - exclude: chaves `título|artista` normalizadas já tocadas/na fila (ver `SmartRadio.key(for:)`)
  /// - tailArtists: chaves dos últimos artistas no fim da fila para nunca repetir na emenda entre lotes
  /// - localArtists: artistas da parada do país; só desempatam DENTRO do conjunto permitido (+1).
  private func coherentMix(_ mix: [Track], seed: Track, anchor: Track?, exclude: Set<String>, tailArtists: [String], limit: Int) -> [Track] {
    let ref = anchor ?? seed
    let allowBad = Self.hasBadWord(seed.title)
    let seedKey = Self.key(for: seed)
    var seen = exclude
    var items: [(Track, String)] = []
    for t in MusicStyle.followCoherent(ref, mix) {
      let key = Self.key(for: t)
      guard !key.isEmpty, key != seedKey, !seen.contains(key) else { continue }
      if !allowBad && Self.hasBadWord(t.title) { continue }
      seen.insert(key)
      items.append((t, Self.artistKey(id: nil, name: t.artist)))
    }
    let anchorKey = anchor.map { Self.artistKey(id: nil, name: LibraryStore.mainArtist($0.artist)) }
    return Self.interleave(items, seedKey: Self.artistKey(id: nil, name: LibraryStore.mainArtist(seed.artist)), anchorKey: anchorKey, tailArtists: tailArtists, limit: limit)
  }

  private func nextBatch(seed: Track, anchor: Track? = nil, recent: [Track], exclude: Set<String>, tailArtists: [String] = [], localArtists: [String] = [], limit: Int = 15) async -> [Track] {
    let svc = SuggestionsService.shared
    let ref = anchor ?? seed
    let seedMain = LibraryStore.mainArtist(seed.artist)
    guard !seedMain.isEmpty else { return await youtubeOnly(seed: seed, exclude: exclude, tailArtists: tailArtists, limit: limit) }
    let allowBad = Self.hasBadWord(seed.title)

    // Dispara a co-escuta por faixa (YouTube Music RDAMVM) imediatamente em paralelo.
    async let earlyMixTask = youtubeMix(for: seed.videoId, limit: 40)

    // Sub-ritmos de nicho/pista (ex.: Funk Automotivo / Mandelão / MTG / DJs):
    // O grafo de co-escuta por faixa (RDAMVM) acerta o mesmo ritmo e DJs, evitando funk pop genérico do Deezer.
    if MusicStyle.substyle(ref) == "funk_automotivo" {
      let mixTracks = await earlyMixTask
      guard !Task.isCancelled else { return [] }
      let fromMix = coherentMix(mixTracks, seed: seed, anchor: anchor, exclude: exclude, tailArtists: tailArtists, limit: limit)
      if fromMix.count >= 4 { return fromMix }
    }

    // Âncora: só conta como semente à parte se for de OUTRO artista que a atual.
    var anchorTrack: Track?
    var anchorMain = ""
    if let a = anchor {
      let m = LibraryStore.mainArtist(a.artist)
      if !m.isEmpty, !DiscText.artistMatches(m, seedMain) { anchorTrack = a; anchorMain = m }
    }

    // artistId da atual e da âncora (em paralelo; a busca por nome exato do artista já é a reserva dentro do achador).
    var core: [(track: Track, main: String, weight: Int)] = [(seed, seedMain, 5)]
    if let a = anchorTrack { core.append((a, anchorMain, 4)) }
    let coreIds: [Int?] = await withTaskGroup(of: (Int, Int?).self) { group in
      for (i, c) in core.enumerated() {
        group.addTask { (i, await svc.deezerArtistId(for: c.track, mainArtist: c.main)) }
      }
      var out = [Int?](repeating: nil, count: core.count)
      for await (i, id) in group { out[i] = id }
      return out
    }
    guard !Task.isCancelled else { return [] }

    // Sem o artista da atual no Deezer, a âncora assume o papel de referência; sem nenhum dos dois: co-escuta filtrada por estilo.
    guard let primaryIndex = coreIds.firstIndex(where: { $0 != nil }), let primaryId = coreIds[primaryIndex] else {
      let mixTracks = await earlyMixTask
      let coherent = coherentMix(mixTracks, seed: seed, anchor: anchor, exclude: exclude, tailArtists: tailArtists, limit: limit)
      return coherent.isEmpty ? await youtubeOnly(seed: seed, exclude: exclude, tailArtists: tailArtists, limit: limit) : coherent
    }
    let primaryMain = core[primaryIndex].main

    var points: [Int: Int] = [:]          // artistId -> pontos
    var names: [Int: String] = [:]        // artistId -> nome
    var seedNames: [String] = []          // sementes sem id (casam só por nome)
    for (i, c) in core.enumerated() {
      if let id = coreIds[i] {
        points[id] = max(points[id] ?? 0, c.weight)
        names[id] = c.main
      } else {
        seedNames.append(c.main)
      }
    }
    let coreIdList = coreIds.compactMap { $0 }

    // Relacionados da atual e da âncora com peso por proximidade de ranking (top 6: +3, #7–14: +2, resto: +1).
    let coreRelated: [[(id: Int, name: String)]] = await withTaskGroup(of: [(id: Int, name: String)].self) { group in
      for id in coreIdList { group.addTask { await self.related(of: id) } }
      var out: [[(id: Int, name: String)]] = []
      for await l in group { out.append(l) }
      return out
    }
    if coreRelated.reduce(0, { $0 + $1.count }) < 4 {
      let mixTracks = await earlyMixTask
      let coherent = coherentMix(mixTracks, seed: seed, anchor: anchor, exclude: exclude, tailArtists: tailArtists, limit: limit)
      if coherent.count >= 4 { return coherent }
    }
    var coreRelatedIds = Set<Int>(coreIdList)
    for list in coreRelated {
      var seen = Set<Int>()
      for r in list where seen.insert(r.id).inserted {
        points[r.id, default: 0] += 1
        if names[r.id] == nil { names[r.id] = r.name }
        coreRelatedIds.insert(r.id)
      }
    }

    // Histórico: só vira semente (2 pontos) o artista que é o MESMO ou está nos relacionados da atual/âncora.
    // E seus relacionados SÓ reforçam artistas que já estão em `coreRelatedIds` (evita deriva de gênero em 2 saltos).
    var historySeeds: [(id: Int, name: String)] = []
    var seenHistory = Set<String>()
    var historyCands: [(track: Track, main: String)] = []
    for r in recent {
      let m = LibraryStore.mainArtist(r.artist)
      let k = DiscText.normalize(m)
      guard !m.isEmpty, seenHistory.insert(k).inserted else { continue }
      if DiscText.artistMatches(m, seedMain) || (!anchorMain.isEmpty && DiscText.artistMatches(m, anchorMain)) { continue }
      historyCands.append((r, m))
      if historyCands.count >= 6 { break }
    }
    if !historyCands.isEmpty {
      let hIds: [Int?] = await withTaskGroup(of: (Int, Int?).self) { group in
        for (i, h) in historyCands.enumerated() {
          group.addTask { (i, await svc.deezerArtistId(for: h.track, mainArtist: h.main)) }
        }
        var out = [Int?](repeating: nil, count: historyCands.count)
        for await (i, id) in group { out[i] = id }
        return out
      }
      for (i, h) in historyCands.enumerated() {
        guard let id = hIds[i], coreRelatedIds.contains(id) else { continue }   // sem relação com a atual/âncora: ignorado
        historySeeds.append((id, h.main))
        points[id, default: 0] += 2
        names[id] = h.main
      }
      let hRelated: [[(id: Int, name: String)]] = await withTaskGroup(of: [(id: Int, name: String)].self) { group in
        for h in historySeeds { group.addTask { await self.related(of: h.id) } }
        var out: [[(id: Int, name: String)]] = []
        for await l in group { out.append(l) }
        return out
      }
      for list in hRelated {
        var seen = Set<Int>()
        for r in list where seen.insert(r.id).inserted {
          guard coreRelatedIds.contains(r.id) else { continue }   // reforça o núcleo, nunca puxa gênero alheio
          points[r.id, default: 0] += 1
        }
      }
    }
    guard !Task.isCancelled else { return [] }

    // Candidatos.
    // a) radio do Deezer do artista de referência + top do próprio artista de referência + radio da âncora.
    async let radioTask = radio(of: primaryId, fallback: primaryMain)
    async let primaryTopTask = top(of: primaryId, limit: 6)
    let otherIndex = coreIds.indices.first { coreIds[$0] != nil && $0 != primaryIndex }
    let otherRadioId: Int? = otherIndex.flatMap { coreIds[$0] }
    let otherMain = otherIndex.map { core[$0].main } ?? ""
    async let otherRadioTask: [SuggestionsService.Item] = {
      guard let id = otherRadioId else { return [] }
      return await self.radio(of: id, fallback: otherMain)
    }()
    // b) top 4 dos 8 artistas relacionados de maior pontuação (exceto a referência).
    let topArtists = points
      .filter { $0.key != primaryId }
      .sorted { ($0.value, -$0.key) > ($1.value, -$1.key) }
      .prefix(8)
      .map(\.key)
    async let topsTask: [(Int, [SuggestionsService.Item])] = withTaskGroup(of: (Int, [SuggestionsService.Item]).self) { group in
      for id in topArtists { group.addTask { (id, await self.top(of: id, limit: 4)) } }
      var out: [(Int, [SuggestionsService.Item])] = []
      for await r in group { out.append(r) }
      return out
    }
    // c) mix do YouTube (reaproveita a chamada já iniciada em paralelo).
    let (radioItems, primaryTop, otherRadio, tops, mix) = await (radioTask, primaryTopTask, otherRadioTask, topsTask, earlyMixTask)
    guard !Task.isCancelled else { return [] }

    var cands: [Candidate] = []
    func add(_ it: SuggestionsService.Item, radio: Bool) {
      cands.append(Candidate(track: it.track, artistId: it.artistId, artistName: it.artistName,
                             artistKey: Self.artistKey(id: it.artistId, name: it.artistName),
                             fromDeezerRadio: radio, fromYouTube: false))
    }
    for it in radioItems { add(it, radio: true) }
    for it in primaryTop { add(it, radio: false) }
    for it in otherRadio { add(it, radio: true) }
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

    // Filtros: só artistas do conjunto permitido; fora dele, apenas a radio do Deezer (mesmo estilo) quando sobram < 6.
    // Se os dois catálogos trouxeram a mesma faixa, preserve o áudio já identificado.
    let knownAudio = Dictionary(grouping: mix, by: Self.key(for:))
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
      accepted += pool.filter { $0.pts == nil && $0.c.fromDeezerRadio }
    }
    if accepted.isEmpty {
      return await youtubeOnly(seed: seed, exclude: exclude, tailArtists: tailArtists, limit: limit)
    }

    // Ordem final: pontuação do artista (desc; +1 se está na parada do país — só dentro do conjunto), ordem original no empate.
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
    let seedKey = Self.artistKey(id: coreIds[0], name: seedMain)
    let anchorKey: String? = anchorTrack != nil ? Self.artistKey(id: coreIds.count > 1 ? coreIds[1] : nil, name: anchorMain) : nil
    let deezerPicked = MusicStyle.followCoherent(ref, Self.interleave(accepted.map { ($0.c.track, $0.c.artistKey) }, seedKey: seedKey,
                                 anchorKey: anchorKey, tailArtists: tailArtists, limit: limit))
    let mixPicked = coherentMix(mix, seed: seed, anchor: anchor, exclude: exclude, tailArtists: tailArtists, limit: limit)
    var combined: [(Track, String)] = []
    var seenOut = Set<String>()
    for t in mixPicked {
      let k = Self.key(for: t)
      if seenOut.insert(k).inserted { combined.append((t, Self.primaryArtistKey(for: t.artist))) }
    }
    for t in deezerPicked {
      let k = Self.key(for: t)
      if seenOut.insert(k).inserted { combined.append((t, Self.primaryArtistKey(for: t.artist))) }
    }
    let picked = Self.interleave(combined, seedKey: Self.primaryArtistKey(for: seedMain),
                                 anchorKey: anchorTrack != nil ? Self.primaryArtistKey(for: anchorMain) : nil,
                                 tailArtists: tailArtists, limit: limit)
    return picked.map { t in
      var result = t
      if result.videoId == nil, let hits = knownAudio[Self.key(for: t)] {
        result.videoId = MusicEngine.matchingVideoId(for: t, in: hits)
      }
      return result
    }
  }

  // MARK: Chaves de repetição

  /// Chave normalizada "título|artista principal" (a mesma usada para evitar repetidas).
  nonisolated static func key(for t: Track) -> String {
    let title = DiscText.versionless(t.title)
    let artist = DiscText.normalize(LibraryStore.mainArtist(t.artist))
    guard !title.isEmpty else { return "" }
    return title + "|" + artist
  }

  nonisolated static func primaryArtistKey(for artist: String) -> String {
    "n:" + DiscText.normalize(LibraryStore.mainArtist(artist))
  }

  private static func artistKey(id: Int?, name: String) -> String {
    if let id { return "id\(id)" }
    return "n:" + DiscText.normalize(LibraryStore.mainArtist(name))
  }

  private static func hasBadWord(_ title: String) -> Bool {
    let t = title.lowercased()
    return badTitleWords.contains { t.contains($0) }
  }

  // MARK: Intercalação (nunca o mesmo artista em sequência · máx. 2 por artista · semente/âncora no máx. 1 a cada 4)

  static func interleave(_ items: [(Track, String)], seedKey: String, anchorKey: String? = nil, tailArtists: [String] = [], limit: Int) -> [Track] {
    var rest = items
    var out: [Track] = []
    var window: [String] = tailArtists
    var perArtist: [String: Int] = [:]
    let seedNorm = primaryArtistKey(for: items.first(where: { $0.1 == seedKey })?.0.artist ?? "")
    while out.count < limit, !rest.isEmpty {
      var pick: Int?
      let lastArtist = window.last
      for (i, it) in rest.enumerated() {
        let normKey = primaryArtistKey(for: it.0.artist)
        if it.1 == lastArtist || normKey == lastArtist { continue }
        if perArtist[it.1, default: 0] >= 2 { continue }
        let isSeedOrAnchor = it.1 == seedKey || (!seedNorm.isEmpty && normKey == seedNorm) || (anchorKey != nil && it.1 == anchorKey)
        if isSeedOrAnchor && window.suffix(3).contains(where: { $0 == seedKey || $0 == seedNorm || (anchorKey != nil && $0 == anchorKey) }) {
          continue
        }
        pick = i
        break
      }
      guard let i = pick else { break }
      let it = rest.remove(at: i)
      out.append(it.0)
      window.append(it.1)
      perArtist[it.1, default: 0] += 1
    }
    // Se só há faixas do mesmo artista, a regra de espaçamento não deve esvaziar a fila.
    if out.isEmpty, limit > 0, let first = items.first(where: { !MusicStyle.hidden($0.0) }) {
      return [first.0]
    }
    return out
  }

  // MARK: Reserva: mix do YouTube (só as 8 primeiras, as mais próximas da semente)

  private func youtubeOnly(seed: Track, exclude: Set<String>, tailArtists: [String] = [], limit: Int) async -> [Track] {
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
    return Self.interleave(items, seedKey: Self.artistKey(id: nil, name: LibraryStore.mainArtist(seed.artist)), tailArtists: tailArtists, limit: limit)
  }

  // MARK: Rede com cache

  private func related(of id: Int) async -> [(id: Int, name: String)] {
    if let hit = relatedCache[id], Date().timeIntervalSince(hit.at) < relatedTTL { return hit.ids }
    guard let obj = await DiscNet.json("https://api.deezer.com/artist/\(id)/related?limit=20", timeout: 8, retries: 1) as? [String: Any],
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

  private func top(of id: Int, limit: Int = 4) async -> [SuggestionsService.Item] {
    if let hit = topCache[id], Date().timeIntervalSince(hit.at) < topTTL, hit.value.count >= limit {
      return Array(hit.value.prefix(limit))
    }
    let fetchLimit = max(limit, 6)
    let items = await SuggestionsService.shared.fetchItems("https://api.deezer.com/artist/\(id)/top?limit=\(fetchLimit)", fallbackArtist: "")
    if !items.isEmpty { topCache[id] = Cached(value: items, at: Date()) }
    return Array(items.prefix(limit))
  }

  private func youtubeMix(for videoId: String?, limit: Int) async -> [Track] {
    guard let vid = videoId, vid.count == 11 else { return [] }
    if let hit = mixCache[vid], Date().timeIntervalSince(hit.at) < mixTTL { return Array(hit.value.prefix(limit)) }
    let tracks = await MusicEngine.shared.fetchRadioQueue(for: vid, limit: 40)
    if !tracks.isEmpty { mixCache[vid] = Cached(value: tracks, at: Date()) }
    return Array(tracks.prefix(limit))
  }
}
