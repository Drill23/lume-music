import SwiftUI

/// Início (6.4) — pessoal e com pouca coisa por vez: saudação, atalhos em pílulas, continuar ouvindo,
/// o mix da hora, uma vitrine curta de paradas, novidades dos seus artistas e "Para você".
/// A descoberta completa (gêneros, climas, países, paradas, rádios, podcasts) fica no Explorar.
struct HomeView: View {
  // 7.0.5: não observa AppModel inteiro (evita re-renderizar a Home ao abrir/fechar player, mudar de aba ou exibir toast).
  private var app: AppModel { AppModel.shared }
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var home = HomeStore.shared
  @ObservedObject private var lastSession = LastSessionStore.shared
  @State private var artistReleasesList: [AlbumShowcase] = AppModel.shared.artistReleases
  @State private var cachedHistoryMixes: [PersonalizedMix] = []
  /// Posição salva da última sessão (a store publicada só avisa quando a faixa muda).
  @State private var lastPosition: Double = 0

  private let gutter = FeedLayout.gutter

  var body: some View {
    LumeScroll {
      // 7.0.5: VStack para as 7 seções fixas (como na 5.3 fluida) — evita engasgo de construção tardia
      // no meio da rolagem; os carrosséis horizontais continuam LazyHStack.
      VStack(alignment: .leading, spacing: FeedLayout.sectionGap) {
        header
        pills
        ReserveCard()
        continueSection
        nowMix
        chartsShowcase
        artistReleases
        forYou
        Text(Theme.credit)
          .font(Theme.font(11.5))
          .foregroundStyle(Theme.tertiary)
          .frame(maxWidth: .infinity)
      }
      .padding(.top, 6)
      .padding(.bottom, 8)
    }
    .lumeTabScroll()
    .background(homeBackdrop)
    .refreshable {
      await home.refresh()
      await app.refreshArtistReleases()
    }
    .navigationDestination(for: LumeHub.self) { hub in hub.destination }
    .task { home.start() }
    .onAppear { refreshLastPosition() }
    .onChange(of: lastSession.session?.track.id) { _, _ in refreshLastPosition() }
    .onReceive(AppModel.shared.$artistReleases) { list in
      if artistReleasesList != list { artistReleasesList = list }
    }
  }

  private func refreshLastPosition() {
    lastPosition = LastSessionStore.load()?.position ?? 0
  }

  private var homeBackdrop: some View {
    ZStack(alignment: .top) {
      Theme.canvas
      // HyperCore: gradiente pré-suavizado multi-stop sem `.blur(radius: 20)` em tempo real (0ms GPU).
      LinearGradient(
        stops: [
          .init(color: Theme.lavender.opacity(0.26), location: 0.0),
          .init(color: Theme.sky.opacity(0.10), location: 0.35),
          .init(color: Theme.rose.opacity(0.02), location: 0.72),
          .init(color: .clear, location: 1.0),
        ],
        startPoint: .top, endPoint: .bottom
      )
      .frame(height: 440)
    }
    .ignoresSafeArea()
  }

  private var greeting: String {
    let hour = Calendar.current.component(.hour, from: Date())
    let base: String
    if hour < 5 { base = L("Boa madrugada") }
    else if hour < 12 { base = L("Bom dia") }
    else if hour < 18 { base = L("Boa tarde") }
    else { base = L("Boa noite") }
    let name = store.userName.trimmingCharacters(in: .whitespacesAndNewlines)
    if !name.isEmpty, let first = name.split(separator: " ").first {
      return "\(base), \(first)"
    }
    return base
  }

  /// Quantos lançamentos dos artistas ouvidos a pessoa ainda não viu.
  private var unseenReleaseCount: Int {
    let seen = store.seenReleaseIds
    return artistReleasesList.filter { !seen.contains($0.id) }.count
  }

  private var subline: String {
    let n = unseenReleaseCount
    if n == 1 { return L("1 lançamento novo pra você") }
    if n > 1 { return L("{0} lançamentos novos pra você", n) }
    let text = LumeI18n.dateFormatter(template: "EEEEdMMMM").string(from: Date())
    return text.prefix(1).uppercased() + text.dropFirst()
  }

  // MARK: Cabeçalho

  private var header: some View {
    HStack(alignment: .center, spacing: 10) {
      VStack(alignment: .leading, spacing: 3) {
        Label("Lume Music", systemImage: "waveform")
          .font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.accent)
        Text(greeting)
          .font(Theme.font(34, .bold))
          .tracking(-0.85)
          .foregroundStyle(Theme.text)
          .lineLimit(1)
          .minimumScaleFactor(0.7)
        HStack(spacing: 8) {
          if store.offlineMode {
            Label(L("Offline"), systemImage: "airplane")
              .font(Theme.font(11, .semibold))
              .foregroundStyle(Theme.accent)
              .padding(.horizontal, 9)
              .frame(height: 22)
              .background(Capsule().fill(Theme.fillStrong))
          }
          Text(subline)
            .font(Theme.font(14.5))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }
      }
      Spacer(minLength: 8)
      HStack(spacing: 8) {
        GlassIconButton(systemName: "bell", size: 40, badge: unseenReleaseCount > 0) { app.push(.releases) }
          .accessibilityLabel(L("Novidades dos seus artistas"))
        Menu {
          Button { app.push(.replay) } label: { Label(L("Sugestões"), systemImage: "sparkles") }
          Button { app.openCarMode() } label: { Label(L("Modo Carro"), systemImage: "car.fill") }
          Button { app.push(.settings) } label: { Label(L("Ajustes"), systemImage: "gearshape") }
        } label: {
          PrismMark(size: 40)
            .contentShape(Circle())
        }
        .accessibilityLabel(L("Menu do Lume"))
      }
      .glassGroup(spacing: 8)
    }
    .padding(.horizontal, gutter)
  }

  // MARK: Atalhos em pílulas (navegam, não filtram)

  private struct Shortcut: Identifiable {
    let id: String
    let title: String
    let icon: String
    let action: () -> Void
  }

  private var shortcutItems: [Shortcut] {
    [
      Shortcut(id: "charts", title: L("Paradas"), icon: "chart.bar.fill") {
        app.push(.country(home.homePlace.chartCountry))
      },
      Shortcut(id: "radio", title: L("Rádios"), icon: "dot.radiowaves.left.and.right") {
        app.push(.worldRadio)
      },
      Shortcut(id: "podcasts", title: L("Podcasts"), icon: "mic.fill") {
        app.push(.podcasts)
      },
      Shortcut(id: "mixes", title: L("Mixes"), icon: "waveform") {
        app.pushHub(.mixes)
      },
      Shortcut(id: "genres", title: L("Gêneros"), icon: "square.grid.2x2.fill") {
        app.pushHub(.genres)
      },
      Shortcut(id: "releases", title: L("Lançamentos"), icon: "sparkles.rectangle.stack.fill") {
        let list = home.releaseItems
        if list.isEmpty { app.push(.releases) } else { app.push(.albums(L("Lançamentos"), list)) }
      },
      Shortcut(id: "flow", title: L("Lume Flow"), icon: "infinity") {
        Haptics.medium()
        app.startFlow()
      },
      Shortcut(id: "coverflow", title: L("Cover Flow"), icon: "square.stack.3d.down.right.fill") {
        Haptics.medium()
        app.showCoverFlow = true
      },
    ]
  }

  private var pills: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 8) {
        ForEach(shortcutItems) { item in
          HomePill(title: item.title, icon: item.icon, action: item.action)
        }
      }
      .padding(.horizontal, gutter)
    }
    .scrollClipDisabled()
  }

  // MARK: Continuar ouvindo

  @ViewBuilder
  private var continueSection: some View {
    // O 1º cartão é a faixa da última sessão (tocar = continuar da posição); depois os recentes sem repetir essa faixa.
    let last = lastSession.session?.track
    let others = store.recentTracks.filter { $0.id != last?.id }
    let recent = Array(((last.map { [$0] } ?? []) + others).prefix(10))
    if !recent.isEmpty {
      VStack(alignment: .leading, spacing: 10) {
        FeedSectionHeader(title: L("Continuar ouvindo"), actionLabel: L("Ver tudo")) {
          app.push(.tracks(L("Histórico"), store.recentTracks, showRank: false))
        }
        FeedRow(spacing: 13) {
          ForEach(recent.uniqueById()) { tr in
            if let last, tr.id == last.id {
              ContinueCard(track: tr, queue: recent, resumeAt: lastPosition, onPlay: { AudioPlayer.shared.continueLastSession() })
            } else {
              ContinueCard(track: tr, queue: recent)
            }
          }
        }
      }
    }
  }

  // MARK: Feito pra agora

  private var nowMix: some View {
    VStack(alignment: .leading, spacing: 12) {
      FeedSectionHeader(title: L("Feito pra agora"), actionLabel: L("Mixes")) {
        app.pushHub(.mixes)
      }
      MomentMixHeroCard(kind: MomentMixKind.current)
        .padding(.horizontal, gutter)
    }
  }

  // MARK: Vitrine de paradas (uma só: os 3 primeiros do país)

  private var chartsShowcase: some View {
    let place = home.homePlace
    return VStack(alignment: .leading, spacing: 10) {
      FeedSectionHeader(
        title: place.isGlobal ? L("Em alta no mundo") : L("Em alta · {0}", place.localizedName),
        actionLabel: L("Top 50")
      ) {
        app.select(.explore)
      }
      ChartTrackList(list: home.homeList, loading: home.isLoadingHome || !home.settled, limit: 3) {
        Task { await home.refresh() }
      }
    }
  }

  // MARK: Novidades dos seus artistas

  @ViewBuilder
  private var artistReleases: some View {
    let items = artistReleasesList
    if !items.isEmpty {
      VStack(alignment: .leading, spacing: 10) {
        FeedSectionHeader(title: L("Novidades dos seus artistas"), subtitle: L("Lançamentos de quem você ouve"), actionLabel: L("Ver tudo")) {
          app.push(.albums(L("Novidades dos seus artistas"), items))
        }
        FeedRow(spacing: 13) {
          ForEach(items.prefix(16).uniqueById()) { a in AlbumTile(album: a, width: 142, showDate: a.releaseDate != nil) }
        }
      }
    }
  }

  // MARK: Para você (sugestões)

  /// Chave leve: só recalcula mixes do histórico quando plays/curtidas/seguidos mudam (nunca em download ou toast).
  private var historyMixKey: String {
    let topRecent = store.recentIds.first ?? ""
    return "\(store.playCounts.count)|\(store.favoriteIds.count)|\(store.followedArtists.count)|\(topRecent)"
  }

  private var forYouMixes: [PersonalizedMix] {
    Array((home.genreMixes + cachedHistoryMixes).prefix(6))
  }

  @ViewBuilder
  private var forYou: some View {
    let mixes = forYouMixes
    Group {
      if !mixes.isEmpty {
        VStack(alignment: .leading, spacing: 10) {
          FeedSectionHeader(title: L("Para você"), subtitle: OnboardingGenres.selected().isEmpty
                            ? L("Com base no que você ouve") : L("Seus gêneros e o que você ouve"))
          FeedRow(spacing: 14) {
            ForEach(mixes) { mix in PersonalizedMixCard(mix: mix) }
          }
        }
      }
    }
    .task(id: historyMixKey) {
      let built = await HomeStore.historyMixes()
      guard !Task.isCancelled else { return }
      cachedHistoryMixes = built
    }
  }
}

// MARK: - Peças do Início

/// Pílula de atalho: ícone pequeno + nome. Fundo leve (sem vidro), porque são 8 numa fileira que rola.
private struct HomePill: View {
  let title: String
  let icon: String
  let action: () -> Void

  var body: some View {
    Button {
      Haptics.selection()
      action()
    } label: {
      HStack(spacing: 6) {
        Image(systemName: icon)
          .font(.system(size: 12.5, weight: .semibold))
          .foregroundStyle(Theme.prism)
        Text(title)
          .font(Theme.font(14.5, .semibold))
          .foregroundStyle(Theme.text)
          .lineLimit(1)
      }
      .padding(.horizontal, 15)
      .frame(height: 38)
      .background(Capsule().fill(Theme.fill))
      .overlay(Capsule().stroke(Theme.hairline, lineWidth: 0.6))
      .frame(minHeight: 44)
      .contentShape(Capsule())
    }
    .buttonStyle(PressableStyle(scale: 0.95))
    .accessibilityLabel(title)
  }
}

/// "Continuar ouvindo": capa limpa, play pequeno sólido no canto, barrinha de progresso quando a música parou no meio.
private struct ContinueCard: View {
  let track: Track
  let queue: [Track]
  /// Posição (s) onde a música parou; só para a faixa da última sessão.
  var resumeAt: Double? = nil
  var onPlay: (() -> Void)? = nil

  private let side: CGFloat = 142

  private var fraction: Double? {
    guard let resumeAt, track.duration > 0, resumeAt > 3, resumeAt < track.duration - 2 else { return nil }
    return min(1, max(0, resumeAt / track.duration))
  }

  private var remaining: String? {
    guard fraction != nil, let resumeAt else { return nil }
    return L("{0} restantes", Theme.formatTime(track.duration - resumeAt))
  }

  var body: some View {
    Button {
      Haptics.light()
      if let onPlay { onPlay() } else { AudioPlayer.shared.playFromList(track, queue: queue, continuesList: false) }
    } label: {
      VStack(alignment: .leading, spacing: 8) {
        ZStack(alignment: .bottomLeading) {
          TrackArtwork(track: track, cornerRadius: 0, maxPixel: 400)
            .frame(width: side, height: side)
          if let fraction {
            Capsule()
              .fill(.white.opacity(0.35))
              .frame(width: side - 8 - 54, height: 4)
              .overlay(alignment: .leading) {
                Capsule().fill(.white).frame(width: (side - 8 - 54) * fraction, height: 4)
              }
              .padding(.leading, 8)
              .padding(.bottom, 12)
          }
          Image(systemName: "play.fill")
            .font(.system(size: 14, weight: .bold))
            .foregroundStyle(Color(hex: 0x16131F))
            .offset(x: 1)
            .frame(width: 34, height: 34)
            .background(Circle().fill(.white))
            .shadow(color: .black.opacity(0.35), radius: 6, y: 3)
            .frame(width: side, height: side, alignment: .bottomTrailing)
            .offset(x: -8, y: -8)
        }
        .frame(width: side, height: side)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Theme.hairline, lineWidth: 0.5))
        .lumeCardShadow(cornerRadius: 14, radius: 10, y: 6, opacity: 0.45)

        VStack(alignment: .leading, spacing: 1) {
          Text(track.title)
            .font(Theme.font(14.5, .semibold))
            .foregroundStyle(Theme.text)
            .lineLimit(1)
            .truncationMode(.tail)
          Text(track.artist)
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
            .truncationMode(.tail)
          if let remaining {
            Text(remaining)
              .font(Theme.font(12.5))
              .foregroundStyle(Theme.tertiary)
              .lineLimit(1)
          }
        }
        .frame(width: side, alignment: .leading).trackSwipe(track)
      }
    }
    .buttonStyle(PressableStyle())
    .contextMenu { TrackMenuItems(track: track, queue: queue, continuesList: false) }
  }
}

// MARK: - Hero release carousel

struct ReleaseHeroCarousel: View {
  let albums: [AlbumShowcase]
  /// Texto da etiqueta de cada capa (ex.: "#1 · BRASIL"). Se nil, usa tipo + data de lançamento.
  var kicker: ((Int, AlbumShowcase) -> String)? = nil
  @State private var page: Int? = 0

  var body: some View {
    VStack(spacing: 12) {
      ScrollView(.horizontal, showsIndicators: false) {
        LazyHStack(spacing: 12) {
          ForEach(Array(albums.prefix(8).uniqueById().enumerated()), id: \.element.id) { idx, alb in
            ReleaseHeroCard(album: alb, strip: strip(after: idx), kickerOverride: kicker?(idx, alb), rank: kicker == nil ? nil : idx + 1)
              .containerRelativeFrame(.horizontal) { w, _ in w - FeedLayout.gutter * 2 }
              .id(idx)
          }
        }
        .scrollTargetLayout()
        .padding(.horizontal, FeedLayout.gutter)
      }
      .scrollTargetBehavior(.viewAligned)
      .scrollPosition(id: $page)
      .scrollClipDisabled()

      HStack(spacing: 6) {
        ForEach(0..<min(8, albums.count), id: \.self) { i in
          Capsule()
            .fill(i == (page ?? 0) ? AnyShapeStyle(Theme.prism) : AnyShapeStyle(Theme.tertiary))
            .frame(width: i == (page ?? 0) ? 18 : 6, height: 6)
        }
      }
      .frame(maxWidth: .infinity)
      .animation(.spring(response: 0.3, dampingFraction: 0.8), value: page)
    }
  }

  private func strip(after idx: Int) -> [AlbumShowcase] {
    var out: [AlbumShowcase] = []
    var i = idx
    while out.count < 4 && !albums.isEmpty {
      out.append(albums[i % albums.count])
      i += 1
      if i - idx > albums.count { break }
    }
    return out
  }
}

struct ReleaseHeroCard: View {
  let album: AlbumShowcase
  let strip: [AlbumShowcase]
  var kickerOverride: String? = nil
  /// Posição na parada (1, 2, 3…). Quando existe, aparece em destaque ao lado do título.
  var rank: Int? = nil

  // 6.4.1 · Capa grande no centro com os próximos discos em leque atrás (antes eram 4 miniaturas num cartão vazio).
  private let mainSide: CGFloat = 188
  private let backSide: CGFloat = 148

  var body: some View {
    Button {
      Haptics.medium()
      AppModel.shared.push(.album(album))
    } label: {
      VStack(spacing: 0) {
        HStack(alignment: .top) {
          Text(kicker)
            .font(Theme.font(11.5, .semibold))
            .tracking(0.6)
            .foregroundStyle(.white)
            .lineLimit(1)
            .padding(.horizontal, 12)
            .frame(height: 26)
            .glassCapsule(clear: true)
          Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.top, 16)

        coverStack
          .frame(height: mainSide + 8)
          .padding(.top, 6)

        Spacer(minLength: 8)

        HStack(alignment: .center, spacing: 12) {
          if let rank {
            Text("\(rank)")
              .font(.system(size: 46, weight: .black, design: .rounded))
              .monospacedDigit()
              .foregroundStyle(Theme.prism)
              .shadow(color: .black.opacity(0.3), radius: 6, y: 2)
              .fixedSize()
              .accessibilityHidden(true)
          }
          VStack(alignment: .leading, spacing: 3) {
            Text(album.title)
              .font(.system(size: 21, weight: .bold))
              .foregroundStyle(.white)
              .lineLimit(1)
              .truncationMode(.tail)
            Text(album.artist)
              .font(Theme.font(14.5, .medium))
              .foregroundStyle(.white.opacity(0.75))
              .lineLimit(1)
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          Image(systemName: "arrow.up.right")
            .font(.system(size: 15, weight: .bold))
            .foregroundStyle(.white)
            .frame(width: 42, height: 42)
            .glassCircle()
            .accessibilityHidden(true)
        }
        .padding(.horizontal, 18)
        .padding(.bottom, 16)
      }
      .frame(height: 340)
      .frame(maxWidth: .infinity)
      .background { backdrop }
      .clipShape(RoundedRectangle(cornerRadius: 30, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: 30, style: .continuous).stroke(.white.opacity(0.18), lineWidth: 0.8))
      .lumeCardShadow(cornerRadius: 30, radius: 20, y: 12, opacity: 0.55)
      .environment(\.colorScheme, .dark)
    }
    .buttonStyle(PressableStyle(scale: 0.98))
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(Text(verbatim: "\(kicker), \(album.title), \(album.artist)"))
    .accessibilityAddTraits(.isButton)
  }

  /// Fundo: a própria capa desfocada e saturada, escurecendo embaixo para o texto.
  private var backdrop: some View {
    ZStack {
      PreblurredArtwork(url: album.artworkURL)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .scaleEffect(1.6)
        .saturation(1.25)
        .clipped()
      LinearGradient(
        stops: [
          .init(color: .black.opacity(0.10), location: 0),
          .init(color: .black.opacity(0.18), location: 0.55),
          .init(color: .black.opacity(0.62), location: 1),
        ],
        startPoint: .top, endPoint: .bottom
      )
      RadialGradient(colors: [.white.opacity(0.11), .clear], center: .init(x: 0.5, y: 0.42), startRadius: 0, endRadius: 190)
    }
  }

  /// A capa principal grande, com os dois próximos discos da lista abertos em leque atrás dela.
  private var coverStack: some View {
    let next = Array(strip.dropFirst().prefix(2))
    return ZStack {
      if next.count > 1 {
        backCover(next[1], angle: 9, x: 82)
      }
      if let first = next.first {
        backCover(first, angle: -9, x: -82)
      }
      ArtworkImage(url: album.artworkURL, cornerRadius: 18, maxPixel: 560)
        .frame(width: mainSide, height: mainSide)
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay {
          // brilho de vidro fixo no canto superior
          LinearGradient(
            stops: [
              .init(color: .white.opacity(0.16), location: 0),
              .init(color: .white.opacity(0.0), location: 0.42),
            ],
            startPoint: .topLeading, endPoint: .bottomTrailing
          )
          .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
        .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(.white.opacity(0.35), lineWidth: 0.8))
        .shadow(color: .black.opacity(0.45), radius: 18, y: 12)
        .shadow(color: .black.opacity(0.25), radius: 3, y: 2)
    }
    .frame(maxWidth: .infinity)
  }

  private func backCover(_ a: AlbumShowcase, angle: Double, x: CGFloat) -> some View {
    ArtworkImage(url: a.artworkURL, cornerRadius: 14, maxPixel: 360)
      .frame(width: backSide, height: backSide)
      .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(.black.opacity(0.28)))
      .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(.white.opacity(0.22), lineWidth: 0.7))
      .shadow(color: .black.opacity(0.4), radius: 12, y: 8)
      .rotationEffect(.degrees(angle), anchor: .bottom)
      .offset(x: x, y: 10)
  }

  private var kicker: String {
    if let kickerOverride { return kickerOverride }
    var parts: [String] = []
    parts.append(L(album.kind ?? "Lançamento").uppercased())
    let d = Theme.shortDate(album.releaseDate)
    if !d.isEmpty { parts.append(d.uppercased()) }
    return parts.joined(separator: " · ")
  }
}
