import SwiftUI

// MARK: - Shimmer leve (só anima quando visível, com o app ativo e sem "Reduzir Movimento")

struct LightShimmer: ViewModifier {
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var dim = false

  private var active: Bool { scenePhase == .active && !reduceMotion && !PerfGovernor.shared.reduced }

  func body(content: Content) -> some View {
    // 7.0.5: pulso de opacidade leve (substitui 40 GeometryReaders + .mask(content) simultâneos durante carga).
    content
      .opacity(dim ? 0.52 : 1)
      .onAppear {
        guard active else { return }
        withAnimation(.easeInOut(duration: 0.9).repeatForever(autoreverses: true)) { dim = true }
      }
      .onDisappear { dim = false }
  }
}

struct SoftBlock: View {
  var width: CGFloat? = nil
  var height: CGFloat
  var radius: CGFloat = 14
  var body: some View {
    RoundedRectangle(cornerRadius: radius, style: .continuous)
      .fill(Theme.fillStrong)
      .frame(width: width, height: height)
      .modifier(LightShimmer())
  }
}

struct SkeletonTrackRows: View {
  var count = 10
  var body: some View {
    VStack(spacing: 0) {
      ForEach(0..<count, id: \.self) { _ in
        HStack(spacing: 12) {
          SoftBlock(width: 26, height: 14, radius: 5)
          SoftBlock(width: 50, height: 50, radius: 8)
          VStack(alignment: .leading, spacing: 7) {
            SoftBlock(width: 168, height: 14, radius: 6)
            SoftBlock(width: 104, height: 12, radius: 6)
          }
          Spacer(minLength: 0)
        }
        .padding(.vertical, 5)
        .frame(height: 60)
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .accessibilityHidden(true)
  }
}

// MARK: - 6.4 · Medidas e peças comuns do Início / Explorar

enum FeedLayout {
  /// Margem lateral das telas Início e Explorar.
  static let gutter: CGFloat = 20
  /// Espaço entre seções.
  static let sectionGap: CGFloat = 26
}

/// Título de seção: ~21 pt forte, "Ver tudo" cinza à direita alinhado pela base do título.
struct FeedSectionHeader: View {
  let title: String
  var subtitle: String? = nil
  var actionLabel: String? = nil
  var action: (() -> Void)? = nil

  var body: some View {
    HStack(alignment: .center, spacing: 10) {
      Capsule().fill(Theme.prismDiagonal).frame(width: 4, height: 23).accessibilityHidden(true)
      VStack(alignment: .leading, spacing: 3) {
        Text(title)
          .font(Theme.font(22, .bold)).tracking(-0.45)
          .foregroundStyle(Theme.text)
          .lineLimit(1)
          .minimumScaleFactor(0.8)
        if let subtitle {
          Text(subtitle)
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }
      }
      Spacer(minLength: 8)
      if let action {
        Button {
          Haptics.light()
          action()
        } label: {
          HStack(spacing: 3) {
            Text(actionLabel ?? L("Ver tudo")).font(Theme.font(13, .semibold))
            Image(systemName: "chevron.forward").font(.system(size: 11, weight: .semibold))
          }
          .foregroundStyle(Theme.secondary)
          .padding(.horizontal, 10).frame(minHeight: 32)
          .background(Theme.fill, in: Capsule()).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
    }
    .padding(.horizontal, FeedLayout.gutter)
  }
}

/// Fileira horizontal que rola, com a margem de 18 pt.
struct FeedRow<Content: View>: View {
  var spacing: CGFloat = 12
  @ViewBuilder var content: () -> Content
  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      LazyHStack(alignment: .top, spacing: spacing) { content() }
        .padding(.horizontal, FeedLayout.gutter)
        .padding(.vertical, 6)
    }
    .scrollClipDisabled()
  }
}

// MARK: - Cores de posição nas paradas

enum ChartRank {
  /// 1º ouro, 2º prata, 3º bronze (bem distintos entre si); o resto em cinza suave.
  static func color(_ rank: Int) -> Color {
    switch rank {
    case 1: return Color(hex: 0xFFC861)
    case 2: return Color(hex: 0xC9CED6)
    case 3: return Color(hex: 0xD9895B)
    default: return Theme.secondary
    }
  }
}

/// Linha de música numerada com as cores de medalha. Desenha o número aqui e usa `TrackRow` sem posição.
struct RankedTrackRow: View {
  let track: Track
  let rank: Int
  var queue: [Track]? = nil
  var continuesList: Bool = false
  var showArtwork: Bool = true

  var body: some View {
    HStack(spacing: 12) {
      Text("\(rank)")
        .font(Theme.font(16, .bold))
        .foregroundStyle(ChartRank.color(rank))
        .monospacedDigit()
        .frame(width: 26, height: 44)
        .contentShape(Rectangle())
        .onTapGesture {
          Haptics.light()
          AudioPlayer.shared.playFromList(track, queue: queue, continuesList: continuesList)
        }
      TrackRow(track: track, rank: nil, queue: queue, continuesList: continuesList, showArtwork: showArtwork)
    }
  }
}

// MARK: - Seletor de país / Global (chips de vidro com bandeira)

extension ChartPlace {
  /// Nome curto para o chip.
  var short: String {
    switch id {
    case "us": return L("EUA")
    case "kr": return L("Coreia")
    default: return localizedName
    }
  }
}

struct PlaceChipsBar: View {
  let selected: String
  var places: [ChartPlace] = ChartPlace.ordered(for: ChartPlace.userPlace)
  let onSelect: (ChartPlace) -> Void

  var body: some View {
    ScrollViewReader { proxy in
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
          ForEach(places) { p in
            PlaceChip(place: p, active: p.id == selected) { onSelect(p) }
              .id(p.id)
          }
        }
        .glassGroup(spacing: 8)
        .padding(.horizontal, FeedLayout.gutter)
        .padding(.vertical, 2)
      }
      .scrollClipDisabled()
      .onChange(of: selected) { _, new in
        withAnimation(.spring(response: 0.4, dampingFraction: 0.86)) { proxy.scrollTo(new, anchor: .center) }
      }
      .onAppear { proxy.scrollTo(selected, anchor: .center) }
    }
  }
}

private struct PlaceChip: View {
  let place: ChartPlace
  let active: Bool
  let action: () -> Void

  var body: some View {
    Button {
      Haptics.selection()
      action()
    } label: {
      HStack(spacing: 6) {
        Text(place.flag).font(.system(size: 17))
        Text(place.short).font(Theme.font(14, .semibold))
      }
      .foregroundStyle(active ? Theme.onPrism : Theme.text)
      .padding(.horizontal, 14)
      .frame(height: 40)
      .background {
        if active {
          Capsule().fill(Theme.prismDiagonal)
            .overlay(Capsule().stroke(Color.white.opacity(0.55), lineWidth: 0.8))
            .shadow(color: Theme.rose.opacity(0.30), radius: 8, y: 3)
        }
      }
      .modifier(ConditionalGlassCapsule(enabled: !active))
      .frame(height: 44)
      .contentShape(Capsule())
    }
    .buttonStyle(PressableStyle(scale: 0.94))
    .accessibilityLabel(place.localizedName)
    .accessibilityAddTraits(active ? .isSelected : [])
  }
}

// MARK: - Lista Top N (carregando / vazio / pronta)

struct ChartTrackList: View {
  let list: ChartList?
  let loading: Bool
  var limit: Int = 10
  let retry: () -> Void

  var body: some View {
    Group {
      if let list, !list.songs.isEmpty {
        VStack(spacing: 0) {
          ForEach(Array(list.songs.prefix(limit).uniqueById().enumerated()), id: \.element.id) { idx, tr in
            RankedTrackRow(track: tr, rank: idx + 1, queue: list.songs)
          }
        }
        .padding(.horizontal, FeedLayout.gutter)
      } else if loading {
        SkeletonTrackRows(count: min(limit, 10)).padding(.horizontal, FeedLayout.gutter)
      } else {
        VStack(spacing: 12) {
          Image(systemName: "wifi.exclamationmark").font(.system(size: 26, weight: .semibold)).foregroundStyle(Theme.tertiary)
          Text(L("Parada indisponível agora")).font(Theme.font(15, .semibold)).foregroundStyle(Theme.text)
          Button {
            Haptics.light()
            retry()
          } label: {
            Text(L("Tentar de novo"))
              .font(Theme.font(14, .semibold))
              .foregroundStyle(Theme.text)
              .padding(.horizontal, 18)
              .frame(height: 44)
              .glassCapsule(interactive: true)
          }
          .buttonStyle(PressableStyle(scale: 0.95))
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 28)
      }
    }
  }
}

extension ChartList {
  private static let relLock = NSLock()
  nonisolated(unsafe) private static var relCode = ""
  nonisolated(unsafe) private static var relFormatter: RelativeDateTimeFormatter?

  /// "Apple Music · atualizado há 5 min" — para o usuário saber de onde vem cada ranking (formatter em cache).
  var caption: String {
    if abs(updatedAt.timeIntervalSinceNow) < 60 {
      return L("Parada atualizada {0}", L("agora"))
    }
    let code = LumeI18n.currentCode
    Self.relLock.lock()
    let f: RelativeDateTimeFormatter
    if let hit = Self.relFormatter, Self.relCode == code {
      f = hit
    } else {
      let nf = RelativeDateTimeFormatter()
      nf.locale = Locale(identifier: code)
      nf.unitsStyle = .short
      Self.relCode = code
      Self.relFormatter = nf
      f = nf
    }
    let when = f.localizedString(for: updatedAt, relativeTo: Date())
    Self.relLock.unlock()
    return L("Parada atualizada {0}", when)
  }
}
