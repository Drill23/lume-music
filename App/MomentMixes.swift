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
    case .morning: return ["mpb acustico manha leve", "acoustic morning chill"]
    case .focus: return ["lofi beats study focus", "instrumental chill piano focus"]
    case .workout: return ["treino academia energia hits", "workout motivation pop hip hop"]
    case .lateNight: return ["r&b chill madrugada acustico", "late night chill vibes"]
    }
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

      // Busca faixas alinhadas ao clima/horário + combina com o gosto pessoal do usuário.
      var fresh: [Track] = []
      for q in kind.searchQueries {
        let found = await MusicEngine.shared.searchSongs(query: q, limit: 12)
        fresh.append(contentsOf: found)
        if fresh.count >= 16 { break }
      }

      // Mistura de forma inteligente com faixas da biblioteca quando o clima combina
      let personal = Array((store.favoriteTracks + store.mostPlayedTracks).uniqueById().prefix(8)).shuffled()
      var queue: [Track] = []
      var seen = Set<String>()
      func add(_ tr: Track) {
        let k = SmartRadio.key(for: tr)
        guard !k.isEmpty, seen.insert(k).inserted else { return }
        queue.append(tr)
      }

      if kind == .workout || kind == .morning {
        // Intercala descobertas do clima com favoritas do usuário
        let maxCount = max(fresh.count, personal.count)
        for i in 0..<maxCount {
          if i < fresh.count { add(fresh[i]) }
          if i < personal.count && i % 2 == 0 { add(personal[i]) }
        }
      } else {
        for tr in fresh { add(tr) }
        if queue.count < 8 {
          for tr in personal { add(tr) }
        }
      }

      if queue.isEmpty {
        queue = Array((store.recentTracks + store.favoriteTracks + (AppModel.shared.feed?.topBrazil ?? [])).uniqueById().prefix(20)).shuffled()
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
