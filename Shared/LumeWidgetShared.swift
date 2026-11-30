import AppIntents
import Foundation

// Compilado no app E na extensão do widget (contrato 5.2 D).
// O app grava um JSON pequeno + a capa reduzida no container do App Group; o widget só lê.

/// App Group `group.com.adriano.lumemusic`. O SideStore renomeia o grupo (acrescenta o Team ID) e anota o nome novo em
/// `ALTAppGroups` no Info.plist; testamos cada candidato e ficamos com o primeiro que o iOS libera.
/// SEM App Group (ex.: dentro do LiveContainer) tudo aqui devolve nil e o app funciona normal, só não grava nada.
enum LumeGroup {
  static let baseIdentifier = "group.com.adriano.lumemusic"

  static let identifier: String? = {
    var candidates: [String] = []
    if let alt = Bundle.main.object(forInfoDictionaryKey: "ALTAppGroups") as? [String] {
      candidates += alt.filter { $0.hasPrefix(baseIdentifier) } + alt
    }
    if let team = teamSuffix { candidates.append("\(baseIdentifier).\(team)") }
    candidates.append(baseIdentifier)
    var seen = Set<String>()
    for c in candidates where seen.insert(c).inserted {
      if FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: c) != nil { return c }
    }
    return nil
  }()

  /// Team ID que o SideStore acrescenta ao bundle (com.adriano.lumemusic.ios.ABCDE12345).
  private static var teamSuffix: String? {
    let parts = (Bundle.main.bundleIdentifier ?? "").split(separator: ".").map(String.init)
    return parts.first { p in
      p.count == 10 && p.allSatisfy { $0.isNumber || ($0.isLetter && $0.isUppercase) }
    }
  }

  static let containerURL: URL? = {
    guard let id = identifier else { return nil }
    return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id)
  }()

  static func fileURL(_ name: String) -> URL? { containerURL?.appendingPathComponent(name) }

  static let defaults: UserDefaults? = {
    guard let id = identifier else { return nil }
    return UserDefaults(suiteName: id)
  }()
}

/// O que o widget mostra.
struct WidgetNowPlaying: Codable, Equatable {
  var title: String
  var artist: String
  var isPlaying: Bool
  var videoId: String?
  var trackId: String?
  var artworkURL: String?
  /// Identifica a capa gravada (muda quando a faixa muda).
  var coverKey: String?
  /// 5.4.0: cores da paleta da capa ("RRGGBB") para o fundo em gradiente dos widgets.
  var colorA: String?
  var colorB: String?
  /// 5.4.0: para qual `coverKey` os arquivos `vinyl.png` / `tape.png` foram desenhados.
  var vinylKey: String?
  var tapeKey: String?
  /// Proporção (largura / altura) do `tape.png`.
  var tapeAspect: Double?
}

/// Strings traduzidas sincronizadas pelo app principal via App Group UserDefaults.
struct WidgetStrings: Equatable {
  var nothingPlaying: String
  var openHint: String
  var openShort: String
  var nowPlayingTitle: String
  var placeholderTitle: String
  var placeholderArtist: String
  /// 5.4.0: rótulos dos botões (acessibilidade).
  var toggleLabel: String = "Tocar ou pausar"
  var nextLabel: String = "Próxima música"
  var previousLabel: String = "Música anterior"

  static var fallback: WidgetStrings {
    let isPT = Locale.preferredLanguages.first?.lowercased().hasPrefix("pt") ?? true
    if isPT {
      return WidgetStrings(
        nothingPlaying: "Nada tocando",
        openHint: "Abra o Lume Music e escolha uma música.",
        openShort: "Abra o Lume Music",
        nowPlayingTitle: "Tocando agora",
        placeholderTitle: "Nome da música",
        placeholderArtist: "Artista",
        toggleLabel: "Tocar ou pausar",
        nextLabel: "Próxima música",
        previousLabel: "Música anterior"
      )
    }
    return WidgetStrings(
      nothingPlaying: "Nothing playing",
      openHint: "Open Lume Music and pick a song.",
      openShort: "Open Lume Music",
      nowPlayingTitle: "Now Playing",
      placeholderTitle: "Song title",
      placeholderArtist: "Artist",
      toggleLabel: "Play or pause",
      nextLabel: "Next song",
      previousLabel: "Previous song"
    )
  }
}

enum WidgetStore {
  /// Widget "Tocando agora" (capa). Os outros dois (5.4.0) têm kinds próprios.
  static let kind = "LumeNowPlaying"
  static let kindVinyl = "LumeNowPlayingVinyl"
  static let kindTape = "LumeNowPlayingTape"
  private static let jsonName = "nowplaying.json"
  private static let coverName = "cover.jpg"
  private static let vinylName = "vinyl.png"
  private static let tapeName = "tape.png"

  private enum StringKey {
    static let nothingPlaying = "lume.widget.nothingPlaying"
    static let openHint = "lume.widget.openHint"
    static let openShort = "lume.widget.openShort"
    static let nowPlayingTitle = "lume.widget.nowPlayingTitle"
    static let placeholderTitle = "lume.widget.placeholderTitle"
    static let placeholderArtist = "lume.widget.placeholderArtist"
    static let toggleLabel = "lume.widget.toggleLabel"
    static let nextLabel = "lume.widget.nextLabel"
    static let previousLabel = "lume.widget.previousLabel"
  }

  static func writeStrings(_ s: WidgetStrings) {
    guard let d = LumeGroup.defaults else { return }
    d.set(s.nothingPlaying, forKey: StringKey.nothingPlaying)
    d.set(s.openHint, forKey: StringKey.openHint)
    d.set(s.openShort, forKey: StringKey.openShort)
    d.set(s.nowPlayingTitle, forKey: StringKey.nowPlayingTitle)
    d.set(s.placeholderTitle, forKey: StringKey.placeholderTitle)
    d.set(s.placeholderArtist, forKey: StringKey.placeholderArtist)
    d.set(s.toggleLabel, forKey: StringKey.toggleLabel)
    d.set(s.nextLabel, forKey: StringKey.nextLabel)
    d.set(s.previousLabel, forKey: StringKey.previousLabel)
  }

  static func readStrings() -> WidgetStrings {
    let fb = WidgetStrings.fallback
    guard let d = LumeGroup.defaults else { return fb }
    return WidgetStrings(
      nothingPlaying: d.string(forKey: StringKey.nothingPlaying) ?? fb.nothingPlaying,
      openHint: d.string(forKey: StringKey.openHint) ?? fb.openHint,
      openShort: d.string(forKey: StringKey.openShort) ?? fb.openShort,
      nowPlayingTitle: d.string(forKey: StringKey.nowPlayingTitle) ?? fb.nowPlayingTitle,
      placeholderTitle: d.string(forKey: StringKey.placeholderTitle) ?? fb.placeholderTitle,
      placeholderArtist: d.string(forKey: StringKey.placeholderArtist) ?? fb.placeholderArtist,
      toggleLabel: d.string(forKey: StringKey.toggleLabel) ?? fb.toggleLabel,
      nextLabel: d.string(forKey: StringKey.nextLabel) ?? fb.nextLabel,
      previousLabel: d.string(forKey: StringKey.previousLabel) ?? fb.previousLabel
    )
  }

  static func read() -> WidgetNowPlaying? {
    guard let url = LumeGroup.fileURL(jsonName), let data = try? Data(contentsOf: url) else { return nil }
    return try? JSONDecoder().decode(WidgetNowPlaying.self, from: data)
  }

  static func write(_ value: WidgetNowPlaying) {
    guard let url = LumeGroup.fileURL(jsonName), let data = try? JSONEncoder().encode(value) else { return }
    try? data.write(to: url, options: .atomic)
  }

  static func writeCover(_ jpeg: Data?) {
    guard let url = LumeGroup.fileURL(coverName) else { return }
    if let jpeg { try? jpeg.write(to: url, options: .atomic) } else { try? FileManager.default.removeItem(at: url) }
  }

  static func coverPath() -> String? { existingPath(coverName) }
  static func vinylPath() -> String? { existingPath(vinylName) }
  static func tapePath() -> String? { existingPath(tapeName) }

  static func writeVinyl(_ png: Data?) { writeFile(vinylName, png) }
  static func writeTape(_ png: Data?) { writeFile(tapeName, png) }

  private static func writeFile(_ name: String, _ data: Data?) {
    guard let url = LumeGroup.fileURL(name) else { return }
    if let data { try? data.write(to: url, options: .atomic) } else { try? FileManager.default.removeItem(at: url) }
  }

  private static func existingPath(_ name: String) -> String? {
    guard let url = LumeGroup.fileURL(name), FileManager.default.fileExists(atPath: url.path) else { return nil }
    return url.path
  }
}

// MARK: - Botões do widget (executam no processo do app)

/// `AudioPlaybackIntent` roda dentro do app (mesmo em segundo plano), então pode usar o AudioPlayer direto.
/// Na extensão o corpo fica vazio: o sistema nunca executa o `perform` lá.
struct LumeTogglePlayIntent: AudioPlaybackIntent {
  static let title: LocalizedStringResource = "Tocar ou pausar"
  static let description = IntentDescription("Toca ou pausa a música do Lume Music.")
  static let isDiscoverable = false
  func perform() async throws -> some IntentResult {
    #if LUME_APP
    await LumeRemoteControl.run(.toggle)
    #endif
    return .result()
  }
}

struct LumeNextIntent: AudioPlaybackIntent {
  static let title: LocalizedStringResource = "Próxima música"
  static let description = IntentDescription("Pula para a próxima música do Lume Music.")
  static let isDiscoverable = false
  func perform() async throws -> some IntentResult {
    #if LUME_APP
    await LumeRemoteControl.run(.next)
    #endif
    return .result()
  }
}

struct LumePreviousIntent: AudioPlaybackIntent {
  static let title: LocalizedStringResource = "Música anterior"
  static let description = IntentDescription("Volta para a música anterior do Lume Music.")
  static let isDiscoverable = false
  func perform() async throws -> some IntentResult {
    #if LUME_APP
    await LumeRemoteControl.run(.previous)
    #endif
    return .result()
  }
}
