import SwiftUI
import Foundation

// MARK: - 6.1 · Podcasts Mundiais por Idioma + RSS Aberto

struct PodcastShow: Identifiable, Codable, Hashable {
  let id: String              // Apple collectionId ou hash do feedUrl
  var title: String
  var author: String
  var artworkURL: String
  var feedURL: String
  var genre: String
  var summary: String
  var episodeCount: Int

  init(
    id: String,
    title: String,
    author: String,
    artworkURL: String,
    feedURL: String = "",
    genre: String = "",
    summary: String = "",
    episodeCount: Int = 0
  ) {
    self.id = id
    self.title = title
    self.author = author
    self.artworkURL = artworkURL
    self.feedURL = feedURL
    self.genre = genre
    self.summary = summary
    self.episodeCount = episodeCount
  }
}

struct PodcastEpisode: Identifiable, Codable, Hashable {
  let id: String
  let showId: String
  let title: String
  let summary: String
  let audioURL: String
  let artworkURL: String
  let duration: Double
  let pubDateText: String
  var pubTimestamp: Double = 0
  var episodeNumber: Int? = nil
  var seasonNumber: Int? = nil

  func asTrack(show: PodcastShow) -> Track {
    Track(
      id: id,
      videoId: "podcast:\(audioURL)",
      title: title,
      artist: show.title.isEmpty ? show.author : show.title,
      album: show.title,
      duration: duration,
      artworkURL: artworkURL.isEmpty ? show.artworkURL : artworkURL,
      sourceService: "Podcast"
    )
  }
}

struct PodcastProgress: Codable, Hashable {
  var position: Double
  var duration: Double
  var played: Bool
  var updatedAt: Date
}

struct PodcastLangOption: Identifiable, Hashable {
  let id: String     // Apple storefront code (br, pt, us, gb, mx, es, ar, fr, it, de, jp, kr)
  let flag: String
  let name: String
}

struct PodcastCategoryOption: Identifiable, Hashable {
  let id: String     // "" = Top, ou genreId Apple
  let title: String
}

// MARK: - Parser RSS Nativo (XMLParser, zero dependências externas)

final class PodcastRSSParser: NSObject, XMLParserDelegate {
  private var inItem = false
  private var currentElement = ""
  private var buffer = ""

  private var channelTitle = ""
  private var channelAuthor = ""
  private var channelSummary = ""
  private var channelArtwork = ""
  private var channelSerial = false

  private var epTitle = ""
  private var epSummary = ""
  private var epAudioURL = ""
  private var epArtwork = ""
  private var epDuration: Double = 0
  private var epPubDate = ""
  private var epGuid = ""
  private var epNumber: Int? = nil
  private var epSeason: Int? = nil

  private var episodes: [PodcastEpisode] = []
  private let showId: String
  private let maxEpisodes: Int

  init(showId: String, maxEpisodes: Int = 150) {
    self.showId = showId
    self.maxEpisodes = maxEpisodes
  }

  struct ParsedFeed {
    let title: String
    let author: String
    let summary: String
    let artworkURL: String
    let episodes: [PodcastEpisode]
    let isSerial: Bool
  }

  static func parse(data: Data, showId: String, maxEpisodes: Int = 150) -> ParsedFeed {
    let delegate = PodcastRSSParser(showId: showId, maxEpisodes: maxEpisodes)
    let parser = XMLParser(data: data)
    parser.delegate = delegate
    parser.parse()
    return ParsedFeed(
      title: delegate.channelTitle,
      author: delegate.channelAuthor,
      summary: Self.cleanHTML(delegate.channelSummary),
      artworkURL: delegate.channelArtwork,
      episodes: delegate.episodes,
      isSerial: delegate.channelSerial
    )
  }

  func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
    let el = elementName.lowercased()
    currentElement = el
    buffer = ""

    if el == "item" {
      inItem = true
      epTitle = ""; epSummary = ""; epAudioURL = ""; epArtwork = ""; epDuration = 0; epPubDate = ""; epGuid = ""; epNumber = nil; epSeason = nil
      return
    }

    if el == "enclosure", inItem {
      let url = (attributeDict["url"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      let type = (attributeDict["type"] ?? "").lowercased()
      if !url.isEmpty && (type.isEmpty || type.contains("audio") || url.lowercased().contains(".mp3") || url.lowercased().contains(".m4a")) {
        epAudioURL = url
      }
    } else if el == "itunes:image" || el == "media:thumbnail" {
      let href = (attributeDict["href"] ?? attributeDict["url"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      if !href.isEmpty {
        if inItem { if epArtwork.isEmpty { epArtwork = href } }
        else { if channelArtwork.isEmpty { channelArtwork = href } }
      }
    }
  }

  func parser(_ parser: XMLParser, foundCharacters string: String) {
    buffer += string
  }

  func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
    let el = elementName.lowercased()
    let val = buffer.trimmingCharacters(in: .whitespacesAndNewlines)

    if !inItem {
      switch el {
      case "title": if channelTitle.isEmpty { channelTitle = val }
      case "itunes:author", "author": if channelAuthor.isEmpty { channelAuthor = val }
      case "itunes:summary", "description": if channelSummary.isEmpty { channelSummary = val }
      case "itunes:type": if val.lowercased() == "serial" { channelSerial = true }
      case "url": if channelArtwork.isEmpty && val.hasPrefix("http") { channelArtwork = val }
      default: break
      }
    } else {
      switch el {
      case "title": if epTitle.isEmpty { epTitle = val }
      case "itunes:summary", "description", "content:encoded":
        if epSummary.isEmpty || el == "itunes:summary" { epSummary = val }
      case "pubdate": if epPubDate.isEmpty { epPubDate = val }
      case "itunes:duration": if epDuration == 0 { epDuration = Self.parseDuration(val) }
      case "itunes:episode": if epNumber == nil, let n = Int(val), n > 0 { epNumber = n }
      case "itunes:season": if epSeason == nil, let n = Int(val), n > 0 { epSeason = n }
      case "guid": if epGuid.isEmpty { epGuid = val }
      case "item":
        inItem = false
        if !epAudioURL.isEmpty, !epTitle.isEmpty, episodes.count < maxEpisodes {
          let rawId = epGuid.isEmpty ? "\(showId)|\(epAudioURL)" : "\(showId)|\(epGuid)"
          let stable = Track.stableId(title: rawId, artist: showId)
          let parsedDate = Self.parsePubDate(epPubDate)
          episodes.append(PodcastEpisode(
            id: "pod_\(stable)",
            showId: showId,
            title: epTitle,
            summary: Self.cleanHTML(epSummary),
            audioURL: epAudioURL,
            artworkURL: epArtwork,
            duration: epDuration,
            pubDateText: parsedDate.text,
            pubTimestamp: parsedDate.timestamp,
            episodeNumber: epNumber,
            seasonNumber: epSeason
          ))
        }
      default: break
      }
    }
    buffer = ""
  }

  static func parseDuration(_ raw: String) -> Double {
    let clean = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    if let secs = Double(clean), secs > 0 { return secs }
    let parts = clean.split(separator: ":").compactMap { Double($0.trimmingCharacters(in: .whitespaces)) }
    if parts.count == 3 { return parts[0] * 3600 + parts[1] * 60 + parts[2] }
    if parts.count == 2 { return parts[0] * 60 + parts[1] }
    return 0
  }

  static func cleanHTML(_ raw: String) -> String {
    var s = raw
      .replacingOccurrences(of: #"(?is)<(style|script)\b[^>]*>.*?</\1>"#, with: "", options: .regularExpression)
      .replacingOccurrences(of: #"<[^>]+>"#, with: " ", options: .regularExpression)
      .replacingOccurrences(of: "&nbsp;", with: " ")
      .replacingOccurrences(of: "&amp;", with: "&")
      .replacingOccurrences(of: "&quot;", with: "\"")
      .replacingOccurrences(of: "&#39;", with: "'")
      .replacingOccurrences(of: "&apos;", with: "'")
      .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
      .trimmingCharacters(in: .whitespacesAndNewlines)
    if s.count > 240 { s = String(s.prefix(237)) + "…" }
    return s
  }

  private static let rfc2822Formats: [DateFormatter] = {
    let fmts = [
      "EEE, dd MMM yyyy HH:mm:ss Z",
      "EEE, d MMM yyyy HH:mm:ss Z",
      "EEE, dd MMM yyyy HH:mm:ss zzz",
      "yyyy-MM-dd'T'HH:mm:ssZ",
    ]
    return fmts.map { f in
      let df = DateFormatter()
      df.locale = Locale(identifier: "en_US_POSIX")
      df.dateFormat = f
      return df
    }
  }()

  private static let displayDate: DateFormatter = {
    let df = DateFormatter()
    df.dateStyle = .medium
    df.timeStyle = .none
    return df
  }()

  static func parsePubDate(_ raw: String) -> (timestamp: Double, text: String) {
    guard !raw.isEmpty else { return (0, "") }
    for df in rfc2822Formats {
      if let d = df.date(from: raw) {
        return (d.timeIntervalSince1970, displayDate.string(from: d))
      }
    }
    return (0, String(raw.prefix(16)))
  }

  static func formatPubDate(_ raw: String) -> String {
    parsePubDate(raw).text
  }

  private static let chapterRegex1 = try? NSRegularExpression(pattern: #"(?:cap[ií]tulo|cap\.?|epis[oó]dio|episode|ep\.?|part[e]?)\s*#?\s*(\d{1,4})\b"#, options: [.caseInsensitive])
  private static let chapterRegex2 = try? NSRegularExpression(pattern: #"^\s*#?\s*(\d{1,4})\s*[\.\-:)\]]"#)

  static func extractChapterNumber(from title: String) -> Int? {
    let range = NSRange(title.startIndex..., in: title)
    for rx in [chapterRegex1, chapterRegex2].compactMap({ $0 }) {
      if let m = rx.firstMatch(in: title, range: range), let r = Range(m.range(at: 1), in: title), let n = Int(title[r]) {
        return n
      }
    }
    return nil
  }

  /// Ordena episódios do mais antigo para o mais novo (Cap 1 → Cap 2 → Cap 3) para a fila avançar sempre para o próximo capítulo.
  static func chronologicalEpisodes(_ list: [PodcastEpisode], serialFeed: Bool = false) -> [PodcastEpisode] {
    guard list.count > 1 else { return list }
    let indexed = list.enumerated().map { (idx, ep) in
      (idx: idx, ep: ep, titleNum: extractChapterNumber(from: ep.title))
    }
    let withEpNum = indexed.filter { $0.ep.episodeNumber != nil }.count
    if withEpNum >= (indexed.count + 1) / 2 {
      return indexed.sorted { a, b in
        let sa = a.ep.seasonNumber ?? 0, sb = b.ep.seasonNumber ?? 0
        if sa != sb { return sa < sb }
        let ea = a.ep.episodeNumber ?? a.titleNum ?? Int.max
        let eb = b.ep.episodeNumber ?? b.titleNum ?? Int.max
        if ea != eb { return ea < eb }
        if a.ep.pubTimestamp != b.ep.pubTimestamp { return a.ep.pubTimestamp < b.ep.pubTimestamp }
        return a.idx > b.idx
      }.map(\.ep)
    }
    let distinctTs = Set(indexed.map(\.ep.pubTimestamp).filter { $0 > 0 })
    if distinctTs.count >= 2 {
      return indexed.sorted { a, b in
        if a.ep.pubTimestamp > 0 && b.ep.pubTimestamp > 0 && a.ep.pubTimestamp != b.ep.pubTimestamp {
          return a.ep.pubTimestamp < b.ep.pubTimestamp
        }
        if let na = a.titleNum, let nb = b.titleNum, na != nb { return na < nb }
        return a.idx > b.idx
      }.map(\.ep)
    }
    let withTitleNum = indexed.filter { $0.titleNum != nil }.count
    if withTitleNum >= 2 {
      return indexed.sorted { a, b in
        let na = a.titleNum ?? Int.max, nb = b.titleNum ?? Int.max
        if na != nb { return na < nb }
        return a.idx > b.idx
      }.map(\.ep)
    }
    return serialFeed ? list : Array(list.reversed())
  }
}

// MARK: - Serviço Global de Podcasts (Catálogo público mundial + RSS)

actor PodcastsService {
  static let shared = PodcastsService()

  static let languages: [PodcastLangOption] = [
    PodcastLangOption(id: "br", flag: "🇧🇷", name: N("Português (BR)")),
    PodcastLangOption(id: "pt", flag: "🇵🇹", name: N("Português (PT)")),
    PodcastLangOption(id: "us", flag: "🇺🇸", name: N("Inglês (US)")),
    PodcastLangOption(id: "gb", flag: "🇬🇧", name: N("Inglês (UK)")),
    PodcastLangOption(id: "mx", flag: "🇲🇽", name: N("Espanhol (MX)")),
    PodcastLangOption(id: "es", flag: "🇪🇸", name: N("Espanhol (ES)")),
    PodcastLangOption(id: "ar", flag: "🇦🇷", name: N("Espanhol (AR)")),
    PodcastLangOption(id: "fr", flag: "🇫🇷", name: N("Francês")),
    PodcastLangOption(id: "it", flag: "🇮🇹", name: N("Italiano")),
    PodcastLangOption(id: "de", flag: "🇩🇪", name: N("Alemão")),
    PodcastLangOption(id: "jp", flag: "🇯🇵", name: N("Japonês")),
    PodcastLangOption(id: "kr", flag: "🇰🇷", name: N("Coreano")),
  ]

  static let categories: [PodcastCategoryOption] = [
    PodcastCategoryOption(id: "", title: N("Top")),
    PodcastCategoryOption(id: "1303", title: N("Comédia")),
    PodcastCategoryOption(id: "1489", title: N("Notícias")),
    PodcastCategoryOption(id: "1324", title: N("Sociedade")),
    PodcastCategoryOption(id: "1488", title: N("Crimes Reais")),
    PodcastCategoryOption(id: "1318", title: N("Tecnologia")),
    PodcastCategoryOption(id: "1545", title: N("Esportes")),
    PodcastCategoryOption(id: "1321", title: N("Negócios")),
    PodcastCategoryOption(id: "1304", title: N("Educação")),
    PodcastCategoryOption(id: "1512", title: N("Saúde")),
  ]

  private var listCache: [String: (items: [PodcastShow], at: Date)] = [:]
  private var feedCache: [String: (show: PodcastShow, episodes: [PodcastEpisode], at: Date)] = [:]
  private var lookupFeedCache: [String: String] = [:]

  func shows(country: String, genreId: String, query: String) async -> [PodcastShow] {
    let cc = country.lowercased()
    let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
    let key = "\(cc)|\(genreId)|\(q.lowercased())"
    if let hit = listCache[key], Date().timeIntervalSince(hit.at) < 15 * 60 {
      return hit.items
    }

    let items: [PodcastShow]
    if !q.isEmpty {
      items = await searchPodcasts(country: cc, query: q)
    } else if !genreId.isEmpty {
      items = await fetchGenreTop(country: cc, genreId: genreId)
    } else {
      items = await fetchCountryTop(country: cc)
    }
    if !items.isEmpty {
      listCache[key] = (items, Date())
    }
    return items
  }

  private func fetchCountryTop(country: String) async -> [PodcastShow] {
    guard let obj = await DiscNet.json("https://rss.marketingtools.apple.com/api/v2/\(country)/podcasts/top/30/podcasts.json", timeout: 8, retries: 1) as? [String: Any],
          let feed = obj["feed"] as? [String: Any],
          let results = feed["results"] as? [[String: Any]] else {
      return await fetchGenreTop(country: country, genreId: "1303")
    }
    return results.compactMap { r in
      guard let id = r["id"] as? String, let name = r["name"] as? String else { return nil }
      let art = ChartParsers.upscaleApple((r["artworkUrl100"] as? String) ?? "", size: 600)
      let genres = (r["genres"] as? [[String: Any]]) ?? []
      let genreName = genres.compactMap { $0["name"] as? String }.first { $0 != "Podcasts" } ?? ""
      return PodcastShow(
        id: id,
        title: name,
        author: (r["artistName"] as? String) ?? "",
        artworkURL: art,
        feedURL: lookupFeedCache[id] ?? "",
        genre: genreName
      )
    }
  }

  private func fetchGenreTop(country: String, genreId: String) async -> [PodcastShow] {
    guard let obj = await DiscNet.json("https://itunes.apple.com/\(country)/rss/toppodcasts/limit=30/genre=\(genreId)/json", timeout: 8, retries: 1) as? [String: Any],
          let feed = obj["feed"] as? [String: Any],
          let entries = feed["entry"] as? [[String: Any]] else { return [] }
    return entries.compactMap { e in
      let idAttrs = (e["id"] as? [String: Any])?["attributes"] as? [String: Any]
      guard let id = idAttrs?["im:id"] as? String,
            let title = (e["im:name"] as? [String: Any])?["label"] as? String else { return nil }
      let author = ((e["im:artist"] as? [String: Any])?["label"] as? String) ?? ""
      let imgs = (e["im:image"] as? [[String: Any]]) ?? []
      let art = ChartParsers.upscaleApple((imgs.last?["label"] as? String) ?? "", size: 600)
      let summary = ((e["summary"] as? [String: Any])?["label"] as? String) ?? ""
      let cat = ((e["category"] as? [String: Any])?["attributes"] as? [String: Any])?["label"] as? String ?? ""
      return PodcastShow(
        id: id,
        title: title,
        author: author,
        artworkURL: art,
        feedURL: lookupFeedCache[id] ?? "",
        genre: cat,
        summary: PodcastRSSParser.cleanHTML(summary)
      )
    }
  }

  private func searchPodcasts(country: String, query: String) async -> [PodcastShow] {
    let url = "https://itunes.apple.com/search?media=podcast&entity=podcast&country=\(country)&term=\(DiscNet.enc(query))&limit=30"
    guard let obj = await DiscNet.json(url, timeout: 8, retries: 1) as? [String: Any],
          let results = obj["results"] as? [[String: Any]] else { return [] }
    return results.compactMap { r in
      guard let title = (r["collectionName"] as? String) ?? (r["trackName"] as? String) else { return nil }
      let cid = (r["collectionId"] as? Int).map(String.init) ?? Track.stableId(title: title, artist: (r["artistName"] as? String) ?? "")
      let feedUrl = (r["feedUrl"] as? String) ?? ""
      if !feedUrl.isEmpty { lookupFeedCache[cid] = feedUrl }
      let art = (r["artworkUrl600"] as? String) ?? ChartParsers.upscaleApple((r["artworkUrl100"] as? String) ?? "", size: 600)
      return PodcastShow(
        id: cid,
        title: title,
        author: (r["artistName"] as? String) ?? "",
        artworkURL: art,
        feedURL: feedUrl,
        genre: (r["primaryGenreName"] as? String) ?? "",
        episodeCount: (r["trackCount"] as? Int) ?? 0
      )
    }
  }

  func loadEpisodes(for show: PodcastShow, force: Bool = false) async -> (PodcastShow, [PodcastEpisode])? {
    if !force, let hit = feedCache[show.id], Date().timeIntervalSince(hit.at) < 15 * 60 {
      return (hit.show, hit.episodes)
    }
    var working = show
    if working.feedURL.isEmpty {
      if let cached = lookupFeedCache[show.id] {
        working.feedURL = cached
      } else if let obj = await DiscNet.json("https://itunes.apple.com/lookup?id=\(show.id)&entity=podcast", timeout: 8, retries: 1) as? [String: Any],
                let results = obj["results"] as? [[String: Any]],
                let first = results.first {
        if let f = first["feedUrl"] as? String, !f.isEmpty {
          working.feedURL = f
          lookupFeedCache[show.id] = f
        }
        if working.artworkURL.isEmpty, let art = first["artworkUrl600"] as? String {
          working.artworkURL = art
        }
        if let count = first["trackCount"] as? Int, count > 0 {
          working.episodeCount = count
        }
      }
    }
    guard let url = URL(string: working.feedURL), !working.feedURL.isEmpty else { return nil }
    var req = URLRequest(url: url, timeoutInterval: 12)
    req.setValue("LumeMusic/6.1 (iOS)", forHTTPHeaderField: "User-Agent")
    guard let (data, resp) = try? await URLSession.shared.data(for: req),
          let http = resp as? HTTPURLResponse, (200..<400).contains(http.statusCode),
          !data.isEmpty else { return nil }

    let showId = working.id
    let parsed = await Task.detached(priority: .userInitiated) {
      PodcastRSSParser.parse(data: data, showId: showId)
    }.value

    if working.title.isEmpty && !parsed.title.isEmpty { working.title = parsed.title }
    if working.author.isEmpty && !parsed.author.isEmpty { working.author = parsed.author }
    if working.summary.isEmpty && !parsed.summary.isEmpty { working.summary = parsed.summary }
    if working.artworkURL.isEmpty && !parsed.artworkURL.isEmpty { working.artworkURL = parsed.artworkURL }
    if parsed.episodes.count > working.episodeCount { working.episodeCount = parsed.episodes.count }

    feedCache[working.id] = (working, parsed.episodes, Date())
    return (working, parsed.episodes)
  }

  func importCustomRSS(_ rawURL: String) async -> (PodcastShow, [PodcastEpisode])? {
    let trimmed = rawURL.trimmingCharacters(in: .whitespacesAndNewlines)
    guard trimmed.lowercased().hasPrefix("http://") || trimmed.lowercased().hasPrefix("https://") else { return nil }
    let sid = "rss_\(Track.stableId(title: trimmed, artist: "rss"))"
    let stub = PodcastShow(id: sid, title: "", author: "", artworkURL: "", feedURL: trimmed, genre: "RSS")
    return await loadEpisodes(for: stub, force: true)
  }
}

// MARK: - Persistência de Podcasts Seguidos e Posição dos Episódios

@MainActor
final class PodcastStore: ObservableObject {
  static let shared = PodcastStore()

  @Published private(set) var followed: [PodcastShow] = []
  @Published private(set) var progressById: [String: PodcastProgress] = [:]

  private let followKey = "lume.podcasts.followed.v1"
  private let progressKey = "lume.podcasts.progress.v1"
  private var lastDiskSave: Date = .distantPast

  private init() {
    if let data = UserDefaults.standard.data(forKey: followKey),
       let list = try? JSONDecoder().decode([PodcastShow].self, from: data) {
      followed = list
    }
    if let data = UserDefaults.standard.data(forKey: progressKey),
       let map = try? JSONDecoder().decode([String: PodcastProgress].self, from: data) {
      progressById = map
    }
  }

  func isFollowing(_ showId: String) -> Bool {
    followed.contains(where: { $0.id == showId })
  }

  func toggleFollow(_ show: PodcastShow) {
    Haptics.selection()
    if let idx = followed.firstIndex(where: { $0.id == show.id }) {
      followed.remove(at: idx)
    } else {
      followed.insert(show, at: 0)
    }
    if let data = try? JSONEncoder().encode(followed) {
      UserDefaults.standard.set(data, forKey: followKey)
    }
  }

  func savedPosition(for episodeId: String) -> Double {
    guard let p = progressById[episodeId], !p.played else { return 0 }
    return p.position > 5 ? p.position : 0
  }

  func recordProgress(episodeId: String, position: Double, duration: Double, forceSave: Bool = false) {
    guard position.isFinite, duration.isFinite, duration > 15 else { return }
    let played = position >= duration * 0.92
    let existing = progressById[episodeId]
    if !forceSave, let ex = existing, abs(ex.position - position) < 4.5, ex.played == played { return }
    progressById[episodeId] = PodcastProgress(
      position: played ? duration : position,
      duration: duration,
      played: played,
      updatedAt: Date()
    )
    if progressById.count > 400 {
      let drop = progressById.sorted { $0.value.updatedAt < $1.value.updatedAt }.prefix(80).map(\.key)
      for k in drop { progressById.removeValue(forKey: k) }
    }
    if forceSave || Date().timeIntervalSince(lastDiskSave) >= 5 {
      lastDiskSave = Date()
      if let data = try? JSONEncoder().encode(progressById) {
        UserDefaults.standard.set(data, forKey: progressKey)
      }
    }
  }

  func markPlayed(_ episodeId: String, played: Bool) {
    let prev = progressById[episodeId]
    let dur = prev?.duration ?? 1
    progressById[episodeId] = PodcastProgress(
      position: played ? dur : 0,
      duration: dur,
      played: played,
      updatedAt: Date()
    )
    if let data = try? JSONEncoder().encode(progressById) {
      UserDefaults.standard.set(data, forKey: progressKey)
    }
  }
}

// MARK: - Dupla de Cartões Liquid Glass no Início (Rádios Ao Vivo | Podcasts)

struct RadioAndPodcastsHomeRow: View {
  @ObservedObject private var app = AppModel.shared

  var body: some View {
    HStack(spacing: 12) {
      Button {
        Haptics.medium()
        app.push(.worldRadio)
      } label: {
        VStack(alignment: .leading, spacing: 10) {
          HStack {
            ZStack {
              Circle()
                .fill(Theme.prismDiagonal)
                .frame(width: 42, height: 42)
                .shadow(color: Theme.rose.opacity(0.32), radius: 8, y: 3)
              Image(systemName: "dot.radiowaves.left.and.right")
                .font(.system(size: 18, weight: .bold))
                .foregroundStyle(Theme.onPrism)
            }
            Spacer(minLength: 4)
            HStack(spacing: 4) {
              Circle().fill(Theme.rose).frame(width: 6, height: 6)
              Text(L("AO VIVO"))
                .font(Theme.font(9, .heavy))
                .tracking(0.5)
                .foregroundStyle(Theme.rose)
            }
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(Theme.rose.opacity(0.16), in: Capsule())
          }

          VStack(alignment: .leading, spacing: 2) {
            Text(L("Rádios Ao Vivo"))
              .font(Theme.font(15.5, .bold))
              .foregroundStyle(Theme.text)
              .lineLimit(1)
            Text(L("100.000+ emissoras"))
              .font(Theme.font(12, .medium))
              .foregroundStyle(Theme.secondary)
              .lineLimit(1)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .glass(22, interactive: true)
      }
      .buttonStyle(PressableStyle(scale: 0.97))

      Button {
        Haptics.medium()
        app.push(.podcasts)
      } label: {
        VStack(alignment: .leading, spacing: 10) {
          HStack {
            ZStack {
              Circle()
                .fill(LinearGradient(colors: [Theme.lavender, Theme.rose], startPoint: .topLeading, endPoint: .bottomTrailing))
                .frame(width: 42, height: 42)
                .shadow(color: Theme.lavender.opacity(0.35), radius: 8, y: 3)
              Image(systemName: "mic.fill")
                .font(.system(size: 18, weight: .bold))
                .foregroundStyle(.white)
            }
            Spacer(minLength: 4)
            Text(L("MUNDIAIS"))
              .font(Theme.font(9, .heavy))
              .tracking(0.5)
              .foregroundStyle(Theme.lavender)
              .padding(.horizontal, 7)
              .padding(.vertical, 3)
              .background(Theme.lavender.opacity(0.16), in: Capsule())
          }

          VStack(alignment: .leading, spacing: 2) {
            Text(L("Podcasts"))
              .font(Theme.font(15.5, .bold))
              .foregroundStyle(Theme.text)
              .lineLimit(1)
            Text(L("Milhões por idioma"))
              .font(Theme.font(12, .medium))
              .foregroundStyle(Theme.secondary)
              .lineLimit(1)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .glass(22, interactive: true)
      }
      .buttonStyle(PressableStyle(scale: 0.97))
    }
    .padding(.horizontal, 20)
  }
}

// MARK: - Tela Principal de Podcasts (Idiomas · Categorias · Busca · Seguindo · RSS)

struct PodcastsHubView: View {
  @ObservedObject private var store = PodcastStore.shared
  @ObservedObject private var app = AppModel.shared

  @State private var selectedLang: String = {
    let cur = RegionService.storefront.lowercased()
    return PodcastsService.languages.contains(where: { $0.id == cur }) ? cur : "br"
  }()
  @State private var selectedCategory = ""
  @State private var searchText = ""
  @State private var shows: [PodcastShow] = []
  @State private var loading = false
  @State private var searchTask: Task<Void, Never>?
  @State private var showRSSAlert = false
  @State private var rssInput = ""
  @State private var importingRSS = false

  private let columns = [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)]

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 20) {
        // Campo de busca + botão RSS
        HStack(spacing: 10) {
          HStack(spacing: 10) {
            Image(systemName: "magnifyingglass")
              .font(.system(size: 16, weight: .semibold))
              .foregroundStyle(Theme.secondary)
            TextField(L("Buscar podcasts no mundo todo…"), text: $searchText)
              .font(Theme.font(15))
              .foregroundStyle(Theme.text)
              .submitLabel(.search)
              .onSubmit { reload() }
              .onChange(of: searchText) { _, val in
                searchTask?.cancel()
                searchTask = Task {
                  try? await Task.sleep(for: .milliseconds(val.isEmpty ? 40 : 380))
                  guard !Task.isCancelled else { return }
                  await fetchShows()
                }
              }
            if !searchText.isEmpty {
              Button {
                searchText = ""
                reload()
              } label: {
                Image(systemName: "xmark.circle.fill")
                  .foregroundStyle(Theme.tertiary)
              }
            }
          }
          .padding(.horizontal, 14)
          .frame(height: 46)
          .glass(16)

          Button {
            Haptics.light()
            rssInput = ""
            showRSSAlert = true
          } label: {
            Image(systemName: "link.badge.plus")
              .font(.system(size: 17, weight: .semibold))
              .foregroundStyle(Theme.text)
              .frame(width: 46, height: 46)
              .glass(16, interactive: true)
          }
          .accessibilityLabel(L("Adicionar podcast por link RSS"))
        }
        .padding(.horizontal, 20)

        // Seletor de Idioma / País
        VStack(alignment: .leading, spacing: 8) {
          Text(L("Idioma"))
            .font(Theme.font(12, .semibold))
            .foregroundStyle(Theme.secondary)
            .padding(.horizontal, 20)
          ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
              ForEach(PodcastsService.languages) { lang in
                let active = selectedLang == lang.id
                Button {
                  Haptics.selection()
                  selectedLang = lang.id
                  reload()
                } label: {
                  HStack(spacing: 5) {
                    Text(lang.flag).font(.system(size: 14))
                    Text(L(lang.name))
                      .font(Theme.font(13, active ? .bold : .medium))
                  }
                  .foregroundStyle(active ? Theme.onPrism : Theme.text)
                  .padding(.horizontal, 12)
                  .padding(.vertical, 8)
                  .background {
                    if active {
                      Capsule().fill(Theme.prismDiagonal)
                    } else {
                      Capsule().fill(Theme.fill)
                    }
                  }
                  .overlay(Capsule().strokeBorder(active ? .clear : Theme.hairline, lineWidth: 1))
                }
                .buttonStyle(.plain)
              }
            }
            .padding(.horizontal, 20)
          }
        }

        // Categorias (só quando não está buscando)
        if searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
          ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
              ForEach(PodcastsService.categories) { cat in
                let active = selectedCategory == cat.id
                Button {
                  Haptics.selection()
                  selectedCategory = cat.id
                  reload()
                } label: {
                  Text(L(cat.title))
                    .font(Theme.font(13, active ? .bold : .medium))
                    .foregroundStyle(active ? Theme.accent : Theme.secondary)
                    .padding(.horizontal, 13)
                    .padding(.vertical, 7)
                    .background(Capsule().fill(active ? Theme.accent.opacity(0.15) : Theme.fill))
                    .overlay(Capsule().strokeBorder(active ? Theme.accent.opacity(0.45) : Theme.hairline, lineWidth: 1))
                }
                .buttonStyle(.plain)
              }
            }
            .padding(.horizontal, 20)
          }
        }

        // Meus Podcasts (Seguindo)
        if !store.followed.isEmpty && searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
          VStack(alignment: .leading, spacing: 10) {
            SectionHeader(title: L("Meus Podcasts"), subtitle: L("Programas que você segue"))
              .padding(.horizontal, 20)
            ScrollView(.horizontal, showsIndicators: false) {
              HStack(alignment: .top, spacing: 14) {
                ForEach(store.followed) { show in
                  Button {
                    Haptics.light()
                    app.push(.podcastDetail(show))
                  } label: {
                    VStack(alignment: .leading, spacing: 6) {
                      ArtworkImage(url: show.artworkURL, cornerRadius: 16, maxPixel: 300, placeholderIcon: "mic.fill")
                        .frame(width: 118, height: 118)
                        .shadow(color: .black.opacity(0.2), radius: 8, y: 4)
                      Text(show.title)
                        .font(Theme.font(13.5, .semibold))
                        .foregroundStyle(Theme.text)
                        .lineLimit(1)
                        .frame(width: 118, alignment: .leading)
                      Text(show.author)
                        .font(Theme.font(11.5))
                        .foregroundStyle(Theme.secondary)
                        .lineLimit(1)
                        .frame(width: 118, alignment: .leading)
                    }
                  }
                  .buttonStyle(PressableStyle(scale: 0.96))
                }
              }
              .padding(.horizontal, 20)
            }
          }
        }

        // Grade de Podcasts
        VStack(alignment: .leading, spacing: 12) {
          let langTitle = PodcastsService.languages.first(where: { $0.id == selectedLang })?.name ?? ""
          let catTitle = PodcastsService.categories.first(where: { $0.id == selectedCategory })?.title ?? "Top"
          SectionHeader(
            title: searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
              ? (selectedCategory.isEmpty ? L("Top Podcasts") : L(catTitle))
              : L("Resultados"),
            subtitle: searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
              ? L(langTitle)
              : searchText
          )
          .padding(.horizontal, 20)

          if loading && shows.isEmpty {
            HStack(spacing: 10) {
              ProgressView().controlSize(.small)
              Text(L("Carregando podcasts…"))
                .font(Theme.font(14))
                .foregroundStyle(Theme.secondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 44)
          } else if shows.isEmpty {
            EmptyStateView(icon: "mic.slash", title: L("Nenhum podcast encontrado"), message: L("Tente outro termo ou mude o idioma acima."))
              .padding(.top, 20)
          } else {
            LazyVGrid(columns: columns, spacing: 16) {
              ForEach(shows) { show in
                podcastCard(show)
              }
            }
            .padding(.horizontal, 20)
          }
        }

        Text(L("Diretório aberto de Podcasts & RSS públicos · Milhões de programas no mundo"))
          .font(Theme.font(11.5))
          .foregroundStyle(Theme.tertiary)
          .frame(maxWidth: .infinity)
          .multilineTextAlignment(.center)
          .padding(.horizontal, 24)
          .padding(.top, 6)
      }
      .padding(.top, 10)
      .padding(.bottom, 28)
    }
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L("Podcasts"), alwaysShowTitle: true)
    .task {
      if shows.isEmpty { await fetchShows() }
    }
    .alert(L("Adicionar podcast por RSS"), isPresented: $showRSSAlert) {
      TextField("https://exemplo.com/feed.xml", text: $rssInput)
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
      Button(L("Adicionar")) {
        let url = rssInput
        Task {
          importingRSS = true
          if let (show, _) = await PodcastsService.shared.importCustomRSS(url) {
            PodcastStore.shared.toggleFollow(show)
            app.showToast(L("Podcast adicionado"))
            app.push(.podcastDetail(show))
          } else {
            app.showToast(L("Não foi possível ler este link RSS"))
          }
          importingRSS = false
        }
      }
      Button(L("Cancelar"), role: .cancel) {}
    } message: {
      Text(L("Cole o endereço do feed RSS público do podcast."))
    }
  }

  private func podcastCard(_ show: PodcastShow) -> some View {
    let following = store.isFollowing(show.id)
    return Button {
      Haptics.light()
      app.push(.podcastDetail(show))
    } label: {
      VStack(alignment: .leading, spacing: 8) {
        ZStack(alignment: .topTrailing) {
          ArtworkImage(url: show.artworkURL, cornerRadius: 16, maxPixel: 360, placeholderIcon: "mic.fill")
            .aspectRatio(1, contentMode: .fit)
            .shadow(color: .black.opacity(0.2), radius: 10, y: 5)
          if following {
            Image(systemName: "checkmark.circle.fill")
              .font(.system(size: 20))
              .foregroundStyle(Theme.accent)
              .background(Circle().fill(Theme.canvas).padding(2))
              .padding(8)
          }
        }
        VStack(alignment: .leading, spacing: 2) {
          Text(show.title)
            .font(Theme.font(14.5, .bold))
            .foregroundStyle(Theme.text)
            .lineLimit(2)
            .multilineTextAlignment(.leading)
          Text(show.author.isEmpty ? show.genre : show.author)
            .font(Theme.font(12))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(10)
      .glass(20, interactive: true)
    }
    .buttonStyle(PressableStyle(scale: 0.97))
  }

  private func reload() {
    searchTask?.cancel()
    searchTask = Task { await fetchShows() }
  }

  private func fetchShows() async {
    loading = true
    let list = await PodcastsService.shared.shows(country: selectedLang, genreId: selectedCategory, query: searchText)
    guard !Task.isCancelled else { return }
    shows = list
    loading = false
  }
}

// MARK: - Tela do Podcast (Capa HD · Seguir · Episódios · Progresso · Offline)

struct PodcastDetailView: View {
  let initialShow: PodcastShow

  @ObservedObject private var podStore = PodcastStore.shared
  @ObservedObject private var libStore = LibraryStore.shared
  @ObservedObject private var dl = DownloadManager.shared
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var app = AppModel.shared

  @State private var show: PodcastShow
  @State private var episodes: [PodcastEpisode] = []
  @State private var oldestFirst = false
  @State private var loading = true
  @State private var failed = false

  private var chronologicalQueueEpisodes: [PodcastEpisode] {
    PodcastRSSParser.chronologicalEpisodes(episodes)
  }

  private var displayedEpisodes: [PodcastEpisode] {
    let chrono = chronologicalQueueEpisodes
    return oldestFirst ? chrono : Array(chrono.reversed())
  }

  init(show: PodcastShow) {
    self.initialShow = show
    self._show = State(initialValue: show)
  }

  var body: some View {
    LumeScroll {
      VStack(spacing: 0) {
        // Cabeçalho do programa
        VStack(spacing: 10) {
          ArtworkImage(url: show.artworkURL, cornerRadius: 22, maxPixel: 600, placeholderIcon: "mic.fill")
            .frame(width: 210, height: 210)
            .shadow(color: .black.opacity(0.28), radius: 22, y: 12)
            .padding(.top, 10)

          Text(show.title)
            .font(Theme.font(23, .bold))
            .foregroundStyle(Theme.text)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 24)

          if !show.author.isEmpty {
            Text(show.author)
              .font(Theme.font(14.5, .medium))
              .foregroundStyle(Theme.secondary)
          }

          if !show.genre.isEmpty || !episodes.isEmpty {
            let meta = [show.genre, episodes.isEmpty ? "" : L("{0} episódios", episodes.count)].filter { !$0.isEmpty }.joined(separator: " · ")
            Text(meta)
              .font(Theme.font(12.5))
              .foregroundStyle(Theme.tertiary)
          }

          // Ações: Ouvir último + Seguir
          HStack(spacing: 12) {
            Button {
              if let target = oldestFirst ? displayedEpisodes.first : displayedEpisodes.first {
                playEpisode(target)
              }
            } label: {
              HStack(spacing: 8) {
                Image(systemName: "play.fill")
                Text(oldestFirst ? L("Ouvir 1º episódio") : L("Ouvir último"))
                  .font(Theme.font(15, .bold))
              }
              .foregroundStyle(Theme.onPrism)
              .frame(maxWidth: .infinity)
              .frame(height: 48)
              .background(Theme.prismDiagonal, in: Capsule())
            }
            .buttonStyle(PressableStyle(scale: 0.97))
            .disabled(episodes.isEmpty)
            .opacity(episodes.isEmpty ? 0.5 : 1)

            let following = podStore.isFollowing(show.id)
            Button {
              podStore.toggleFollow(show)
              app.showToast(following ? L("Deixou de seguir") : L("Seguindo podcast"))
            } label: {
              HStack(spacing: 6) {
                Image(systemName: following ? "checkmark" : "plus")
                Text(following ? L("Seguindo") : L("Seguir"))
                  .font(Theme.font(14.5, .semibold))
              }
              .foregroundStyle(following ? Theme.accent : Theme.text)
              .padding(.horizontal, 18)
              .frame(height: 48)
              .glassCapsule(interactive: true)
            }
            .buttonStyle(PressableStyle(scale: 0.96))
          }
          .padding(.horizontal, 20)
          .padding(.top, 8)

          if !show.summary.isEmpty {
            Text(show.summary)
              .font(Theme.font(13.5))
              .foregroundStyle(Theme.secondary)
              .lineLimit(4)
              .multilineTextAlignment(.leading)
              .frame(maxWidth: .infinity, alignment: .leading)
              .padding(.horizontal, 20)
              .padding(.top, 6)
          }
        }

        // Lista de episódios
        VStack(alignment: .leading, spacing: 12) {
          HStack(alignment: .center) {
            SectionHeader(title: L("Episódios"))
            Spacer(minLength: 8)
            if episodes.count > 1 {
              Button {
                Haptics.selection()
                oldestFirst.toggle()
              } label: {
                HStack(spacing: 4) {
                  Image(systemName: "arrow.up.arrow.down")
                    .font(.system(size: 11, weight: .semibold))
                  Text(oldestFirst ? L("Do 1º episódio") : L("Mais novos"))
                    .font(Theme.font(12, .semibold))
                }
                .foregroundStyle(Theme.accent)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .glassCapsule(interactive: true)
              }
              .buttonStyle(.plain)
            }
          }
          .padding(.horizontal, 20)
          .padding(.top, 22)

          if loading {
            HStack(spacing: 10) {
              ProgressView().controlSize(.small)
              Text(L("Carregando episódios do feed RSS…"))
                .font(Theme.font(14))
                .foregroundStyle(Theme.secondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 36)
          } else if failed || episodes.isEmpty {
            EmptyStateView(icon: "antenna.radiowaves.left.and.right.slash", title: L("Feed indisponível"), message: L("Não foi possível carregar os episódios deste podcast agora."))
              .padding(.top, 16)
          } else {
            let shown = displayedEpisodes
            LazyVStack(spacing: 0) {
              ForEach(Array(shown.enumerated()), id: \.element.id) { idx, ep in
                episodeRow(ep)
                if idx < shown.count - 1 {
                  Divider().overlay(Theme.hairline).padding(.horizontal, 20)
                }
              }
            }
          }
        }
      }
      .padding(.bottom, 30)
    }
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: show.title, threshold: 230)
    .task {
      loading = true
      if let (updatedShow, eps) = await PodcastsService.shared.loadEpisodes(for: show) {
        show = updatedShow
        episodes = eps
        failed = eps.isEmpty
      } else {
        failed = true
      }
      loading = false
    }
  }

  private func episodeRow(_ ep: PodcastEpisode) -> some View {
    let active = player.currentTrack?.id == ep.id
    let prog = podStore.progressById[ep.id]
    let isDownloaded = libStore.isDownloaded(ep.id)
    let dlState = dl.statesById[ep.id]

    return VStack(alignment: .leading, spacing: 8) {
      HStack(alignment: .top, spacing: 12) {
        Button {
          playEpisode(ep)
        } label: {
          VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
              if !ep.pubDateText.isEmpty {
                Text(ep.pubDateText)
                  .font(Theme.font(11.5, .medium))
                  .foregroundStyle(Theme.tertiary)
              }
              if ep.duration > 0 {
                Text("· \(formatDuration(ep.duration))")
                  .font(Theme.font(11.5, .medium))
                  .foregroundStyle(Theme.tertiary)
              }
              if prog?.played == true {
                HStack(spacing: 3) {
                  Image(systemName: "checkmark.circle.fill")
                  Text(L("Ouvido"))
                }
                .font(Theme.font(11, .semibold))
                .foregroundStyle(.green)
              }
            }

            Text(ep.title)
              .font(Theme.font(15.5, .bold))
              .foregroundStyle(active ? Theme.accent : Theme.text)
              .lineLimit(2)
              .multilineTextAlignment(.leading)

            if !ep.summary.isEmpty {
              Text(ep.summary)
                .font(Theme.font(13))
                .foregroundStyle(Theme.secondary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)
            }
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)

        // Botões de ação: Play + Download offline
        VStack(spacing: 8) {
          Button {
            playEpisode(ep)
          } label: {
            Image(systemName: active && player.isPlaying ? "pause.circle.fill" : "play.circle.fill")
              .font(.system(size: 32))
              .foregroundStyle(active ? Theme.accent : Theme.text)
          }
          .buttonStyle(.plain)

          Button {
            Haptics.light()
            if isDownloaded {
              libStore.removeDownload(ep.id)
              app.showToast(L("Download removido"))
            } else if dlState?.isActive == true {
              dl.cancel(ep.id)
            } else {
              dl.download(ep.asTrack(show: show))
              app.showToast(L("Baixando episódio…"))
            }
          } label: {
            if dlState?.isActive == true {
              ProgressView().controlSize(.mini).frame(width: 28, height: 28)
            } else {
              Image(systemName: isDownloaded ? "checkmark.circle.fill" : "arrow.down.circle")
                .font(.system(size: 19, weight: .semibold))
                .foregroundStyle(isDownloaded ? Theme.accent : Theme.secondary)
                .frame(width: 28, height: 28)
            }
          }
          .buttonStyle(.plain)
          .accessibilityLabel(isDownloaded ? L("Remover download") : L("Baixar episódio"))
        }
      }

      // Barra de progresso quando parcialmente ouvido
      if let p = prog, !p.played, p.position > 5, p.duration > 15 {
        let frac = min(1, max(0, p.position / p.duration))
        let rem = max(0, p.duration - p.position)
        HStack(spacing: 8) {
          GeometryReader { g in
            ZStack(alignment: .leading) {
              Capsule().fill(Theme.fill)
              Capsule().fill(Theme.accent).frame(width: g.size.width * frac)
            }
          }
          .frame(height: 4)
          Text(L("Faltam {0}", formatDuration(rem)))
            .font(Theme.font(11, .medium))
            .foregroundStyle(Theme.accent)
            .monospacedDigit()
        }
      }
    }
    .padding(.horizontal, 20)
    .padding(.vertical, 12)
  }

  private func playEpisode(_ ep: PodcastEpisode) {
    Haptics.medium()
    let tr = ep.asTrack(show: show)
    if player.currentTrack?.id == tr.id {
      player.togglePlayPause()
      return
    }
    // Fila SEMPRE em ordem cronológica (Cap 1 → Cap 2 → Cap 3): terminar o Cap 2 sempre avança para o Cap 3!
    let queue = chronologicalQueueEpisodes.map { $0.asTrack(show: show) }
    player.play(tr, in: queue, context: show.title)
    if !app.showCarMode {
      app.showPlayer = true
    }
  }

  private func formatDuration(_ secs: Double) -> String {
    let total = Int(secs)
    let h = total / 3600
    let m = (total % 3600) / 60
    if h > 0 { return "\(h)h \(m)min" }
    return "\(max(1, m)) min"
  }
}
