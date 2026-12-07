import Combine
import SwiftUI

// MARK: - Idiomas do Lume Music
// O TEXTO EM PORTUGUÊS É A CHAVE: L("Tocando agora") devolve a tradução do idioma atual (ou o próprio português).
// As traduções ficam em i18n/<código>.json (recurso do app, pasta preservada). pt-BR não tem arquivo.
// L() pode ser chamado de qualquer thread; N() só marca o texto para extração (dados estáticos).

struct LumeLanguage: Identifiable, Hashable, Decodable {
  let code: String
  let name: String
  let rtl: Bool
  var id: String { code }
}

/// Estado de tradução lido de qualquer thread (trava curta; o dicionário é trocado inteiro, nunca editado).
private final class LumeI18nStore: @unchecked Sendable {
  private let lock = NSLock()
  private var loaded = false
  private var code = "pt-BR"
  private var dict: [String: String] = [:]

  func lookup(_ key: String) -> String {
    lock.lock()
    if !loaded {
      lock.unlock()
      LumeI18n.reload()      // 1ª chamada antes do LanguageManager: carrega pela preferência salva
      lock.lock()
    }
    let v = dict[key]
    lock.unlock()
    return v ?? key
  }

  /// A frase tem tradução no idioma atual? (pt-BR não tem dicionário.)
  func has(_ key: String) -> Bool {
    lock.lock(); defer { lock.unlock() }
    return dict[key] != nil
  }

  func install(code: String, dict: [String: String]) {
    lock.lock()
    self.code = code
    self.dict = dict
    loaded = true
    lock.unlock()
  }

  var currentCode: String {
    lock.lock(); defer { lock.unlock() }
    return code
  }
}

enum LumeI18n {
  static let preferenceKey = "lume.language"
  private static let store = LumeI18nStore()

  /// Lista de i18n/languages.json (reserva mínima se o arquivo não estiver no bundle).
  static let languages: [LumeLanguage] = {
    if let url = Bundle.main.url(forResource: "languages", withExtension: "json", subdirectory: "i18n"),
       let data = try? Data(contentsOf: url),
       let list = try? JSONDecoder().decode([LumeLanguage].self, from: data), !list.isEmpty {
      return list
    }
    return [LumeLanguage(code: "pt-BR", name: "Português (Brasil)", rtl: false),
            LumeLanguage(code: "en", name: "English", rtl: false)]
  }()

  static var preference: String {
    UserDefaults.standard.string(forKey: preferenceKey) ?? "auto"
  }

  /// Código efetivo para uma preferência ("auto" = idioma do aparelho).
  static func resolve(_ pref: String, preferred: [String] = Locale.preferredLanguages) -> String {
    let codes = Set(languages.map(\.code))
    if pref != "auto", codes.contains(pref) { return pref }
    for tag in preferred {
      let parts = tag.replacingOccurrences(of: "_", with: "-").split(separator: "-").map(String.init)
      guard let lang = parts.first?.lowercased() else { continue }
      if lang == "pt" { return "pt-BR" }
      if lang == "zh" {
        let rest = parts.dropFirst().map { $0.lowercased() }
        let traditional = rest.contains("hant") || rest.contains("tw") || rest.contains("hk") || rest.contains("mo")
        return traditional ? "zh-Hant" : "zh-Hans"
      }
      if codes.contains(lang) { return lang }
      if let match = codes.first(where: { $0.lowercased() == lang }) { return match }
    }
    return "en"
  }

  /// Recarrega o dicionário do idioma efetivo (a partir da preferência salva).
  @discardableResult
  static func reload() -> String {
    let code = resolve(preference)
    var dict: [String: String] = [:]
    if code != "pt-BR",
       let url = Bundle.main.url(forResource: code, withExtension: "json", subdirectory: "i18n"),
       let data = try? Data(contentsOf: url),
       let obj = try? JSONSerialization.jsonObject(with: data) as? [String: String] {
      dict = obj
    }
    store.install(code: code, dict: dict)
    return code
  }

  static func translate(_ key: String) -> String { store.lookup(key) }

  /// Mensagem vinda do servidor/sistema (quase sempre em português) para mostrar na tela: traduz se a frase existe no
  /// dicionário; em português mostra como veio; nos outros idiomas, sem tradução, mostra a mensagem genérica traduzida.
  static func friendly(_ message: String) -> String {
    let code = currentCode
    if code == "pt-BR" { return message }
    if store.has(message) { return store.lookup(message) }
    return L("Não foi possível concluir agora. Tente de novo.")
  }
  static var currentCode: String { _ = store.lookup(""); return store.currentCode }
  static func isRTL(_ code: String) -> Bool { languages.first { $0.code == code }?.rtl ?? false }
  /// Locale do idioma do app (datas, números) — seguro em qualquer thread.
  static var locale: Locale { Locale(identifier: currentCode) }

  private static let formatterLock = NSLock()
  nonisolated(unsafe) private static var dateFormatters: [String: DateFormatter] = [:]

  /// Formatador de data com modelo localizado (ex.: "dMMMMyyyy") no idioma do app (em cache: zero alocação ICU por render).
  static func dateFormatter(template: String) -> DateFormatter {
    let code = currentCode
    let key = "\(code)|\(template)"
    formatterLock.lock(); defer { formatterLock.unlock() }
    if let hit = dateFormatters[key] { return hit }
    let f = DateFormatter()
    f.locale = Locale(identifier: code)
    f.setLocalizedDateFormatFromTemplate(template)
    dateFormatters[key] = f
    return f
  }
}

/// Tradução: troca o texto em português pelo do idioma atual e preenche {0}, {1}… com os argumentos.
func L(_ key: String, _ args: Any...) -> String {
  var s = LumeI18n.translate(key)
  if !args.isEmpty {
    for (i, a) in args.enumerated() { s = s.replacingOccurrences(of: "{\(i)}", with: String(describing: a)) }
  }
  return s
}

/// Só marca o texto para extração (dados estáticos); traduza na hora de mostrar com L(valor).
func N(_ s: String) -> String { s }

@MainActor
final class LanguageManager: ObservableObject {
  static let shared = LanguageManager()

  /// "auto" ou um código da lista.
  @Published private(set) var preference: String
  @Published private(set) var resolvedCode: String
  let languages = LumeI18n.languages

  private init() {
    preference = LumeI18n.preference
    resolvedCode = LumeI18n.reload()
  }

  var isRTL: Bool { LumeI18n.isRTL(resolvedCode) }
  var locale: Locale { Locale(identifier: resolvedCode) }
  var layoutDirection: LayoutDirection { isRTL ? .rightToLeft : .leftToRight }

  /// Nome nativo do idioma efetivo (mostrado na linha "Idioma" dos Ajustes).
  var currentName: String { languages.first { $0.code == resolvedCode }?.name ?? resolvedCode }

  func set(_ code: String) {
    let pref = (code == "auto" || languages.contains { $0.code == code }) ? code : "auto"
    guard pref != preference else { return }
    UserDefaults.standard.set(pref, forKey: LumeI18n.preferenceKey)
    preference = pref
    resolvedCode = LumeI18n.reload()
    // Controles do SISTEMA (Cancelar da busca, folha de compartilhar, menus, Copiar/Colar, seletores) seguem o idioma do
    // bundle, que o iOS lê na abertura: grava AppleLanguages (e tira no "Automático") para valer na próxima vez.
    if pref == "auto" {
      UserDefaults.standard.removeObject(forKey: "AppleLanguages")
    } else {
      UserDefaults.standard.set([pref], forKey: "AppleLanguages")
    }
    AppModel.shared.showToast(L("Alguns textos do sistema mudam na próxima vez que você abrir o app."))
  }
}

// MARK: - Tela "Idioma" (Ajustes)

struct LanguageSettingsScreen: View {
  @ObservedObject private var lang = LanguageManager.shared

  var body: some View {
    List {
      Section {
        row(title: L("Automático (idioma do aparelho)"), selected: lang.preference == "auto") { lang.set("auto") }
          .id(LumeScrollTop.anchorId)
      }
      .listRowBackground(Theme.canvasRaised)
      Section {
        // Nomes nativos: nunca traduzidos.
        ForEach(lang.languages) { l in
          row(title: l.name, selected: lang.preference == l.code) { lang.set(l.code) }
        }
      }
      .listRowBackground(Theme.canvasRaised)
    }
    .listStyle(.insetGrouped)
    .scrollContentBackground(.hidden)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .tint(Theme.accent)
    .lumeDetailChrome(title: L("Idioma"), alwaysShowTitle: true)
  }

  private func row(title: String, selected: Bool, action: @escaping () -> Void) -> some View {
    Button {
      Haptics.selection()
      action()
    } label: {
      HStack {
        Text(title).foregroundStyle(Theme.text)
        Spacer()
        if selected {
          Image(systemName: "checkmark").font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.accent)
        }
      }
      .frame(minHeight: 36)
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
  }
}
