import SwiftUI

/// Ajustes › "País da música": define de onde vêm as paradas, o feed do Início, as buscas e a rádio.
/// "Automático" usa o país do aparelho (ou o típico do idioma). Mudar recarrega tudo e esquece o que era do país antigo.
struct RegionSettingsScreen: View {
  @State private var query = ""
  @State private var selection: String = RegionService.manual ?? "auto"

  private var detectedName: String { RegionService.localizedName(RegionService.detected) }

  private var countries: [(code: String, name: String)] {
    let all = RegionService.allCountryCodes.map { ($0, RegionService.localizedName($0)) }
    let sorted = all.sorted { $0.1.localizedCaseInsensitiveCompare($1.1) == .orderedAscending }
    let q = DiscText.normalize(query)
    guard !q.isEmpty else { return sorted }
    return sorted.filter { DiscText.normalize($0.1).contains(q) || $0.0 == q }
  }

  var body: some View {
    List {
      Section {
        HStack(spacing: 8) {
          Image(systemName: "magnifyingglass").foregroundStyle(Theme.secondary)
          TextField(L("Buscar país"), text: $query)
            .autocorrectionDisabled()
            .textInputAutocapitalization(.never)
          if !query.isEmpty {
            Button { query = "" } label: {
              Image(systemName: "xmark.circle.fill").foregroundStyle(Theme.tertiary).frame(width: 44, height: 44)
            }
            .buttonStyle(.plain)
          }
        }
        .id(LumeScrollTop.anchorId)
        if query.isEmpty {
          row(flag: "🌐", title: L("Automático ({0})", detectedName), selected: selection == "auto") { choose("auto") }
        }
      } footer: {
        Text(L("Define de onde vêm as paradas, os lançamentos e as sugestões do Início."))
      }
      .listRowBackground(Theme.canvasRaised)

      Section {
        ForEach(countries, id: \.code) { c in
          row(flag: RegionService.flag(c.code), title: c.name, selected: selection == c.code) { choose(c.code) }
        }
      }
      .listRowBackground(Theme.canvasRaised)
    }
    .listStyle(.insetGrouped)
    .scrollContentBackground(.hidden)
    .scrollDismissesKeyboard(.interactively)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .tint(Theme.accent)
    .lumeDetailChrome(title: L("País da música"), alwaysShowTitle: true)
  }

  private func choose(_ code: String) {
    Haptics.selection()
    guard code != selection else { return }
    selection = code
    RegionService.manual = code == "auto" ? nil : code
  }

  private func row(flag: String, title: String, selected: Bool, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      HStack(spacing: 10) {
        Text(flag).font(.system(size: 22))
        Text(title).foregroundStyle(Theme.text)
        Spacer()
        if selected {
          Image(systemName: "checkmark").font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.accent)
        }
      }
      .frame(minHeight: 40)
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
  }
}
