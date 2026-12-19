import SwiftUI

// MARK: - 6.2 · Rádios Ao Vivo (Mundial via Radio Browser + TuneIn + ICY/ID3 Ao Vivo)

struct RadioStation: Identifiable, Codable, Hashable {
  let id: String           // stationuuid ou tunein_sXXXX ou curated_...
  let name: String
  let streamURL: String    // https://..., http://... ou tunein:sXXXX
  let favicon: String
  let country: String
  let countryCode: String
  let state: String
  let tags: String
  let codec: String
  let bitrate: Int
  let votes: Int

  var displaySubtitle: String {
    let parts = [
      state.isEmpty ? country : (country.isEmpty ? state : "\(state), \(country)"),
      firstTags
    ].filter { !$0.isEmpty }
    return parts.isEmpty ? L("Rádio ao vivo") : parts.joined(separator: " · ")
  }

  var firstTags: String {
    tags.split(separator: ",")
      .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
      .filter { !$0.isEmpty && $0.count <= 20 }
      .prefix(3)
      .joined(separator: " · ")
  }

  var badgeText: String {
    let c = codec.isEmpty ? "STREAM" : codec.uppercased()
    return bitrate > 0 ? "\(c) · \(bitrate)k" : c
  }

  /// Converte a rádio num Track compatível com AudioPlayer, Tela de Bloqueio, Widgets e Modo Carro.
  var asTrack: Track {
    Track(
      id: "radio_\(id)",
      videoId: "radio:\(streamURL)",
      title: name,
      artist: state.isEmpty ? (country.isEmpty ? L("Rádio ao vivo") : country) : (country.isEmpty ? state : "\(state) · \(country)"),
      album: "\(L("Ao vivo")) · \(badgeText)",
      duration: 0,
      artworkURL: favicon,
      sourceService: "Radio"
    )
  }
}

struct RadioCountryOption: Identifiable, Hashable {
  let id: String        // ISO2 ou "ALL"
  let flag: String
  let name: String
  let stationCount: Int

  init(id: String, flag: String, name: String, stationCount: Int = 0) {
    self.id = id
    self.flag = flag
    self.name = name
    self.stationCount = stationCount
  }
}

struct RadioGenreOption: Identifiable, Hashable {
  let id: String        // tag enviada para a API (vazio = todos os gêneros)
  let label: String
  let isLocalizedKey: Bool

  init(id: String, label: String, isLocalizedKey: Bool = true) {
    self.id = id
    self.label = label
    self.isLocalizedKey = isLocalizedKey
  }
}

// MARK: - Leitor leve de metadados ICY / ID3 (StreamTitle) para rádios ao vivo

enum IcyMetadataReader {
  /// Lê apenas o cabeçalho + 1 bloco de metadados ICY (~16 KB) e fecha a conexão imediatamente.
  static func fetchStreamTitle(from url: URL, stationName: String = "") async -> String? {
    let delegate = OneShotIcyDelegate()
    let config = URLSessionConfiguration.ephemeral
    config.timeoutIntervalForRequest = 7
    config.timeoutIntervalForResource = 10
    let session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
    defer { session.invalidateAndCancel() }

    var req = URLRequest(url: url)
    req.setValue("1", forHTTPHeaderField: "Icy-MetaData")
    req.setValue("LumeMusic/6.2 (iOS)", forHTTPHeaderField: "User-Agent")
    req.cachePolicy = .reloadIgnoringLocalCacheData

    let rawTitle: String? = await withCheckedContinuation { cont in
      delegate.start(session: session, request: req, continuation: cont)
    }
    return sanitize(rawTitle, stationName: stationName)
  }

  /// Limpa e valida o texto de StreamTitle / ID3 recebido do servidor de rádio.
  static func sanitize(_ raw: String?, stationName: String = "") -> String? {
    guard let raw else { return nil }
    let trimmed = raw
      .replacingOccurrences(of: "\0", with: "")
      .replacingOccurrences(of: "\r", with: " ")
      .replacingOccurrences(of: "\n", with: " ")
      .trimmingCharacters(in: .whitespacesAndNewlines)
    guard trimmed.count >= 2 else { return nil }
    let low = trimmed.lowercased()
    if low == "-" || low == " - " || low == "unknown" || low == "unknown - unknown" { return nil }
    if low.hasPrefix("http://") || low.hasPrefix("https://") || low.hasPrefix("www.") { return nil }
    let normTitle = trimmed.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current)
      .replacingOccurrences(of: " ", with: "")
    let normStation = stationName.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current)
      .replacingOccurrences(of: " ", with: "")
    if !normStation.isEmpty && normTitle == normStation { return nil }
    return trimmed
  }

  private final class OneShotIcyDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<String?, Never>?
    private var task: URLSessionDataTask?
    private var metaint: Int = 0
    private var buffer = Data()

    func start(session: URLSession, request: URLRequest, continuation: CheckedContinuation<String?, Never>) {
      lock.lock()
      self.continuation = continuation
      let t = session.dataTask(with: request)
      self.task = t
      lock.unlock()
      t.resume()
    }

    private func finish(_ value: String?) {
      lock.lock()
      let cont = continuation
      continuation = nil
      let t = task
      task = nil
      lock.unlock()
      t?.cancel()
      cont?.resume(returning: value)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse, completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
      if let http = response as? HTTPURLResponse {
        var metaIntVal = 0
        for (k, v) in http.allHeaderFields {
          if String(describing: k).lowercased() == "icy-metaint" {
            metaIntVal = Int(String(describing: v).trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0
            break
          }
        }
        if metaIntVal > 0 && metaIntVal <= 262_144 {
          lock.lock()
          metaint = metaIntVal
          lock.unlock()
          completionHandler(.allow)
          return
        }
      }
      completionHandler(.cancel)
      finish(nil)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
      lock.lock()
      let mi = metaint
      if mi <= 0 {
        lock.unlock()
        finish(nil)
        return
      }
      buffer.append(data)
      if buffer.count >= mi + 1 {
        let lenByte = Int(buffer[mi])
        let metaLen = lenByte * 16
        if metaLen == 0 {
          lock.unlock()
          finish(nil)
          return
        }
        if buffer.count >= mi + 1 + metaLen {
          let metaSlice = buffer.subdata(in: (mi + 1)..<(mi + 1 + metaLen))
          lock.unlock()
          finish(parseStreamTitle(metaSlice))
          return
        }
      }
      if buffer.count > mi + 4200 {
        lock.unlock()
        finish(nil)
        return
      }
      lock.unlock()
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
      finish(nil)
    }

    private func parseStreamTitle(_ data: Data) -> String? {
      let str = String(data: data, encoding: .utf8)
        ?? String(data: data, encoding: .isoLatin1)
        ?? String(data: data, encoding: .windowsCP1252)
        ?? ""
      guard let start = str.range(of: "StreamTitle='") else { return nil }
      let rest = str[start.upperBound...]
      if let end = rest.range(of: "';") {
        return String(rest[..<end.lowerBound])
      }
      if let end = rest.firstIndex(of: "'") {
        return String(rest[..<end])
      }
      return nil
    }
  }
}

// MARK: - Serviço de Rádios Mundiais (Radio Browser + TuneIn OPML + Curadoria Regional)

actor RadioBrowserService {
  static let shared = RadioBrowserService()

  private let mirrors = [
    "https://de1.api.radio-browser.info",
    "https://fi1.api.radio-browser.info",
    "https://at1.api.radio-browser.info",
  ]
  private var preferredMirrorIndex = 0
  private var cachedStats: (stations: Int, countries: Int)?
  private var cachedAllCountries: [RadioCountryOption]?
  private var cachedCountryGenres: [String: [RadioGenreOption]] = [:]

  /// Emissoras curadas (inclui emissoras regionais pedidas que não constam no índice padrão).
  static let potiguar: [RadioStation] = {
    guard let url = Bundle.main.url(forResource: "radios-rn", withExtension: "json"),
          let data = try? Data(contentsOf: url) else { return [] }
    return (try? JSONDecoder().decode([RadioStation].self, from: data)) ?? []
  }()

  static let curatedStations: [RadioStation] = [
    RadioStation(
      id: "curated_98fm_prudente",
      name: "98 FM Presidente Prudente (98.1 FM)",
      streamURL: "https://stream03.dghost.com.br:8390/stream",
      favicon: "https://fm98fm.com.br/wp-content/uploads/2016/06/cropped-favicon-192x192.png",
      country: "Brazil",
      countryCode: "BR",
      state: "Presidente Prudente, SP",
      tags: "pop, hits, rock, dance, 98.1, presidente prudente",
      codec: "AAC",
      bitrate: 128,
      votes: 999
    ),
    RadioStation(
      id: "curated_1fm_altrock",
      name: "1.FM - Alternative Rock X Hits Radio",
      streamURL: "http://strm112.1.fm/x_mobile_mp3",
      favicon: "",
      country: "Switzerland",
      countryCode: "CH",
      state: "",
      tags: "alternative, alternative rock, rock, hits",
      codec: "MP3",
      bitrate: 256,
      votes: 999
    ),
    RadioStation(
      id: "curated_1fm_loveclassics",
      name: "1.FM - Love Classics Radio",
      streamURL: "https://strmreg.1.fm/loveclassics_mobile_mp3",
      favicon: "",
      country: "Switzerland",
      countryCode: "CH",
      state: "",
      tags: "love, love songs, flashback, romantic, classics",
      codec: "MP3",
      bitrate: 256,
      votes: 999
    ),
  ]

  static let countries: [RadioCountryOption] = [
    .init(id: "ALL", flag: "🌍", name: N("Todos os países")),
    .init(id: "BR", flag: "🇧🇷", name: N("Brasil")),
    .init(id: "US", flag: "🇺🇸", name: N("EUA")),
    .init(id: "PT", flag: "🇵🇹", name: N("Portugal")),
    .init(id: "CH", flag: "🇨🇭", name: N("Suíça")),
    .init(id: "GB", flag: "🇬🇧", name: N("Reino Unido")),
    .init(id: "AR", flag: "🇦🇷", name: N("Argentina")),
    .init(id: "MX", flag: "🇲🇽", name: N("México")),
    .init(id: "ES", flag: "🇪🇸", name: N("Espanha")),
    .init(id: "FR", flag: "🇫🇷", name: N("França")),
    .init(id: "DE", flag: "🇩🇪", name: N("Alemanha")),
    .init(id: "IT", flag: "🇮🇹", name: N("Itália")),
    .init(id: "JP", flag: "🇯🇵", name: N("Japão")),
    .init(id: "CA", flag: "🇨🇦", name: N("Canadá")),
    .init(id: "CO", flag: "🇨🇴", name: N("Colômbia")),
    .init(id: "AU", flag: "🇦🇺", name: N("Austrália")),
  ]

  static let brazilGenres: [RadioGenreOption] = [
    .init(id: "", label: N("Todos os gêneros")),
    .init(id: "br-rn", label: "Rio Grande do Norte (RN)", isLocalizedKey: false),
    .init(id: "pop", label: N("Pop")),
    .init(id: "rock", label: N("Rock")),
    .init(id: "sertanejo", label: N("Sertanejo")),
    .init(id: "pagode", label: N("Pagode")),
    .init(id: "gospel", label: N("Gospel")),
    .init(id: "mpb", label: N("MPB")),
    .init(id: "forro", label: N("Forró")),
    .init(id: "samba", label: N("Samba")),
    .init(id: "funk", label: N("Funk")),
    .init(id: "flashback", label: N("Flashback")),
    .init(id: "love", label: N("Romântica")),
    .init(id: "80s", label: N("Anos 80")),
    .init(id: "90s", label: N("Anos 90")),
    .init(id: "alternative", label: N("Alternativo")),
    .init(id: "electronic", label: N("Eletrônica")),
    .init(id: "hiphop", label: N("Hip-Hop")),
    .init(id: "jazz", label: N("Jazz")),
    .init(id: "lofi", label: N("Lo-Fi")),
    .init(id: "classical", label: N("Clássica")),
    .init(id: "reggae", label: N("Reggae")),
    .init(id: "metal", label: N("Metal")),
    .init(id: "news", label: N("Notícias")),
    .init(id: "sport", label: N("Esportes")),
  ]

  static let globalGenres: [RadioGenreOption] = [
    .init(id: "", label: N("Todos os gêneros")),
    .init(id: "pop", label: N("Pop")),
    .init(id: "rock", label: N("Rock")),
    .init(id: "alternative", label: N("Alternativo")),
    .init(id: "hits", label: N("Hits")),
    .init(id: "80s", label: N("Anos 80")),
    .init(id: "90s", label: N("Anos 90")),
    .init(id: "flashback", label: N("Flashback")),
    .init(id: "love", label: N("Romântica")),
    .init(id: "electronic", label: N("Eletrônica")),
    .init(id: "hiphop", label: N("Hip-Hop")),
    .init(id: "jazz", label: N("Jazz")),
    .init(id: "country", label: N("Country")),
    .init(id: "gospel", label: N("Gospel")),
    .init(id: "lofi", label: N("Lo-Fi")),
    .init(id: "classical", label: N("Clássica")),
    .init(id: "reggae", label: N("Reggae")),
    .init(id: "metal", label: N("Metal")),
    .init(id: "latin", label: N("Latina")),
    .init(id: "sertanejo", label: N("Sertanejo")),
    .init(id: "pagode", label: N("Pagode")),
    .init(id: "mpb", label: N("MPB")),
    .init(id: "news", label: N("Notícias")),
    .init(id: "sport", label: N("Esportes")),
  ]

  static func isoToFlag(_ code: String) -> String {
    let up = code.uppercased()
    guard up.count == 2 else { return "🌍" }
    var out = ""
    for scalar in up.unicodeScalars {
      guard scalar.value >= 65 && scalar.value <= 90,
            let flagScalar = UnicodeScalar(127397 + scalar.value) else { return "🌍" }
      out.unicodeScalars.append(flagScalar)
    }
    return out.isEmpty ? "🌍" : out
  }

  static func baseGenres(for countryCode: String) -> [RadioGenreOption] {
    countryCode == "BR" ? brazilGenres : globalGenres
  }

  func stats() async -> (stations: Int, countries: Int) {
    if let cachedStats { return cachedStats }
    guard let data = await request(path: "/json/stats"),
          let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
          let stations = obj["stations"] as? Int,
          let countries = obj["countries"] as? Int
    else {
      return (66000, 230)
    }
    let res = (max(stations, 50000), max(countries, 200))
    cachedStats = res
    return res
  }

  /// Lista completa de 200+ países disponíveis no Radio Browser (com cache).
  func allCountries() async -> [RadioCountryOption] {
    if let cachedAllCountries { return cachedAllCountries }
    var base = [RadioCountryOption(id: "ALL", flag: "🌍", name: N("Todos os países"), stationCount: 0)]
    guard let data = await request(path: "/json/countries?order=stationcount&reverse=true&hidebroken=true"),
          let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
      return Self.countries
    }
    var seen = Set<String>(["ALL"])
    let knownNames = Dictionary(uniqueKeysWithValues: Self.countries.map { ($0.id, $0.name) })
    for o in arr {
      let code = ((o["iso_3166_1"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
      let rawName = ((o["name"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      let count = (o["stationcount"] as? Int) ?? 0
      guard code.count == 2, !rawName.isEmpty, count > 0, seen.insert(code).inserted else { continue }
      let localized = knownNames[code]
        ?? Locale(identifier: LumeI18n.currentCode).localizedString(forRegionCode: code)
        ?? rawName
      base.append(RadioCountryOption(id: code, flag: Self.isoToFlag(code), name: localized, stationCount: count))
    }
    cachedAllCountries = base
    return base
  }

  /// Descobre dinamicamente os gêneros mais tocados no país selecionado + gêneros base.
  func genres(for countryCode: String, sampleStations: [RadioStation]) -> [RadioGenreOption] {
    let base = Self.baseGenres(for: countryCode)
    if let cached = cachedCountryGenres[countryCode], sampleStations.isEmpty { return cached }
    guard !sampleStations.isEmpty else { return base }

    var counts: [String: Int] = [:]
    let baseIds = Set(base.map { $0.id.lowercased() })
    let blocked: Set<String> = ["music", "radio", "fm", "am", "online", "live", "web", "brazil", "brasil", "usa", "streaming", "misc", "other", "entertainment"]

    for st in sampleStations {
      for raw in st.tags.split(separator: ",") {
        let tag = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard tag.count >= 3, tag.count <= 18, !blocked.contains(tag), !baseIds.contains(tag),
              !tag.contains("http"), !tag.allSatisfy(\.isNumber) else { continue }
        counts[tag, default: 0] += 1
      }
    }

    let dynamic = counts
      .filter { $0.value >= 2 }
      .sorted { $0.value > $1.value }
      .prefix(8)
      .map { RadioGenreOption(id: $0.key, label: $0.key.capitalized, isLocalizedKey: false) }

    // Insere gêneros locais descobertos logo após os primeiros destaques
    let merged = Array(base.prefix(10)) + dynamic + Array(base.dropFirst(10))
    cachedCountryGenres[countryCode] = merged
    return merged
  }

  func stations(countryCode: String, tag: String, query: String, limit: Int = 100) async -> [RadioStation] {
    let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
    let isAllCountries = countryCode.isEmpty || countryCode == "ALL" || countryCode == "WORLD"

    // 1. Emissoras curadas que batem com filtro/busca
    let curatedMatches = matchingCurated(countryCode: isAllCountries ? "" : countryCode, tag: tag, query: q)

    // Regional selection is bundled, independent of directory availability.
    let regional = Self.potiguar.filter { station in
      guard tag == "br-rn" || !q.isEmpty || (countryCode == "BR" && tag.isEmpty) else { return false }
      guard !q.isEmpty else { return true }
      let normalized = { (s: String) in self.fold(s).replacingOccurrences(of: ",", with: ".")
        .replacingOccurrences(of: "’", with: "").replacingOccurrences(of: "'", with: "") }
      var hay = normalized([station.name,station.state,station.country,station.tags,"Rio Grande do Norte RN rádio"].joined(separator:" "))
      if station.id == "curated_rn_natal_959" { hay += " 95.0" }
      if station.id == "curated_rn_natal_979" { hay += " 97.0" }
      return normalized(q).split(separator:" ").allSatisfy { hay.contains($0) }
    }
    if tag == "br-rn" || ["rn","rio grande do norte"].contains(fold(q)) { return regional }

    // 2. Busca principal no Radio Browser (HTTP + HTTPS — 100% do banco)
    async let primaryRB = queryRadioBrowser(
      countryCode: isAllCountries ? "" : countryCode,
      tag: tag,
      name: q,
      extraTagQuery: nil,
      stateQuery: nil,
      limit: limit,
      hideBroken: true
    )

    // 3. Quando há termo de busca, consulta TuneIn OPML em paralelo para cobrir 100.000+ emissoras
    async let tuneInTask: [RadioStation] = q.count >= 2 ? searchTuneIn(query: q) : []

    var collected = curatedMatches + (await primaryRB)

    if !q.isEmpty {
      // Se buscou filtrando um país específico e achou pouco, amplia automaticamente para o mundo todo
      if !isAllCountries && collected.count < 8 {
        let globalRB = await queryRadioBrowser(countryCode: "", tag: tag, name: q, extraTagQuery: nil, stateQuery: nil, limit: limit, hideBroken: true)
        collected += globalRB
      }
      // Também busca por cidade/estado ou gênero digitado no campo de busca
      if collected.count < 15 {
        async let byState = queryRadioBrowser(countryCode: isAllCountries ? "" : countryCode, tag: "", name: "", extraTagQuery: nil, stateQuery: q, limit: 40, hideBroken: true)
        async let byTag = queryRadioBrowser(countryCode: isAllCountries ? "" : countryCode, tag: "", name: "", extraTagQuery: q.lowercased(), stateQuery: nil, limit: 40, hideBroken: true)
        collected += await byState
        collected += await byTag
      }
      // Fallback sem hidebroken se ainda estiver muito curto
      if collected.count < 5 {
        collected += await queryRadioBrowser(countryCode: "", tag: "", name: q, extraTagQuery: nil, stateQuery: nil, limit: 40, hideBroken: false)
      }
      // Junta resultados do diretório secundário TuneIn
      collected += await tuneInTask
    }

    return deduplicate(q.isEmpty ? collected + regional : regional + collected)
  }

  /// Resolve uma rádio do TuneIn (tunein:sXXXXX) para a URL direta de áudio (.mp3/.aac/.m3u8).
  func resolveTuneIn(id: String) async -> URL? {
    let clean = id.replacingOccurrences(of: "tunein:", with: "").trimmingCharacters(in: .whitespacesAndNewlines)
    guard !clean.isEmpty,
          let url = URL(string: "https://opml.radiotime.com/Tune.ashx?id=\(clean)&render=json") else { return nil }
    var req = URLRequest(url: url)
    req.setValue("LumeMusic/6.2 (iOS)", forHTTPHeaderField: "User-Agent")
    req.timeoutInterval = 8
    guard let (data, resp) = try? await URLSession.shared.data(for: req),
          let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
          let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
          let body = obj["body"] as? [[String: Any]] else { return nil }

    for item in body {
      guard let raw = (item["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
            !raw.isEmpty, let streamURL = URL(string: raw) else { continue }
      let low = raw.lowercased()
      if low.hasSuffix(".pls") || (low.hasSuffix(".m3u") && !low.hasSuffix(".m3u8")) {
        if let unpacked = await unwrapPlaylistURL(streamURL) { return unpacked }
      }
      return streamURL
    }
    return nil
  }

  private func unwrapPlaylistURL(_ url: URL) async -> URL? {
    var req = URLRequest(url: url)
    req.setValue("LumeMusic/6.2 (iOS)", forHTTPHeaderField: "User-Agent")
    req.timeoutInterval = 6
    guard let (data, _) = try? await URLSession.shared.data(for: req),
          let text = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .isoLatin1) else { return nil }
    for line in text.components(separatedBy: .newlines) {
      let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
      if trimmed.lowercased().hasPrefix("file") && trimmed.contains("=") {
        let candidate = trimmed.split(separator: "=", maxSplits: 1).last.map(String.init)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if candidate.lowercased().hasPrefix("http://") || candidate.lowercased().hasPrefix("https://"),
           let u = URL(string: candidate) { return u }
      } else if trimmed.lowercased().hasPrefix("http://") || trimmed.lowercased().hasPrefix("https://"),
                let u = URL(string: trimmed) {
        return u
      }
    }
    return nil
  }

  private func searchTuneIn(query: String) async -> [RadioStation] {
    var comps = URLComponents(string: "https://opml.radiotime.com/Search.ashx")
    comps?.queryItems = [
      URLQueryItem(name: "query", value: query),
      URLQueryItem(name: "render", value: "json"),
    ]
    guard let url = comps?.url else { return [] }
    var req = URLRequest(url: url)
    req.setValue("LumeMusic/6.2 (iOS)", forHTTPHeaderField: "User-Agent")
    req.timeoutInterval = 7
    guard let (data, resp) = try? await URLSession.shared.data(for: req),
          let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
          let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
          let body = obj["body"] as? [[String: Any]] else { return [] }

    var out: [RadioStation] = []
    for item in body {
      guard (item["type"] as? String) == "audio",
            let preset = item["preset_id"] as? String, preset.hasPrefix("s"),
            let name = (item["text"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty else { continue }
      let sub = (item["subtext"] as? String) ?? ""
      let img = (item["image"] as? String) ?? ""
      let br = Int((item["bitrate"] as? String) ?? "") ?? (item["bitrate"] as? Int) ?? 0
      let formats = ((item["formats"] as? String) ?? "").uppercased()
      out.append(RadioStation(
        id: "tunein_\(preset)",
        name: name,
        streamURL: "tunein:\(preset)",
        favicon: (img.lowercased().hasPrefix("https://") || img.lowercased().hasPrefix("http://")) ? img : "",
        country: "",
        countryCode: "",
        state: sub,
        tags: "",
        codec: formats.isEmpty ? "STREAM" : formats,
        bitrate: br,
        votes: 0
      ))
      if out.count >= 25 { break }
    }
    return out
  }

  private func matchingCurated(countryCode: String, tag: String, query: String) -> [RadioStation] {
    let normQ = fold(query)
    let normTag = fold(tag)
    return Self.curatedStations.filter { st in
      let ccOk = countryCode.isEmpty || st.countryCode.caseInsensitiveCompare(countryCode) == .orderedSame
      let tagOk = normTag.isEmpty || fold(st.tags).contains(normTag)
      if !normQ.isEmpty {
        let hay = fold("\(st.name) \(st.state) \(st.country) \(st.tags)")
        let words = normQ.split(separator: " ").map(String.init)
        return words.allSatisfy { hay.contains($0) }
      }
      return ccOk && tagOk
    }
  }

  private func fold(_ s: String) -> String {
    s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current)
      .trimmingCharacters(in: .whitespacesAndNewlines)
  }

  private func queryRadioBrowser(
    countryCode: String,
    tag: String,
    name: String,
    extraTagQuery: String?,
    stateQuery: String?,
    limit: Int,
    hideBroken: Bool
  ) async -> [RadioStation] {
    var items: [URLQueryItem] = [
      URLQueryItem(name: "limit", value: "\(limit)"),
      URLQueryItem(name: "order", value: "clickcount"),
      URLQueryItem(name: "reverse", value: "true"),
      URLQueryItem(name: "hidebroken", value: hideBroken ? "true" : "false"),
    ]
    if !name.isEmpty {
      items.append(URLQueryItem(name: "name", value: name))
    }
    if !countryCode.isEmpty {
      items.append(URLQueryItem(name: "countrycode", value: countryCode))
    }
    if !tag.isEmpty {
      items.append(URLQueryItem(name: "tag", value: tag))
    } else if let et = extraTagQuery, !et.isEmpty {
      items.append(URLQueryItem(name: "tag", value: et))
    }
    if let sq = stateQuery, !sq.isEmpty {
      items.append(URLQueryItem(name: "state", value: sq))
    }

    var comps = URLComponents()
    comps.path = "/json/stations/search"
    comps.queryItems = items
    guard let path = comps.string, let data = await request(path: path) else { return [] }
    return parseStations(data)
  }

  func registerClick(uuid: String) {
    guard !uuid.isEmpty, !uuid.hasPrefix("tunein_"), !uuid.hasPrefix("curated_") else { return }
    Task { _ = await self.request(path: "/json/url/\(uuid)") }
  }

  private func request(path: String) async -> Data? {
    for offset in 0..<mirrors.count {
      let idx = (preferredMirrorIndex + offset) % mirrors.count
      guard let url = URL(string: mirrors[idx] + path) else { continue }
      var req = URLRequest(url: url)
      req.setValue("LumeMusic/6.2 (iOS)", forHTTPHeaderField: "User-Agent")
      req.timeoutInterval = 9
      if let (data, resp) = try? await URLSession.shared.data(for: req),
         let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) {
        preferredMirrorIndex = idx
        return data
      }
    }
    return nil
  }

  private func parseStations(_ data: Data) -> [RadioStation] {
    guard let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }
    var out: [RadioStation] = []
    for o in arr {
      guard let uuid = o["stationuuid"] as? String, !uuid.isEmpty else { continue }
      let rawName = ((o["name"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      let url = ((o["url_resolved"] as? String) ?? (o["url"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      let lowUrl = url.lowercased()
      guard !rawName.isEmpty, (lowUrl.hasPrefix("https://") || lowUrl.hasPrefix("http://")) else { continue }
      let favicon = ((o["favicon"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      let lowFav = favicon.lowercased()
      out.append(RadioStation(
        id: uuid,
        name: rawName,
        streamURL: url,
        favicon: (lowFav.hasPrefix("https://") || lowFav.hasPrefix("http://")) ? favicon : "",
        country: (o["country"] as? String) ?? "",
        countryCode: (o["countrycode"] as? String) ?? "",
        state: (o["state"] as? String) ?? "",
        tags: (o["tags"] as? String) ?? "",
        codec: (o["codec"] as? String) ?? "",
        bitrate: (o["bitrate"] as? Int) ?? 0,
        votes: (o["votes"] as? Int) ?? 0
      ))
    }
    return out
  }

  private func deduplicate(_ list: [RadioStation]) -> [RadioStation] {
    var seenUrl = Set<String>()
    var seenName = Set<String>()
    var out: [RadioStation] = []
    for st in list {
      let u = st.streamURL.lowercased()
      let n = fold(st.name)
      guard seenUrl.insert(u).inserted else { continue }
      if st.streamURL.hasPrefix("tunein:") && seenName.contains(n) { continue }
      seenName.insert(n)
      out.append(st)
    }
    return out
  }
}

@MainActor
final class RadioFavoritesStore: ObservableObject {
  static let shared = RadioFavoritesStore()

  @Published private(set) var favorites: [RadioStation] = []
  private let key = "lume.favoriteRadios.v1"

  private init() {
    if let data = UserDefaults.standard.data(forKey: key),
       let decoded = try? JSONDecoder().decode([RadioStation].self, from: data) {
      favorites = decoded
    }
  }

  func isFavorite(_ station: RadioStation) -> Bool {
    favorites.contains(where: { $0.id == station.id })
  }

  func toggle(_ station: RadioStation) {
    Haptics.selection()
    if let idx = favorites.firstIndex(where: { $0.id == station.id }) {
      favorites.remove(at: idx)
    } else {
      favorites.insert(station, at: 0)
    }
    if let data = try? JSONEncoder().encode(favorites) {
      UserDefaults.standard.set(data, forKey: key)
    }
  }
}

// MARK: - Letreiro suave (marquee) para exibir ID3 / ICY "Tocando agora"

struct RadioMarqueeText: View {
  let text: String
  let font: Font
  let color: Color

  @State private var textWidth: CGFloat = 0
  @State private var containerWidth: CGFloat = 0
  @State private var offset: CGFloat = 0

  private var needsScroll: Bool { textWidth > containerWidth + 8 && containerWidth > 0 }

  var body: some View {
    GeometryReader { geo in
      let cw = geo.size.width
      ZStack(alignment: .leading) {
        Text(text)
          .font(font)
          .foregroundStyle(color)
          .lineLimit(1)
          .fixedSize(horizontal: true, vertical: false)
          .background(
            GeometryReader { tg in
              Color.clear.onAppear { textWidth = tg.size.width }
                .onChange(of: text) { _, _ in textWidth = tg.size.width }
            }
          )
          .offset(x: needsScroll ? offset : 0)
      }
      .frame(width: cw, alignment: .leading)
      .clipped()
      .onAppear { containerWidth = cw; restart() }
      .onChange(of: cw) { _, newW in containerWidth = newW; restart() }
      .onChange(of: text) { _, _ in restart() }
      .onChange(of: textWidth) { _, _ in restart() }
    }
    .frame(height: 20)
  }

  private func restart() {
    offset = 0
    guard textWidth > containerWidth + 8, containerWidth > 0 else { return }
    let dist = textWidth - containerWidth + 16
    let duration = max(3.5, Double(dist) / 32.0)
    DispatchQueue.main.asyncAfter(deadline: .now() + 1.0) {
      withAnimation(.linear(duration: duration).repeatForever(autoreverses: true)) {
        offset = -dist
      }
    }
  }
}

// MARK: - Cartão elegante de entrada no Início (preservando o visual Liquid Glass)

struct WorldRadioHomeBanner: View {
  @ObservedObject private var app = AppModel.shared

  var body: some View {
    Button {
      Haptics.medium()
      app.push(.worldRadio)
    } label: {
      HStack(spacing: 14) {
        ZStack {
          Circle()
            .fill(Theme.prismDiagonal)
            .frame(width: 50, height: 50)
            .shadow(color: Theme.rose.opacity(0.35), radius: 10, y: 4)
          Image(systemName: "dot.radiowaves.left.and.right")
            .font(.system(size: 22, weight: .bold))
            .foregroundStyle(Theme.onPrism)
        }

        VStack(alignment: .leading, spacing: 3) {
          HStack(spacing: 6) {
            Text(L("Rádios Ao Vivo"))
              .font(Theme.font(16.5, .bold))
              .foregroundStyle(Theme.text)
            HStack(spacing: 4) {
              Circle().fill(Theme.rose).frame(width: 6, height: 6)
              Text(L("AO VIVO"))
                .font(Theme.font(9.5, .heavy))
                .tracking(0.6)
                .foregroundStyle(Theme.rose)
            }
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(Theme.rose.opacity(0.16), in: Capsule())
          }
          Text(L("Mais de 100.000 emissoras em 220+ países · Brasil e mundo"))
            .font(Theme.font(12.5, .medium))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }

        Spacer(minLength: 4)

        Image(systemName: "chevron.right")
          .font(.system(size: 14, weight: .bold))
          .foregroundStyle(Theme.tertiary)
      }
      .padding(.horizontal, 16)
      .padding(.vertical, 14)
      .glass(24, interactive: true)
      .padding(.horizontal, 20)
    }
    .buttonStyle(PressableStyle(scale: 0.97))
  }
}

// MARK: - Tela Completa de Rádios Mundiais

struct WorldRadioView: View {
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var favs = RadioFavoritesStore.shared
  @ObservedObject private var app = AppModel.shared

  @State private var selectedCountry = "BR"
  @State private var selectedCountryLabel: String? = nil
  @State private var selectedCountryFlag: String? = nil
  @State private var selectedGenre = ""
  @State private var searchText = ""
  @State private var stations: [RadioStation] = []
  @State private var availableGenres: [RadioGenreOption] = RadioBrowserService.brazilGenres
  @State private var allCountries: [RadioCountryOption] = RadioBrowserService.countries
  @State private var showCountryPicker = false
  @State private var loading = true
  @State private var totalStations = 66000
  @State private var totalCountries = 230
  @State private var searchTask: Task<Void, Never>?

  private var quickCountries: [RadioCountryOption] {
    var list = RadioBrowserService.countries
    if !list.contains(where: { $0.id == selectedCountry }),
       let lbl = selectedCountryLabel, let flg = selectedCountryFlag {
      list.insert(RadioCountryOption(id: selectedCountry, flag: flg, name: lbl), at: 1)
    }
    return list
  }

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 18) {
        // Cabeçalho com estatística ao vivo
        VStack(alignment: .leading, spacing: 8) {
          HStack(spacing: 8) {
            HStack(spacing: 5) {
              Circle().fill(Theme.rose).frame(width: 7, height: 7)
              Text(L("AO VIVO"))
                .font(Theme.font(11, .heavy))
                .tracking(0.8)
                .foregroundStyle(Theme.rose)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Theme.rose.opacity(0.16), in: Capsule())

            Text(L("{0}+ rádios · {1} países", formatCount(totalStations), totalCountries))
              .font(Theme.font(12, .semibold))
              .foregroundStyle(Theme.secondary)
          }

          Text(L("Ouça emissoras FM e digitais do Brasil e do mundo inteiro, em tempo real."))
            .font(Theme.font(14))
            .foregroundStyle(Theme.secondary)
        }
        .padding(.horizontal, 20)

        // Campo de busca em vidro
        HStack(spacing: 10) {
          Image(systemName: "magnifyingglass")
            .font(.system(size: 16, weight: .semibold))
            .foregroundStyle(Theme.secondary)
          TextField(L("Buscar rádio, cidade ou estilo…"), text: $searchText)
            .font(Theme.font(15))
            .foregroundStyle(Theme.text)
            .autocorrectionDisabled()
            .submitLabel(.search)
            .onSubmit { reload() }
          if !searchText.isEmpty {
            Button {
              searchText = ""
              reload()
            } label: {
              Image(systemName: "xmark.circle.fill")
                .foregroundStyle(Theme.secondary)
            }
            .buttonStyle(.plain)
          }
        }
        .padding(.horizontal, 16)
        .frame(height: 46)
        .glassCapsule()
        .padding(.horizontal, 20)
        .onChange(of: searchText) { _, _ in
          searchTask?.cancel()
          searchTask = Task {
            try? await Task.sleep(for: .milliseconds(360))
            guard !Task.isCancelled else { return }
            await fetchStations()
          }
        }

        // Países + seletor completo (200+ países)
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 8) {
            ForEach(quickCountries) { c in
              let active = selectedCountry == c.id
              Button {
                Haptics.selection()
                selectedCountry = c.id
                selectedCountryLabel = nil
                selectedCountryFlag = nil
                selectedGenre = ""
                availableGenres = RadioBrowserService.baseGenres(for: c.id)
                reload()
              } label: {
                HStack(spacing: 6) {
                  Text(c.flag)
                  Text(L(c.name))
                    .font(Theme.font(13.5, .semibold))
                }
                .foregroundStyle(active ? Theme.onPrism : Theme.text)
                .padding(.horizontal, 14)
                .frame(height: 36)
                .background { if active { Capsule().fill(Theme.prismDiagonal) } }
                .modifier(RadioChipGlass(enabled: !active))
              }
              .buttonStyle(.plain)
            }

            Button {
              Haptics.selection()
              showCountryPicker = true
            } label: {
              HStack(spacing: 5) {
                Image(systemName: "globe")
                  .font(.system(size: 13, weight: .semibold))
                Text(L("Mais países…"))
                  .font(Theme.font(13.5, .semibold))
              }
              .foregroundStyle(Theme.accent)
              .padding(.horizontal, 14)
              .frame(height: 36)
              .glassCapsule(interactive: true)
            }
            .buttonStyle(.plain)
          }
          .padding(.horizontal, 20)
        }

        // Gêneros musicais do país selecionado (ou de todos os países)
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 8) {
            ForEach(availableGenres) { g in
              let active = selectedGenre == g.id
              Button {
                Haptics.selection()
                selectedGenre = g.id
                reload()
              } label: {
                Text(g.isLocalizedKey ? L(g.label) : g.label)
                  .font(Theme.font(13, .semibold))
                  .foregroundStyle(active ? Theme.accent : Theme.secondary)
                  .padding(.horizontal, 13)
                  .frame(height: 32)
                  .background(
                    Capsule().fill(active ? Theme.accent.opacity(0.18) : Theme.fill)
                  )
                  .overlay(Capsule().stroke(active ? Theme.accent.opacity(0.45) : Theme.hairline, lineWidth: 0.8))
              }
              .buttonStyle(.plain)
            }
          }
          .padding(.horizontal, 20)
        }

        // Favoritas de rádio
        if !favs.favorites.isEmpty && searchText.isEmpty {
          VStack(alignment: .leading, spacing: 10) {
            SectionHeader(title: L("Suas rádios favoritas"))
            ScrollView(.horizontal, showsIndicators: false) {
              HStack(spacing: 12) {
                ForEach(favs.favorites) { st in
                  Button { playStation(st, in: favs.favorites) } label: {
                    VStack(spacing: 8) {
                      RadioLogo(url: st.favicon, size: 58)
                      Text(st.name)
                        .font(Theme.font(12.5, .semibold))
                        .foregroundStyle(Theme.text)
                        .lineLimit(1)
                    }
                    .frame(width: 96)
                    .padding(.vertical, 12)
                    .padding(.horizontal, 8)
                    .glass(20, interactive: true)
                  }
                  .buttonStyle(PressableStyle(scale: 0.96))
                }
              }
              .padding(.horizontal, 20)
            }
          }
        }

        // Lista de emissoras
        VStack(alignment: .leading, spacing: 10) {
          SectionHeader(
            title: searchText.isEmpty ? L("Emissoras ao vivo") : L("Resultados da busca"),
            subtitle: loading ? L("Sintonizando…") : L("{0} estações prontas para tocar", stations.count)
          )

          if loading {
            VStack(spacing: 10) {
              ForEach(0..<6, id: \.self) { _ in
                SoftBlock(height: 70, radius: 20)
              }
            }
            .padding(.horizontal, 20)
          } else if stations.isEmpty {
            EmptyStateView(
              icon: "dot.radiowaves.left.and.right",
              title: L("Nenhuma emissora encontrada"),
              message: L("Tente outro nome, país ou estilo musical.")
            )
            .padding(.top, 20)
          } else {
            LazyVStack(spacing: 10) {
              ForEach(stations) { st in
                stationRow(st)
              }
            }
            .padding(.horizontal, 20)
          }
        }

        Text(L("Catálogo aberto via Radio Browser e diretórios públicos"))
          .font(Theme.font(11.5))
          .foregroundStyle(Theme.tertiary)
          .frame(maxWidth: .infinity)
          .padding(.top, 8)
      }
      .padding(.top, 8)
      .padding(.bottom, 16)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L("Rádios Ao Vivo"), alwaysShowTitle: true)
    .sheet(isPresented: $showCountryPicker) {
      RadioCountryPickerSheet(
        countries: allCountries,
        selectedId: selectedCountry
      ) { chosen in
        selectedCountry = chosen.id
        selectedCountryLabel = chosen.name
        selectedCountryFlag = chosen.flag
        selectedGenre = ""
        availableGenres = RadioBrowserService.baseGenres(for: chosen.id)
        showCountryPicker = false
        reload()
      }
    }
    .task {
      async let st = RadioBrowserService.shared.stats()
      async let cs = RadioBrowserService.shared.allCountries()
      await fetchStations()
      let s = await st
      totalStations = s.stations
      totalCountries = s.countries
      allCountries = await cs
    }
  }

  private func stationRow(_ st: RadioStation) -> some View {
    let isCurrent = player.currentTrack?.id == "radio_\(st.id)"
    let isFav = favs.isFavorite(st)
    return HStack(spacing: 12) {
      RadioLogo(url: st.favicon, size: 50)
      VStack(alignment: .leading, spacing: 3) {
        HStack(spacing: 6) {
          Text(st.name)
            .font(Theme.font(15.5, .bold))
            .foregroundStyle(isCurrent ? Theme.accent : Theme.text)
            .lineLimit(1)
          if isCurrent {
            Image(systemName: "waveform")
              .font(.system(size: 12, weight: .bold))
              .foregroundStyle(Theme.accent)
              .symbolEffect(.variableColor.iterative, isActive: player.isPlaying)
          }
        }
        if isCurrent, let liveTitle = player.liveRadioNowPlaying, !liveTitle.isEmpty {
          HStack(spacing: 5) {
            Circle().fill(Theme.rose).frame(width: 6, height: 6)
            Text(L("Tocando agora: {0}", liveTitle))
              .font(Theme.font(12.5, .semibold))
              .foregroundStyle(Theme.rose)
              .lineLimit(1)
          }
        } else {
          Text(st.displaySubtitle)
            .font(Theme.font(12.5))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }
        Text(st.badgeText)
          .font(Theme.font(10.5, .semibold))
          .foregroundStyle(Theme.tertiary)
      }
      Spacer(minLength: 4)
      Button {
        favs.toggle(st)
      } label: {
        Image(systemName: isFav ? "heart.fill" : "heart")
          .font(.system(size: 17, weight: .semibold))
          .foregroundStyle(isFav ? Theme.rose : Theme.secondary)
          .frame(width: 40, height: 40)
          .contentShape(Circle())
      }
      .buttonStyle(.plain)
    }
    .padding(.horizontal, 14)
    .padding(.vertical, 10)
    .glass(20, interactive: true)
    .overlay(
      RoundedRectangle(cornerRadius: 20, style: .continuous)
        .stroke(isCurrent ? Theme.accent.opacity(0.6) : .clear, lineWidth: 1.2)
    )
    .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    .onTapGesture { playStation(st, in: stations) }
  }

  private func playStation(_ st: RadioStation, in list: [RadioStation]) {
    Haptics.medium()
    Task { await RadioBrowserService.shared.registerClick(uuid: st.id) }
    let tracks = list.map(\.asTrack)
    player.play(st.asTrack, in: tracks, context: "Rádio · \(st.country.isEmpty ? L("Ao vivo") : st.country)")
    if !app.showCarMode {
      app.showPlayer = true
    }
  }

  private func reload() {
    searchTask?.cancel()
    searchTask = Task { await fetchStations() }
  }

  private func fetchStations() async {
    loading = true
    let list = await RadioBrowserService.shared.stations(countryCode: selectedCountry, tag: selectedGenre, query: searchText)
    guard !Task.isCancelled else { return }
    stations = list
    if selectedGenre.isEmpty && searchText.isEmpty {
      availableGenres = await RadioBrowserService.shared.genres(for: selectedCountry, sampleStations: list)
    }
    loading = false
  }

  private func formatCount(_ n: Int) -> String {
    let rounded = (n / 1000) * 1000
    let nf = NumberFormatter()
    nf.numberStyle = .decimal
    nf.groupingSeparator = "."
    return nf.string(from: NSNumber(value: rounded)) ?? "\(rounded)"
  }
}

private struct RadioCountryPickerSheet: View {
  let countries: [RadioCountryOption]
  let selectedId: String
  let onSelect: (RadioCountryOption) -> Void

  @State private var query = ""
  @Environment(\.dismiss) private var dismiss

  private var filtered: [RadioCountryOption] {
    let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !q.isEmpty else { return countries }
    let f = q.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current)
    return countries.filter {
      L($0.name).folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current).contains(f)
      || $0.id.lowercased().contains(f)
    }
  }

  var body: some View {
    NavigationStack {
      VStack(spacing: 12) {
        HStack(spacing: 10) {
          Image(systemName: "magnifyingglass")
            .foregroundStyle(Theme.secondary)
          TextField(L("Buscar país…"), text: $query)
            .font(Theme.font(15))
            .foregroundStyle(Theme.text)
            .autocorrectionDisabled()
          if !query.isEmpty {
            Button { query = "" } label: {
              Image(systemName: "xmark.circle.fill").foregroundStyle(Theme.secondary)
            }.buttonStyle(.plain)
          }
        }
        .padding(.horizontal, 14)
        .frame(height: 44)
        .glassCapsule()
        .padding(.horizontal, 16)
        .padding(.top, 8)

        List(filtered) { c in
          Button {
            Haptics.selection()
            onSelect(c)
          } label: {
            HStack(spacing: 12) {
              Text(c.flag).font(.system(size: 22))
              Text(L(c.name))
                .font(Theme.font(15.5, .semibold))
                .foregroundStyle(Theme.text)
              Spacer()
              if c.stationCount > 0 {
                Text("\(c.stationCount)")
                  .font(Theme.font(12.5, .medium))
                  .foregroundStyle(Theme.secondary)
              }
              if c.id == selectedId {
                Image(systemName: "checkmark")
                  .font(.system(size: 14, weight: .bold))
                  .foregroundStyle(Theme.accent)
              }
            }
          }
          .listRowBackground(Color.clear)
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
      }
      .background(Theme.canvas.ignoresSafeArea())
      .navigationTitle(L("Escolher país"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) {
          Button(L("Fechar")) { dismiss() }
        }
      }
    }
  }
}

private struct RadioLogo: View {
  let url: String
  let size: CGFloat

  var body: some View {
    Group {
      if !url.isEmpty {
        ArtworkImage(url: url, cornerRadius: 12, maxPixel: 200, placeholderIcon: "dot.radiowaves.left.and.right")
      } else {
        ZStack {
          RoundedRectangle(cornerRadius: 12, style: .continuous)
            .fill(Theme.prismDiagonal.opacity(0.85))
          Image(systemName: "dot.radiowaves.left.and.right")
            .font(.system(size: size * 0.42, weight: .bold))
            .foregroundStyle(Theme.onPrism)
        }
      }
    }
    .frame(width: size, height: size)
    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
  }
}

private struct RadioChipGlass: ViewModifier {
  let enabled: Bool
  func body(content: Content) -> some View {
    if enabled { content.glassCapsule(interactive: true) } else { content }
  }
}
