import Foundation

/// Core domain models for Lume Music (Codable, Hashable, lightweight).
struct Track: Identifiable, Codable, Hashable {
  var id: String
  var videoId: String?
  var title: String
  var artist: String
  var album: String
  var duration: Double
  var artworkURL: String
  var animatedArtworkURL: String?
  var sourceService: String
  var isExplicit: Bool
  var radioGenre: String? = nil

  init(
    id: String? = nil,
    videoId: String? = nil,
    title: String,
    artist: String,
    album: String = "",
    duration: Double = 0,
    artworkURL: String = "",
    animatedArtworkURL: String? = nil,
    sourceService: String = "Lume",
    isExplicit: Bool = false
  ) {
    let cleanId = id ?? videoId ?? Self.stableId(title: title, artist: artist)
    self.id = cleanId
    self.videoId = videoId
    self.title = title.trimmingCharacters(in: .whitespacesAndNewlines)
    self.artist = artist.trimmingCharacters(in: .whitespacesAndNewlines)
    self.album = album.trimmingCharacters(in: .whitespacesAndNewlines)
    self.duration = max(0, duration)
    self.artworkURL = artworkURL
    self.animatedArtworkURL = animatedArtworkURL
    self.sourceService = sourceService
    self.isExplicit = isExplicit
  }

  static func stableId(title: String, artist: String) -> String {
    let raw = "\(artist.lowercased().trimmingCharacters(in: .whitespacesAndNewlines))::\(title.lowercased().trimmingCharacters(in: .whitespacesAndNewlines))"
    var h: UInt64 = 14695981039346656037
    for b in raw.utf8 { h ^= UInt64(b); h &*= 1099511628211 }
    return String(format: "tr_%016llx", h)
  }

  // Windows omite false e campos vazios. Não rejeitar uma biblioteca inteira por isso.
  init(from decoder: Decoder) throws {
    let c = try decoder.container(keyedBy: CodingKeys.self)
    self.init(id: try c.decode(String.self, forKey: .id),
              videoId: try c.decodeIfPresent(String.self, forKey: .videoId),
              title: try c.decode(String.self, forKey: .title),
              artist: try c.decode(String.self, forKey: .artist),
              album: try c.decodeIfPresent(String.self, forKey: .album) ?? "",
              duration: try c.decodeIfPresent(Double.self, forKey: .duration) ?? 0,
              artworkURL: try c.decodeIfPresent(String.self, forKey: .artworkURL) ?? "",
              animatedArtworkURL: try c.decodeIfPresent(String.self, forKey: .animatedArtworkURL),
              sourceService: try c.decodeIfPresent(String.self, forKey: .sourceService) ?? "Lume",
              isExplicit: try c.decodeIfPresent(Bool.self, forKey: .isExplicit) ?? false)
    radioGenre = try c.decodeIfPresent(String.self, forKey: .radioGenre)
  }

  var searchQuery: String {
    artist.isEmpty ? title : "\(title) \(artist)"
  }

  var formattedDuration: String {
    guard duration > 0 else { return "" }
    let s = Int(duration.rounded())
    return String(format: "%d:%02d", s / 60, s % 60)
  }
}

struct AlbumShowcase: Identifiable, Codable, Hashable {
  var id: String
  var title: String
  var artist: String
  var artworkURL: String
  var animatedArtworkURL: String?
  var year: String
  var genre: String
  var tracks: [Track]
  var releaseDate: String? = nil   // "2026-11-20"
  var kind: String? = nil          // "Álbum", "Single", "EP"
  var deezerId: Int? = nil
  var itunesId: Int? = nil
}

struct MusicPlaylist: Identifiable, Codable, Hashable {
  var id: String
  var name: String
  var subtitle: String
  var artworkURL: String
  var trackIds: [String]
  var sourceBadge: String
  var createdAt: Date
  /// 5.2: última alteração (nome ou faixas). Opcional para ler bibliotecas antigas; o LibraryStore preenche.
  var updatedAt: Date?
  var partial: Bool?

  init(
    id: String = UUID().uuidString,
    name: String,
    subtitle: String = "",
    artworkURL: String = "",
    trackIds: [String] = [],
    sourceBadge: String = "Lume",
    createdAt: Date = Date(),
    updatedAt: Date? = nil,
    partial: Bool? = nil
  ) {
    self.partial = partial
    self.updatedAt = updatedAt
    self.id = id
    self.name = name
    self.subtitle = subtitle
    self.artworkURL = artworkURL
    self.trackIds = trackIds
    self.sourceBadge = sourceBadge
    self.createdAt = createdAt
  }
}

struct LyricLine: Identifiable, Codable, Hashable {
  var id: Int
  var time: Double
  var text: String
  var translated: String?
}

struct LyricsBundle: Codable, Hashable {
  var trackKey: String
  var synced: Bool
  var lines: [LyricLine]
  var source: String
  var translatedToPT: Bool
  var translatedLang: String? = nil

  var effectiveTranslatedLang: String? {
    if let translatedLang, !translatedLang.isEmpty { return translatedLang }
    return translatedToPT ? "pt" : nil
  }

  init(trackKey: String, synced: Bool, lines: [LyricLine], source: String, translatedToPT: Bool, translatedLang: String? = nil) {
    self.trackKey = trackKey
    self.synced = synced
    self.lines = lines
    self.source = source
    self.translatedToPT = translatedToPT
    self.translatedLang = translatedLang
  }

  enum CodingKeys: String, CodingKey {
    case trackKey, synced, lines, source, translatedToPT, translatedLang
  }

  init(from decoder: Decoder) throws {
    let c = try decoder.container(keyedBy: CodingKeys.self)
    trackKey = try c.decode(String.self, forKey: .trackKey)
    synced = try c.decode(Bool.self, forKey: .synced)
    lines = try c.decode([LyricLine].self, forKey: .lines)
    source = try c.decode(String.self, forKey: .source)
    translatedToPT = (try? c.decodeIfPresent(Bool.self, forKey: .translatedToPT)) ?? false
    translatedLang = try? c.decodeIfPresent(String.self, forKey: .translatedLang)
  }
}

enum VisualizerStyle: String, CaseIterable, Codable, Identifiable {
  // Raw values are persisted in the library snapshot — never rename them.
  case ares = "Ondas Ares"
  case aurora = "Espectro"
  case orb = "Orbe"
  case solarRing = "Anel Solar"
  case oscilloscope = "Osciloscópio"
  case nebula = "Nebulosa"
  case off = "Desligado"
  // 6.4
  case pulse = "Pulso"
  case horizon = "Horizonte"

  var id: String { rawValue }
  var title: String {
    switch self {
    case .ares: return L("Ondas Líquidas")
    case .aurora: return L("Espectro")
    case .orb: return L("Orbe")
    case .solarRing: return L("Anel Solar")
    case .oscilloscope: return L("Osciloscópio")
    case .nebula: return L("Nebulosa")
    case .off: return L("Desligado")
    case .pulse: return L("Pulso")
    case .horizon: return L("Horizonte")
    }
  }
  var icon: String {
    switch self {
    case .ares: return "water.waves"
    case .aurora: return "chart.bar.fill"
    case .orb: return "circle.hexagongrid.fill"
    case .solarRing: return "sun.max.circle.fill"
    case .oscilloscope: return "waveform.path.ecg"
    case .nebula: return "sparkles"
    case .off: return "eye.slash"
    case .pulse: return "dot.radiowaves.left.and.right"
    case .horizon: return "mountain.2.fill"
    }
  }
  /// 5.0: "Anel Solar" duplicava o Orbe (e era o mais pesado) — saiu do menu. O raw value continua
  /// válido no disco e é mapeado para o Orbe; "Desligado" vira as Ondas Líquidas no palco.
  static var activeStyles: [VisualizerStyle] { [.ares, .aurora, .orb, .oscilloscope, .nebula, .pulse, .horizon] }
  var resolved: VisualizerStyle {
    switch self {
    case .solarRing: return .orb
    case .off: return .ares
    default: return self
    }
  }
}

/// Arte mostrada na tela de bloqueio / Central de Controle (MPNowPlayingInfo).
enum LockArtStyle: String, CaseIterable, Identifiable {
  // Raw values persistidos em UserDefaults ("lume.lockArtStyle") — não renomear.
  case automatic = "auto"
  case cover = "capa"
  case vinyl = "vinil"
  case cassette = "k7"

  var id: String { rawValue }
  var title: String {
    switch self {
    case .automatic: return L("Automático")
    case .cover: return L("Capa")
    case .vinyl: return L("Vinil")
    case .cassette: return L("Fita K7")
    }
  }
}

enum TurntableFinish: String, CaseIterable, Codable, Identifiable {
  case obsidian = "Obsidian Pro"
  case silver = "Prata Estúdio"
  case walnut = "Nogueira Vintage"
  case gold = "Titânio Dourado"

  var id: String { rawValue }
  /// Nome mostrado na interface (traduzido); o rawValue é persistido e não muda.
  var label: String {
    switch self {
    case .obsidian: return L("Obsidian Pro")
    case .silver: return L("Prata Estúdio")
    case .walnut: return L("Nogueira Vintage")
    case .gold: return L("Titânio Dourado")
    }
  }
  var shaderIndex: Float {
    switch self {
    case .silver: return 0
    case .obsidian: return 1
    case .walnut: return 2
    case .gold: return 3
    }
  }
  var isDarkChassis: Bool {
    switch self {
    case .obsidian, .walnut: return true
    case .silver, .gold: return false
    }
  }
}

enum VinylEdition: String, CaseIterable, Codable, Identifiable {
  case classicBlack = "Preto 180g"
  case prismCrystal = "Cristal Prisma"
  case limitedGold = "Ouro Limitado"
  case whiteMarble = "Mármore Branco"

  var id: String { rawValue }
  /// Nome mostrado na interface (traduzido); o rawValue é persistido e não muda.
  var label: String {
    switch self {
    case .classicBlack: return L("Preto 180g")
    case .prismCrystal: return L("Cristal Prisma")
    case .limitedGold: return L("Ouro Limitado")
    case .whiteMarble: return L("Mármore Branco")
    }
  }
  var shaderIndex: Float {
    switch self {
    case .classicBlack: return 0
    case .prismCrystal: return 1
    case .limitedGold: return 2
    case .whiteMarble: return 3
    }
  }
}

enum CassetteStyle: String, CaseIterable, Codable, Identifiable {
  case smokedStudio = "Fumê Estúdio"
  case crystalClear = "Cristal Transparente"
  case metallicChrome = "Cromo Metálico"
  case vintageCream = "Vintage Creme"

  var id: String { rawValue }
  /// Nome mostrado na interface (traduzido); o rawValue é persistido e não muda.
  var label: String {
    switch self {
    case .smokedStudio: return L("Fumê Estúdio")
    case .crystalClear: return L("Cristal Transparente")
    case .metallicChrome: return L("Cromo Metálico")
    case .vintageCream: return L("Vintage Creme")
    }
  }
}

enum RepeatMode: String, Codable {
  case off, all, one
  var next: RepeatMode {
    switch self {
    case .off: return .all
    case .all: return .one
    case .one: return .off
    }
  }
  var icon: String {
    switch self {
    case .off: return "repeat"
    case .all: return "repeat"
    case .one: return "repeat.1"
    }
  }
}

enum SoundProfile: String, CaseIterable, Codable, Identifiable {
  case natural = "Natural"
  case bass = "Grave Intenso"
  case vocal = "Voz & Karaokê"
  case cinema = "Cinema 3D"
  case night = "Modo Noite"
  case custom = "Personalizado"

  var id: String { rawValue }
  /// Nome mostrado na interface (traduzido); o rawValue é persistido e não muda.
  var label: String {
    switch self {
    case .natural: return L("Natural")
    case .bass: return L("Grave Intenso")
    case .vocal: return L("Voz & Karaokê")
    case .cinema: return L("Cinema 3D")
    case .night: return L("Modo Noite")
    case .custom: return L("Personalizado")
    }
  }
  var subtitle: String {
    switch self {
    case .natural: return L("Equilíbrio fiel ao estúdio")
    case .bass: return L("Sub-graves encorpados e pulsantes")
    case .vocal: return L("Voz em destaque para acompanhar letras")
    case .cinema: return L("Palco amplo e espacial")
    case .night: return L("Volume suave sem picos bruscos")
    case .custom: return L("Ajuste fino nas 5 bandas do equalizador")
    }
  }

  /// Ganho em dB para [60 Hz, 230 Hz, 910 Hz, 3.6 kHz, 14 kHz].
  var defaultGains: [Float] {
    switch self {
    case .natural: return [0, 0, 0, 0, 0]
    case .bass: return [6.5, 4.0, -0.5, 1.0, 2.5]
    case .vocal: return [-2.5, -0.5, 4.0, 4.5, 1.5]
    case .cinema: return [4.5, 1.5, -1.0, 3.0, 4.5]
    case .night: return [-3.0, 1.0, 2.0, 1.0, -2.5]
    case .custom: return [0, 0, 0, 0, 0]
    }
  }
}

enum SleepTimerOption: Int, CaseIterable, Identifiable {
  case off = 0
  case m15 = 15
  case m30 = 30
  case m45 = 45
  case m60 = 60
  case endOfTrack = -1

  var id: Int { rawValue }
  var label: String {
    switch self {
    case .off: return L("Desligado")
    case .m15: return L("15 minutos")
    case .m30: return L("30 minutos")
    case .m45: return L("45 minutos")
    case .m60: return L("1 hora")
    case .endOfTrack: return L("Fim desta faixa")
    }
  }
}

enum PlayerSurfaceTab: String, CaseIterable, Identifiable {
  case artwork = "Capa"
  case vinyl = "Vinil"
  case cassette = "K7"
  case waves = "Ondas"
  case lyrics = "Letra"

  var id: String { rawValue }
  /// Nome mostrado na interface (traduzido); o rawValue é persistido e não muda.
  var label: String {
    switch self {
    case .artwork: return L("Capa")
    case .vinyl: return L("Vinil")
    case .cassette: return L("K7")
    case .waves: return L("Ondas")
    case .lyrics: return L("Letra")
    }
  }
  var icon: String {
    switch self {
    case .artwork: return "square.fill"
    case .vinyl: return "record.circle"
    case .cassette: return "recordingtape"
    case .waves: return "waveform"
    case .lyrics: return "quote.bubble"
    }
  }
}

enum AppTab: String, CaseIterable, Identifiable {
  case home = "Início"
  case explore = "Explorar"
  case library = "Biblioteca"
  case search = "Buscar"

  var id: String { rawValue }
  /// Nome mostrado na interface (traduzido); o rawValue é persistido e não muda.
  var label: String {
    switch self {
    case .home: return L("Início")
    case .explore: return L("Explorar")
    case .library: return L("Biblioteca")
    case .search: return L("Buscar")
    }
  }
  var icon: String {
    switch self {
    case .home: return "house.fill"
    case .explore: return "sparkles"
    case .library: return "books.vertical.fill"
    case .search: return "magnifyingglass"
    }
  }
  static var bar: [AppTab] { [.home, .explore, .library] }
}

struct MoodCategory: Identifiable, Hashable, Codable {
  let id: String
  let title: String
  let query: String
  let icon: String
  let hexA: UInt32
  let hexB: UInt32

  /// Consulta de busca pelo país da pessoa: fora do Brasil, "brasil"/"bossa nova" saem e entra o nome do país (em inglês).
  var regionalQuery: String {
    guard RegionService.current != "br" else { return query }
    var q = query.replacingOccurrences(of: " internacional", with: "").replacingOccurrences(of: "bossa nova ", with: "")
    if q.contains(" brasil") {
      let cc = RegionService.current
      let en = cc == "world" ? "" : (Locale(identifier: "en").localizedString(forRegionCode: cc.uppercased()) ?? "")
      q = q.replacingOccurrences(of: " brasil", with: en.isEmpty ? "" : " \(en)")
    }
    return q
  }

  static let presets: [MoodCategory] = [
    MoodCategory(id: "sertanejo", title: N("Sertanejo"), query: "top sertanejo brasil sucessos 2026", icon: "guitars.fill", hexA: 0xFFB547, hexB: 0xD9534F),
    MoodCategory(id: "pop", title: N("Pop Hits"), query: "top pop hits 2026", icon: "star.fill", hexA: 0xFF6B8B, hexB: 0x7C3AED),
    MoodCategory(id: "rock", title: N("Rock"), query: "rock classics greatest hits", icon: "bolt.fill", hexA: 0xF97316, hexB: 0x991B1B),
    MoodCategory(id: "hiphop", title: N("Hip-Hop & Trap"), query: "hip hop trap hits 2026", icon: "headphones", hexA: 0x6366F1, hexB: 0xEC4899),
    MoodCategory(id: "mpb", title: N("MPB & Brasil"), query: "mpb pagode melhores musicas brasil", icon: "sun.max.fill", hexA: 0x10B981, hexB: 0x059669),
    MoodCategory(id: "eletronica", title: N("Eletrônica"), query: "electronic dance house hits 2026", icon: "waveform", hexA: 0x06B6D4, hexB: 0x3B82F6),
    MoodCategory(id: "lofi", title: N("Foco & Lo-Fi"), query: "lofi chill beats study focus", icon: "moon.stars.fill", hexA: 0x8B5CF6, hexB: 0x1E3A8A),
    MoodCategory(id: "treino", title: N("Treino"), query: "workout gym motivation music hits", icon: "flame.fill", hexA: 0xEF4444, hexB: 0xF59E0B),
  ]

  static let activities: [MoodCategory] = [
    MoodCategory(id: "act_treino", title: N("Treino & Academia"), query: "workout gym motivation music hits 2026", icon: "flame.fill", hexA: 0xEF4444, hexB: 0xF97316),
    MoodCategory(id: "act_foco", title: N("Foco & Estudo"), query: "lofi chill beats study focus instrumental", icon: "brain.head.profile", hexA: 0x6366F1, hexB: 0x1E3A8A),
    MoodCategory(id: "act_relax", title: N("Relaxar & Chill"), query: "acoustic chill vibes relax music", icon: "leaf.fill", hexA: 0x10B981, hexB: 0x047857),
    MoodCategory(id: "act_festa", title: N("Festa & Balada"), query: "party dance club hits remix 2026", icon: "sparkles", hexA: 0xEC4899, hexB: 0x8B5CF6),
    MoodCategory(id: "act_estrada", title: N("Estrada & Viagem"), query: "road trip feel good classics hits", icon: "car.fill", hexA: 0xF59E0B, hexB: 0xD97706),
    MoodCategory(id: "act_romance", title: N("Romântico"), query: "romantic love songs brasil internacional", icon: "heart.fill", hexA: 0xF43F5E, hexB: 0xBE123C),
    MoodCategory(id: "act_dormir", title: N("Dormir & Paz"), query: "ambient sleep calm piano rain", icon: "moon.stars.fill", hexA: 0x3B82F6, hexB: 0x1E1B4B),
    MoodCategory(id: "act_cafe", title: N("Café da Manhã"), query: "bossa nova morning coffee acoustic jazz", icon: "cup.and.saucer.fill", hexA: 0xFB923C, hexB: 0x9A3412),
  ]

  static let decades: [MoodCategory] = [
    MoodCategory(id: "dec_80s", title: N("Anos 80"), query: "80s greatest hits classics", icon: "recordingtape", hexA: 0xEC4899, hexB: 0x4F46E5),
    MoodCategory(id: "dec_90s", title: N("Anos 90"), query: "90s greatest hits rock pop brasil", icon: "record.circle", hexA: 0xF97316, hexB: 0x7C2D12),
    MoodCategory(id: "dec_00s", title: N("Anos 2000"), query: "2000s hits throwbacks pop rock", icon: "compactdisc", hexA: 0x06B6D4, hexB: 0x1D4ED8),
    MoodCategory(id: "dec_10s", title: N("Anos 2010"), query: "2010s biggest pop hits", icon: "music.quarternote.3", hexA: 0x8B5CF6, hexB: 0xDB2777),
  ]
}

// MARK: - Paradas por País & Gêneros (estilo Apple Music / Spotify / Amazon Music)

struct ChartCountry: Identifiable, Hashable, Codable {
  var id: String { code }
  let code: String          // Apple RSS storefront (ex. "br", "us", "jp")
  let ytmCode: String       // YouTube Music FEmusic_charts code
  let name: String
  let flag: String
  let region: String
  let hexA: UInt32
  let hexB: UInt32
  var localizedName: String { L(name) }
  var localizedRegion: String { L(region) }

  static let all: [ChartCountry] = [
    ChartCountry(code: "br", ytmCode: "BR", name: N("Brasil"), flag: "🇧🇷", region: N("América do Sul"), hexA: 0x10B981, hexB: 0x047857),
    ChartCountry(code: "us", ytmCode: "US", name: N("Estados Unidos"), flag: "🇺🇸", region: N("América do Norte"), hexA: 0x3B82F6, hexB: 0x1D4ED8),
    ChartCountry(code: "gb", ytmCode: "GB", name: N("Reino Unido"), flag: "🇬🇧", region: N("Europa"), hexA: 0x6366F1, hexB: 0xBE123C),
    ChartCountry(code: "pt", ytmCode: "PT", name: N("Portugal"), flag: "🇵🇹", region: N("Europa"), hexA: 0xEF4444, hexB: 0x059669),
    ChartCountry(code: "ar", ytmCode: "AR", name: N("Argentina"), flag: "🇦🇷", region: N("América do Sul"), hexA: 0x38BDF8, hexB: 0x0284C7),
    ChartCountry(code: "mx", ytmCode: "MX", name: N("México"), flag: "🇲🇽", region: N("América Latina"), hexA: 0x16A34A, hexB: 0xDC2626),
    ChartCountry(code: "co", ytmCode: "CO", name: N("Colômbia"), flag: "🇨🇴", region: N("América do Sul"), hexA: 0xF59E0B, hexB: 0x1D4ED8),
    ChartCountry(code: "es", ytmCode: "ES", name: N("Espanha"), flag: "🇪🇸", region: N("Europa"), hexA: 0xEA580C, hexB: 0xB91C1C),
    ChartCountry(code: "fr", ytmCode: "FR", name: N("França"), flag: "🇫🇷", region: N("Europa"), hexA: 0x2563EB, hexB: 0xE11D48),
    ChartCountry(code: "de", ytmCode: "DE", name: N("Alemanha"), flag: "🇩🇪", region: N("Europa"), hexA: 0xF59E0B, hexB: 0x374151),
    ChartCountry(code: "it", ytmCode: "IT", name: N("Itália"), flag: "🇮🇹", region: N("Europa"), hexA: 0x10B981, hexB: 0xDC2626),
    ChartCountry(code: "jp", ytmCode: "JP", name: N("Japão"), flag: "🇯🇵", region: N("Ásia"), hexA: 0xF43F5E, hexB: 0x9F1239),
    ChartCountry(code: "kr", ytmCode: "KR", name: N("Coreia do Sul"), flag: "🇰🇷", region: N("Ásia"), hexA: 0xEC4899, hexB: 0x4F46E5),
    ChartCountry(code: "ng", ytmCode: "NG", name: N("Nigéria"), flag: "🇳🇬", region: N("África"), hexA: 0x059669, hexB: 0x065F46),
    ChartCountry(code: "in", ytmCode: "IN", name: N("Índia"), flag: "🇮🇳", region: N("Ásia"), hexA: 0xF97316, hexB: 0x0F766E),
    ChartCountry(code: "ca", ytmCode: "CA", name: N("Canadá"), flag: "🇨🇦", region: N("América do Norte"), hexA: 0xEF4444, hexB: 0x991B1B),
    ChartCountry(code: "au", ytmCode: "AU", name: N("Austrália"), flag: "🇦🇺", region: N("Oceania"), hexA: 0x06B6D4, hexB: 0x1E3A8A),
    ChartCountry(code: "se", ytmCode: "SE", name: N("Suécia"), flag: "🇸🇪", region: N("Europa"), hexA: 0x0EA5E9, hexB: 0xCA8A04),
  ]
}

struct MusicGenre: Identifiable, Hashable, Codable {
  enum Group: String, Codable, Hashable, CaseIterable {
    case brasil = "Brasil"
    case internacional = "Internacional"
    /// 5.4.0: gêneros do país da pessoa (ver `LocalGenres`).
    case local = "Local"

    var label: String {
      switch self {
      case .brasil: return L("Brasil")
      case .internacional: return L("Internacional")
      case .local: return L("Do seu país · {0}", RegionService.localizedName(RegionService.current))
      }
    }
  }

  let id: String
  let title: String
  let subtitle: String
  let group: Group
  let appleGenreId: Int?
  let appleCountry: String
  let searchQuery: String
  let playlistQuery: String
  let icon: String
  let hexA: UInt32
  let hexB: UInt32

  static let all: [MusicGenre] = [
    // Brasil
    MusicGenre(id: "sertanejo", title: N("Sertanejo"), subtitle: N("Modão, universitário e sucessos"), group: .brasil, appleGenreId: 1122, appleCountry: "br", searchQuery: "sertanejo mais tocadas brasil 2026", playlistQuery: "top sertanejo brasil", icon: "guitars.fill", hexA: 0xFFB547, hexB: 0xD9534F),
    MusicGenre(id: "funk_br", title: N("Funk & Trap BR"), subtitle: N("Bailes, mandelão e trap nacional"), group: .brasil, appleGenreId: 18, appleCountry: "br", searchQuery: "funk brasil trap nacional hits 2026", playlistQuery: "funk brasil hits", icon: "speaker.wave.3.fill", hexA: 0xEC4899, hexB: 0x7C3AED),
    MusicGenre(id: "pagode", title: N("Pagode & Samba"), subtitle: N("Rodas de samba e pagode 90/atual"), group: .brasil, appleGenreId: nil, appleCountry: "br", searchQuery: "pagode samba mais tocadas brasil", playlistQuery: "pagode samba brasil", icon: "music.quarternote.3", hexA: 0xF59E0B, hexB: 0xB45309),
    MusicGenre(id: "mpb", title: N("MPB & Bossa"), subtitle: N("Clássicos e nova MPB brasileira"), group: .brasil, appleGenreId: nil, appleCountry: "br", searchQuery: "mpb bossa nova melhores musicas", playlistQuery: "mpb classicos brasil", icon: "sun.max.fill", hexA: 0x10B981, hexB: 0x059669),
    MusicGenre(id: "forro", title: N("Forró & Piseiro"), subtitle: N("Nordeste, piseiro e vaquejada"), group: .brasil, appleGenreId: nil, appleCountry: "br", searchQuery: "forro piseiro sucessos 2026", playlistQuery: "forro piseiro brasil", icon: "flame.fill", hexA: 0xFB7185, hexB: 0xE11D48),
    MusicGenre(id: "gospel", title: N("Gospel & Louvor"), subtitle: N("Adoração e louvores em alta"), group: .brasil, appleGenreId: 22, appleCountry: "br", searchQuery: "gospel louvor adoracao mais tocadas", playlistQuery: "gospel brasil louvor", icon: "sparkles", hexA: 0x38BDF8, hexB: 0x4F46E5),

    // Internacional
    MusicGenre(id: "pop", title: N("Pop"), subtitle: N("Hits globais das paradas"), group: .internacional, appleGenreId: 14, appleCountry: "us", searchQuery: "top pop hits 2026", playlistQuery: "pop hits today", icon: "star.fill", hexA: 0xFF6B8B, hexB: 0x7C3AED),
    MusicGenre(id: "rock", title: N("Rock"), subtitle: N("Clássicos, alternativo e hard rock"), group: .internacional, appleGenreId: 21, appleCountry: "br", searchQuery: "rock greatest hits classics", playlistQuery: "rock classics hits", icon: "bolt.fill", hexA: 0xF97316, hexB: 0x991B1B),
    MusicGenre(id: "hiphop", title: N("Hip-Hop & Rap"), subtitle: N("Rap mundial, trap e R&B"), group: .internacional, appleGenreId: 18, appleCountry: "us", searchQuery: "hip hop rap hits 2026", playlistQuery: "hip hop rap hits", icon: "headphones", hexA: 0x6366F1, hexB: 0x1E1B4B),
    MusicGenre(id: "eletronica", title: N("Eletrônica & Dance"), subtitle: N("House, techno, EDM e festival"), group: .internacional, appleGenreId: 17, appleCountry: "gb", searchQuery: "electronic dance house hits 2026", playlistQuery: "electronic dance hits", icon: "waveform", hexA: 0x06B6D4, hexB: 0x1D4ED8),
    MusicGenre(id: "rnb", title: N("R&B & Soul"), subtitle: N("Groove, neo-soul e vocais"), group: .internacional, appleGenreId: 15, appleCountry: "us", searchQuery: "rnb soul hits classics", playlistQuery: "r&b soul hits", icon: "heart.circle.fill", hexA: 0xA855F7, hexB: 0x6B21A8),
    MusicGenre(id: "latina", title: N("Latina & Reggaeton"), subtitle: N("Reggaeton, salsa e pop latino"), group: .internacional, appleGenreId: 12, appleCountry: "us", searchQuery: "latin reggaeton hits 2026", playlistQuery: "reggaeton latin hits", icon: "sun.haze.fill", hexA: 0xF59E0B, hexB: 0xDC2626),
    MusicGenre(id: "kpop", title: N("K-Pop"), subtitle: N("Grupos e solos da Coreia"), group: .internacional, appleGenreId: 51, appleCountry: "kr", searchQuery: "kpop hits 2026", playlistQuery: "k-pop hits", icon: "wand.and.stars", hexA: 0xEC4899, hexB: 0x0EA5E9),
    MusicGenre(id: "metal", title: N("Metal"), subtitle: N("Heavy, thrash e metal moderno"), group: .internacional, appleGenreId: 1153, appleCountry: "us", searchQuery: "heavy metal rock hits", playlistQuery: "heavy metal classics", icon: "flame", hexA: 0x52525B, hexB: 0x18181B),
    MusicGenre(id: "indie", title: N("Indie & Alternativo"), subtitle: N("Cenas independentes e alt-pop"), group: .internacional, appleGenreId: 20, appleCountry: "us", searchQuery: "indie alternative hits", playlistQuery: "indie alternative", icon: "leaf.fill", hexA: 0x14B8A6, hexB: 0x0F766E),
    MusicGenre(id: "jazz", title: N("Jazz"), subtitle: N("Standards, sax e jazz contemporâneo"), group: .internacional, appleGenreId: 11, appleCountry: "us", searchQuery: "jazz classics saxophone", playlistQuery: "jazz classics", icon: "music.note", hexA: 0xD97706, hexB: 0x451A03),
    MusicGenre(id: "classica", title: N("Clássica"), subtitle: N("Sinfonias, piano e concertos"), group: .internacional, appleGenreId: 5, appleCountry: "us", searchQuery: "classical piano orchestra masterpiece", playlistQuery: "classical essentials", icon: "pianokeys", hexA: 0x64748B, hexB: 0x1E293B),
    MusicGenre(id: "reggae", title: N("Reggae"), subtitle: N("Roots, dub e vibrações positivas"), group: .internacional, appleGenreId: 24, appleCountry: "br", searchQuery: "reggae roots classics", playlistQuery: "reggae hits", icon: "tropicalstorm", hexA: 0x22C55E, hexB: 0xCA8A04),
    MusicGenre(id: "country", title: N("Country"), subtitle: N("Nashville e country contemporâneo"), group: .internacional, appleGenreId: 6, appleCountry: "us", searchQuery: "country hits 2026", playlistQuery: "country hits", icon: "music.mic", hexA: 0xB45309, hexB: 0x78350F),
    MusicGenre(id: "soundtrack", title: N("Trilhas & Games"), subtitle: N("Cinema, séries e games"), group: .internacional, appleGenreId: 16, appleCountry: "us", searchQuery: "movie soundtrack epic score", playlistQuery: "soundtrack movie hits", icon: "film.fill", hexA: 0x4F46E5, hexB: 0x0F172A),
  ]
}

struct RemotePlaylist: Identifiable, Hashable, Codable {
  var id: String { "dzpl_\(deezerId)" }
  let deezerId: Int
  let title: String
  let subtitle: String
  let artworkURL: String
  let trackCount: Int
  let creator: String
}

struct LyricSearchHit: Identifiable, Hashable {
  var id: String { track.id }
  let track: Track
  let snippet: String
}

struct PersonalizedMix: Identifiable, Hashable {
  let id: String
  let title: String
  let subtitle: String
  let tag: String
  let icon: String
  let hexA: UInt32
  let hexB: UInt32
  let tracks: [Track]
}

// MARK: - Dedupe por id (SwiftUI exige ids únicos em ForEach; listas de rede/cache podem repetir)

extension Sequence where Element: Identifiable {
  /// Remove elementos com o mesmo `id`, mantendo a primeira ocorrência e a ordem.
  func uniqueById() -> [Element] {
    var seen = Set<Element.ID>()
    return filter { seen.insert($0.id).inserted }
  }
}

extension Sequence where Element: Hashable {
  /// Remove repetidos mantendo a primeira ocorrência e a ordem.
  func uniqued() -> [Element] {
    var seen = Set<Element>()
    return filter { seen.insert($0).inserted }
  }
}


// MARK: - Gêneros do país da pessoa (5.4.0)

/// Tabela curada de gêneros locais por país (só consultas de busca/playlist, sem id da Apple). Os nomes dos gêneros ficam no
/// idioma local (são nomes próprios). País sem tabela: "Pop · país", "Hip-Hop · país" e "Mais tocadas · país" por busca.
enum LocalGenres {
  /// (nome local, consulta de busca) por país.
  private static let table: [String: [(String, String)]] = [
    "tr": [("Türkçe Pop", "türkçe pop hits"), ("Arabesk", "arabesk şarkılar"), ("Türkçe Rap", "türkçe rap hits"),
           ("Anadolu Rock", "anadolu rock"), ("Türk Halk Müziği", "türk halk müziği")],
    "mx": [("Regional Mexicano", "regional mexicano éxitos"), ("Corridos Tumbados", "corridos tumbados"), ("Cumbia", "cumbia mexicana éxitos")],
    "ar": [("Cumbia", "cumbia argentina éxitos"), ("Cuarteto", "cuarteto cordobés"), ("Trap Argentino", "trap argentino"), ("Rock Nacional", "rock nacional argentino")],
    "co": [("Vallenato", "vallenato éxitos"), ("Reggaeton Colombiano", "reggaeton colombiano")],
    "es": [("Flamenco", "flamenco"), ("Pop Español", "pop español éxitos")],
    "pt": [("Fado", "fado"), ("Kizomba", "kizomba"), ("Pimba", "música pimba")],
    "us": [("Country", "country hits"), ("Hip-Hop", "hip hop hits")],
    "gb": [("UK Rap", "uk rap grime"), ("Britpop", "britpop classics")],
    "fr": [("Rap Français", "rap français hits"), ("Variété", "variété française")],
    "de": [("Deutschrap", "deutschrap hits"), ("Schlager", "schlager hits")],
    "it": [("Pop Italiano", "pop italiano hits"), ("Rap Italiano", "rap italiano hits")],
    "jp": [("J-Pop", "j-pop hits"), ("Anime", "anime songs"), ("City Pop", "city pop")],
    "kr": [("K-Pop", "k-pop hits"), ("K-R&B", "k-r&b"), ("Trot", "트로트 hits")],
    "in": [("Bollywood", "bollywood hits"), ("Punjabi", "punjabi hits"), ("Tamil", "tamil hits")],
    "id": [("Dangdut", "dangdut hits"), ("Indo Pop", "indo pop hits")],
    "ph": [("OPM", "opm hits")],
    "th": [("T-Pop", "t-pop hits"), ("Luk Thung", "luk thung")],
    "vn": [("V-Pop", "v-pop hits")],
    "ru": [("Русский поп", "русский поп хиты"), ("Русский рэп", "русский рэп хиты")],
    "ua": [("Український поп", "український поп хіти")],
    "pl": [("Disco Polo", "disco polo hity"), ("Polski Rap", "polski rap hity")],
    "gr": [("Λαϊκά", "λαϊκά τραγούδια"), ("Έντεχνο", "έντεχνο τραγούδια")],
    "ro": [("Manele", "manele hits"), ("Pop Românesc", "pop românesc hituri")],
    "ng": [("Afrobeats", "afrobeats hits"), ("Amapiano", "amapiano hits")],
    "gh": [("Afrobeats", "afrobeats hits"), ("Amapiano", "amapiano hits")],
    "za": [("Amapiano", "amapiano hits")],
    "eg": [("Arabic Pop", "arabic pop hits"), ("Mahraganat", "mahraganat")],
    "sa": [("Arabic Pop", "arabic pop hits"), ("Khaleeji", "khaleeji songs")],
    "ae": [("Arabic Pop", "arabic pop hits"), ("Khaleeji", "khaleeji songs")],
    "ma": [("Arabic Pop", "arabic pop hits"), ("Raï", "raï hits")],
    "se": [("Svensk Pop", "svensk pop hits")],
    "nl": [("Nederpop", "nederpop hits")],
  ]

  private static let colors: [(UInt32, UInt32)] = [
    (0xFF6B8B, 0x7C3AED), (0xF59E0B, 0xB45309), (0x06B6D4, 0x1D4ED8), (0x10B981, 0x047857),
    (0xEC4899, 0x4F46E5), (0xF97316, 0x991B1B), (0x8B5CF6, 0x1E3A8A),
  ]

  /// Gêneros locais do país (sem o Brasil: o Brasil usa os gêneros brasileiros do grupo `.brasil`).
  static func list(for cc: String) -> [MusicGenre] {
    let code = cc.lowercased()
    guard code != "br" else { return [] }
    let name = RegionService.localizedName(code)
    var items: [(String, String, Bool)] = (table[code] ?? []).map { ($0.0, $0.1, false) }
    if items.isEmpty {
      // Sem tabela: busca genérica pelo país (o nome do país entra na consulta).
      items = [("\(L("Pop")) · \(name)", "pop hits \(name)", true), ("\(L("Hip-Hop & Rap")) · \(name)", "hip hop rap hits \(name)", true),
               ("\(L("Mais tocadas")) · \(name)", "top hits \(name) 2026", true)]
    }
    return items.enumerated().map { i, it in
      let c = colors[i % colors.count]
      return MusicGenre(id: "local_\(code)_\(i)", title: it.0, subtitle: N("Do seu país"), group: .local,
                        appleGenreId: nil, appleCountry: code, searchQuery: it.1, playlistQuery: it.1,
                        icon: ["music.note", "mic.fill", "guitars.fill", "sparkles", "waveform", "headphones"][i % 6], hexA: c.0, hexB: c.1)
    }
  }
}

extension MusicGenre {
  /// Gêneros fixos que a pessoa vê: o grupo "Brasil" (sertanejo, funk, pagode…) só aparece para quem está no Brasil.
  static var shown: [MusicGenre] { RegionService.current == "br" ? all : all.filter { $0.group != .brasil } }

  /// Gêneros do país da pessoa (grupo "Do seu país").
  static var local: [MusicGenre] { LocalGenres.list(for: RegionService.current) }

  /// Acha um gênero pelo id (lista fixa ou local do país atual).
  static func find(id: String) -> MusicGenre? {
    all.first { $0.id == id } ?? local.first { $0.id == id }
  }

  /// Chave de cache: os gêneros internacionais dependem do país da pessoa (parada da Apple do país).
  var cacheKey: String {
    group == .internacional ? "\(id)_\(RegionService.storefront)" : id
  }
}
