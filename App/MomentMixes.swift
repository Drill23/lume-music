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

/// 6.4 · "Feito pra agora": cartão grande do mix da hora do dia (degradê da cor do mix, ícone, nome, descrição e play branco).
struct MomentMixHeroCard: View {
  var kind: MomentMixKind = MomentMixKind.current

  private var accent: Color { kind.gradient.count > 1 ? kind.gradient[1] : (kind.gradient.first ?? .black) }

  var body: some View {
    Button {
      MomentMixLauncher.launch(kind)
    } label: {
      ZStack(alignment: .topLeading) {
        VStack(alignment: .leading, spacing: 0) {
          Image(systemName: kind.icon)
            .font(.system(size: 24, weight: .bold))
            .foregroundStyle(.white.opacity(0.92))
          Spacer(minLength: 6)
          Text(L("Mix {0}", kind.title))
            .font(Theme.font(21, .bold))
            .foregroundStyle(.white)
            .lineLimit(1)
          Text(kind.subtitle)
            .font(Theme.font(13.5, .medium))
            .foregroundStyle(.white.opacity(0.78))
            .lineLimit(1)
            .padding(.top, 2)
            .padding(.trailing, 64)
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 16)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)

        Image(systemName: "play.fill")
          .font(.system(size: 20, weight: .bold))
          .foregroundStyle(accent.opacity(0.95))
          .offset(x: 2)
          .frame(width: 48, height: 48)
          .background(Circle().fill(.white))
          .shadow(color: .black.opacity(0.25), radius: 8, y: 3)
          .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
          .padding(16)
      }
      .frame(height: 132)
      .frame(maxWidth: .infinity)
      // O brilho fica no fundo: dentro do ZStack ele aumentava a altura e cortava o conteúdo.
      .background {
        ZStack(alignment: .topLeading) {
          LinearGradient(colors: kind.gradient, startPoint: .topLeading, endPoint: .bottomTrailing)
          // 120 Hz: RadialGradient pré-suavizado (substitui Circle + .blur(radius: 34) ao vivo durante a rolagem).
          RadialGradient(
            colors: [.white.opacity(0.22), .white.opacity(0.06), .clear],
            center: .init(x: 0.85, y: 0.12),
            startRadius: 8,
            endRadius: 150
          )
        }
        .allowsHitTesting(false)
      }
      .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).stroke(.white.opacity(0.22), lineWidth: 0.8))
      .shadow(color: kind.gradient.first?.opacity(0.28) ?? .clear, radius: 14, y: 6)
      .contentShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
    .buttonStyle(PressableStyle(scale: 0.98))
    .accessibilityLabel(L("Mix {0}", kind.title))
  }
}

/// 6.4 · Todos os mixes: os do momento (hora do dia) e os personalizados (gêneros e histórico).
struct MixesHubView: View {
  @ObservedObject private var home = HomeStore.shared
  @State private var historyMixes: [PersonalizedMix] = []

  private var personal: [PersonalizedMix] { Array((home.genreMixes + historyMixes).prefix(10)) }
  private let cols = [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)]

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: FeedLayout.sectionGap) {
        VStack(alignment: .leading, spacing: 4) {
          Text(L("Mixes"))
            .font(Theme.font(34, .bold))
            .foregroundStyle(Theme.text)
          Text(L("Trilha certa para cada hora do dia"))
            .font(Theme.font(14))
            .foregroundStyle(Theme.secondary)
        }
        .padding(.horizontal, FeedLayout.gutter)

        VStack(alignment: .leading, spacing: 12) {
          FeedSectionHeader(title: L("Mixes do momento"))
          LazyVGrid(columns: cols, spacing: 12) {
            ForEach(MomentMixKind.orderedForNow) { kind in
              MomentMixCard(kind: kind, isNow: kind == MomentMixKind.current, width: nil)
            }
          }
          .padding(.horizontal, FeedLayout.gutter)
        }

        if !personal.isEmpty {
          VStack(alignment: .leading, spacing: 12) {
            FeedSectionHeader(title: L("Para você"), subtitle: L("Com base no que você ouve"))
            FeedRow(spacing: 14) {
              ForEach(personal) { mix in PersonalizedMixCard(mix: mix) }
            }
          }
        }
      }
      .padding(.top, 8)
      .padding(.bottom, 20)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L("Mixes"), threshold: 40)
    .task {
      let built = await HomeStore.historyMixes()
      guard !Task.isCancelled else { return }
      historyMixes = built
    }
  }
}

private struct MomentMixCard: View {
  let kind: MomentMixKind
  let isNow: Bool
  var width: CGFloat? = 168

  var body: some View {
    Button {
      MomentMixLauncher.launch(kind)
    } label: {
      ZStack(alignment: .topLeading) {
        LinearGradient(colors: kind.gradient, startPoint: .topLeading, endPoint: .bottomTrailing)

        // Brilho líquido sutil (RadialGradient sem .blur(radius: 26) ao vivo)
        RadialGradient(
          colors: [.white.opacity(0.22), .white.opacity(0.05), .clear],
          center: .init(x: 0.88, y: 0.12),
          startRadius: 4,
          endRadius: 96
        )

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
      .frame(width: width, height: 132)
      .frame(maxWidth: width == nil ? .infinity : nil)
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
