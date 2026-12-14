import SwiftUI

/// Biblioteca — filtro rápido, central de downloads, Lume Replay, álbuns salvos, histórico e playlists.
struct LibraryView: View {
  // 7.0.5: não observa AppModel (só usa `app.push`).
  private var app: AppModel { AppModel.shared }
  @ObservedObject private var store = LibraryStore.shared
  @State private var showNewPlaylist = false
  @State private var showQRScanner = false
  @State private var newName = ""
  @State private var filterText = ""
  /// nil = tudo (tocar de novo na pílula ativa volta para cá).
  @State private var category: LibraryFilter? = nil
  @State private var sortMode: SortMode = .recent

  enum LibraryFilter: String, CaseIterable, Identifiable {
    case playlists = "Playlists"
    case albums = "Álbuns"
    case artists = "Artistas"
    case downloaded = "Baixadas"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .playlists: return L("Playlists")
      case .albums: return L("Álbuns")
      case .artists: return L("Artistas")
      case .downloaded: return L("Baixadas")
      }
    }
  }

  enum SortMode: String, CaseIterable, Identifiable {
    case recent = "Recentes"
    case alphabetical = "A–Z"
    case mostTracks = "Mais faixas"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .recent: return L("Recentes")
      case .alphabetical: return L("A–Z")
      case .mostTracks: return L("Mais faixas")
      }
    }
  }

  var body: some View {
    LumeScroll {
      LazyVStack(alignment: .leading, spacing: 24) {
        header
        librarySearchBar
        filterChips
        LibraryDownloadBanner()
        if filterText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && category == nil {
          shortcuts
          ReserveCard()
          replayBanner
        }
        contentForFilter
      }
      .padding(.top, 6)
      .padding(.bottom, 16)
    }
    .lumeTabScroll()
    .background(backdrop)
    .alert(L("Nova playlist"), isPresented: $showNewPlaylist) {
      TextField(L("Nome da playlist"), text: $newName)
      Button(L("Criar")) {
        let name = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !name.isEmpty {
          let pl = store.createPlaylist(name: name)
          Haptics.success()
          app.push(.playlist(pl.id))
        }
        newName = ""
      }
      Button(L("Cancelar"), role: .cancel) { newName = "" }
    } message: {
      Text(L("Dê um nome para a sua nova playlist."))
    }
    .sheet(isPresented: $showQRScanner) {
      QueueShareSheet(initialTab: .scan)
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }
  }

  private var backdrop: some View {
    ZStack(alignment: .top) {
      Theme.canvas
      // 120 Hz: gradiente multi-stop suave sem `.blur(radius: 20)` ao vivo em tela cheia.
      LinearGradient(
        stops: [
          .init(color: Theme.rose.opacity(0.12), location: 0.0),
          .init(color: Theme.lavender.opacity(0.06), location: 0.4),
          .init(color: Theme.lavender.opacity(0.015), location: 0.75),
          .init(color: .clear, location: 1.0),
        ],
        startPoint: .top, endPoint: .bottom
      )
      .frame(height: 360)
    }
    .ignoresSafeArea()
  }

  // MARK: Cabeçalho & Filtro

  private var header: some View {
    HStack(spacing: 10) {
      Text(L("Biblioteca"))
        .font(Theme.font(34, .bold))
        .foregroundStyle(Theme.text)
        .lineLimit(1)
        .minimumScaleFactor(0.8)
        .layoutPriority(1)
      Spacer(minLength: 8)
      Menu {
        ForEach(SortMode.allCases) { m in
          Button {
            Haptics.selection()
            sortMode = m
          } label: {
            if sortMode == m { Label(m.label, systemImage: "checkmark") }
            else { Text(m.label) }
          }
        }
      } label: {
        Image(systemName: "arrow.up.arrow.down")
          .font(.system(size: 16, weight: .semibold))
          .foregroundStyle(Theme.text)
          .frame(width: 44, height: 44)
          .glassCircle(interactive: true)
      }
      .accessibilityLabel(L("Ordenar"))
      Menu {
        Button { showNewPlaylist = true } label: { Label(L("Nova playlist"), systemImage: "plus") }
        Button { app.push(.importHub) } label: { Label(L("Importar playlist"), systemImage: "square.and.arrow.down") }
        Button { showQRScanner = true } label: { Label(L("Receber fila por QR"), systemImage: "qrcode.viewfinder") }
      } label: {
        Image(systemName: "plus")
          .font(.system(size: 18, weight: .bold))
          .foregroundStyle(Theme.onPrism)
          .frame(width: 44, height: 44)
          .background(Circle().fill(Theme.prismDiagonal))
      }
      .accessibilityLabel(L("Nova playlist"))
    }
    .glassGroup()
    .padding(.horizontal, 20)
  }

  private var librarySearchBar: some View {
    let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
    return HStack(spacing: 8) {
      Image(systemName: "magnifyingglass")
        .font(.system(size: 15, weight: .semibold))
        .foregroundStyle(Theme.tertiary)
      TextField(L("Buscar na biblioteca"), text: $filterText)
        .font(Theme.font(16))
        .foregroundStyle(Theme.text)
        .autocorrectionDisabled()
        .submitLabel(.search)
        .onSubmit { LumeKeyboard.dismiss() }
      if !filterText.isEmpty {
        Button { filterText = "" } label: {
          Image(systemName: "xmark.circle.fill")
            .foregroundStyle(Theme.tertiary)
            .frame(width: 40, height: 40)
            .contentShape(Rectangle())
        }
        .accessibilityLabel(L("Limpar filtro"))
      }
    }
    .padding(.leading, 12)
    .padding(.trailing, filterText.isEmpty ? 12 : 0)
    .frame(height: 40)
    .background(shape.fill(Theme.fill))
    .overlay(shape.stroke(Theme.hairline, lineWidth: 0.7))
    .padding(.horizontal, 20)
  }

  private var filterChips: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 8) {
        ForEach(LibraryFilter.allCases) { f in
          PrismChip(title: f.label, active: category == f) {
            category = (category == f) ? nil : f
          }
        }
      }
      .padding(.horizontal, 20)
    }
    .scrollClipDisabled()
  }

  // MARK: Lume Replay

  private var replayBanner: some View {
    let shape = RoundedRectangle(cornerRadius: 24, style: .continuous)
    return Button {
      Haptics.light()
      app.push(.replay)
    } label: {
      HStack(spacing: 12) {
        Image(systemName: "sparkles")
          .font(.system(size: 20, weight: .bold))
          .foregroundStyle(Theme.onPrism)
          .frame(width: 42, height: 42)
          .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.prismDiagonal))
        VStack(alignment: .leading, spacing: 2) {
          Text(L("Lume Replay"))
            .font(Theme.font(16, .bold))
            .foregroundStyle(Theme.text)
            .lineLimit(1)
          let rep = store.replaySummary
          Text(rep.totalPlays > 0 ? (rep.totalPlays == 1 ? L("1 reprodução · {0} min ouvindo", rep.totalMinutes) : L("{0} reproduções · {1} min ouvindo", rep.totalPlays, rep.totalMinutes)) : L("Descubra suas mais ouvidas e artistas favoritos"))
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
            .lineLimit(2)
        }
        Spacer(minLength: 4)
        Image(systemName: "chevron.forward")
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(Theme.tertiary)
      }
      .padding(.horizontal, 14)
      .padding(.vertical, 12)
      .background(shape.fill(Theme.canvasRaised))
      .overlay(shape.strokeBorder(Theme.prismDiagonal, lineWidth: 1.5))
      .contentShape(shape)
      .padding(.horizontal, 20)
    }
    .buttonStyle(PressableStyle(scale: 0.985))
  }

  // MARK: Atalhos (grade 2×2)

  private struct Shortcut: Identifiable {
    let id: String
    let icon: String
    let title: String
    let subtitle: String
    let color: Color
    let action: () -> Void
  }

  private func countText(_ n: Int) -> String {
    n == 1 ? L("1 música") : L("{0} músicas", n)
  }

  private var shortcutItems: [Shortcut] {
    let favCount = store.favoriteIds.count
    let dlCount = store.downloadedIds.count
    let histCount = store.recentIds.count
    let topCount = store.playCounts.count
    var dlSub = L("Ouça sem internet")
    if dlCount > 0 {
      dlSub = countText(dlCount)
      let size = store.offlineStorageFormatted
      if !size.isEmpty { dlSub += " · " + size }
    }
    return [
      Shortcut(id: "fav", icon: "heart.fill", title: L("Curtidas"),
               subtitle: favCount > 0 ? countText(favCount) : L("Toque ♥ para guardar"),
               color: Color(hex: 0xFF7EB3)) {
        app.push(.tracks(L("Curtidas"), store.favoriteTracks, showRank: false))
      },
      Shortcut(id: "dl", icon: "arrow.down.circle.fill", title: L("Baixadas"), subtitle: dlSub,
               color: Color(hex: 0x43CDB4)) {
        app.push(.downloads)
      },
      Shortcut(id: "hist", icon: "clock.fill", title: L("Histórico"),
               subtitle: histCount > 0 ? countText(histCount) : L("O que você ouvir aparece aqui"),
               color: Color(hex: 0x9C7BFF)) {
        app.push(.tracks(L("Histórico"), store.recentTracks, showRank: false))
      },
      Shortcut(id: "top", icon: "chart.bar.fill", title: L("Mais ouvidas"),
               subtitle: topCount == 0 ? L("O que você ouvir aparece aqui") : countText(topCount),
               color: Color(hex: 0xFF9F6E)) {
        app.push(.tracks(L("Mais ouvidas"), store.mostPlayedTracks))
      },
    ]
  }

  private var shortcuts: some View {
    let items = shortcutItems
    return LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
      ForEach(items) { item in
        shortcutTile(item)
      }
    }
    .padding(.horizontal, 20)
  }

  private func shortcutTile(_ item: Shortcut) -> some View {
    let shape = RoundedRectangle(cornerRadius: 24, style: .continuous)
    return Button {
      Haptics.light()
      item.action()
    } label: {
      VStack(alignment: .leading, spacing: 0) {
        Image(systemName: item.icon)
          .font(.system(size: 14, weight: .bold))
          .foregroundStyle(.white)
          .frame(width: 30, height: 30)
          .background(Circle().fill(item.color))
        Spacer(minLength: 4)
        Text(item.title)
          .font(Theme.font(16, .bold))
          .foregroundStyle(Theme.text)
          .lineLimit(1)
        Text(item.subtitle)
          .font(Theme.font(12.5))
          .foregroundStyle(Theme.secondary)
          .lineLimit(1)
          .minimumScaleFactor(0.85)
      }
      .padding(.horizontal, 13)
      .padding(.top, 12)
      .padding(.bottom, 10)
      .frame(maxWidth: .infinity, minHeight: 92, alignment: .leading)
      .background(
        shape.fill(LinearGradient(colors: [item.color.opacity(0.28), item.color.opacity(0.08)],
                                  startPoint: .topLeading, endPoint: .bottomTrailing))
      )
      .overlay(shape.stroke(item.color.opacity(0.25), lineWidth: 1))
      .contentShape(shape)
    }
    .buttonStyle(PressableStyle(scale: 0.97))
    .accessibilityElement(children: .combine)
  }

  // MARK: Conteúdo filtrado

  @ViewBuilder
  private var contentForFilter: some View {
    switch category {
    case nil:
      playlists
      recent
      savedAlbumsSection
    case .playlists?:
      playlists
    case .albums?:
      savedAlbumsSection
      if filteredAlbums.isEmpty {
        EmptyStateView(icon: "square.stack", title: L("Nenhum álbum salvo"), message: L("Abra qualquer álbum e toque em salvar para vê-lo aqui."))
      }
    case .artists?:
      let list = filteredArtists
      if list.isEmpty {
        EmptyStateView(icon: "music.mic", title: L("Nenhum artista encontrado"), message: L("Ouça ou siga artistas para montar sua coleção."))
      } else {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 22) {
          ForEach(list.uniqueById()) { a in
            ArtistBubble(name: a.name, pictureURL: a.pictureURL, deezerId: a.deezerId, size: 96)
          }
        }
        .padding(.horizontal, 16)
      }
    case .downloaded?:
      let tracks = filteredDownloaded
      if tracks.isEmpty {
        EmptyStateView(icon: "arrow.down.circle", title: L("Nenhuma música baixada"), message: L("Baixe suas músicas ou playlists favoritas para ouvir sem internet."))
      } else {
        VStack(alignment: .leading, spacing: 12) {
          SectionHeader(title: L("Baixadas ({0})", tracks.count), actionLabel: L("Gerenciar")) {
            app.push(.downloads)
          }
          VStack(spacing: 0) {
            ForEach(tracks.uniqueById()) { tr in TrackRow(track: tr, queue: tracks) }
          }
          .padding(.horizontal, 20)
        }
      }
    }
  }

  private var q: String { filterText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }

  private var filteredPlaylists: [MusicPlaylist] {
    var list = store.playlists
    if !q.isEmpty {
      list = list.filter { $0.name.lowercased().contains(q) || $0.subtitle.lowercased().contains(q) }
    }
    switch sortMode {
    case .recent: return list
    case .alphabetical: return list.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    case .mostTracks: return list.sorted { $0.trackIds.count > $1.trackIds.count }
    }
  }

  private var filteredAlbums: [AlbumShowcase] {
    let list = store.savedAlbums
    if q.isEmpty { return list }
    return list.filter { $0.title.lowercased().contains(q) || $0.artist.lowercased().contains(q) }
  }

  private var filteredArtists: [ArtistInfo] {
    let names = store.topListenedArtists.filter { q.isEmpty || $0.lowercased().contains(q) }
    return names.map { ArtistInfo(id: "lib_" + $0, name: $0, pictureURL: "", deezerId: nil, fans: nil, rank: nil) }
  }

  private var filteredDownloaded: [Track] {
    let list = store.downloadedTracks
    if q.isEmpty { return list }
    return list.filter { $0.title.lowercased().contains(q) || $0.artist.lowercased().contains(q) }
  }

  @ViewBuilder
  private var recent: some View {
    let tracks = Array(store.recentTracks.prefix(12))
    if !tracks.isEmpty && q.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Tocadas recentemente"), actionLabel: L("Histórico")) {
          app.push(.tracks(L("Histórico"), store.recentTracks, showRank: false))
        }
        HRow(spacing: 12) {
          ForEach(tracks.uniqueById()) { tr in PlayCard(track: tr, queue: tracks) }
        }
      }
    }
  }

  @ViewBuilder
  private var savedAlbumsSection: some View {
    if !filteredAlbums.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Álbuns salvos"), actionLabel: L("Ver tudo")) {
          app.push(.albums(L("Álbuns salvos"), filteredAlbums))
        }
        HRow {
          ForEach(filteredAlbums.uniqueById()) { a in AlbumTile(album: a, width: 146, showDate: true) }
        }
      }
    }
  }

  private var playlists: some View {
    let list = filteredPlaylists
    return VStack(alignment: .leading, spacing: 14) {
      SectionHeader(title: L("Suas playlists"), subtitle: list.isEmpty ? nil : "\(list.count) \(list.count == 1 ? "playlist" : "playlists")")
      if q.isEmpty {
        VStack(spacing: 12) {
          LibraryActionRow(icon: "plus", title: L("Nova playlist"), subtitle: L("Crie e organize do seu jeito"), dashed: true) {
            showNewPlaylist = true
          }
          LibraryActionRow(icon: "square.and.arrow.down", title: L("Importar playlist"), subtitle: L("Cole o link de outro app")) {
            app.push(.importHub)
          }
          LibraryActionRow(icon: "qrcode", title: L("Receber fila por QR"), subtitle: L("Leia o código de um amigo")) {
            showQRScanner = true
          }
        }
        .padding(.horizontal, 20)
      }
      if list.isEmpty {
        if !q.isEmpty {
          EmptyStateView(
            icon: "music.note.list",
            title: L("Nenhuma playlist encontrada"),
            message: L("Tente outro termo para filtrar.")
          )
          .frame(maxWidth: .infinity)
        }
      } else {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], spacing: 22) {
          ForEach(list.uniqueById()) { pl in
            PlaylistCard(playlist: pl)
          }
        }
        .padding(.horizontal, 20)
        .padding(.top, 4)
      }
    }
  }
}

// MARK: - Linha de ação com nome e explicação (Suas playlists)

private struct LibraryActionRow: View {
  let icon: String
  let title: String
  let subtitle: String
  var dashed: Bool = false
  let action: () -> Void

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
    Button {
      Haptics.light()
      action()
    } label: {
      HStack(spacing: 12) {
        Image(systemName: icon)
          .font(.system(size: 20, weight: dashed ? .bold : .medium))
          .foregroundStyle(dashed ? Theme.accent : Theme.secondary)
          .frame(width: 52, height: 52)
          .background {
            if dashed {
              shape.strokeBorder(Theme.tertiary, style: StrokeStyle(lineWidth: 1.5, dash: [4, 3]))
            } else {
              shape.fill(Theme.fill)
            }
          }
        VStack(alignment: .leading, spacing: 2) {
          Text(title)
            .font(Theme.font(16, .semibold))
            .foregroundStyle(Theme.text)
            .lineLimit(1)
          Text(subtitle)
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }
        Spacer(minLength: 0)
      }
      .frame(minHeight: 52)
      .contentShape(Rectangle())
    }
    .buttonStyle(PressableStyle(scale: 0.98))
    .accessibilityElement(children: .combine)
  }
}

// MARK: - Banner isolado de downloads (não re-renderiza a Biblioteca inteira a cada tick)

private struct LibraryDownloadBanner: View {
  @ObservedObject private var downloads = DownloadManager.shared

  var body: some View {
    if downloads.pendingCount > 0 || !downloads.failedItems.isEmpty {
      Button {
        Haptics.light()
        AppModel.shared.push(.downloads)
      } label: {
        HStack(spacing: 12) {
          Image(systemName: downloads.pendingCount > 0 ? "arrow.down.circle.fill" : "exclamationmark.triangle.fill")
            .font(.system(size: 20, weight: .semibold))
            .foregroundStyle(downloads.pendingCount > 0 ? Theme.accent : Theme.danger)
          VStack(alignment: .leading, spacing: 2) {
            if downloads.pendingCount > 0 {
              Text(downloads.paused ? L("Downloads pausados ({0})", downloads.pendingCount) : (downloads.pendingCount == 1 ? L("Baixando 1 música") : L("Baixando {0} músicas", downloads.pendingCount)))
                .font(Theme.font(14.5, .semibold))
                .foregroundStyle(Theme.text)
              ProgressView(value: downloads.overallProgress).tint(Theme.accent)
            } else {
              Text(L("{0} downloads falharam", downloads.failedItems.count))
                .font(Theme.font(14.5, .semibold))
                .foregroundStyle(Theme.text)
              Text(L("Toque para tentar novamente"))
                .font(Theme.font(12.5))
                .foregroundStyle(Theme.secondary)
            }
          }
          Spacer()
          Image(systemName: "chevron.forward")
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(Theme.tertiary)
        }
        .padding(14)
        .glass(28, tint: Theme.sky.opacity(0.11), interactive: true)
        .padding(.horizontal, 20)
      }
      .buttonStyle(PressableStyle(scale: 0.98))
    }
  }
}

// MARK: - Cartão de playlist

struct PlaylistCard: View {
  let playlist: MusicPlaylist
  private var store: LibraryStore { LibraryStore.shared }

  var body: some View {
    Button {
      Haptics.light()
      AppModel.shared.push(.playlist(playlist.id))
    } label: {
      VStack(alignment: .leading, spacing: 8) {
        PlaylistCover(playlist: playlist, cornerRadius: 14)
          .lumeCardShadow(cornerRadius: 14, radius: 10, y: 6, opacity: 0.5)
        VStack(alignment: .leading, spacing: 2) {
          Text(L(playlist.name))
            .font(Theme.font(14.5, .medium))
            .foregroundStyle(Theme.text)
            .lineLimit(1)
          HStack(spacing: 6) {
            Text(playlist.trackIds.count == 1 ? L("1 música") : L("{0} músicas", playlist.trackIds.count))
              .font(Theme.font(12.5))
              .foregroundStyle(Theme.secondary)
              .lineLimit(1)
            Text(playlist.sourceBadge == "Lume" ? L("Lume") : L("Importada"))
              .font(Theme.font(10.5, .semibold))
              .foregroundStyle(Theme.secondary)
              .padding(.horizontal, 7)
              .padding(.vertical, 2)
              .background(Capsule().fill(Theme.fillStrong))
              .lineLimit(1)
          }
        }
      }
    }
    .buttonStyle(PressableStyle())
    .contextMenu {
      Button {
        let tracks = store.tracks(in: playlist)
        if let first = tracks.first { AudioPlayer.shared.play(first, in: tracks, context: playlist.name) }
      } label: { Label(L("Tocar"), systemImage: "play.fill") }
      Button {
        DownloadManager.shared.downloadPlaylist(playlist)
      } label: { Label(L("Baixar playlist"), systemImage: "arrow.down.circle") }
      Button(role: .destructive) {
        store.deletePlaylist(playlist.id)
      } label: { Label(L("Excluir playlist"), systemImage: "trash") }
    }
  }
}

/// Capa de playlist: imagem própria ou mosaico 2×2 com as capas das primeiras faixas.
struct PlaylistCover: View {
  @ObservedObject private var covers = PersonalCovers.shared
  let playlist: MusicPlaylist
  var cornerRadius: CGFloat = 14
  private var store: LibraryStore { LibraryStore.shared }

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
    Color.clear
      .aspectRatio(1, contentMode: .fit)
      .overlay { content }
      .clipShape(shape)
      .overlay(shape.stroke(Theme.hairline, lineWidth: 0.5))
  }

  @ViewBuilder
  private var content: some View {
    if let image = covers.image("playlist:"+playlist.id) {
      Image(uiImage:image).resizable().scaledToFill()
    } else if !playlist.artworkURL.isEmpty {
      ArtworkImage(url: playlist.artworkURL, cornerRadius: 0, maxPixel: 500)
    } else {
      let tracks = playlist.trackIds.prefix(12).compactMap { store.tracksById[$0] }
      if tracks.count >= 4 {
        VStack(spacing: 1) {
          HStack(spacing: 1) { cell(tracks[0]); cell(tracks[1]) }
          HStack(spacing: 1) { cell(tracks[2]); cell(tracks[3]) }
        }
      } else if let first = tracks.first {
        TrackArtwork(track: first, cornerRadius: 0, maxPixel: 500)
      } else {
        ZStack {
          Theme.prismDiagonal.opacity(0.55)
          Image(systemName: "music.note.list")
            .font(.system(size: 34, weight: .semibold))
            .foregroundStyle(.white.opacity(0.9))
        }
      }
    }
  }

  private func cell(_ t: Track) -> some View {
    Color.clear
      .aspectRatio(1, contentMode: .fit)
      .overlay { TrackArtwork(track: t, cornerRadius: 0, maxPixel: 260) }
      .clipped()
  }
}
