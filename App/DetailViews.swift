import SwiftUI

// MARK: - Helpers compartilhados das telas de detalhe

enum DetailFormat {
  /// "41 min" ou "1 h 12 min". nil se não houver duração conhecida.
  static func duration(_ tracks: [Track]) -> String? {
    let total = tracks.reduce(0) { $0 + $1.duration }
    guard total > 0 else { return nil }
    let minutes = Int((total / 60).rounded())
    if minutes >= 60 { return minutes % 60 == 0 ? L("{0} h", minutes / 60) : L("{0} h {1} min", minutes / 60, minutes % 60) }
    return L("{0} min", max(1, minutes))
  }

  static func songCount(_ n: Int) -> String { n == 1 ? L("1 música") : L("{0} músicas", n) }

  private static let fansLock = NSLock()
  nonisolated(unsafe) private static var fansFmtCode = ""
  nonisolated(unsafe) private static var fansFmt: NumberFormatter?

  /// "2,1 mi de fãs", "850 mil fãs".
  static func fans(_ n: Int) -> String {
    if n >= 1_000_000 {
      let code = LumeI18n.currentCode
      fansLock.lock()
      let nf: NumberFormatter
      if let hit = fansFmt, fansFmtCode == code {
        nf = hit
      } else {
        let f = NumberFormatter()
        f.locale = Locale(identifier: code)
        f.numberStyle = .decimal
        f.maximumFractionDigits = 1
        f.minimumFractionDigits = 0
        fansFmtCode = code
        fansFmt = f
        nf = f
      }
      let s = nf.string(from: NSNumber(value: Double(n) / 1_000_000)) ?? String(format: "%.1f", Double(n) / 1_000_000)
      fansLock.unlock()
      return L("{0} mi de fãs", s)
    }
    if n >= 1000 { return L("{0} mil fãs", n / 1000) }
    return n == 1 ? L("1 fã") : L("{0} fãs", n)
  }

  /// "21 de novembro de 2026" a partir de "2026-11-21".
  private static let isoDayFormatter: DateFormatter = {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.dateFormat = "yyyy-MM-dd"
    return f
  }()

  /// Data longa no idioma do app (pt-BR: "21 de novembro de 2026").
  private static var brLongFormatter: DateFormatter { LumeI18n.dateFormatter(template: "dMMMMyyyy") }

  static func longDate(_ iso: String?) -> String? {
    guard let iso, iso.count >= 10,
          let d = isoDayFormatter.date(from: String(iso.prefix(10))) else { return nil }
    return brLongFormatter.string(from: d)
  }
}

/// Botões "Tocar" e "Aleatório" usados em álbuns, playlists e listas.
struct PlayShuffleBar: View {
  let tracks: [Track]
  var context: String? = nil

  var body: some View {
    HStack(spacing: 12) {
      PrismButton(title: L("Tocar"), systemImage: "play.fill") {
        guard let first = tracks.first else { return }
        AudioPlayer.shared.shuffleEnabled = false
        AudioPlayer.shared.play(first, in: tracks, context: context)
      }
      GlassButton(title: L("Aleatório"), systemImage: "shuffle") {
        guard let pick = tracks.randomElement() else { return }
        AudioPlayer.shared.shuffleEnabled = true
        AudioPlayer.shared.play(pick, in: tracks, context: context)
      }
    }
    .glassGroup()
    .disabled(tracks.isEmpty)
    .opacity(tracks.isEmpty ? 0.5 : 1)
  }
}

private struct TrackSkeletonRows: View {
  var count: Int = 6
  var body: some View {
    VStack(spacing: 14) {
      ForEach(0..<count, id: \.self) { _ in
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
  }
}

// MARK: - Álbum

struct AlbumView: View {
  let album: AlbumShowcase
  @ObservedObject private var app = AppModel.shared
  @ObservedObject private var store = LibraryStore.shared
  @State private var tracks: [Track]
  @State private var loading: Bool
  @State private var palette: ArtworkPalette = .fallback

  init(album: AlbumShowcase) {
    self.album = album
    _tracks = State(initialValue: album.tracks)
    _loading = State(initialValue: album.tracks.isEmpty)
  }

  var body: some View {
    LumeScroll {
      VStack(spacing: 0) {
        header
        actions
        trackList
        footer
      }
      .padding(.bottom, 20)
    }
    .lumeTabScroll()
    .background { backdrop }
    .lumeDetailChrome(title: album.title, threshold: 290)
    .task {
      let found = await DiscoveryService.shared.albumTracks(album)
      if !found.isEmpty { tracks = found }
      loading = false
    }
    .task(id: album.artworkURL) {
      palette = await ArtworkColorExtractor.shared.palette(for: album.artworkURL)
    }
  }

  private var backdrop: some View {
    VStack(spacing: 0) {
      AmbientMeshBackground(palette: palette, artworkURL: album.artworkURL, animate: false)
        .frame(height: 520)
        .mask(
          LinearGradient(colors: [.black, .black.opacity(0.85), .clear], startPoint: .top, endPoint: .bottom)
        )
      Spacer(minLength: 0)
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    .background(Theme.canvas)
    .ignoresSafeArea()
  }

  private var header: some View {
    VStack(spacing: 6) {
      ArtworkImage(url: album.artworkURL, cornerRadius: 14, maxPixel: 800)
        .frame(width: 250, height: 250)
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Theme.hairline, lineWidth: 0.5))
        .shadow(color: .black.opacity(0.32), radius: 24, y: 14)
        .padding(.top, 8)
        .padding(.bottom, 14)
      Text(album.title)
        .font(Theme.font(24, .bold))
        .foregroundStyle(Theme.text)
        .multilineTextAlignment(.center)
        .lineLimit(3)
        .padding(.horizontal, 28)
      Button {
        Haptics.light()
        app.push(.artist(LibraryStore.mainArtist(album.artist), nil))
      } label: {
        Text(album.artist)
          .font(Theme.font(18, .semibold))
          .foregroundStyle(Theme.accent)
          .lineLimit(1)
      }
      .buttonStyle(PressableStyle(scale: 0.96))
      Text(metaLine)
        .font(Theme.font(13.5))
        .foregroundStyle(Theme.secondary)
        .multilineTextAlignment(.center)
        .padding(.horizontal, 28)
    }
    .frame(maxWidth: .infinity)
  }

  private var metaLine: String {
    var parts: [String] = [L(album.kind ?? "Álbum")]
    let year = album.year.isEmpty ? String((album.releaseDate ?? "").prefix(4)) : album.year
    if !year.isEmpty { parts.append(year) }
    if !tracks.isEmpty { parts.append(DetailFormat.songCount(tracks.count)) }
    if let d = DetailFormat.duration(tracks) { parts.append(d) }
    return parts.joined(separator: " · ")
  }

  private var actions: some View {
    let saved = store.isAlbumSaved(album.id)
    let downloadedCount = tracks.filter { store.isDownloaded($0.id) }.count
    let allDownloaded = !tracks.isEmpty && downloadedCount == tracks.count
    return VStack(spacing: 16) {
      PlayShuffleBar(tracks: tracks, context: album.title)
      HStack(spacing: 14) {
        GlassIconButton(systemName: allDownloaded ? "checkmark.circle.fill" : "arrow.down.circle", size: 46, foreground: allDownloaded ? Theme.ok : Theme.text) {
          downloadAll()
        }
        .accessibilityLabel(L("Baixar todas"))
        GlassIconButton(systemName: saved ? "heart.fill" : "plus.circle", size: 46, foreground: saved ? Theme.rose : Theme.text) {
          saveToLibrary()
        }
        .accessibilityLabel(saved ? L("Remover álbum salvo") : L("Salvar álbum na biblioteca"))
      }
      .glassGroup()
      .disabled(tracks.isEmpty)
      .opacity(tracks.isEmpty ? 0.5 : 1)
      if downloadedCount > 0 && !allDownloaded {
        Text(L("{0} de {1} baixadas", downloadedCount, tracks.count))
          .font(Theme.font(12))
          .foregroundStyle(Theme.secondary)
      }
    }
    .padding(.horizontal, 20)
    .padding(.top, 20)
  }

  @ViewBuilder
  private var trackList: some View {
    LazyVStack(alignment: .leading, spacing: 0) {
      if loading {
        TrackSkeletonRows()
      } else if tracks.isEmpty {
        EmptyStateView(icon: "music.note.list", title: L("Faixas indisponíveis"), message: L("Não foi possível carregar as músicas deste lançamento agora. Tente de novo mais tarde."))
      } else {
        ForEach(Array(tracks.uniqueById().enumerated()), id: \.element.id) { idx, tr in
          TrackRow(track: tr, rank: idx + 1, queue: tracks, continuesList: true, showArtwork: false)
          if idx < tracks.count - 1 {
            Divider().overlay(Theme.hairline).padding(.leading, 36)
          }
        }
      }
    }
    .padding(.horizontal, 20)
    .padding(.top, 18)
  }

  @ViewBuilder
  private var footer: some View {
    if let date = DetailFormat.longDate(album.releaseDate) {
      Text(L("Lançado em {0}", date))
        .font(Theme.font(12.5))
        .foregroundStyle(Theme.secondary)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 20)
        .padding(.top, 18)
    }
  }

  private func downloadAll() {
    let pending = tracks.filter { !store.isDownloaded($0.id) }
    guard !pending.isEmpty else { app.showToast(L("Todas as músicas já estão baixadas")); return }
    DownloadManager.shared.downloadBatch(pending)
    app.showToast(L("Baixando {0}", DetailFormat.songCount(pending.count)))
  }

  private func saveToLibrary() {
    let wasSaved = store.isAlbumSaved(album.id)
    store.toggleSaveAlbum(album, tracks: tracks)
    app.showToast(wasSaved ? L("Álbum removido dos salvos") : L("Álbum salvo na biblioteca"))
  }
}

// MARK: - Artista

struct ArtistView: View {
  @ObservedObject private var covers = PersonalCovers.shared
  let name: String
  let deezerId: Int?
  @ObservedObject private var app = AppModel.shared
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var player = AudioPlayer.shared
  @State private var detail: ArtistDetail?
  @State private var loading = true
  @State private var expandTop = false
  @State private var discogFilter: DiscogFilter = .all
  @State private var retryNonce = 0

  enum DiscogFilter: String, CaseIterable, Identifiable {
    case all = "Todos"
    case albums = "Álbuns"
    case singles = "Singles e EPs"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .all: return L("Todos")
      case .albums: return L("Álbuns")
      case .singles: return L("Singles e EPs")
      }
    }
  }

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 28) {
        if let d = detail {
          loadedHeader(d)
          CoverActions(id:"artist:"+MusicStyle.key(name), artist:name)
          actions(d)
          sections(d)
        } else if loading {
          loadingHeader
          skeleton
        } else {
          failed
        }
      }
      .padding(.bottom, 20)
    }
    .ignoresSafeArea(edges: .top)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: detail?.artist.name ?? name, threshold: 260, veilAfter: 80)
    .task(id: "\(name)|\(deezerId.map(String.init) ?? "")|\(retryNonce)") { await load() }
  }

  private func load() async {
    loading = true
    let d = await DiscoveryService.shared.artistDetail(name: name, deezerId: deezerId)
    if Task.isCancelled { return }   // resultado velho não sobrescreve o novo
    if let d { ArtworkStore.shared.register([d.artist] + d.related) }
    detail = d
    loading = false
  }

  // MARK: Cabeçalho

  private func photo(_ url: String) -> some View {
    ZStack {
      if let image = covers.image("artist:"+MusicStyle.key(name)) {
        Image(uiImage:image).resizable().scaledToFill()
      } else if url.isEmpty {
        Theme.prismDiagonal.opacity(0.6)
        Image(systemName: "person.fill")
          .font(.system(size: 80, weight: .semibold))
          .foregroundStyle(.white.opacity(0.8))
          .offset(y: -30)
      } else {
        ArtworkImage(url: url, cornerRadius: 0, maxPixel: 1100, placeholderIcon: "person.fill")
      }
    }
  }

  private func loadedHeader(_ d: ArtistDetail) -> some View {
    ZStack(alignment: .bottomLeading) {
      photo(d.artist.pictureURL)
        .frame(maxWidth: .infinity)
        .frame(height: 380)
        .clipped()
      LinearGradient(colors: [.black.opacity(0.35), .clear], startPoint: .top, endPoint: .center)
      LinearGradient(
        stops: [
          .init(color: .clear, location: 0.45),
          .init(color: Theme.canvas.opacity(0.75), location: 0.82),
          .init(color: Theme.canvas, location: 1),
        ],
        startPoint: .top, endPoint: .bottom
      )
      VStack(alignment: .leading, spacing: 4) {
        HStack(spacing: 8) {
          Text(d.artist.name)
            .font(.system(size: 36, weight: .heavy))
            .foregroundStyle(Theme.text)
            .lineLimit(2)
            .minimumScaleFactor(0.7)
          Image(systemName: "checkmark.seal.fill")
            .font(.system(size: 20))
            .foregroundStyle(Theme.accent)
        }
        if let fans = d.artist.fans, fans > 0 {
          Text(DetailFormat.fans(fans))
            .font(Theme.font(14, .medium))
            .foregroundStyle(Theme.secondary)
        }
      }
      .padding(.horizontal, 20)
      .padding(.bottom, 6)
    }
    .frame(height: 380)
  }

  private var loadingHeader: some View {
    ZStack(alignment: .bottomLeading) {
      Rectangle().fill(Theme.fill).frame(height: 380)
      LinearGradient(
        colors: [.clear, Theme.canvas], startPoint: .center, endPoint: .bottom
      )
      Text(name)
        .font(.system(size: 38, weight: .heavy))
        .foregroundStyle(Theme.text)
        .lineLimit(2)
        .minimumScaleFactor(0.7)
        .padding(.horizontal, 20)
        .padding(.bottom, 6)
    }
    .frame(height: 380)
  }

  private var skeleton: some View {
    VStack(alignment: .leading, spacing: 20) {
      HStack(spacing: 12) {
        SkeletonBlock(height: 50, radius: 25)
        SkeletonBlock(height: 50, radius: 25)
      }
      .padding(.horizontal, 20)
      SkeletonBlock(width: 160, height: 22, radius: 8).padding(.horizontal, 20)
      TrackSkeletonRows(count: 5).padding(.horizontal, 20)
    }
  }

  private var failed: some View {
    VStack(spacing: 18) {
      Spacer().frame(height: 140)
      EmptyStateView(icon: "wifi.exclamationmark", title: L("Não foi possível carregar"), message: L("Não encontramos as informações de {0} agora. Confira sua conexão e tente de novo.", name))
      GlassButton(title: L("Tentar de novo"), systemImage: "arrow.clockwise", height: 48) {
        retryNonce += 1
      }
      .frame(maxWidth: 220)
    }
    .frame(maxWidth: .infinity)
  }

  // MARK: Ações

  private func actions(_ d: ArtistDetail) -> some View {
    let following = store.isFollowing(d.artist.name)
    return HStack(spacing: 10) {
      PrismButton(title: L("Tocar"), systemImage: "play.fill", height: 48) {
        guard let first = d.topTracks.first else { return }
        player.shuffleEnabled = false
        player.play(first, in: d.topTracks, context: d.artist.name)
      }
      GlassButton(title: L("Rádio"), systemImage: "dot.radiowaves.left.and.right", height: 48) {
        guard let first = d.topTracks.first else { app.showToast(L("Sem músicas para iniciar a rádio")); return }
        player.startRadio(from: first)
      }
      Button {
        store.toggleFollow(d.artist.name)
        Haptics.light()
        app.showToast(store.isFollowing(d.artist.name) ? L("Você segue {0}", d.artist.name) : L("Você deixou de seguir {0}", d.artist.name))
      } label: {
        HStack(spacing: 6) {
          Image(systemName: following ? "checkmark" : "plus")
            .font(.system(size: 13, weight: .bold))
            .contentTransition(.symbolEffect(.replace))
          Text(following ? L("Seguindo") : L("Seguir"))
            .font(Theme.font(15, .semibold))
        }
        .foregroundStyle(following ? Theme.text : Theme.accent)
        .padding(.horizontal, 16)
        .frame(height: 48)
        .glassCapsule(tint: following ? nil : Theme.rose.opacity(0.28), interactive: true)
      }
      .buttonStyle(PressableStyle())
      .fixedSize()
    }
    .glassGroup()
    .padding(.horizontal, 20)
    .animation(.snappy, value: following)
  }

  // MARK: Seções

  @ViewBuilder
  private func sections(_ d: ArtistDetail) -> some View {
    if let latest = d.albums.first {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Lançamento mais recente"))
        latestCard(latest)
      }
    }

    if !d.topTracks.isEmpty {
      let limit = expandTop ? 20 : 5
      VStack(alignment: .leading, spacing: 8) {
        SectionHeader(title: L("Mais tocadas"), actionLabel: d.topTracks.count > 5 ? (expandTop ? L("Ver menos") : L("Ver tudo")) : nil, action: d.topTracks.count > 5 ? {
          withAnimation(.snappy) { expandTop.toggle() }
        } : nil)
        VStack(spacing: 0) {
          ForEach(Array(d.topTracks.prefix(limit).uniqueById().enumerated()), id: \.element.id) { idx, tr in
            TrackRow(track: tr, rank: idx + 1, queue: d.topTracks, continuesList: true)
          }
        }
        .padding(.horizontal, 20)
      }
    }

    if !d.albums.isEmpty {
      let filtered = d.albums.filter { alb in
        switch discogFilter {
        case .all: return true
        case .albums: return (alb.kind ?? "Álbum") == "Álbum"
        case .singles: return alb.kind == "Single" || alb.kind == "EP"
        }
      }
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Discografia"), actionLabel: L("Ver tudo")) {
          app.push(.albums(L("Discografia · {0}", d.artist.name), filtered.isEmpty ? d.albums : filtered))
        }
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 8) {
            ForEach(DiscogFilter.allCases) { f in
              PrismChip(title: f.label, active: discogFilter == f) { discogFilter = f }
            }
          }
          .padding(.horizontal, 20)
        }
        .scrollClipDisabled()
        HRow {
          ForEach((filtered.isEmpty ? d.albums : filtered).prefix(20).uniqueById()) { a in AlbumTile(album: a, width: 150, showDate: true) }
        }
      }
    }

    if !d.related.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Artistas parecidos"))
        HRow(spacing: 16) {
          ForEach(d.related.uniqueById()) { a in ArtistBubble(name: a.name, pictureURL: a.pictureURL, deezerId: a.deezerId) }
        }
      }
    }
  }

  private func latestCard(_ a: AlbumShowcase) -> some View {
    HStack(spacing: 14) {
      ArtworkImage(url: a.artworkURL, cornerRadius: 12, maxPixel: 400)
        .frame(width: 96, height: 96)
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.hairline, lineWidth: 0.5))
        .lumeShadow(8, y: 5, opacity: 0.5)
      VStack(alignment: .leading, spacing: 3) {
        let when = Theme.shortDate(a.releaseDate)
        Text(when.isEmpty ? L(a.kind ?? "Álbum") : "\(L(a.kind ?? "Álbum")) · \(when)")
          .font(Theme.font(12.5, .medium))
          .foregroundStyle(Theme.secondary)
          .lineLimit(1)
        Text(a.title)
          .font(Theme.font(17, .bold))
          .foregroundStyle(Theme.text)
          .lineLimit(2)
        Spacer(minLength: 4)
        Button {
          Haptics.medium()
          Task {
            let list = await DiscoveryService.shared.albumTracks(a)
            if let first = list.first {
              player.shuffleEnabled = false
              player.play(first, in: list, context: a.title)
            } else {
              app.showToast(L("Não foi possível carregar as faixas"))
            }
          }
        } label: {
          HStack(spacing: 5) {
            Image(systemName: "play.fill").font(.system(size: 11, weight: .bold))
            Text(L("Ouvir")).font(Theme.font(14, .semibold))
          }
          .foregroundStyle(Theme.onPrism)
          .padding(.horizontal, 18)
          .frame(height: 44)
          .background(Capsule().fill(Theme.prismDiagonal))
          .overlay(Capsule().stroke(.white.opacity(0.5), lineWidth: 0.8))
        }
        .buttonStyle(PressableStyle(scale: 0.94))
      }
      Spacer(minLength: 0)
    }
    .padding(14)
    .frame(maxWidth: .infinity, alignment: .leading)
    .glass(24)
    .contentShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
    .onTapGesture {
      Haptics.light()
      app.push(.album(a))
    }
    .padding(.horizontal, 20)
  }
}

// MARK: - Playlist

struct PlaylistView: View {
  let playlistId: String
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var app = AppModel.shared
  @Environment(\.dismiss) private var dismiss
  @State private var sharePlaylist:MusicPlaylist?
  @State private var showRename = false
  @State private var renameText = ""
  @State private var confirmDelete = false
  @State private var editing = false

  private var playlist: MusicPlaylist? { store.playlists.first { $0.id == playlistId } }

  var body: some View {
    Group {
      if let pl = playlist {
        content(pl)
      } else {
        EmptyStateView(icon: "music.note.list", title: L("Playlist não encontrada"), message: L("Esta playlist não existe mais."))
      }
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity)
    .background(background)
    .lumeDetailChrome(title: L(playlist?.name ?? ""), threshold: 250) {
      if playlist != nil {
        Menu {
          Button { sharePlaylist=playlist } label: { Label(L("Compartilhar playlist"),systemImage:"square.and.arrow.up") }
          Button {
            renameText = playlist?.name ?? ""
            showRename = true
          } label: { Label(L("Renomear"), systemImage: "pencil") }
          Button {
            withAnimation(.snappy) { editing.toggle() }
          } label: { Label(editing ? L("Concluir edição") : L("Editar ordem e faixas"), systemImage: editing ? "checkmark" : "arrow.up.arrow.down") }
          Divider()
          Button(role: .destructive) { confirmDelete = true } label: { Label(L("Excluir playlist"), systemImage: "trash") }
        } label: {
          Image(systemName: "ellipsis")
            .font(.system(size: 17, weight: .semibold))
            .foregroundStyle(Theme.text)
            .frame(width: 44, height: 44)
            .glassCircle(interactive: true)
            .contentShape(Circle())
        }
        .accessibilityLabel(L("Mais opções da playlist"))
      }
    }
    .sheet(item:$sharePlaylist) { SharePlaylistSheet(playlist:$0) }
    .alert(L("Renomear playlist"), isPresented: $showRename) {
      TextField(L("Nome da playlist"), text: $renameText)
      Button(L("Salvar")) {
        let new = renameText.trimmingCharacters(in: .whitespacesAndNewlines)
        store.renamePlaylist(playlistId,to:new)
      }
      Button(L("Cancelar"), role: .cancel) {}
    }
    .confirmationDialog(L("Excluir esta playlist?"), isPresented: $confirmDelete, titleVisibility: .visible) {
      Button(L("Excluir playlist"), role: .destructive) {
        store.deletePlaylist(playlistId)
        Haptics.success()
        dismiss()
      }
      Button(L("Cancelar"), role: .cancel) {}
    } message: {
      Text(L("As músicas continuam disponíveis no app. Só a playlist será removida."))
    }
  }

  private var background: some View {
    ZStack(alignment: .top) {
      Theme.canvas
      // 120 Hz: gradiente multi-stop suave sem `.blur(radius: 20)` ao vivo.
      LinearGradient(
        stops: [
          .init(color: Theme.lavender.opacity(0.16), location: 0.0),
          .init(color: Theme.rose.opacity(0.07), location: 0.42),
          .init(color: Theme.rose.opacity(0.02), location: 0.76),
          .init(color: .clear, location: 1.0),
        ],
        startPoint: .top, endPoint: .bottom
      )
      .frame(height: 420)
    }
    .ignoresSafeArea()
  }

  private func content(_ pl: MusicPlaylist) -> some View {
    let tracks = store.tracks(in: pl)
    return LumeScroll {
      VStack(spacing: 0) {
        VStack(spacing: 6) {
          PlaylistCover(playlist: pl, cornerRadius: 18)
            .frame(width: 220, height: 220)
            .shadow(color: .black.opacity(0.28), radius: 22, y: 12)
            .padding(.top, 8)
            .padding(.bottom, 14)
          CoverActions(id:"playlist:"+pl.id)
          Text(L(pl.name))
            .font(Theme.font(24, .bold))
            .foregroundStyle(Theme.text)
            .multilineTextAlignment(.center)
            .lineLimit(3)
            .padding(.horizontal, 28)
          Text(subtitle(pl, tracks))
            .font(Theme.font(13.5))
            .foregroundStyle(Theme.secondary)
        }
        .frame(maxWidth: .infinity)

        VStack(spacing: 16) {
          PlayShuffleBar(tracks: tracks, context: pl.name)
          GlassIconButton(systemName: "arrow.down.circle", size: 46) {
            let pending = tracks.filter { !store.isDownloaded($0.id) }
            if pending.isEmpty {
              app.showToast(L("Todas as músicas já estão baixadas"))
            } else {
              DownloadManager.shared.downloadBatch(pending)
              app.showToast(L("Baixando {0} músicas da playlist", pending.count))
            }
          }
          .accessibilityLabel(L("Baixar todas"))
          .disabled(tracks.isEmpty)
          .opacity(tracks.isEmpty ? 0.5 : 1)
        }
        .padding(.horizontal, 20)
        .padding(.top, 20)

        if tracks.isEmpty {
          EmptyStateView(icon: "music.note", title: L("Playlist vazia"), message: L("Adicione músicas pelo menu de três pontos de qualquer faixa."))
            .padding(.top, 20)
        } else {
          LazyVStack(spacing: 0) {
            ForEach(Array(tracks.uniqueById().enumerated()), id: \.element.id) { idx, tr in
              HStack(spacing: 4) {
                if editing {
                  Button {
                    Haptics.light()
                    withAnimation(.snappy) { store.removeTrack(tr.id, fromPlaylist: pl.id) }
                  } label: {
                    Image(systemName: "minus.circle.fill")
                      .font(.system(size: 22))
                      .foregroundStyle(Theme.danger)
                      .frame(width: 44, height: 44)
                      .contentShape(Rectangle())
                  }
                  .accessibilityLabel(L("Remover da playlist"))
                  .transition(.move(edge: .leading).combined(with: .opacity))

                  VStack(spacing: 2) {
                    Button {
                      guard idx > 0 else { return }
                      Haptics.light()
                      withAnimation(.snappy) { store.reorderPlaylist(pl.id, from: IndexSet(integer: idx), to: idx - 1) }
                    } label: {
                      Image(systemName: "chevron.up")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(idx > 0 ? Theme.text : Theme.tertiary)
                        .frame(width: 44, height: 26)
                        .contentShape(Rectangle())
                    }
                    .accessibilityLabel(L("Subir na playlist"))
                    .disabled(idx == 0)
                    Button {
                      guard idx + 1 < tracks.count else { return }
                      Haptics.light()
                      withAnimation(.snappy) { store.reorderPlaylist(pl.id, from: IndexSet(integer: idx), to: idx + 2) }
                    } label: {
                      Image(systemName: "chevron.down")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(idx + 1 < tracks.count ? Theme.text : Theme.tertiary)
                        .frame(width: 44, height: 26)
                        .contentShape(Rectangle())
                    }
                    .accessibilityLabel(L("Descer na playlist"))
                    .disabled(idx + 1 >= tracks.count)
                  }
                }
                TrackRow(track: tr, queue: tracks, continuesList: true)
              }
              if idx < tracks.count - 1 {
                Divider().overlay(Theme.hairline).padding(.leading, editing ? 112 : 62)
              }
            }
          }
          .padding(.horizontal, 20)
          .padding(.top, 14)
        }

        PlaylistRecommendationsSection(playlistId: pl.id, playlistName: pl.name, tracks: tracks)
          .padding(.top, 26)
      }
      .padding(.bottom, 20)
    }
    .lumeTabScroll()
  }

  private func subtitle(_ pl: MusicPlaylist, _ tracks: [Track]) -> String {
    var parts = [DetailFormat.songCount(pl.trackIds.count)]
    if let d = DetailFormat.duration(tracks) { parts.append(d) }
    return parts.joined(separator: " · ")
  }
}

/// Bloco "Recomendações — Com base no que está nesta playlist" (estilo Spotify) com botão Adicionar em 1 toque.
private struct PlaylistRecommendationsSection: View {
  let playlistId: String
  let playlistName: String
  let tracks: [Track]

  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var activeState = ActiveTrackState.shared
  @ObservedObject private var app = AppModel.shared

  @State private var pool: [Track] = []
  @State private var visible: [Track] = []
  @State private var dismissedKeys: Set<String> = []
  @State private var loading = false
  @State private var seedOffset = 0
  @State private var refreshNonce = 0

  private let pageSize = 8

  private var loadTrigger: String {
    "\(playlistId)|\(tracks.isEmpty ? "empty:\(playlistName)" : "tracks")|\(refreshNonce)"
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 14) {
      Divider()
        .overlay(Theme.hairline)
        .padding(.horizontal, 20)

      HStack(alignment: .center, spacing: 12) {
        VStack(alignment: .leading, spacing: 2) {
          Text(L("Recomendações"))
            .font(Theme.font(20, .bold))
            .foregroundStyle(Theme.text)
          Text(tracks.isEmpty ? L("Com base no título da playlist") : L("Com base no que está nesta playlist"))
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
        }
        Spacer(minLength: 8)
        Button {
          Haptics.light()
          for t in visible {
            let k = SuggestionsService.normTrackKey(t)
            if !k.isEmpty { dismissedKeys.insert(k) }
          }
          seedOffset += 1
          refreshNonce += 1
        } label: {
          HStack(spacing: 5) {
            if loading {
              ProgressView().controlSize(.mini)
            } else {
              Image(systemName: "arrow.clockwise")
                .font(.system(size: 12, weight: .semibold))
            }
            Text(L("Atualizar"))
              .font(Theme.font(12.5, .semibold))
          }
          .foregroundStyle(Theme.text)
          .padding(.horizontal, 12)
          .padding(.vertical, 7)
          .background(Capsule().fill(Theme.fill))
          .overlay(Capsule().strokeBorder(Theme.hairline, lineWidth: 1))
          .frame(minHeight: 36)
          .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(loading)
      }
      .padding(.horizontal, 20)

      if loading && visible.isEmpty {
        HStack(spacing: 10) {
          ProgressView().controlSize(.small)
          Text(L("Buscando recomendações…"))
            .font(Theme.font(13.5))
            .foregroundStyle(Theme.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .center)
        .padding(.vertical, 22)
      } else if !visible.isEmpty {
        VStack(spacing: 0) {
          ForEach(Array(visible.enumerated()), id: \.element.id) { idx, tr in
            recRow(tr)
            if idx < visible.count - 1 {
              Divider().overlay(Theme.hairline).padding(.leading, 80)
            }
          }
        }
        .padding(.horizontal, 20)
      }
    }
    .task(id: loadTrigger) {
      await fetchBatch(replaceVisible: true)
    }
  }

  private func recRow(_ tr: Track) -> some View {
    let active = activeState.trackId == tr.id
    let albumClean = tr.album.trimmingCharacters(in: .whitespacesAndNewlines)
    let subtitleText: String = {
      if !albumClean.isEmpty && albumClean.caseInsensitiveCompare(tr.title) != .orderedSame {
        return "\(tr.artist) · \(albumClean)"
      }
      return tr.artist
    }()
    return HStack(spacing: 12) {
      Button {
        Haptics.light()
        AudioPlayer.shared.play(tr, in: visible, context: L("Recomendações"))
      } label: {
        HStack(spacing: 12) {
          TrackArtwork(track: tr, cornerRadius: 8, maxPixel: 200)
            .frame(width: 48, height: 48)
            .overlay {
              if active {
                RoundedRectangle(cornerRadius: 8, style: .continuous).fill(.black.opacity(0.35))
                Image(systemName: "waveform")
                  .font(.system(size: 15, weight: .bold))
                  .foregroundStyle(.white)
                  .symbolEffect(.variableColor.iterative, isActive: activeState.isPlaying)
              }
            }
          VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 5) {
              Text(tr.title)
                .font(Theme.font(15.5, .medium))
                .foregroundStyle(active ? Theme.accent : Theme.text)
                .lineLimit(1)
              if tr.isExplicit {
                Image(systemName: "e.square.fill")
                  .font(.system(size: 11))
                  .foregroundStyle(Theme.tertiary)
              }
            }
            Text(subtitleText)
              .font(Theme.font(13))
              .foregroundStyle(Theme.secondary)
              .lineLimit(1)
          }
          .frame(maxWidth: .infinity, alignment: .leading)
        }
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)

      Button {
        addTrack(tr)
      } label: {
        Text(L("Adicionar"))
          .font(Theme.font(13, .semibold))
          .foregroundStyle(Theme.text)
          .padding(.horizontal, 14)
          .padding(.vertical, 8)
          .background(Capsule().fill(Theme.fill))
          .overlay(Capsule().strokeBorder(Theme.hairline, lineWidth: 1))
          .frame(minHeight: 40)
          .contentShape(Capsule())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(L("Adicionar {0} à playlist", tr.title))
    }
    .padding(.vertical, 7).trackSwipe(tr)
  }

  private func addTrack(_ tr: Track) {
    Haptics.light()
    store.addTrack(tr, toPlaylist: playlistId)
    let key = SuggestionsService.normTrackKey(tr)
    if !key.isEmpty { dismissedKeys.insert(key) }
    app.showToast(L("Adicionada à playlist"))

    withAnimation(.snappy(duration: 0.24)) {
      visible.removeAll { $0.id == tr.id }
      if let next = pool.first(where: { cand in
        !visible.contains(where: { $0.id == cand.id }) && !tracks.contains(where: { $0.id == cand.id }) && cand.id != tr.id
      }) {
        pool.removeAll { $0.id == next.id }
        visible.append(next)
      }
    }
    if pool.count < 3 && !loading {
      Task {
        seedOffset += 1
        await fetchBatch(replaceVisible: false)
      }
    }
  }

  private func fetchBatch(replaceVisible: Bool) async {
    loading = true
    defer { loading = false }
    let fallback = Array((store.favoriteTracks + store.recentTracks).prefix(10))
    var items = await SuggestionsService.shared.playlistRecommendations(
      tracks: tracks,
      playlistName: playlistName,
      fallbackSeeds: fallback,
      excluding: dismissedKeys,
      seedOffset: seedOffset
    )
    if items.count < 4 && !dismissedKeys.isEmpty {
      await MainActor.run { dismissedKeys = [] }
      items = await SuggestionsService.shared.playlistRecommendations(
        tracks: tracks,
        playlistName: playlistName,
        fallbackSeeds: fallback,
        excluding: [],
        seedOffset: seedOffset
      )
    }
    guard !Task.isCancelled else { return }
    let existingIds = Set(tracks.map(\.id))
    let filtered = items.filter { !existingIds.contains($0.id) }
    await MainActor.run {
      if replaceVisible || visible.isEmpty {
        withAnimation(.easeOut(duration: 0.2)) {
          visible = Array(filtered.prefix(pageSize))
          pool = Array(filtered.dropFirst(pageSize))
        }
      } else {
        let visIds = Set(visible.map(\.id))
        let extra = filtered.filter { !visIds.contains($0.id) }
        let need = max(0, pageSize - visible.count)
        if need > 0 {
          visible.append(contentsOf: extra.prefix(need))
          pool = Array(extra.dropFirst(need))
        } else {
          pool = extra
        }
      }
    }
  }
}

// MARK: - Lista de músicas

struct TrackListView: View {
  let title: String
  let tracks: [Track]
  var showRank: Bool = true

  var body: some View {
    LumeScroll {
      LumeLargeTitle(title)
      if tracks.isEmpty {
        EmptyStateView(icon: "music.note.list", title: L("Nada por aqui ainda"), message: L("Quando houver músicas nesta lista, elas aparecem aqui."))
          .padding(.top, 60)
      } else {
        LazyVStack(alignment: .leading, spacing: 18) {
          VStack(alignment: .leading, spacing: 14) {
            Text(DetailFormat.songCount(tracks.count))
              .font(Theme.font(14))
              .foregroundStyle(Theme.secondary)
            PlayShuffleBar(tracks: tracks, context: title)
          }
          .padding(.horizontal, 20)
          LazyVStack(spacing: 0) {
            ForEach(Array(tracks.uniqueById().enumerated()), id: \.element.id) { idx, tr in
              TrackRow(track: tr, rank: showRank ? idx + 1 : nil, queue: tracks)
            }
          }
          .padding(.horizontal, 20)
        }
        .padding(.top, 6)
        .padding(.bottom, 20)
      }
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: title)
  }
}

// MARK: - Grade de álbuns

struct AlbumGridView: View {
  let title: String
  let albums: [AlbumShowcase]

  var body: some View {
    LumeScroll {
      LumeLargeTitle(title)
      if albums.isEmpty {
        EmptyStateView(icon: "square.stack", title: L("Nenhum lançamento"), message: L("Não encontramos álbuns para mostrar agora."))
          .padding(.top, 60)
      } else {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], spacing: 20) {
          ForEach(albums.uniqueById()) { a in
            GeometryReader { g in
              AlbumTile(album: a, width: g.size.width, showDate: true)
            }
            .aspectRatio(0.78, contentMode: .fit)
          }
        }
        .padding(.horizontal, 20)
        .padding(.top, 6)
        .padding(.bottom, 20)
      }
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: title)
  }
}

// MARK: - Grade de artistas

struct ArtistGridView: View {
  let title: String
  let artists: [ArtistInfo]

  var body: some View {
    LumeScroll {
      LumeLargeTitle(title)
      if artists.isEmpty {
        EmptyStateView(icon: "music.mic", title: L("Nenhum artista ainda"), message: L("Ouça algumas músicas ou siga artistas para vê-los aqui."))
          .padding(.top, 60)
      } else {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 22) {
          ForEach(artists.uniqueById()) { a in
            ArtistBubble(name: a.name, pictureURL: a.pictureURL, deezerId: a.deezerId, size: 96)
          }
        }
        .padding(.horizontal, 16)
        .padding(.top, 6)
        .padding(.bottom, 20)
      }
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: title)
    .onAppear { ArtworkStore.shared.register(artists) }
  }
}

// MARK: - Estilo (mood)

struct MoodView: View {
  let mood: MoodCategory
  @State private var tracks: [Track] = []
  @State private var loading = true

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 20) {
        header
        if loading {
          TrackSkeletonRows(count: 8).padding(.horizontal, 20)
        } else if tracks.isEmpty {
          EmptyStateView(icon: "wifi.exclamationmark", title: L("Sem resultados"), message: L("Não foi possível carregar este estilo agora. Tente de novo em instantes."))
        } else {
          PrismButton(title: L("Tocar mix"), systemImage: "play.fill") {
            guard let first = tracks.first else { return }
            AudioPlayer.shared.shuffleEnabled = false
            AudioPlayer.shared.play(first, in: tracks, context: L(mood.title))
          }
          .padding(.horizontal, 20)
          LazyVStack(spacing: 0) {
            ForEach(Array(tracks.uniqueById().enumerated()), id: \.element.id) { idx, tr in
              TrackRow(track: tr, rank: idx + 1, queue: tracks)
            }
          }
          .padding(.horizontal, 20)
        }
      }
      .padding(.bottom, 20)
    }
    .ignoresSafeArea(edges: .top)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L(mood.title), threshold: 150, veilAfter: 90)
    .task {
      let found = await MusicEngine.shared.searchSongs(query: mood.regionalQuery, limit: 30)
      tracks = found
      loading = false
    }
  }

  private var header: some View {
    ZStack(alignment: .bottomLeading) {
      LinearGradient(colors: [Theme.hex(mood.hexA), Theme.hex(mood.hexB)], startPoint: .topLeading, endPoint: .bottomTrailing)
      LinearGradient(colors: [.black.opacity(0.22), .clear], startPoint: .top, endPoint: .center)
      Image(systemName: mood.icon)
        .font(.system(size: 130, weight: .bold))
        .foregroundStyle(.white.opacity(0.25))
        .rotationEffect(.degrees(15))
        .offset(x: 36, y: -6)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
      Text(L(mood.title))
        .font(Theme.font(34, .bold))
        .foregroundStyle(.white)
        .lineLimit(2)
        .shadow(color: .black.opacity(0.2), radius: 6, y: 2)
        .padding(.horizontal, 20)
        .padding(.bottom, 20)
    }
    .frame(height: 262)
    .clipped()
  }
}

// MARK: - Novidades dos seus artistas (sino)

struct ReleasesView: View {
  @ObservedObject private var app = AppModel.shared
  @State private var refreshing = false

  var body: some View {
    LumeScroll {
      LazyVStack(alignment: .leading, spacing: 24) {
        LumeLargeTitle(L("Novidades dos seus artistas"))
        if app.artistReleases.isEmpty {
          EmptyStateView(
            icon: "bell.slash",
            title: L("Sem novidades por enquanto"),
            message: L("Quando os artistas que você segue e mais ouve lançarem algo novo, aparece aqui.")
          )
        } else {
          VStack(spacing: 10) {
            ForEach(app.artistReleases.uniqueById()) { a in ReleaseRow(album: a) }
          }
          .padding(.horizontal, 20)
        }

        Text(L("Mostramos o que saiu nos últimos 45 dias dos artistas que você segue e mais ouve. Para seguir, abra a página do artista."))
          .font(Theme.font(12.5))
          .foregroundStyle(Theme.secondary)
          .padding(.horizontal, 24)

        if let week = app.feed?.newReleases, !week.isEmpty {
          VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: L("Lançamentos da semana"))
            VStack(spacing: 10) {
              ForEach(week.prefix(20).uniqueById()) { a in ReleaseRow(album: a) }
            }
            .padding(.horizontal, 20)
          }
        }
      }
      .padding(.top, 2)
      .padding(.bottom, 20)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L("Novidades dos seus artistas")) {
      Button {
        Haptics.light()
        Task {
          refreshing = true
          await app.refreshArtistReleases()
          refreshing = false
        }
      } label: {
        Group {
          if refreshing {
            ProgressView().controlSize(.small)
          } else {
            Image(systemName: "arrow.clockwise").font(.system(size: 16, weight: .semibold))
          }
        }
        .foregroundStyle(Theme.text)
        .frame(width: 44, height: 44)
        .glassCircle(interactive: true)
        .contentShape(Circle())
      }
      .disabled(refreshing)
      .accessibilityLabel(L("Atualizar"))
    }
    .onAppear { app.markReleasesSeen() }
  }
}

private struct ReleaseRow: View {
  let album: AlbumShowcase

  var body: some View {
    Button {
      Haptics.light()
      AppModel.shared.push(.album(album))
    } label: {
      HStack(spacing: 14) {
        ArtworkImage(url: album.artworkURL, cornerRadius: 12, maxPixel: 240)
          .frame(width: 64, height: 64)
          .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.hairline, lineWidth: 0.5))
        VStack(alignment: .leading, spacing: 2) {
          Text(album.title)
            .font(Theme.font(16, .semibold))
            .foregroundStyle(Theme.text)
            .lineLimit(1)
          Text(album.artist)
            .font(Theme.font(14))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
          Text(meta)
            .font(Theme.font(12.5))
            .foregroundStyle(Theme.tertiary)
            .lineLimit(1)
        }
        Spacer(minLength: 6)
        Image(systemName: "chevron.forward")
          .font(.system(size: 12, weight: .semibold))
          .foregroundStyle(Theme.tertiary)
      }
      .padding(12)
      .frame(maxWidth: .infinity, alignment: .leading)
      .glass(20, interactive: true)
      .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    }
    .buttonStyle(PressableStyle(scale: 0.985))
  }

  private var meta: String {
    let kind = L(album.kind ?? "Álbum")
    let when = Theme.shortDate(album.releaseDate)
    return when.isEmpty ? kind : "\(kind) · \(when)"
  }
}
