import SwiftUI

/// Explorar (6.4) — a descoberta completa: grade de entradas coloridas (Gêneros, Climas, Países, Décadas,
/// Lançamentos, Rádios, Podcasts), paradas por país e Global (seletor), cantores mais ouvidos e lançamentos da semana.
struct ExploreView: View {
  // 7.0.5: não observa AppModel inteiro (evita re-render ao abrir/fechar player, trocar aba ou mostrar toast).
  private var app: AppModel { AppModel.shared }
  @ObservedObject private var home = HomeStore.shared
  @ObservedObject private var store = LibraryStore.shared
  @State private var appFeed: DiscoverFeed? = AppModel.shared.feed

  enum ExploreTab: String, CaseIterable, Identifiable {
    case discover = "discover"
    case forYou = "forYou"
    var id: String { rawValue }
  }

  @State private var activeTab: ExploreTab = .discover
  @State private var place: ChartPlace = HomeStore.shared.place
  @State private var list: ChartList?
  @State private var loadingChart = false
  @State private var artistScope: ArtistScope = .local

  // Lume DNA — aba "Feito para [Nome]"
  @State private var dnaFilterId: String = "all"
  @State private var dnaItems: [DNADiscoveryItem] = []
  @State private var dnaLoading = false
  @State private var dnaSeed = 0
  @State private var customStyleDraft = ""
  @State private var activeCustomStyle = ""

  private var forYouTabTitle: String {
    let name = store.userName.trimmingCharacters(in: .whitespacesAndNewlines)
    if let first = name.split(separator: " ").first, !first.isEmpty {
      return L("Feito para {0}", String(first))
    }
    return L("Feito para você")
  }

  private var dnaChips: [DNAFilterChip] { LumeDNAEngine.shared.discoveryFilterChips() }
  private var selectedDNAChip: DNAFilterChip {
    dnaChips.first { $0.id == dnaFilterId } ?? dnaChips[0]
  }

  /// País da pessoa (ou "Global" se não há país).
  private var countryName: String { RegionService.localizedName(RegionService.current) }

  enum ArtistScope: String, CaseIterable, Identifiable {
    case local = "País"
    case world = "Mundo"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .local: return RegionService.localizedName(RegionService.current)
      case .world: return L("Mundo")
      }
    }
  }

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: FeedLayout.sectionGap) {
        header
        exploreTabPicker
        if activeTab == .forYou {
          forYouSection
            .transition(.opacity)
        } else {
          entriesGrid
          chartsSection
          if let feed = appFeed ?? home.feed {
            content(feed)
              .transition(.opacity)
          } else {
            skeleton
          }
        }
      }
      .padding(.top, 6)
      .padding(.bottom, 16)
    }
    .lumeTabScroll()
    .background(backdrop)
    .refreshable {
      if activeTab == .forYou {
        await loadDNA(spin: true)
      } else {
        await home.refresh()
        await app.refreshArtistReleases()
        await loadChart(force: true)
      }
    }
    .navigationDestination(for: LumeHub.self) { hub in hub.destination }
    .onChange(of: home.place.id) { _, _ in place = home.place }
    .task(id: place.id) {
      await loadChart()
      while !Task.isCancelled {
        do { try await Task.sleep(nanoseconds: 1_200_000_000_000) } catch { return }
        if UIApplication.shared.applicationState == .active && activeTab != .forYou { await loadChart() }
      }
    }
    .task(id: "\(activeTab.rawValue)|\(dnaFilterId)|\(activeCustomStyle)|\(dnaSeed)") {
      if activeTab == .forYou {
        await loadDNA(spin: false)
      }
    }
    .onReceive(AppModel.shared.$feed) { f in
      if appFeed?.updatedAt != f?.updatedAt { appFeed = f }
    }
  }

  private func loadDNA(spin: Bool) async {
    if spin {
      LumeDNAEngine.shared.markShownInRound(dnaItems.map(\.track))
      dnaSeed += 1
      return
    }
    dnaItems = []
    dnaLoading = true
    let res: [DNADiscoveryItem]
    if !activeCustomStyle.isEmpty {
      res = await LumeDNAEngine.shared.discoverCustomStyle(activeCustomStyle, seedOffset: dnaSeed, limit: 28)
    } else {
      res = await LumeDNAEngine.shared.discoverForYou(filter: selectedDNAChip, seedOffset: dnaSeed, limit: 28)
    }
    guard !Task.isCancelled else { return }
    withAnimation(.easeOut(duration: 0.22)) { dnaItems = res }
    dnaLoading = false
  }

  /// Mostra o cache na hora e atualiza em seguida.
  private func loadChart(force: Bool = false) async {
    if let cached = await ChartsService.shared.cached(place) { list = cached } else { list = nil }
    loadingChart = true
    let fresh = await ChartsService.shared.load(place, force: force)
    guard !Task.isCancelled else { return }
    withAnimation(.easeOut(duration: 0.2)) { if let fresh { list = fresh } }
    loadingChart = false
  }

  private var backdrop: some View {
    ZStack(alignment: .top) {
      Theme.canvas
      // HyperCore: gradiente pré-suavizado sem `.blur(radius: 20)` em tempo real.
      LinearGradient(
        stops: [
          .init(color: Theme.sky.opacity(0.14), location: 0.0),
          .init(color: Theme.lavender.opacity(0.07), location: 0.4),
          .init(color: Theme.lavender.opacity(0.02), location: 0.75),
          .init(color: .clear, location: 1.0),
        ],
        startPoint: .top, endPoint: .bottom
      )
      .frame(height: 400)
    }
    .ignoresSafeArea()
  }

  // MARK: Seletor Explorar / Feito para [Nome]

  private var exploreTabPicker: some View {
    HStack(spacing: 8) {
      PrismChip(title: L("Explorar"), systemImage: "safari.fill", active: activeTab == .discover) {
        activeTab = .discover
      }
      PrismChip(title: forYouTabTitle, systemImage: "sparkles", active: activeTab == .forYou) {
        activeTab = .forYou
      }
      Spacer(minLength: 0)
    }
    .padding(.horizontal, FeedLayout.gutter)
  }

  // MARK: Aba Lume DNA — Feito para [Nome] (músicas inéditas fora do Top 50)

  private var forYouSection: some View {
    VStack(alignment: .leading, spacing: 18) {
      // Cartão Hero Lume DNA
      ZStack(alignment: .bottomLeading) {
        Theme.prismDiagonal.opacity(0.2)
        VStack(alignment: .leading, spacing: 8) {
          HStack(spacing: 6) {
            Image(systemName: "sparkles")
              .font(.system(size: 11, weight: .bold))
            Text("LUME DNA · " + L("DESCOBERTA INÉDITA"))
              .font(Theme.font(10.5, .bold))
              .tracking(0.9)
          }
          .foregroundStyle(Theme.text)
          .padding(.horizontal, 10)
          .frame(height: 24)
          .glassCapsule()

          Text(forYouTabTitle)
            .font(Theme.font(26, .heavy))
            .foregroundStyle(Theme.text)
          Text(
            !activeCustomStyle.isEmpty
              ? L("Trava de estilo ativa · só {0} inédito na sua conta.", activeCustomStyle)
              : (selectedDNAChip.id == "all"
                  ? L("Mix personalizado · mistura todos os estilos que você ouve (só músicas que ainda NÃO tocaram na sua conta).")
                  : L("Trava de estilo ativa · só {0} inédito na sua conta (sem misturar outros gêneros).", selectedDNAChip.title))
          )
            .font(Theme.font(13.5, .medium))
            .foregroundStyle(Theme.secondary)

          HStack(spacing: 10) {
            PrismButton(title: L("Tocar inéditas"), systemImage: "play.fill", height: 40) {
              let tracks = dnaItems.map(\.track)
              if let first = tracks.first {
                AudioPlayer.shared.play(first, in: tracks, context: forYouTabTitle)
              }
            }
            .disabled(dnaItems.isEmpty)

            GlassButton(title: L("Girar radar"), systemImage: "arrow.triangle.2.circlepath", height: 40) {
              LumeDNAEngine.shared.markShownInRound(dnaItems.map(\.track))
              dnaSeed += 1
            }
          }
          .padding(.top, 4)
        }
        .padding(18)
      }
      .frame(maxWidth: .infinity)
      .background(Theme.canvasRaised)
      .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(Theme.text.opacity(0.08), lineWidth: 0.8))
      .lumeCardShadow(cornerRadius: 26, radius: 14, y: 8, opacity: 0.25)
      .padding(.horizontal, FeedLayout.gutter)

      // Filtros de TODOS os estilos (priorizando o seu gosto) + Trava de Estilo + Estilo livre!
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
          ForEach(dnaChips) { chip in
            PrismChip(title: chip.title, systemImage: chip.icon, active: activeCustomStyle.isEmpty && dnaFilterId == chip.id) {
              activeCustomStyle = ""
              dnaFilterId = chip.id
            }
          }
        }
        .padding(.horizontal, FeedLayout.gutter)
      }

      HStack(spacing: 8) {
        Image(systemName: "sparkle.magnifyingglass")
          .font(.system(size: 14, weight: .semibold))
          .foregroundStyle(Theme.accent)
        TextField(L("Outro estilo inédito (ex: Reggae Roots, Blues, Lo-Fi…)"), text: $customStyleDraft)
          .font(Theme.font(13.5, .medium))
          .foregroundStyle(Theme.text)
          .submitLabel(.search)
          .onSubmit {
            let trimmed = customStyleDraft.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { activeCustomStyle = trimmed; dnaSeed = 0 }
          }
        if !customStyleDraft.isEmpty || !activeCustomStyle.isEmpty {
          Button {
            customStyleDraft = ""
            activeCustomStyle = ""
          } label: {
            Image(systemName: "xmark.circle.fill")
              .foregroundStyle(Theme.secondary)
          }
        }
      }
      .padding(.horizontal, 14)
      .frame(height: 40)
      .background(Theme.canvasRaised.opacity(0.9))
      .clipShape(Capsule())
      .overlay(Capsule().stroke(Theme.text.opacity(0.08), lineWidth: 0.8))
      .padding(.horizontal, FeedLayout.gutter)

      if dnaLoading && dnaItems.isEmpty {
        SkeletonTrackRows(count: 8).padding(.horizontal, FeedLayout.gutter)
      } else if dnaItems.isEmpty {
        EmptyStateView(
          icon: "sparkles",
          title: L("Radar zerado nesta rodada"),
          message: L("Você já descobriu tudo por aqui! Toque em Girar radar para buscar novas faixas inéditas.")
        )
      } else {
        VStack(alignment: .leading, spacing: 6) {
          HStack {
            Text(L("{0} descobertas nunca ouvidas", dnaItems.count))
              .font(Theme.font(13, .semibold))
              .foregroundStyle(Theme.secondary)
            Spacer()
            if dnaLoading { ProgressView().scaleEffect(0.8) }
          }
          .padding(.horizontal, FeedLayout.gutter)

          LazyVStack(spacing: 4) {
            let queueTracks = dnaItems.map(\.track)
            ForEach(dnaItems) { item in
              VStack(alignment: .leading, spacing: 2) {
                TrackRow(track: item.track, queue: queueTracks, continuesList: false)
                Text(item.reason)
                  .font(Theme.font(11.5, .medium))
                  .foregroundStyle(Theme.accent)
                  .padding(.leading, 62)
                  .padding(.bottom, 4)
              }
            }
          }
          .padding(.horizontal, FeedLayout.gutter)
        }
      }
    }
  }

  // MARK: Cabeçalho

  private var header: some View {
    VStack(alignment: .leading, spacing: 3) {
      Text(L("Explorar"))
        .font(Theme.font(34, .bold))
        .foregroundStyle(Theme.text)
      Text(list?.caption ?? L("Paradas do mundo inteiro"))
        .font(Theme.font(14))
        .foregroundStyle(Theme.secondary)
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .padding(.horizontal, FeedLayout.gutter)
  }

  // MARK: Entradas (grade colorida)

  private struct Entry: Identifiable {
    let id: String
    let title: String
    let icon: String
    let hexA: UInt32
    let hexB: UInt32
    let action: () -> Void
  }

  private var entries: [Entry] {
    [
      Entry(id: "genres", title: L("Gêneros"), icon: "square.grid.2x2.fill", hexA: 0xF0588F, hexB: 0x9D2A62) { app.pushHub(.genres) },
      Entry(id: "moods", title: L("Climas"), icon: "cloud.sun.fill", hexA: 0x8B5CF6, hexB: 0x4338CA) { app.pushHub(.moods) },
      Entry(id: "countries", title: L("Países"), icon: "globe.americas.fill", hexA: 0x0EA5E9, hexB: 0x1D4ED8) { app.pushHub(.countries) },
      Entry(id: "decades", title: L("Décadas"), icon: "clock.arrow.circlepath", hexA: 0xF59E0B, hexB: 0xB45309) { app.pushHub(.decades) },
      Entry(id: "releases", title: L("Lançamentos"), icon: "sparkles.rectangle.stack.fill", hexA: 0x10B981, hexB: 0x047857) {
        let list = home.releaseItems
        if list.isEmpty { app.push(.releases) } else { app.push(.albums(L("Lançamentos"), list)) }
      },
      Entry(id: "radio", title: L("Rádios"), icon: "dot.radiowaves.left.and.right", hexA: 0xF43F5E, hexB: 0x9F1239) { app.push(.worldRadio) },
      Entry(id: "podcasts", title: L("Podcasts"), icon: "mic.fill", hexA: 0xA855F7, hexB: 0x6D28D9) { app.push(.podcasts) },
    ]
  }

  private var entriesGrid: some View {
    let items = entries
    return VStack(spacing: 12) {
      ForEach(Array(stride(from: 0, to: items.count, by: 2)), id: \.self) { i in
        HStack(spacing: 12) {
          ExploreEntryCard(title: items[i].title, icon: items[i].icon, hexA: items[i].hexA, hexB: items[i].hexB, action: items[i].action)
          if i + 1 < items.count {
            let e = items[i + 1]
            ExploreEntryCard(title: e.title, icon: e.icon, hexA: e.hexA, hexB: e.hexB, action: e.action)
          }
        }
      }
    }
    .padding(.horizontal, FeedLayout.gutter)
  }

  // MARK: Paradas (país / Global)

  private var chartsSection: some View {
    VStack(alignment: .leading, spacing: 14) {
      FeedSectionHeader(title: L("Paradas"), subtitle: L("Top 10 de cada país e do mundo"), actionLabel: L("Top 50")) {
        app.push(.country(place.chartCountry))
      }
      PlaceChipsBar(selected: place.id) { p in
        withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) { place = p }
      }
      ChartTrackList(list: list, loading: loadingChart, limit: 10) {
        Task { await loadChart(force: true) }
      }
      .id(place.id)
      .transition(.asymmetric(insertion: .opacity.combined(with: .offset(y: 10)), removal: .opacity))

      if let albums = list?.albums, !albums.isEmpty {
        VStack(alignment: .leading, spacing: 12) {
          FeedSectionHeader(
            title: place.isGlobal ? L("Álbuns em alta no mundo") : L("Álbuns em alta · {0}", place.localizedName),
            subtitle: place.isGlobal ? L("Os mais ouvidos no mundo agora") : L("Os mais ouvidos no país agora"),
            actionLabel: L("Ver tudo")
          ) {
            app.push(.albums(L("Álbuns · {0}", place.localizedName), albums))
          }
          ReleaseHeroCarousel(albums: albums, kicker: { idx, _ in
            "#\(idx + 1) · \(place.localizedName.uppercased())"
          })
          .id("chart_\(place.id)")
          .transition(.opacity)
        }
        .padding(.top, 8)
      }
    }
    .animation(.spring(response: 0.36, dampingFraction: 0.86), value: place.id)
  }

  // MARK: Conteúdo

  @ViewBuilder
  private func content(_ feed: DiscoverFeed) -> some View {
    // Música do país de verdade (playlist "Top <país>" do Deezer, quando existe) — a parada da Apple traz muitos hits gringos.
    if let hits = feed.brazilianHits, !hits.isEmpty {
      let isBR = RegionService.current == "br"
      let sectionTitle = isBR ? L("Música brasileira") : L("Mais tocadas · {0}", countryName)
      VStack(alignment: .leading, spacing: 12) {
        FeedSectionHeader(title: sectionTitle, subtitle: L("Só o que é nacional e está tocando agora"), actionLabel: L("Tocar")) {
          if let f = hits.first { AudioPlayer.shared.play(f, in: hits, context: sectionTitle) }
        }
        FeedRow(spacing: 14) {
          ForEach(Array(hits.prefix(15).uniqueById().enumerated()), id: \.element.id) { idx, tr in
            TallTrackCard(track: tr, rank: idx + 1, caption: isBR ? L("música brasileira") : countryName) {
              AudioPlayer.shared.playSingle(tr, fallbackList: hits)
            }
          }
        }
      }
    }

    // Cantores mais ouvidos (Brasil | Mundo)
    artistsSpotlight(feed)

    // Em alta no YouTube Music do país
    if !feed.trending.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        FeedSectionHeader(title: L("Vídeos musicais em alta"), subtitle: L("Em alta · {0}", countryName), actionLabel: L("Ver tudo")) {
          app.push(.tracks(L("Vídeos musicais em alta · {0}", countryName), feed.trending))
        }
        FeedRow(spacing: 12) {
          ForEach(feed.trending.prefix(12).uniqueById()) { tr in PlayCard(track: tr, queue: feed.trending) }
        }
      }
    }

    weekReleases(feed.newReleases.isEmpty ? feed.brazilReleases : feed.newReleases)
  }

  // MARK: Cantores mais ouvidos

  private func artistsSpotlight(_ feed: DiscoverFeed) -> some View {
    let list = (artistScope == .world && !(feed.globalTopArtists ?? []).isEmpty)
      ? (feed.globalTopArtists ?? [])
      : feed.topArtists
    return VStack(alignment: .leading, spacing: 12) {
      HStack {
        VStack(alignment: .leading, spacing: 1) {
          Text(L("Cantores mais ouvidos"))
            .font(Theme.font(21, .bold))
            .foregroundStyle(Theme.text)
          Text(artistScope == .local ? L("Cantores em alta · {0}", countryName) : L("Os mais tocados na parada mundial"))
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
        }
        Spacer()
        HStack(spacing: 4) {
          ForEach(ArtistScope.allCases) { sc in
            Button {
              Haptics.selection()
              artistScope = sc
            } label: {
              Text(sc.label)
                .font(Theme.font(12, .semibold))
                .foregroundStyle(artistScope == sc ? Theme.onPrism : Theme.secondary)
                .padding(.horizontal, 12)
                .frame(height: 32)
                .background {
                  if artistScope == sc { Capsule().fill(Theme.prism) } else { Capsule().fill(Theme.fill) }
                }
                .frame(height: 44)
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)
          }
        }
      }
      .padding(.horizontal, FeedLayout.gutter)

      FeedRow(spacing: 16) {
        ForEach(Array(list.prefix(20).uniqueById().enumerated()), id: \.element.id) { idx, a in
          ArtistBubble(name: a.name, pictureURL: a.pictureURL, deezerId: a.deezerId, rank: a.rank ?? (idx + 1))
        }
      }
      .id(artistScope)
      .transition(.opacity)
    }
  }

  @ViewBuilder
  private func weekReleases(_ albums: [AlbumShowcase]) -> some View {
    if !albums.isEmpty {
      VStack(alignment: .leading, spacing: 14) {
        FeedSectionHeader(title: L("Lançamentos da semana"), actionLabel: L("Ver tudo")) {
          app.push(.albums(L("Lançamentos da semana"), albums))
        }
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], spacing: 20) {
          ForEach(albums.prefix(6).uniqueById()) { a in
            GeometryReader { g in
              AlbumTile(album: a, width: g.size.width, showDate: true)
            }
            .aspectRatio(0.78, contentMode: .fit)
          }
        }
        .padding(.horizontal, FeedLayout.gutter)
      }
    }
  }

  private var skeleton: some View {
    VStack(alignment: .leading, spacing: 20) {
      SoftBlock(width: 200, height: 22, radius: 8).padding(.horizontal, FeedLayout.gutter)
      HStack(spacing: 14) {
        SoftBlock(width: 206, height: 276, radius: 26)
        SoftBlock(width: 206, height: 276, radius: 26)
      }
      .padding(.horizontal, FeedLayout.gutter)
      .frame(maxWidth: .infinity, alignment: .leading)
      .clipped()
    }
  }
}

// MARK: - Cartões de estilo / clima (reutilizados)

struct MoodGrid: View {
  var body: some View {
    LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
      ForEach(MoodCategory.presets) { m in MoodCard(mood: m) }
    }
    .padding(.horizontal, FeedLayout.gutter)
  }
}

struct MoodCard: View {
  let mood: MoodCategory

  var body: some View {
    Button {
      Haptics.light()
      AppModel.shared.push(.mood(mood))
    } label: {
      ZStack(alignment: .bottomLeading) {
        LinearGradient(colors: [Theme.hex(mood.hexA), Theme.hex(mood.hexB)], startPoint: .topLeading, endPoint: .bottomTrailing)
        LinearGradient(colors: [.black.opacity(0.16), .black.opacity(0.62)], startPoint: .top, endPoint: .bottom)
        Image(systemName: mood.icon)
          .font(.system(size: 64, weight: .bold))
          .foregroundStyle(.white.opacity(0.28))
          .rotationEffect(.degrees(15))
          .offset(x: 20, y: 6)
          .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
          .padding(.top, 8)
          .padding(.trailing, 4)
        Text(L(mood.title))
          .font(Theme.font(17, .bold))
          .foregroundStyle(.white)
          .lineLimit(1)
          .minimumScaleFactor(0.8)
          .shadow(color: .black.opacity(0.18), radius: 4, y: 1)
          .padding(.horizontal, 14)
          .padding(.bottom, 12)
      }
      .frame(height: 100)
      .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: 28, style: .continuous).stroke(Theme.glassStroke, lineWidth: 1))
      .lumeCardShadow(cornerRadius: 22, radius: 10, y: 6, opacity: 0.45)
      .contentShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
    }
    .buttonStyle(PressableStyle(scale: 0.97))
    .accessibilityLabel(L(mood.title))
  }
}

// MARK: - Entrada colorida da grade do topo

private struct ExploreEntryCard: View {
  let title: String
  let icon: String
  let hexA: UInt32
  let hexB: UInt32
  let action: () -> Void

  var body: some View {
    Button {
      Haptics.light()
      action()
    } label: {
      ZStack(alignment: .leading) {
        LinearGradient(colors: [Theme.hex(hexA), Theme.hex(hexB)], startPoint: .topLeading, endPoint: .bottomTrailing)
        LinearGradient(colors: [.black.opacity(0.60), .black.opacity(0.19)], startPoint: .leading, endPoint: .trailing)
        Image(systemName: icon)
          .font(.system(size: 46, weight: .bold))
          .foregroundStyle(.white.opacity(0.24))
          .rotationEffect(.degrees(12))
          .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .trailing)
          .padding(.trailing, 10)
        HStack(spacing: 8) {
          Image(systemName: icon)
            .font(.system(size: 15, weight: .bold))
            .foregroundStyle(.white)
          Text(title)
            .font(Theme.font(16, .bold))
            .foregroundStyle(.white)
            .lineLimit(1)
            .minimumScaleFactor(0.8)
        }
        .padding(.horizontal, 14)
        .shadow(color: .black.opacity(0.18), radius: 4, y: 1)
      }
      .frame(maxWidth: .infinity)
      .frame(height: 64)
      .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Theme.glassStroke, lineWidth: 1))
      .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    }
    .buttonStyle(PressableStyle(scale: 0.97))
    .accessibilityLabel(title)
  }
}
