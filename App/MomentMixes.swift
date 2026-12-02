import SwiftUI

// MARK: - 6.0 · Mixes Inteligentes por Hora do Dia & Humor

enum MomentMixKind: String, CaseIterable, Identifiable {
  case morning
  case focus
  case workout
  case lateNight

  var id: String { rawValue }

  var title: String {
    switch self {
    case .morning: return L("Manhã Leve")
    case .focus: return L("Foco")
    case .workout: return L("Treino")
    case .lateNight: return L("Madrugada")
    }
  }

  var subtitle: String {
    switch self {
    case .morning: return L("Acústico e energia suave")
    case .focus: return L("Fluxo contínuo sem distração")
    case .workout: return L("Ritmo alto para acelerar")
    case .lateNight: return L("Clima calmo e envolvente")
    }
  }

  var icon: String {
    switch self {
    case .morning: return "sun.horizon.fill"
    case .focus: return "brain.head.profile"
    case .workout: return "flame.fill"
    case .lateNight: return "moon.stars.fill"
    }
  }

  var gradient: [Color] {
    switch self {
    case .morning: return [Color(hex: 0xF59E0B), Color(hex: 0xF97316), Color(hex: 0x7C2D12)]
    case .focus: return [Color(hex: 0x38BDF8), Color(hex: 0x6366F1), Color(hex: 0x1E1B4B)]
    case .workout: return [Color(hex: 0xF43F5E), Color(hex: 0xD946EF), Color(hex: 0x4C0519)]
    case .lateNight: return [Color(hex: 0x8B5CF6), Color(hex: 0x312E81), Color(hex: 0x09090F)]
    }
  }

  var searchQueries: [String] {
    switch self {
    case .morning: return ["mpb acustico leve", "acoustic morning indie chill", "bossa nova cafe morning", "soft acoustic pop"]
    case .focus: return ["lofi hip hop study beats", "instrumental piano focus", "ambient chill study music", "deep focus instrumental"]
    case .workout: return ["gym workout motivation songs", "workout pop dance hits", "phonk gym workout", "hip hop workout energy"]
    case .lateNight: return ["r&b slow jam late night", "chill midnight indie", "soft jazz late night", "acoustic chill night"]
    }
  }

  /// Termos bloqueados para impedir que gêneros fora do clima (ex.: sertanejo no Treino) ou mixes de 1h invadam a fila.
  var blockedTerms: [String] {
    let commonLong = ["1 hour", "2 hour", "3 hour", "full album", "megamix", "nonstop", "non-stop", "dj set", "playlist completa", "ao vivo completo", "podcast", "entrevista", "audiobook"]
    switch self {
    case .workout:
      return commonLong + ["sertanejo", "sofrencia", "modao", "pagode", "samba", "gospel", "louvor", "adoracao", "arrocha", "brega", "forro", "piseiro", "bossa nova", "dormir", "ninar", "meditacao", "relaxar", "calmo", "acustico", "lofi", "lo-fi", "piano solo", "chuva"]
    case .focus:
      return commonLong + ["sertanejo", "sofrencia", "funk", "forro", "piseiro", "arrocha", "pagode", "brega", "heavy metal", "workout", "treino", "academia"]
    case .morning:
      return commonLong + ["heavy metal", "phonk", "hardstyle", "brega", "funk proibid", "treino", "academia"]
    case .lateNight:
      return commonLong + ["heavy metal", "phonk", "hardstyle", "treino", "academia", "workout", "forro", "piseiro", "arrocha"]
    }
  }

  func accepts(_ track: Track) -> Bool {
    // Evita vídeos gigantes (45-60 min de compilação) e vinhetas curtas demais
    if track.duration > 600 { return false }
    if track.duration > 0 && track.duration < 75 { return false }
    let hay = "\(track.title) \(track.artist) \(track.album)"
      .folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current)
    for term in blockedTerms {
      if hay.contains(term) { return false }
    }
    return true
  }

  /// Mix sugerido automaticamente para o horário atual.
  static var current: MomentMixKind {
    let h = Calendar.current.component(.hour, from: Date())
    if h >= 5 && h < 12 { return .morning }
    if h >= 12 && h < 17 { return .focus }
    if h >= 17 && h < 22 { return .workout }
    return .lateNight
  }

  /// Ordena com o mix do horário atual sempre primeiro.
  static var orderedForNow: [MomentMixKind] {
    let now = current
    return [now] + allCases.filter { $0 != now }
  }
}

@MainActor
enum MomentMixLauncher {
  private static var loadingKind: MomentMixKind?

  static func launch(_ kind: MomentMixKind, openPlayer: Bool = true) {
    guard loadingKind != kind else { return }
    loadingKind = kind
    Haptics.medium()
    AppModel.shared.showToast(L("Preparando mix “{0}”…", kind.title))

    Task { @MainActor in
      defer { loadingKind = nil }
      let store = LibraryStore.shared
      let player = AudioPlayer.shared

      // Busca faixas puras do clima selecionado (sem misturar favoritas de outros gêneros na fila)
      var fresh: [Track] = []
      for q in kind.searchQueries {
        let found = await MusicEngine.shared.searchSongs(query: q, limit: 14)
        fresh.append(contentsOf: found.filter { kind.accepts($0) })
        if fresh.count >= 40 { break }
      }

      var queue: [Track] = []
      var seen = Set<String>()
      var perArtist: [String: Int] = [:]
      func add(_ tr: Track) {
        let k = SmartRadio.key(for: tr)
        guard !k.isEmpty, seen.insert(k).inserted else { return }
        let artistKey = LibraryStore.mainArtist(tr.artist).lowercased()
        if !artistKey.isEmpty, (perArtist[artistKey] ?? 0) >= 2 { return }
        if !artistKey.isEmpty { perArtist[artistKey, default: 0] += 1 }
        queue.append(tr)
      }

      for tr in fresh.shuffled() {
        add(tr)
        if queue.count >= 32 { break }
      }

      if queue.isEmpty {
        queue = Array((store.recentTracks + store.favoriteTracks + (AppModel.shared.feed?.topBrazil ?? [])).uniqueById().filter { kind.accepts($0) }.prefix(24)).shuffled()
      }

      guard let first = queue.first else {
        AppModel.shared.showToast(L("Não foi possível carregar este mix agora"))
        return
      }
      for tr in queue { store.register(tr) }
      player.autoplayRadio = true
      player.play(first, in: queue, context: "Mix · \(kind.title)")
      if openPlayer && !AppModel.shared.showCarMode {
        AppModel.shared.showPlayer = true
      }
    }
  }
}

struct MomentMixesSection: View {
  private let nowKind = MomentMixKind.current

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      SectionHeader(
        title: L("Mixes do momento"),
        subtitle: L("Trilha certa para cada hora do dia")
      )
      HRow(spacing: 12) {
        ForEach(MomentMixKind.orderedForNow) { kind in
          MomentMixCard(kind: kind, isNow: kind == nowKind)
        }
      }
    }
  }
}

private struct MomentMixCard: View {
  let kind: MomentMixKind
  let isNow: Bool

  var body: some View {
    Button {
      MomentMixLauncher.launch(kind)
    } label: {
      ZStack(alignment: .topLeading) {
        LinearGradient(colors: kind.gradient, startPoint: .topLeading, endPoint: .bottomTrailing)

        // Brilho líquido sutil
        Circle()
          .fill(.white.opacity(0.20))
          .frame(width: 110, height: 110)
          .blur(radius: 26)
          .offset(x: 80, y: -30)

        VStack(alignment: .leading, spacing: 0) {
          HStack {
            Image(systemName: kind.icon)
              .font(.system(size: 22, weight: .bold))
              .foregroundStyle(.white)
            Spacer()
            if isNow {
              Text(L("AGORA"))
                .font(Theme.font(10, .heavy))
                .tracking(0.8)
                .foregroundStyle(.white)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(Capsule().fill(.white.opacity(0.24)))
            }
          }
          Spacer()
          Text(kind.title)
            .font(Theme.font(17, .bold))
            .foregroundStyle(.white)
            .lineLimit(1)
          Text(kind.subtitle)
            .font(Theme.font(12, .medium))
            .foregroundStyle(.white.opacity(0.84))
            .lineLimit(2)
            .padding(.top, 2)
        }
        .padding(14)
      }
      .frame(width: 168, height: 132)
      .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: 22, style: .continuous)
          .stroke(.white.opacity(isNow ? 0.45 : 0.20), lineWidth: isNow ? 1.4 : 0.8)
      )
      .shadow(color: kind.gradient.first?.opacity(isNow ? 0.36 : 0.18) ?? .clear, radius: 14, y: 6)
    }
    .buttonStyle(PressableStyle(scale: 0.96))
  }
}
