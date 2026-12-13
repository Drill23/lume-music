import SwiftUI

// MARK: - Cartões Reutilizáveis (Países, Gêneros, Playlists, Mixes)

struct CountryFlagCard: View {
  let country: ChartCountry
  var width: CGFloat? = 152

  var body: some View {
    Button {
      Haptics.light()
      AppModel.shared.push(.country(country))
    } label: {
      ZStack(alignment: .bottomLeading) {
        LinearGradient(colors: [Theme.hex(country.hexA), Theme.hex(country.hexB)], startPoint: .topLeading, endPoint: .bottomTrailing)
        LinearGradient(colors: [.white.opacity(0.20), .clear], startPoint: .top, endPoint: .center)
        Text(country.flag)
          .font(.system(size: 54))
          .opacity(0.28)
          .rotationEffect(.degrees(12))
          .offset(x: 12, y: -4)
          .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
          .padding(6)

        VStack(alignment: .leading, spacing: 2) {
          Text(country.flag)
            .font(.system(size: 26))
          Text(country.localizedName)
            .font(Theme.font(15.5, .bold))
            .foregroundStyle(.white)
            .lineLimit(1)
            .minimumScaleFactor(0.8)
          Text(L("Top 50"))
            .font(Theme.font(11.5, .semibold))
            .foregroundStyle(.white.opacity(0.82))
        }
        .padding(14)
      }
      .frame(width: (width != nil && width!.isFinite) ? width : nil, height: 112)
      .frame(maxWidth: (width == nil || !width!.isFinite) ? .infinity : nil)
      .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).stroke(.white.opacity(0.22), lineWidth: 0.8))
      .lumeCardShadow(cornerRadius: 22, radius: 10, y: 6, opacity: 0.45)
    }
    .buttonStyle(PressableStyle(scale: 0.97))
  }
}

struct GenreCard: View {
  let genre: MusicGenre

  var body: some View {
    Button {
      Haptics.light()
      AppModel.shared.push(.genre(genre))
    } label: {
      ZStack(alignment: .bottomLeading) {
        LinearGradient(colors: [Theme.hex(genre.hexA), Theme.hex(genre.hexB)], startPoint: .topLeading, endPoint: .bottomTrailing)
        LinearGradient(colors: [.white.opacity(0.18), .clear], startPoint: .top, endPoint: .center)
        Image(systemName: genre.icon)
          .font(.system(size: 56, weight: .bold))
          .foregroundStyle(.white.opacity(0.25))
          .rotationEffect(.degrees(14))
          .offset(x: 18, y: 4)
          .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
          .padding(6)

        VStack(alignment: .leading, spacing: 2) {
          Text(L(genre.title))
            .font(Theme.font(16, .bold))
            .foregroundStyle(.white)
            .lineLimit(1)
            .minimumScaleFactor(0.8)
          Text(L(genre.subtitle))
            .font(Theme.font(11, .medium))
            .foregroundStyle(.white.opacity(0.78))
            .lineLimit(1)
        }
        .padding(.horizontal, 14)
        .padding(.bottom, 12)
      }
      .frame(height: 98)
      .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).stroke(.white.opacity(0.18), lineWidth: 0.8))
      .lumeCardShadow(cornerRadius: 22, radius: 10, y: 6, opacity: 0.45)
    }
    .buttonStyle(PressableStyle(scale: 0.97))
  }
}

struct RemotePlaylistCard: View {
  let playlist: RemotePlaylist
  var width: CGFloat = 152

  var body: some View {
    Button {
      Haptics.light()
      AppModel.shared.push(.remotePlaylist(playlist))
    } label: {
      VStack(alignment: .leading, spacing: 6) {
        ArtworkImage(url: playlist.artworkURL, cornerRadius: 14, maxPixel: 420, placeholderIcon: "music.note.list")
          .frame(width: width, height: width)
          .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Theme.hairline, lineWidth: 0.5))
          .lumeCardShadow(cornerRadius: 14, radius: 10, y: 6, opacity: 0.45)
        Text(playlist.title)
          .font(Theme.font(14, .medium))
          .foregroundStyle(Theme.text)
          .lineLimit(1)
          .frame(width: width, alignment: .leading)
        Text(playlist.subtitle)
          .font(Theme.font(12))
          .foregroundStyle(Theme.secondary)
          .lineLimit(1)
          .frame(width: width, alignment: .leading)
      }
    }
    .buttonStyle(PressableStyle())
  }
}

struct PersonalizedMixCard: View {
  let mix: PersonalizedMix

  var body: some View {
    Button {
      Haptics.light()
      AppModel.shared.push(.mix(mix))
    } label: {
      VStack(alignment: .leading, spacing: 10) {
        ZStack(alignment: .topLeading) {
          LinearGradient(colors: [Theme.hex(mix.hexA), Theme.hex(mix.hexB)], startPoint: .topLeading, endPoint: .bottomTrailing)
          if let art = mix.tracks.first(where: { !$0.artworkURL.isEmpty })?.artworkURL {
            ArtworkImage(url: art, cornerRadius: 0, maxPixel: 320)
              .opacity(0.24)
          }
          LinearGradient(colors: [.clear, .black.opacity(0.55)], startPoint: .top, endPoint: .bottom)

          VStack(alignment: .leading, spacing: 0) {
            HStack {
              Text(L(mix.tag))
                .font(Theme.font(10.5, .bold))
                .tracking(0.8)
                .foregroundStyle(.white)
                .padding(.horizontal, 9)
                .frame(height: 22)
                .glassCapsule(clear: true)
              Spacer()
              Image(systemName: mix.icon)
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(.white.opacity(0.9))
            }
            Spacer()
            Text(L(mix.title))
              .font(.system(size: 20, weight: .heavy, design: .rounded))
              .foregroundStyle(.white)
              .lineLimit(2)
            Text(L(mix.subtitle))
              .font(Theme.font(12, .medium))
              .foregroundStyle(.white.opacity(0.84))
              .lineLimit(2)
          }
          .padding(14)
        }
        .frame(width: 178, height: 192)
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).stroke(.white.opacity(0.22), lineWidth: 0.8))
        .lumeCardShadow(cornerRadius: 24, radius: 12, y: 8, opacity: 0.5)
        .environment(\.colorScheme, .dark)
      }
    }
    .buttonStyle(PressableStyle(scale: 0.97))
  }
}

// MARK: - Parada de País (CountryChartView)

struct CountryChartView: View {
  @State private var selectedCountry: ChartCountry
  @State private var bundle: CountryChartBundle?
  @State private var loading = true
  @State private var scope: CountryScope = .songs
  @State private var caption: String = ""

  enum CountryScope: String, CaseIterable, Identifiable {
    case songs = "Top 50"
    case albums = "Álbuns"
    case artists = "Artistas"
    case trending = "Em Alta"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .songs: return L("Top 50")
      case .albums: return L("Álbuns")
      case .artists: return L("Artistas")
      case .trending: return L("Em Alta")
      }
    }
  }

  init(country: ChartCountry) {
    _selectedCountry = State(initialValue: country)
  }

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 20) {
        hero
        countryPickerStrip
        scopePicker

        if loading && bundle == nil {
          SkeletonTrackRows(count: 8).padding(.horizontal, 20)
        } else if let bundle {
          scopeContent(bundle)
        } else {
          EmptyStateView(icon: "wifi.exclamationmark", title: L("Parada indisponível"), message: L("Não foi possível carregar os rankings deste país agora."))
        }
      }
      .padding(.bottom, 20)
    }
    .ignoresSafeArea(edges: .top)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: selectedCountry.code == "world" ? L("Top 50 Global") : L("Top 50 {0}", selectedCountry.localizedName), threshold: 170, veilAfter: 90)
    .task(id: selectedCountry.code) {
      await loadChart()
      while !Task.isCancelled {
        do { try await Task.sleep(nanoseconds: 1_200_000_000_000) } catch { return }
        if UIApplication.shared.applicationState == .active { await loadChart() }
      }
    }
  }

  /// Stale-while-revalidate: mostra o que já existe NA HORA, atualiza as músicas e só então completa artistas/em alta.
  private func loadChart() async {
    let c = selectedCountry
    let svc = CatalogExplorerService.shared
    if let cached = await svc.cachedCountryChart(for: c) {
      bundle = cached
      loading = false
    } else {
      bundle = nil
      loading = true
    }
    if let place = ChartPlace.place(id: c.code), let l = await ChartsService.shared.cached(place) { caption = l.caption }
    if let fast = await svc.countryChartFast(for: c), !fast.topSongs.isEmpty, !Task.isCancelled {
      withAnimation(.easeOut(duration: 0.2)) { bundle = fast }
      loading = false
    }
    let full = await svc.countryChart(for: c)
    guard !Task.isCancelled else { return }
    withAnimation(.easeOut(duration: 0.2)) { bundle = full.topSongs.isEmpty ? bundle : full }
    if let place = ChartPlace.place(id: c.code), let l = await ChartsService.shared.cached(place) { caption = l.caption }
    ArtworkStore.shared.register(full.topArtists)
    loading = false
  }

  private var hero: some View {
    ZStack(alignment: .bottomLeading) {
      LinearGradient(colors: [Theme.hex(selectedCountry.hexA), Theme.hex(selectedCountry.hexB)], startPoint: .topLeading, endPoint: .bottomTrailing)
      LinearGradient(colors: [.black.opacity(0.2), .black.opacity(0.45)], startPoint: .top, endPoint: .bottom)

      Text(selectedCountry.flag)
        .font(.system(size: 130))
        .opacity(0.25)
        .offset(x: 20, y: 10)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)

      VStack(alignment: .leading, spacing: 6) {
        Text(selectedCountry.localizedRegion.uppercased())
          .font(Theme.font(11, .bold))
          .tracking(1.1)
          .foregroundStyle(.white.opacity(0.85))
        HStack(spacing: 10) {
          Text(selectedCountry.flag).font(.system(size: 36))
          Text(selectedCountry.code == "world" ? L("Top 50 Global") : L("Top 50 {0}", selectedCountry.localizedName))
            .font(.system(size: 30, weight: .heavy))
            .foregroundStyle(.white)
            .lineLimit(2)
            .minimumScaleFactor(0.75)
        }
        Text(selectedCountry.code == "world" ? L("As músicas mais ouvidas no mundo inteiro") : L("As músicas, álbuns e cantores mais ouvidos no país"))
          .font(Theme.font(13.5, .medium))
          .foregroundStyle(.white.opacity(0.86))
        if !caption.isEmpty {
          Text(caption)
            .font(Theme.font(11.5, .semibold))
            .foregroundStyle(.white.opacity(0.7))
        }
      }
      .padding(.horizontal, 20)
      .padding(.bottom, 22)
    }
    .frame(height: 274)
    .clipped()
  }

  private var countryPickerStrip: some View {
    PlaceChipsBar(selected: selectedCountry.code) { p in
      withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) { selectedCountry = p.chartCountry }
    }
  }

  private var scopePicker: some View {
    HStack(spacing: 8) {
      ForEach(CountryScope.allCases) { s in
        PrismChip(title: s.label, active: scope == s) { scope = s }
      }
    }
    .padding(.horizontal, 20)
  }

  @ViewBuilder
  private func scopeContent(_ b: CountryChartBundle) -> some View {
    switch scope {
    case .songs:
      VStack(spacing: 14) {
        HStack(spacing: 10) {
          PlayShuffleBar(tracks: b.topSongs, context: L("Top 50 {0}", b.country.localizedName))
          GlassIconButton(systemName: "arrow.down.circle", size: 50) {
            let top10 = Array(b.topSongs.prefix(10))
            let pending = top10.filter { !LibraryStore.shared.isDownloaded($0.id) }
            if pending.isEmpty {
              AppModel.shared.showToast(L("Top 10 de {0} já está baixado", b.country.name))
            } else {
              DownloadManager.shared.downloadBatch(pending)
              AppModel.shared.showToast(L("Baixando {0} músicas de {1}", pending.count, b.country.name))
            }
          }
          .accessibilityLabel(L("Baixar Top 10"))
        }
        .padding(.horizontal, 20)

        LazyVStack(spacing: 0) {
          ForEach(Array(b.topSongs.uniqueById().enumerated()), id: \.element.id) { idx, tr in
            RankedTrackRow(track: tr, rank: idx + 1, queue: b.topSongs)
          }
        }
        .padding(.horizontal, 20)
      }
    case .albums:
      if b.topAlbums.isEmpty {
        EmptyStateView(icon: "square.stack", title: L("Sem álbuns"), message: L("Nenhum álbum ranqueado disponível agora."))
      } else {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], spacing: 20) {
          ForEach(b.topAlbums.uniqueById()) { a in
            GeometryReader { g in
              AlbumTile(album: a, width: g.size.width, showDate: true)
            }
            .aspectRatio(0.78, contentMode: .fit)
          }
        }
        .padding(.horizontal, 20)
      }
    case .artists:
      if b.topArtists.isEmpty {
        EmptyStateView(icon: "music.mic", title: L("Sem artistas"), message: L("Nenhum artista ranqueado disponível agora."))
      } else {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 22) {
          ForEach(Array(b.topArtists.uniqueById().enumerated()), id: \.element.id) { idx, a in
            ArtistBubble(name: a.name, pictureURL: a.pictureURL, deezerId: a.deezerId, size: 96, rank: a.rank ?? (idx + 1))
          }
        }
        .padding(.horizontal, 16)
      }
    case .trending:
      if b.trending.isEmpty {
        EmptyStateView(icon: "play.rectangle", title: L("Sem vídeos em alta"),
                       message: L("Não encontramos vídeos em alta para este lugar agora."))
      } else {
        VStack(spacing: 14) {
          PlayShuffleBar(tracks: b.trending, context: L("Em alta · {0}", b.country.localizedName))
            .padding(.horizontal, 20)
          LazyVStack(spacing: 0) {
            ForEach(Array(b.trending.uniqueById().enumerated()), id: \.element.id) { idx, tr in
              RankedTrackRow(track: tr, rank: idx + 1, queue: b.trending)
            }
          }
          .padding(.horizontal, 20)
        }
      }
    }
  }
}

// MARK: - Hub de Gênero Musical (GenreHubView)

struct GenreHubView: View {
  let genre: MusicGenre
  @State private var bundle: GenreHubBundle?
  @State private var loading = true
  @State private var retry = 0
  // Lume DNA (6.5): descoberta inédita dentro do gênero + separação Modão vs Universitário no Sertanejo
  @State private var sertanejoSub: SertanejoSubgenre = .all
  @State private var unheardItems: [DNADiscoveryItem] = []
  @State private var loadingUnheard = false
  @State private var dnaSeed = 0

  private var isSertanejo: Bool { genre.id == "sertanejo" }

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 26) {
        hero
        if isSertanejo {
          sertanejoSubgenreBar
        }
        unheardDiscoverySection
        if loading && bundle == nil {
          SkeletonTrackRows(count: 6).padding(.horizontal, 20)
        } else if let b = bundle {
          content(b)
        } else {
          Button(L("Tentar de novo")) { retry += 1 }.padding(.horizontal, 20)
        }
      }
      .padding(.bottom, 20)
    }
    .ignoresSafeArea(edges: .top)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L(genre.title), threshold: 170, veilAfter: 90)
    .task(id: "\(genre.id):\(retry)") {
      let svc = CatalogExplorerService.shared
      if let cached = await svc.cachedGenreHub(for: genre) {
        bundle = cached
        loading = false
      } else {
        loading = true
      }
      if bundle == nil {
        let songs = await ChartsService.shared.genreSongs(genre)
        guard !Task.isCancelled else { return }
        if !songs.isEmpty {
          bundle = GenreHubBundle(genre: genre, topSongs: songs, topAlbums: [], topArtists: [], playlists: [], updatedAt: .distantPast)
          loading = false
        }
      }
      let fresh = await svc.genreHub(for: genre)
      guard !Task.isCancelled else { return }
      if !fresh.topSongs.isEmpty { withAnimation(.easeOut(duration: 0.2)) { bundle = fresh } }
      if let arts = bundle?.topArtists { ArtworkStore.shared.register(arts) }
      loading = false
      while !Task.isCancelled {
        do { try await Task.sleep(nanoseconds: 3_600_000_000_000) } catch { return }
        guard UIApplication.shared.applicationState == .active else { continue }
        let updated = await svc.genreHub(for: genre)
        if !Task.isCancelled && !updated.topSongs.isEmpty { bundle = updated }
      }
    }
    .task(id: "\(genre.id)|\(sertanejoSub.rawValue)|\(dnaSeed)") {
      unheardItems = []
      loadingUnheard = true
      let items = await LumeDNAEngine.shared.discoverUnheard(
        for: genre,
        subgenre: isSertanejo ? sertanejoSub : .all,
        seedOffset: dnaSeed,
        limit: 18
      )
      guard !Task.isCancelled else { return }
      withAnimation(.easeOut(duration: 0.2)) { unheardItems = items }
      loadingUnheard = false
    }
  }

  private var sertanejoSubgenreBar: some View {
    VStack(alignment: .leading, spacing: 8) {
      Text(L("Estilos"))
        .font(Theme.font(13, .semibold))
        .foregroundStyle(Theme.secondary)
        .padding(.horizontal, 20)
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
          ForEach(SertanejoSubgenre.allCases) { sub in
            PrismChip(
              title: sub.title,
              systemImage: sub == .modao ? "guitars.fill" : (sub == .universitario ? "music.mic" : "sparkles"),
              active: sertanejoSub == sub
            ) {
              sertanejoSub = sub
            }
          }
        }
        .padding(.horizontal, 20)
      }
    }
  }

  private var unheardDiscoverySection: some View {
    VStack(alignment: .leading, spacing: 12) {
      HStack(alignment: .firstTextBaseline) {
        VStack(alignment: .leading, spacing: 2) {
          HStack(spacing: 6) {
            Image(systemName: "sparkles")
              .font(.system(size: 14, weight: .bold))
              .foregroundStyle(Theme.accent)
            Text(isSertanejo && sertanejoSub != .all
                 ? L("Inéditas · {0}", sertanejoSub.title)
                 : L("Inéditas · {0}", L(genre.title)))
              .font(Theme.font(20, .bold))
              .foregroundStyle(Theme.text)
          }
          Text(L("Músicas que ainda não tocaram na sua conta"))
            .font(Theme.font(12.5))
            .foregroundStyle(Theme.secondary)
        }
        Spacer()
        Button {
          Haptics.selection()
          LumeDNAEngine.shared.markShownInRound(unheardItems.map(\.track))
          dnaSeed += 1
        } label: {
          Label(L("Atualizar"), systemImage: "arrow.triangle.2.circlepath")
            .font(Theme.font(12.5, .semibold))
            .foregroundStyle(Theme.accent)
            .padding(.horizontal, 10)
            .frame(height: 30)
            .background(Capsule().fill(Theme.fillStrong))
        }
        .buttonStyle(.plain)
      }
      .padding(.horizontal, 20)

      if loadingUnheard && unheardItems.isEmpty {
        SkeletonTrackRows(count: 4).padding(.horizontal, 20)
      } else if !unheardItems.isEmpty {
        let unheardTracks = unheardItems.map(\.track)
        PlayShuffleBar(tracks: unheardTracks, context: L("Inéditas · {0}", isSertanejo && sertanejoSub != .all ? sertanejoSub.title : L(genre.title)))
          .padding(.horizontal, 20)
        VStack(spacing: 2) {
          ForEach(unheardItems.prefix(10)) { item in
            VStack(alignment: .leading, spacing: 1) {
              TrackRow(track: item.track, queue: unheardTracks, continuesList: true)
              Text(item.reason)
                .font(Theme.font(11, .medium))
                .foregroundStyle(Theme.accent)
                .padding(.leading, 62)
                .padding(.bottom, 3)
            }
          }
        }
        .padding(.horizontal, 20)
      }
    }
  }

  private var hero: some View {
    ZStack(alignment: .bottomLeading) {
      LinearGradient(colors: [Theme.hex(genre.hexA), Theme.hex(genre.hexB)], startPoint: .topLeading, endPoint: .bottomTrailing)
      LinearGradient(colors: [.black.opacity(0.22), .black.opacity(0.42)], startPoint: .top, endPoint: .bottom)
      Image(systemName: genre.icon)
        .font(.system(size: 130, weight: .bold))
        .foregroundStyle(.white.opacity(0.22))
        .rotationEffect(.degrees(14))
        .offset(x: 34, y: -6)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)

      VStack(alignment: .leading, spacing: 4) {
        Text(genre.group.label.uppercased())
          .font(Theme.font(11, .bold))
          .tracking(1.1)
          .foregroundStyle(.white.opacity(0.84))
        Text(L(genre.title))
          .font(.system(size: 34, weight: .heavy))
          .foregroundStyle(.white)
          .lineLimit(2)
        Text(L(genre.subtitle))
          .font(Theme.font(14, .medium))
          .foregroundStyle(.white.opacity(0.85))
      }
      .padding(.horizontal, 20)
      .padding(.bottom, 22)
    }
    .frame(height: 268)
    .clipped()
  }

  @ViewBuilder
  private func content(_ b: GenreHubBundle) -> some View {
    // The genre feed was verified at ingestion. Only a narrower subgenre needs inference.
    let filteredTopSongs = b.topSongs.filter {
      sertanejoSub == .all ? !MusicStyle.hidden($0) : MusicStyle.allows($0, genre.id, sertanejoSub)
    }

    if !filteredTopSongs.isEmpty {
      HStack(spacing: 10) {
        PlayShuffleBar(tracks: filteredTopSongs, context: isSertanejo && sertanejoSub != .all ? sertanejoSub.title : L(genre.title))
        GlassIconButton(systemName: "dot.radiowaves.left.and.right", size: 50) {
          if let first = filteredTopSongs.first {
            AudioPlayer.shared.startRadio(from: first)
          }
        }
        .accessibilityLabel(L("Rádio do estilo"))
      }
      .padding(.horizontal, 20)
    }

    if !b.topArtists.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Principais artistas"), actionLabel: L("Ver todos")) {
          AppModel.shared.push(.artists(L("Artistas · {0}", L(genre.title)), b.topArtists))
        }
        HRow(spacing: 16) {
          ForEach(Array(b.topArtists.prefix(16).uniqueById().enumerated()), id: \.element.id) { idx, a in
            ArtistBubble(name: a.name, pictureURL: a.pictureURL, deezerId: a.deezerId, rank: idx + 1)
          }
        }
      }
    }

    if !filteredTopSongs.isEmpty {
      VStack(alignment: .leading, spacing: 8) {
        SectionHeader(title: L("Mais tocadas em {0}", L(genre.title)), actionLabel: filteredTopSongs.count > 10 ? L("Ver tudo") + " (\(filteredTopSongs.count))" : nil, action: filteredTopSongs.count > 10 ? {
          AppModel.shared.push(.tracks(L("Top {0}", L(genre.title)), filteredTopSongs))
        } : nil)
        VStack(spacing: 0) {
          ForEach(Array(filteredTopSongs.prefix(12).uniqueById().enumerated()), id: \.element.id) { idx, tr in
            RankedTrackRow(track: tr, rank: idx + 1, queue: filteredTopSongs, continuesList: true)
          }
        }
        .padding(.horizontal, 20)
      }
    }

    if !b.topAlbums.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Álbuns em destaque"), actionLabel: L("Ver tudo")) {
          AppModel.shared.push(.albums(L("Álbuns · {0}", L(genre.title)), b.topAlbums))
        }
        HRow {
          ForEach(b.topAlbums.prefix(16).uniqueById()) { a in AlbumTile(album: a, width: 150, showDate: true) }
        }
      }
    }

    if !b.playlists.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Playlists selecionadas"))
        HRow {
          ForEach(b.playlists.uniqueById()) { pl in RemotePlaylistCard(playlist: pl) }
        }
      }
    }
  }
}

// MARK: - Playlist Editorial Remota (RemotePlaylistView)

struct RemotePlaylistView: View {
  let playlist: RemotePlaylist
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var app = AppModel.shared
  @State private var tracks: [Track] = []
  @State private var loading = true

  var body: some View {
    LumeScroll {
      VStack(spacing: 0) {
        VStack(spacing: 6) {
          ArtworkImage(url: playlist.artworkURL, cornerRadius: 18, maxPixel: 700, placeholderIcon: "music.note.list")
            .frame(width: 220, height: 220)
            .shadow(color: .black.opacity(0.28), radius: 22, y: 12)
            .padding(.top, 8)
            .padding(.bottom, 14)
          Text(playlist.title)
            .font(Theme.font(24, .bold))
            .foregroundStyle(Theme.text)
            .multilineTextAlignment(.center)
            .lineLimit(3)
            .padding(.horizontal, 28)
          Text(playlist.subtitle)
            .font(Theme.font(13.5))
            .foregroundStyle(Theme.secondary)
        }
        .frame(maxWidth: .infinity)

        VStack(spacing: 16) {
          PlayShuffleBar(tracks: tracks, context: playlist.title)
          HStack(spacing: 14) {
            GlassIconButton(systemName: "arrow.down.circle", size: 46) {
              let pending = tracks.filter { !store.isDownloaded($0.id) }
              if pending.isEmpty {
                app.showToast(L("Todas as músicas já estão baixadas"))
              } else {
                DownloadManager.shared.downloadBatch(pending)
                app.showToast(L("Baixando {0} músicas", pending.count))
              }
            }
            .accessibilityLabel(L("Baixar todas"))
            GlassIconButton(systemName: "text.badge.plus", size: 46) {
              if store.playlists.contains(where: { $0.name == playlist.title }) {
                app.showToast(L("Esta playlist já está na sua biblioteca"))
              } else {
                store.createPlaylist(name: playlist.title, subtitle: playlist.creator, sourceBadge: N("Curadoria"), artworkURL: playlist.artworkURL, tracks: tracks)
                Haptics.success()
                app.showToast(L("Playlist salva na biblioteca"))
              }
            }
            .accessibilityLabel(L("Salvar na biblioteca"))
          }
          .glassGroup()
          .disabled(tracks.isEmpty)
          .opacity(tracks.isEmpty ? 0.5 : 1)
        }
        .padding(.horizontal, 20)
        .padding(.top, 20)

        LazyVStack(spacing: 0) {
          if loading {
            VStack(spacing: 12) {
              ForEach(0..<8, id: \.self) { _ in
                HStack(spacing: 12) {
                  SkeletonBlock(width: 50, height: 50, radius: 8)
                  VStack(alignment: .leading, spacing: 6) {
                    SkeletonBlock(width: 170, height: 14, radius: 6)
                    SkeletonBlock(width: 110, height: 12, radius: 6)
                  }
                  Spacer()
                }
              }
            }
            .padding(.top, 14)
          } else if tracks.isEmpty {
            EmptyStateView(icon: "music.note.list", title: L("Faixas indisponíveis"), message: L("Não foi possível carregar as músicas desta playlist agora."))
          } else {
            ForEach(Array(tracks.uniqueById().enumerated()), id: \.element.id) { idx, tr in
              RankedTrackRow(track: tr, rank: idx + 1, queue: tracks, continuesList: true)
              if idx < tracks.count - 1 {
                Divider().overlay(Theme.hairline).padding(.leading, 62)
              }
            }
          }
        }
        .padding(.horizontal, 20)
        .padding(.top, 16)
      }
      .padding(.bottom, 20)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: playlist.title, threshold: 250)
    .task {
      tracks = await CatalogExplorerService.shared.playlistTracks(deezerId: playlist.deezerId)
      loading = false
    }
  }
}

// MARK: - Mix Personalizado (MixDetailView)

struct MixDetailView: View {
  let mix: PersonalizedMix
  @ObservedObject private var app = AppModel.shared
  @ObservedObject private var store = LibraryStore.shared

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 20) {
        ZStack(alignment: .bottomLeading) {
          LinearGradient(colors: [Theme.hex(mix.hexA), Theme.hex(mix.hexB)], startPoint: .topLeading, endPoint: .bottomTrailing)
          LinearGradient(colors: [.black.opacity(0.15), .black.opacity(0.45)], startPoint: .top, endPoint: .bottom)
          Image(systemName: mix.icon)
            .font(.system(size: 120, weight: .bold))
            .foregroundStyle(.white.opacity(0.22))
            .offset(x: 24, y: 10)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
          VStack(alignment: .leading, spacing: 4) {
            Text(L(mix.tag))
              .font(Theme.font(11, .bold))
              .tracking(1.1)
              .foregroundStyle(.white.opacity(0.85))
            Text(L(mix.title))
              .font(.system(size: 32, weight: .heavy))
              .foregroundStyle(.white)
            Text(L(mix.subtitle))
              .font(Theme.font(14, .medium))
              .foregroundStyle(.white.opacity(0.85))
          }
          .padding(.horizontal, 20)
          .padding(.bottom, 22)
        }
        .frame(height: 264)
        .clipped()

        HStack(spacing: 10) {
          PlayShuffleBar(tracks: mix.tracks, context: L(mix.title))
          GlassIconButton(systemName: "arrow.down.circle", size: 50) {
            let pending = mix.tracks.filter { !store.isDownloaded($0.id) }
            if pending.isEmpty {
              app.showToast(L("Todas as músicas deste mix já estão baixadas"))
            } else {
              DownloadManager.shared.downloadBatch(pending)
              app.showToast(L("Baixando {0} músicas de {1}", pending.count, L(mix.title)))
            }
          }
          .accessibilityLabel(L("Baixar mix"))
          GlassIconButton(systemName: "text.badge.plus", size: 50) {
            if store.playlists.contains(where: { $0.name == mix.title }) {
              app.showToast(L("Este mix já está nas suas playlists"))
            } else {
              store.createPlaylist(name: mix.title, subtitle: mix.subtitle, sourceBadge: N("Lume Mix"), tracks: mix.tracks)
              Haptics.success()
              app.showToast(L("Mix salvo nas suas playlists"))
            }
          }
          .accessibilityLabel(L("Salvar mix"))
        }
        .padding(.horizontal, 20)

        LazyVStack(spacing: 0) {
          ForEach(Array(mix.tracks.uniqueById().enumerated()), id: \.element.id) { idx, tr in
            RankedTrackRow(track: tr, rank: idx + 1, queue: mix.tracks, continuesList: !(["mix_br_radar", "mix_global_wave"].contains(mix.id)))
          }
        }
        .padding(.horizontal, 20)
      }
      .padding(.bottom, 20)
    }
    .ignoresSafeArea(edges: .top)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L(mix.title), threshold: 170, veilAfter: 90)
  }
}

// MARK: - Central de Downloads Offline (DownloadsCenterView)

struct DownloadsCenterView: View {
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var downloads = DownloadManager.shared
  @ObservedObject private var app = AppModel.shared
  @State private var confirmClear = false

  var body: some View {
    List {
      Section {
        Toggle(isOn: $store.offlineMode) {
          Label(L("Modo Offline"), systemImage: "airplane.circle.fill")
        }
        .id(LumeScrollTop.anchorId)
        Toggle(isOn: $store.autoDownloadFavorites) {
          Label(L("Baixar curtidas automaticamente"), systemImage: "heart.circle.fill")
        }
      } header: {
        Text(L("Comportamento offline"))
      } footer: {
        Text(L("Com o Modo Offline ativo, o Lume toca apenas músicas já salvas no aparelho e evita consumo de dados móveis."))
      }
      .listRowBackground(Theme.canvasRaised)

      if downloads.pendingCount > 0 {
        Section(L("Na fila agora ({0})", downloads.pendingCount)) {
          VStack(alignment: .leading, spacing: 10) {
            HStack {
              Text(downloads.paused ? L("Pausado") : L("Baixando faixas…"))
                .font(Theme.font(14, .semibold))
              Spacer()
              Text("\(Int((downloads.overallProgress * 100).rounded()))%")
                .font(Theme.font(13, .semibold))
                .foregroundStyle(Theme.secondary)
                .monospacedDigit()
            }
            ProgressView(value: downloads.overallProgress)
              .tint(Theme.accent)
            HStack(spacing: 10) {
              Button(downloads.paused ? L("Retomar") : L("Pausar")) {
                downloads.togglePauseAll()
              }
              .buttonStyle(.bordered)
              Button(L("Cancelar tudo"), role: .destructive) {
                downloads.cancelAll()
              }
              .buttonStyle(.bordered)
            }
          }
          .padding(.vertical, 4)

          ForEach(Array(downloads.statesById.keys.sorted()), id: \.self) { id in
            if let st = downloads.statesById[id], st.isActive, let tr = store.tracksById[id] {
              HStack(spacing: 12) {
                TrackArtwork(track: tr, cornerRadius: 8, maxPixel: 140)
                  .frame(width: 44, height: 44)
                VStack(alignment: .leading, spacing: 3) {
                  Text(tr.title).font(Theme.font(15, .medium)).lineLimit(1)
                  Text(statusLabel(st)).font(Theme.font(12.5)).foregroundStyle(Theme.secondary)
                }
                Spacer()
                Button { downloads.cancel(id) } label: {
                  Image(systemName: "xmark.circle.fill").foregroundStyle(Theme.tertiary)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
                }
                .accessibilityLabel(L("Cancelar download"))
                .buttonStyle(.plain)
              }
            }
          }
        }
        .listRowBackground(Theme.canvasRaised)
      }

      if !downloads.failedItems.isEmpty {
        Section {
          ForEach(downloads.failedItems, id: \.track.id) { item in
            HStack(spacing: 12) {
              VStack(alignment: .leading, spacing: 2) {
                Text(item.track.title).font(Theme.font(15, .medium)).lineLimit(1)
                Text("\(item.track.artist) · \(L(item.reason))")
                  .font(Theme.font(12.5))
                  .foregroundStyle(Theme.danger)
                  .lineLimit(1)
              }
              Spacer()
              Button(L("Tentar")) { downloads.retry(item.track.id) }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }
          }
          Button(L("Tentar todos novamente")) { downloads.retryAllFailed() }
        } header: {
          Text(L("Falhas ({0})", downloads.failedItems.count))
        }
        .listRowBackground(Theme.canvasRaised)
      }

      let downloaded = store.downloadedTracks.uniqueById()
      Section {
        LabeledContent(L("Espaço ocupado"), value: store.offlineStorageFormatted)
        LabeledContent(L("Faixas salvas"), value: "\(downloaded.count)")
        if !downloaded.isEmpty {
          Button {
            if let first = downloaded.first {
              AudioPlayer.shared.play(first, in: downloaded, context: L("Baixadas"))
            }
          } label: {
            Label(L("Tocar todas offline"), systemImage: "play.fill")
          }
          Button(role: .destructive) { confirmClear = true } label: {
            Label(L("Remover todos os downloads"), systemImage: "trash")
          }
        }
      } header: {
        Text(L("Armazenamento no iPhone"))
      }
      .listRowBackground(Theme.canvasRaised)

      if !downloaded.isEmpty {
        Section(L("Músicas baixadas")) {
          ForEach(downloaded) { tr in
            HStack(spacing: 12) {
              TrackRow(track: tr, queue: downloaded)
              let sz = store.fileSizeFormatted(for: tr.id)
              if !sz.isEmpty {
                Text(sz)
                  .font(Theme.font(11.5))
                  .foregroundStyle(Theme.tertiary)
                  .monospacedDigit()
              }
            }
            .swipeActions(edge: .trailing) {
              Button(role: .destructive) {
                store.removeDownload(tr.id)
                app.showToast(L("Download removido"))
              } label: { Label(L("Apagar"), systemImage: "trash") }
            }
          }
        }
        .listRowBackground(Theme.canvasRaised)
      }
    }
    .listStyle(.insetGrouped)
    .scrollContentBackground(.hidden)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .tint(Theme.accent)
    .lumeDetailChrome(title: L("Downloads"), alwaysShowTitle: true)
    .confirmationDialog(L("Remover todas as músicas baixadas?"), isPresented: $confirmClear, titleVisibility: .visible) {
      Button(L("Remover tudo"), role: .destructive) {
        store.removeAllDownloads()
        Haptics.success()
        app.showToast(L("Downloads removidos"))
      }
      Button(L("Cancelar"), role: .cancel) {}
    }
  }

  private func statusLabel(_ st: DownloadState) -> String {
    switch st {
    case .queued: return L("Na fila…")
    case .resolving: return L("Localizando áudio…")
    case .downloading(let p): return L("Baixando {0}%", Int((p * 100).rounded()))
    case .failed(let r): return L("Erro: {0}", L(r))
    }
  }
}

// MARK: - Lume Replay · Seu Resumo (ReplayView)

struct ReplayView: View {
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var app = AppModel.shared

  var body: some View {
    let summary = store.replaySummary
    LumeScroll {
      VStack(alignment: .leading, spacing: 24) {
        LumeLargeTitle(L("Lume Replay"))
        heroCard(summary)

        if summary.totalPlays == 0 {
          EmptyStateView(
            icon: "sparkles",
            title: L("Seu Replay está nascendo"),
            message: L("Ouça suas músicas favoritas para ver aqui seus cantores mais ouvidos, faixas campeãs e tempo total de música.")
          )
        } else {
          HStack(spacing: 12) {
            PrismButton(title: L("Tocar meu Replay"), systemImage: "play.fill") {
              let tracks = summary.topTracks.map(\.track)
              if let f = tracks.first {
                AudioPlayer.shared.play(f, in: tracks, context: L("Lume Replay"))
              }
            }
            GlassButton(title: L("Salvar playlist"), systemImage: "text.badge.plus") {
              let tracks = summary.topTracks.map(\.track)
              store.createPlaylist(name: L("Meu Lume Replay"), subtitle: L("Suas mais ouvidas"), sourceBadge: N("Replay"), tracks: tracks)
              Haptics.success()
              app.showToast(L("Playlist Replay salva"))
            }
          }
          .padding(.horizontal, 20)

          if !summary.topArtists.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
              SectionHeader(title: L("Seus artistas #1"))
              VStack(spacing: 0) {
                ForEach(Array(summary.topArtists.prefix(5).enumerated()), id: \.offset) { idx, item in
                  Button {
                    app.openArtist(item.name)
                  } label: {
                    HStack(spacing: 12) {
                      Text("#\(idx + 1)")
                        .font(Theme.font(15, .bold))
                        .foregroundStyle(idx < 3 ? Theme.accent : Theme.secondary)
                        .frame(width: 30)
                      ArtistAvatar(name: item.name, size: 42)
                      Text(item.name)
                        .font(Theme.font(16, .medium))
                        .foregroundStyle(Theme.text)
                      Spacer()
                      Text(item.count == 1 ? L("1 play") : L("{0} plays", item.count))
                        .font(Theme.font(13))
                        .foregroundStyle(Theme.secondary)
                        .monospacedDigit()
                    }
                    .padding(.vertical, 8)
                    .padding(.horizontal, 14)
                  }
                  .buttonStyle(.plain)
                  if idx < min(4, summary.topArtists.count - 1) {
                    Divider().overlay(Theme.hairline).padding(.leading, 56)
                  }
                }
              }
              .glass(22)
              .padding(.horizontal, 20)
            }
          }

          if !summary.topTracks.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
              SectionHeader(title: L("Suas músicas mais ouvidas"))
              VStack(spacing: 0) {
                let tracks = summary.topTracks.map(\.track)
                ForEach(Array(summary.topTracks.enumerated()), id: \.element.track.id) { idx, item in
                  HStack(spacing: 6) {
                    RankedTrackRow(track: item.track, rank: idx + 1, queue: tracks)
                    Text("\(item.count)×")
                      .font(Theme.font(12, .semibold))
                      .foregroundStyle(Theme.secondary)
                      .monospacedDigit()
                  }
                }
              }
              .padding(.horizontal, 20)
            }
          }
        }
      }
      .padding(.top, 2)
      .padding(.bottom, 24)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L("Lume Replay"))
  }

  private func heroCard(_ s: LibraryStore.ReplaySummary) -> some View {
    VStack(alignment: .leading, spacing: 14) {
      HStack {
        Label(L("RESUMO MUSICAL"), systemImage: "sparkles")
          .font(Theme.font(11.5, .bold))
          .tracking(1.1)
        Spacer()
        Text("2026").font(Theme.font(12, .bold))
      }
      .foregroundStyle(Theme.onPrism.opacity(0.85))

      HStack(spacing: 16) {
        statBlock("\(s.totalMinutes)", L("minutos ouvindo"))
        Divider().frame(height: 36).overlay(Theme.onPrism.opacity(0.25))
        statBlock("\(s.totalPlays)", L("reproduções"))
        Divider().frame(height: 36).overlay(Theme.onPrism.opacity(0.25))
        statBlock("\(s.uniqueArtists)", L("artistas"))
      }
    }
    .padding(20)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(RoundedRectangle(cornerRadius: 26, style: .continuous).fill(Theme.prismDiagonal))
    .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(.white.opacity(0.45), lineWidth: 0.9))
    .lumeShadow(16, y: 10, opacity: 0.45)
    .padding(.horizontal, 20)
  }

  private func statBlock(_ value: String, _ label: String) -> some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(value)
        .font(.system(size: 24, weight: .heavy, design: .rounded))
        .foregroundStyle(Theme.onPrism)
        .monospacedDigit()
      Text(label)
        .font(Theme.font(11.5, .medium))
        .foregroundStyle(Theme.onPrism.opacity(0.75))
    }
    .frame(maxWidth: .infinity, alignment: .leading)
  }
}

// MARK: - Equalizador Real de 5 Bandas (EqualizerView)

struct EqualizerView: View {
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var player = AudioPlayer.shared

  @State private var gains: [Float] = LibraryStore.shared.effectiveEQGains
  private let labels = ["60 Hz", "230 Hz", "910 Hz", "3,6 kHz", "14 kHz"]

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 24) {
        LumeLargeTitle(L("Equalizador"))
        curveCard
        presetStrip
        slidersCard
        Button {
          Haptics.selection()
          gains = [0, 0, 0, 0, 0]
          player.applySoundProfile(.natural)
        } label: {
          Label(L("Zerar equalizador"), systemImage: "arrow.counterclockwise")
            .font(Theme.font(15, .semibold))
            .foregroundStyle(Theme.text)
            .frame(maxWidth: .infinity)
            .frame(height: 48)
            .glassCapsule(interactive: true)
        }
        .buttonStyle(PressableStyle(scale: 0.98))
        .padding(.horizontal, 20)
      }
      .padding(.top, 2)
      .padding(.bottom, 24)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L("Equalizador"))
    .onAppear {
      gains = store.effectiveEQGains
    }
  }

  private var curveCard: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack {
        Text(store.soundProfile.label)
          .font(Theme.font(16, .bold))
          .foregroundStyle(Theme.text)
        Spacer()
        Text(L("5 bandas · DSP em tempo real"))
          .font(Theme.font(12))
          .foregroundStyle(Theme.secondary)
      }
      Canvas { ctx, size in
        let midY = size.height / 2
        var zero = Path()
        zero.move(to: CGPoint(x: 0, y: midY))
        zero.addLine(to: CGPoint(x: size.width, y: midY))
        ctx.stroke(zero, with: .color(Theme.hairline), style: StrokeStyle(lineWidth: 1, dash: [4, 4]))

        let pts: [CGPoint] = gains.enumerated().map { idx, db in
          let x = size.width * (CGFloat(idx) / 4.0)
          let y = midY - CGFloat(db / 12.0) * (size.height * 0.40)
          return CGPoint(x: x, y: y)
        }
        var line = Path()
        for (i, p) in pts.enumerated() {
          if i == 0 {
            line.move(to: p)
          } else {
            let prev = pts[i - 1]
            let cx = (prev.x + p.x) / 2
            line.addCurve(to: p, control1: CGPoint(x: cx, y: prev.y), control2: CGPoint(x: cx, y: p.y))
          }
        }
        ctx.stroke(
          line,
          with: .linearGradient(Gradient(colors: Theme.prismColors), startPoint: .zero, endPoint: CGPoint(x: size.width, y: 0)),
          style: StrokeStyle(lineWidth: 3.5, lineCap: .round)
        )
        for p in pts {
          ctx.fill(Path(ellipseIn: CGRect(x: p.x - 5, y: p.y - 5, width: 10, height: 10)), with: .color(.white))
        }
      }
      .frame(height: 120)
    }
    .padding(18)
    .glass(24)
    .padding(.horizontal, 20)
  }

  private var presetStrip: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 8) {
        ForEach(SoundProfile.allCases) { p in
          PrismChip(title: p.label, active: store.soundProfile == p) {
            player.applySoundProfile(p)
            gains = store.effectiveEQGains
          }
        }
      }
      .padding(.horizontal, 20)
    }
    .scrollClipDisabled()
  }

  private var slidersCard: some View {
    VStack(spacing: 16) {
      ForEach(0..<5, id: \.self) { idx in
        HStack(spacing: 12) {
          Text(labels[idx])
            .font(Theme.font(13, .semibold))
            .foregroundStyle(Theme.secondary)
            .frame(width: 56, alignment: .leading)
          Slider(
            value: Binding(
              get: { Double(gains[idx]) },
              set: { newVal in
                gains[idx] = Float(newVal)
                player.applyCustomEQ(gains)
              }
            ),
            in: -12...12,
            step: 0.5
          )
          .tint(Theme.accent)
          Text(String(format: "%+.0f dB", gains[idx]))
            .font(Theme.font(12.5, .semibold))
            .foregroundStyle(Theme.text)
            .monospacedDigit()
            .frame(width: 52, alignment: .trailing)
        }
      }
    }
    .padding(18)
    .glass(24)
    .padding(.horizontal, 20)
  }
}


// MARK: - Gêneros (hub): estilos do Brasil, internacionais, climas e décadas

struct GenresHubView: View {
  @ObservedObject private var app = AppModel.shared
  private let cols = [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)]

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 28) {
        VStack(alignment: .leading, spacing: 4) {
          Text(L("Gêneros"))
            .font(Theme.font(34, .bold))
            .foregroundStyle(Theme.text)
          Text(L("Toque num estilo para ver as mais tocadas, artistas e álbuns"))
            .font(Theme.font(14))
            .foregroundStyle(Theme.secondary)
        }
        .padding(.horizontal, 20)

        if RegionService.current != "br" {
          group(L("Do seu país · {0}", RegionService.localizedName(RegionService.current))) {
            LazyVGrid(columns: cols, spacing: 12) {
              ForEach(MusicGenre.local) { g in GenreCard(genre: g) }
            }
          }
        }
        if RegionService.current == "br" {
          group(L("Estilos do Brasil")) {
            LazyVGrid(columns: cols, spacing: 12) {
              ForEach(MusicGenre.all.filter { $0.group == .brasil }) { g in GenreCard(genre: g) }
            }
          }
        }
        group(L("Internacionais")) {
          LazyVGrid(columns: cols, spacing: 12) {
            ForEach(MusicGenre.all.filter { $0.group == .internacional }) { g in GenreCard(genre: g) }
          }
        }
        group(L("Climas e momentos")) {
          LazyVGrid(columns: cols, spacing: 12) {
            ForEach(MoodCategory.activities) { m in MoodCard(mood: m) }
          }
        }
        group(L("Décadas")) {
          LazyVGrid(columns: cols, spacing: 12) {
            ForEach(MoodCategory.decades) { m in MoodCard(mood: m) }
          }
        }
      }
      .padding(.top, 8)
      .padding(.bottom, 20)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L("Gêneros"), threshold: 40)
  }

  private func group<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      SectionHeader(title: title)
      content().padding(.horizontal, 20)
    }
  }
}

// MARK: - 6.4 · Coleções do Explorar (Climas, Décadas, Países)

struct ExploreCollectionView: View {
  enum Kind { case moods, decades, countries }
  let kind: Kind
  private let cols = [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)]

  private var title: String {
    switch kind {
    case .moods: return L("Climas")
    case .decades: return L("Décadas")
    case .countries: return L("Países")
    }
  }

  private var subtitle: String {
    switch kind {
    case .moods: return L("Climas e momentos para cada hora")
    case .decades: return L("Os hits de cada época")
    case .countries: return L("Top 50 de cada país")
    }
  }

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 20) {
        VStack(alignment: .leading, spacing: 4) {
          Text(title)
            .font(Theme.font(34, .bold))
            .foregroundStyle(Theme.text)
          Text(subtitle)
            .font(Theme.font(14))
            .foregroundStyle(Theme.secondary)
        }
        .padding(.horizontal, FeedLayout.gutter)

        LazyVGrid(columns: cols, spacing: 12) {
          switch kind {
          case .moods:
            ForEach(MoodCategory.activities) { m in MoodCard(mood: m) }
          case .decades:
            ForEach(MoodCategory.decades) { m in MoodCard(mood: m) }
          case .countries:
            ForEach(ChartPlace.ordered(for: ChartPlace.userPlace).filter { !$0.isGlobal }.map(\.chartCountry)) { c in CountryFlagCard(country: c, width: nil) }
          }
        }
        .padding(.horizontal, FeedLayout.gutter)
      }
      .padding(.top, 8)
      .padding(.bottom, 20)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: title, threshold: 40)
  }
}
