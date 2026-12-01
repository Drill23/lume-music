import AppIntents
import SwiftUI
import WidgetKit

// Widgets do Lume Music (5.4.0): "Tocando agora" (capa), "Vinil" e "Fita K7", todos com anterior / tocar-pausar / próxima.
// O app grava no App Group o JSON (textos já traduzidos, cores da capa) + cover.jpg / vinyl.png / tape.png; o widget só lê.

@main
struct LumeWidgetBundle: WidgetBundle {
  var body: some Widget {
    LumeNowPlayingWidget()
    LumeVinylWidget()
    LumeTapeWidget()
  }
}

enum LumeWidgetStyle { case cover, vinyl, tape }

struct LumeEntry: TimelineEntry {
  let date: Date
  let data: WidgetNowPlaying?
  let cover: UIImage?
  let vinyl: UIImage?
  let tape: UIImage?
  let strings: WidgetStrings
}

struct LumeProvider: TimelineProvider {
  let style: LumeWidgetStyle

  func placeholder(in context: Context) -> LumeEntry {
    let s = WidgetStore.readStrings()
    return LumeEntry(date: Date(), data: WidgetNowPlaying(title: s.placeholderTitle, artist: s.placeholderArtist, isPlaying: true),
                     cover: nil, vinyl: nil, tape: nil, strings: s)
  }

  func getSnapshot(in context: Context, completion: @escaping (LumeEntry) -> Void) {
    completion(context.isPreview ? placeholder(in: context) : current())
  }

  func getTimeline(in context: Context, completion: @escaping (Timeline<LumeEntry>) -> Void) {
    // O app pede a atualização (reloadAllTimelines) só quando faixa, tocar/pausar ou arte mudam.
    completion(Timeline(entries: [current()], policy: .never))
  }

  private func current() -> LumeEntry {
    func load(_ path: String?) -> UIImage? { path.flatMap { UIImage(contentsOfFile: $0) } }
    return LumeEntry(
      date: Date(),
      data: WidgetStore.read(),
      cover: load(WidgetStore.coverPath()),
      vinyl: style == .vinyl ? load(WidgetStore.vinylPath()) : nil,
      tape: style == .tape ? load(WidgetStore.tapePath()) : nil,
      strings: WidgetStore.readStrings())
  }
}

struct LumeNowPlayingWidget: Widget {
  var body: some WidgetConfiguration {
    StaticConfiguration(kind: WidgetStore.kind, provider: LumeProvider(style: .cover)) { entry in
      LumeWidgetView(entry: entry, style: .cover)
    }
    .configurationDisplayName(LocalizedStringResource("Tocando agora"))
    .description(LocalizedStringResource("A música atual do Lume Music, com os controles."))
    .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryRectangular])
    .contentMarginsDisabled()
  }
}

struct LumeVinylWidget: Widget {
  var body: some WidgetConfiguration {
    StaticConfiguration(kind: WidgetStore.kindVinyl, provider: LumeProvider(style: .vinyl)) { entry in
      LumeWidgetView(entry: entry, style: .vinyl)
    }
    .configurationDisplayName(LocalizedStringResource("Vinil"))
    .description(LocalizedStringResource("A capa no selo de um disco de vinil, com os controles."))
    .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryRectangular])
    .contentMarginsDisabled()
  }
}

struct LumeTapeWidget: Widget {
  var body: some WidgetConfiguration {
    StaticConfiguration(kind: WidgetStore.kindTape, provider: LumeProvider(style: .tape)) { entry in
      LumeWidgetView(entry: entry, style: .tape)
    }
    .configurationDisplayName(LocalizedStringResource("Fita K7"))
    .description(LocalizedStringResource("Uma fita K7 com a música atual e os controles."))
    .supportedFamilies([.systemMedium, .systemLarge, .accessoryRectangular])
    .contentMarginsDisabled()
  }
}

// MARK: - Visual "Prisma"

private enum Prism {
  static let peach = Color(red: 1.00, green: 0.70, blue: 0.48)
  static let rose = Color(red: 0.96, green: 0.36, blue: 0.55)
  static let lavender = Color(red: 0.55, green: 0.45, blue: 0.95)
  static let sky = Color(red: 0.49, green: 0.78, blue: 1.00)
  static let colors = [peach, rose, lavender, sky]
}

private extension Color {
  init?(hexString: String?) {
    guard let h = hexString, h.count == 6, let v = UInt32(h, radix: 16) else { return nil }
    self.init(red: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255, blue: Double(v & 0xFF) / 255)
  }
}

struct LumeWidgetView: View {
  let entry: LumeEntry
  let style: LumeWidgetStyle
  @Environment(\.widgetFamily) private var family
  @Environment(\.colorScheme) private var scheme
  @Environment(\.widgetRenderingMode) private var renderingMode

  private var accented: Bool { renderingMode == .accented }
  private var ink: Color { scheme == .dark ? .white : Color(red: 0.08, green: 0.08, blue: 0.12) }
  private var inkSoft: Color { ink.opacity(0.68) }
  private var playing: Bool { entry.data?.isPlaying == true }
  private var colorA: Color { Color(hexString: entry.data?.colorA) ?? Prism.rose }
  private var colorB: Color { Color(hexString: entry.data?.colorB) ?? Prism.lavender }

  var body: some View {
    Group {
      switch family {
      case .accessoryRectangular: accessory
      default:
        if entry.data == nil { emptyState } else { content }
      }
    }
    .widgetURL(URL(string: "lumemusic://tocando"))
    .containerBackground(for: .widget) { background }
  }

  // MARK: Fundo: gradiente suave das cores da capa + véu de vidro

  @ViewBuilder private var background: some View {
    if family == .accessoryRectangular {
      Color.clear
    } else {
      ZStack {
        LinearGradient(colors: [colorA, colorB], startPoint: .topLeading, endPoint: .bottomTrailing)
        RadialGradient(colors: [.white.opacity(scheme == .dark ? 0.16 : 0.34), .clear], center: .topLeading, startRadius: 0, endRadius: 260)
        Rectangle().fill(scheme == .dark ? Color.black.opacity(0.42) : Color.white.opacity(0.50))
      }
    }
  }

  // MARK: Conteúdo por estilo/família

  @ViewBuilder private var content: some View {
    switch (style, family) {
    case (.cover, .systemSmall): coverSmall
    case (.cover, .systemMedium): coverMedium
    case (.cover, _): coverLarge
    case (.vinyl, .systemSmall): vinylSmall
    case (.vinyl, .systemMedium): vinylMedium
    case (.vinyl, _): vinylLarge
    case (.tape, .systemMedium): tapeMedium
    case (.tape, _): tapeLarge
    }
  }

  // MARK: Peças

  /// Capa quadrada (ou ícone do Lume se ainda não há arquivo).
  private func coverView(_ side: CGFloat, radius: CGFloat) -> some View {
    ZStack {
      if let cover = entry.cover {
        Image(uiImage: cover).resizable().widgetAccentedRenderingMode(.desaturated).scaledToFill()
      } else {
        LinearGradient(colors: [Prism.rose, Prism.lavender], startPoint: .topLeading, endPoint: .bottomTrailing)
          .overlay(Image(systemName: "music.note").font(.system(size: side * 0.4, weight: .semibold)).foregroundStyle(.white.opacity(0.9)))
      }
    }
    .frame(width: side, height: side)
    .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
    .overlay(RoundedRectangle(cornerRadius: radius, style: .continuous).strokeBorder(.white.opacity(0.28), lineWidth: 0.8))
    .shadow(color: .black.opacity(0.22), radius: 6, y: 3)
  }

  /// Disco: a imagem desenhada pelo app, ou um disco prisma simples enquanto ela não existe.
  private func discView(_ side: CGFloat) -> some View {
    Group {
      if let v = entry.vinyl {
        Image(uiImage: v).resizable().widgetAccentedRenderingMode(.desaturated).scaledToFit()
      } else {
        LumeDiscIcon(side: side)
      }
    }
    .frame(width: side, height: side)
    .shadow(color: .black.opacity(0.30), radius: 8, y: 4)
  }

  private func tapeView(width: CGFloat) -> some View {
    let aspect = CGFloat(entry.data?.tapeAspect ?? 1.45)
    return Group {
      if let t = entry.tape {
        Image(uiImage: t).resizable().widgetAccentedRenderingMode(.desaturated).scaledToFit()
      } else {
        RoundedRectangle(cornerRadius: 12, style: .continuous)
          .fill(LinearGradient(colors: [Prism.rose, Prism.lavender], startPoint: .topLeading, endPoint: .bottomTrailing))
          .overlay(Image(systemName: "recordingtape").font(.system(size: width * 0.26, weight: .semibold)).foregroundStyle(.white.opacity(0.9)))
          .padding(width * 0.04)
      }
    }
    .frame(width: width, height: width / aspect)
    .shadow(color: .black.opacity(0.25), radius: 6, y: 3)
  }

  private func titleBlock(titleSize: CGFloat, artistSize: CGFloat, titleLines: Int = 1) -> some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(entry.data?.title ?? "")
        .font(.system(size: titleSize, weight: .bold, design: .rounded))
        .foregroundStyle(ink)
        .lineLimit(titleLines)
        .minimumScaleFactor(0.8)
        .widgetAccentable()
      Text(entry.data?.artist ?? "")
        .font(.system(size: artistSize, weight: .medium, design: .rounded))
        .foregroundStyle(inkSoft)
        .lineLimit(1)
    }
  }

  /// Anterior · tocar/pausar · próxima numa cápsula de vidro; alvos grandes o bastante para o dedo.
  private func controls(compact: Bool) -> some View {
    let h: CGFloat = compact ? 34 : 44
    let side: CGFloat = compact ? 34 : 46
    let big: CGFloat = compact ? 38 : 46
    return HStack(spacing: compact ? 2 : 6) {
      controlButton("backward.fill", intent: LumePreviousIntent(), label: entry.strings.previousLabel, w: side, h: h)
      Button(intent: LumeTogglePlayIntent()) {
        Image(systemName: playing ? "pause.fill" : "play.fill")
          .font(.system(size: big * 0.44, weight: .bold))
          .foregroundStyle(.white)
          .frame(width: big, height: big)
          .background(Circle().fill(LinearGradient(colors: [Prism.rose, Prism.lavender], startPoint: .topLeading, endPoint: .bottomTrailing)))
          .widgetAccentable()
      }
      .buttonStyle(.plain)
      .accessibilityLabel(entry.strings.toggleLabel)
      controlButton("forward.fill", intent: LumeNextIntent(), label: entry.strings.nextLabel, w: side, h: h)
    }
    .padding(.horizontal, compact ? 4 : 8)
    .padding(.vertical, compact ? 2 : 3)
    .background(.ultraThinMaterial, in: Capsule())
    .overlay(Capsule().strokeBorder(.white.opacity(scheme == .dark ? 0.20 : 0.50), lineWidth: 0.8))
    .environment(\.layoutDirection, .leftToRight)
  }

  private func controlButton<I: AppIntent>(_ symbol: String, intent: I, label: String, w: CGFloat, h: CGFloat) -> some View {
    Button(intent: intent) {
      Image(systemName: symbol)
        .font(.system(size: h * 0.40, weight: .bold))
        .foregroundStyle(ink)
        .frame(width: w, height: h)
        .contentShape(Rectangle())
        .widgetAccentable()
    }
    .buttonStyle(.plain)
    .accessibilityLabel(label)
  }

  // MARK: Estado vazio (nada tocando)

  private var emptyState: some View {
    let small = family == .systemSmall
    return VStack(spacing: small ? 6 : 10) {
      LumeDiscIcon(side: small ? 54 : (family == .systemLarge ? 110 : 66))
      Text(entry.strings.nothingPlaying)
        .font(.system(size: small ? 14 : 16, weight: .bold, design: .rounded))
        .foregroundStyle(ink)
        .widgetAccentable()
      Text(entry.strings.openHint)
        .font(.system(size: small ? 11 : 12.5, weight: .medium, design: .rounded))
        .foregroundStyle(inkSoft)
        .multilineTextAlignment(.center)
        .lineLimit(small ? 3 : 2)
        .minimumScaleFactor(0.8)
    }
    .padding(14)
    .frame(maxWidth: .infinity, maxHeight: .infinity)
  }

  // MARK: Capa

  private var coverSmall: some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack(alignment: .top, spacing: 9) {
        coverView(52, radius: 13)
        titleBlock(titleSize: 13, artistSize: 11.5, titleLines: 2)
      }
      Spacer(minLength: 0)
      controls(compact: true).frame(maxWidth: .infinity)
    }
    .padding(12)
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
  }

  private var coverMedium: some View {
    HStack(spacing: 14) {
      coverView(122, radius: 22)
      VStack(alignment: .leading, spacing: 6) {
        titleBlock(titleSize: 18, artistSize: 14, titleLines: 2)
        Spacer(minLength: 0)
        controls(compact: false)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(16)
  }

  private var coverLarge: some View {
    VStack(spacing: 12) {
      coverView(190, radius: 26)
      titleBlock(titleSize: 20, artistSize: 15).frame(maxWidth: .infinity, alignment: .leading)
      controls(compact: false)
    }
    .padding(18)
  }

  // MARK: Vinil

  private var vinylSmall: some View {
    VStack(alignment: .leading, spacing: 6) {
      HStack(alignment: .center, spacing: 8) {
        discView(60)
        titleBlock(titleSize: 13, artistSize: 11.5, titleLines: 2)
      }
      Spacer(minLength: 0)
      controls(compact: true).frame(maxWidth: .infinity)
    }
    .padding(12)
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
  }

  private var vinylMedium: some View {
    HStack(spacing: 12) {
      discView(130)
      VStack(alignment: .leading, spacing: 6) {
        titleBlock(titleSize: 18, artistSize: 14, titleLines: 2)
        Spacer(minLength: 0)
        controls(compact: false)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(14)
  }

  private var vinylLarge: some View {
    VStack(spacing: 10) {
      discView(220)
      titleBlock(titleSize: 20, artistSize: 15).frame(maxWidth: .infinity, alignment: .leading)
      controls(compact: false)
    }
    .padding(18)
  }

  // MARK: K7

  private var tapeMedium: some View {
    HStack(spacing: 10) {
      tapeView(width: 150)
      VStack(alignment: .leading, spacing: 6) {
        titleBlock(titleSize: 16, artistSize: 13, titleLines: 2)
        Spacer(minLength: 0)
        controls(compact: true)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(14)
  }

  private var tapeLarge: some View {
    VStack(spacing: 10) {
      tapeView(width: 300)
      titleBlock(titleSize: 20, artistSize: 15).frame(maxWidth: .infinity, alignment: .leading)
      controls(compact: false)
    }
    .padding(18)
  }

  // MARK: Tela de bloqueio (Capa, Vinil ou Fita K7 + controles completos)

  private var accessory: some View {
    HStack(spacing: 8) {
      accessoryArt
      VStack(alignment: .leading, spacing: 3) {
        if let d = entry.data {
          VStack(alignment: .leading, spacing: 0.5) {
            Text(d.title)
              .font(.system(size: 12.5, weight: .bold, design: .rounded))
              .lineLimit(1)
              .widgetAccentable()
            Text(d.artist)
              .font(.system(size: 10.5, weight: .medium, design: .rounded))
              .opacity(0.75)
              .lineLimit(1)
          }
          HStack(spacing: 6) {
            Button(intent: LumePreviousIntent()) {
              Image(systemName: "backward.fill")
                .font(.system(size: 11, weight: .bold))
                .frame(width: 24, height: 22)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(entry.strings.previousLabel)

            Button(intent: LumeTogglePlayIntent()) {
              Image(systemName: playing ? "pause.fill" : "play.fill")
                .font(.system(size: 12, weight: .bold))
                .frame(width: 26, height: 22)
                .background(Capsule().fill(.white.opacity(0.24)))
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(entry.strings.toggleLabel)

            Button(intent: LumeNextIntent()) {
              Image(systemName: "forward.fill")
                .font(.system(size: 11, weight: .bold))
                .frame(width: 24, height: 22)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(entry.strings.nextLabel)
          }
          .environment(\.layoutDirection, .leftToRight)
        } else {
          Text(entry.strings.nothingPlaying)
            .font(.system(size: 13, weight: .bold, design: .rounded))
            .lineLimit(1)
          Text(entry.strings.openShort)
            .font(.system(size: 11, design: .rounded))
            .opacity(0.75)
            .lineLimit(1)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(.horizontal, 2)
  }

  @ViewBuilder
  private var accessoryArt: some View {
    switch style {
    case .vinyl:
      if let v = entry.vinyl {
        Image(uiImage: v)
          .resizable()
          .widgetAccentedRenderingMode(.desaturated)
          .scaledToFit()
          .frame(width: 44, height: 44)
          .clipShape(Circle())
          .overlay(Circle().strokeBorder(.white.opacity(0.32), lineWidth: 0.7))
      } else {
        LumeDiscIcon(side: 44)
      }
    case .tape:
      if let t = entry.tape {
        Image(uiImage: t)
          .resizable()
          .widgetAccentedRenderingMode(.desaturated)
          .scaledToFit()
          .frame(width: 54, height: 36)
          .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
          .overlay(RoundedRectangle(cornerRadius: 6, style: .continuous).strokeBorder(.white.opacity(0.32), lineWidth: 0.7))
      } else {
        RoundedRectangle(cornerRadius: 7, style: .continuous)
          .fill(.white.opacity(0.16))
          .frame(width: 52, height: 36)
          .overlay(Image(systemName: "recordingtape").font(.system(size: 18, weight: .semibold)))
      }
    case .cover:
      if let c = entry.cover {
        Image(uiImage: c)
          .resizable()
          .widgetAccentedRenderingMode(.desaturated)
          .scaledToFill()
          .frame(width: 44, height: 44)
          .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
          .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(.white.opacity(0.30), lineWidth: 0.7))
      } else {
        RoundedRectangle(cornerRadius: 10, style: .continuous)
          .fill(.white.opacity(0.16))
          .frame(width: 44, height: 44)
          .overlay(Image(systemName: "music.note").font(.system(size: 18, weight: .semibold)))
      }
    }
  }
}

/// Ícone do Lume desenhado em vetor: disco escuro com anel prisma e selo colorido.
struct LumeDiscIcon: View {
  let side: CGFloat
  var body: some View {
    ZStack {
      Circle().fill(AngularGradient(colors: Prism.colors + [Prism.peach], center: .center))
      Circle().fill(Color(red: 0.07, green: 0.06, blue: 0.10)).padding(side * 0.07)
      Circle().stroke(Color.white.opacity(0.07), lineWidth: 1).padding(side * 0.20)
      Circle().stroke(Color.white.opacity(0.07), lineWidth: 1).padding(side * 0.30)
      Circle()
        .fill(LinearGradient(colors: [Prism.peach, Prism.rose, Prism.lavender], startPoint: .topLeading, endPoint: .bottomTrailing))
        .padding(side * 0.35)
      Circle().fill(Color(red: 0.07, green: 0.06, blue: 0.10)).frame(width: side * 0.07, height: side * 0.07)
    }
    .frame(width: side, height: side)
    .accessibilityHidden(true)
  }
}
