import Foundation

/// País da pessoa (5.4.0) — UMA fonte só para paradas, feed do Início, buscas, rádio e letras.
/// Ordem: escolha manual em Ajustes › "País da música" (chave "lume.region") → região do aparelho → país típico do idioma
/// do app → "world". NUNCA cai no Brasil por falta: Brasil só se o país for Brasil.
enum RegionService {
  static let key = "lume.region"
  /// Avisa que o país mudou (Início, Explorar e caches recarregam).
  static let changed = Notification.Name("lume.region.changed")

  /// Escolha manual (nil = Automático).
  static var manual: String? {
    get {
      guard let v = UserDefaults.standard.string(forKey: key), !v.isEmpty, v != "auto" else { return nil }
      return v.lowercased()
    }
    set {
      if let v = newValue, !v.isEmpty, v != "auto" { UserDefaults.standard.set(v.lowercased(), forKey: key) }
      else { UserDefaults.standard.removeObject(forKey: key) }
      NotificationCenter.default.post(name: changed, object: nil)
    }
  }

  /// País detectado: região do aparelho; sem ela, o país típico do idioma do app; senão "world".
  static var detected: String {
    if let r = Locale.current.region?.identifier.lowercased(), isCountryCode(r) { return r }
    return languageDefault(LumeI18n.currentCode) ?? "world"
  }

  /// ISO-2 minúsculo ou "world".
  static var current: String { manual ?? detected }

  static var isWorld: Bool { current == "world" }

  /// Código do país para o YouTube ("world" → "US").
  static var gl: String { isWorld ? "US" : current.uppercased() }

  /// Idioma do app no formato do YouTube: pt-BR→"pt", zh-Hans→"zh-CN", zh-Hant→"zh-TW", demais = código.
  static var hl: String {
    switch LumeI18n.currentCode {
    case "pt-BR": return "pt"
    case "zh-Hans": return "zh-CN"
    case "zh-Hant": return "zh-TW"
    case let c: return c
    }
  }

  /// Loja da Apple (RSS / iTunes Search) do país; "world" → "us".
  static var storefront: String { isWorld ? "us" : current }

  /// País típico do idioma (usado quando o aparelho não informa a região).
  static func languageDefault(_ lang: String) -> String? {
    switch lang {
    case "tr": return "tr"
    case "de": return "de"
    case "ja": return "jp"
    case "ko": return "kr"
    case "ar": return "sa"
    case "hi": return "in"
    case "id": return "id"
    case "vi": return "vn"
    case "th": return "th"
    case "sv": return "se"
    case "el": return "gr"
    case "ro": return "ro"
    case "cs": return "cz"
    case "uk": return "ua"
    case "ru": return "ru"
    case "pl": return "pl"
    case "nl": return "nl"
    case "it": return "it"
    case "fr": return "fr"
    case "es": return "es"
    case "en": return "us"
    case "zh-Hans": return "sg"
    case "zh-Hant": return "tw"
    case "pt-BR": return "br"
    default: return nil
    }
  }

  private static let isoRegionCodes: Set<String> = Set(
    Locale.Region.isoRegions.map { $0.identifier.lowercased() }
  )

  static func isCountryCode(_ s: String) -> Bool {
    s.count == 2 && s.unicodeScalars.allSatisfy { $0.value >= 97 && $0.value <= 122 }
      && isoRegionCodes.contains(s)
  }

  /// Todos os países (ISO-2 minúsculo) que têm nome.
  static var allCountryCodes: [String] {
    let skip: Set<String> = ["EU", "UN", "EZ", "XK", "AC", "CP", "DG", "EA", "IC", "TA"]
    var out: [String] = []
    for r in Locale.Region.isoRegions {
      let id = r.identifier
      guard id.count == 2, !skip.contains(id), id.allSatisfy({ $0.isLetter }) else { continue }
      out.append(id.lowercased())
    }
    return out
  }

  /// Nome do país no idioma do app.
  static func localizedName(_ cc: String) -> String {
    if cc == "world" { return L("Global") }
    return Locale(identifier: LumeI18n.currentCode).localizedString(forRegionCode: cc.uppercased()) ?? cc.uppercased()
  }

  /// Bandeira em emoji (ou 🌎 para "world").
  static func flag(_ cc: String) -> String {
    guard cc.count == 2 else { return "🌎" }
    var s = ""
    for u in cc.uppercased().unicodeScalars {
      guard let f = Unicode.Scalar(0x1F1E6 + u.value - 65) else { return "🌎" }
      s.unicodeScalars.append(f)
    }
    return s
  }
}

/// Contexto do InnerTube (YouTube Music) com o idioma do app e o país da pessoa.
enum YTContext {
  static var client: [String: Any] {
    ["clientName": "WEB_REMIX", "clientVersion": "1.20250101.01.00", "hl": RegionService.hl, "gl": RegionService.gl]
  }
  /// `{"client": {...}}` pronto para o corpo das requisições.
  static var context: [String: Any] { ["client": client] }

  /// Busca ampla (sem filtro de "músicas"): a primeira parte do subtítulo é o RÓTULO do tipo ("Song"/"Video"), que o leitor
  /// de resultados descarta por palavra — por isso essa consulta fica em inglês (o país `gl` continua o da pessoa).
  static var parsingContext: [String: Any] {
    var c = client
    c["hl"] = "en"
    return ["client": c]
  }

  /// Clientes que pedem o stream (ANDROID/IOS): só `hl`/`gl` mudam.
  static func withLocale(_ c: [String: Any]) -> [String: Any] {
    var out = c
    out["hl"] = RegionService.hl
    out["gl"] = RegionService.gl
    return out
  }
}
