import Combine
import SwiftUI

// MARK: - Artwork & artist photo store (upgrades YouTube thumbnails to real album covers)

// MARK: - Lume HyperCore: Observação atômica de faixa ativa e capas (zero broadcast storm)

/// Publica APENAS `trackId` e `isPlaying` — impede que 100+ `TrackRow`s em todas as 4 abas
/// re-renderizem quando letra, paleta, timer de dormir ou bitrate mudam no `AudioPlayer`.
@MainActor
final class ActiveTrackState: ObservableObject {
  static let shared = ActiveTrackState()
  @Published private(set) var trackId: String? = nil
  @Published private(set) var isPlaying: Bool = false

  func sync(trackId: String?, isPlaying: Bool) {
    if self.trackId != trackId { self.trackId = trackId }
    if self.isPlaying != isPlaying { self.isPlaying = isPlaying }
  }
}

extension Notification.Name {
  static let lumeArtworkUpgraded = Notification.Name("lume.hypercore.artworkUpgraded")
  static let lumeArtistPhotoLoaded = Notification.Name("lume.hypercore.artistPhotoLoaded")
}

@MainActor
final class ArtworkStore: ObservableObject {
  static let shared = ArtworkStore()

  let artworkUpdates = PassthroughSubject<(id: String, url: String), Never>()
  let artistPhotoUpdates = PassthroughSubject<(key: String, url: String), Never>()

  private(set) var upgraded: [String: String] = [:]      // track id -> hi-res album cover
  private(set) var artistPhotos: [String: String] = [:]  // lowercased artist -> photo
  private var pending: Set<String> = []
  private var pendingArtists: Set<String> = []
  private var missingArtists: Set<String> = []

  func url(for t: Track) -> String {
    OfflineReserve.shared.cover(for: t)?.local.absoluteString ?? remoteURL(for: t)
  }

  func remoteURL(for t: Track) -> String {
    if let u = upgraded[t.id] { return u }
    if let stored = LibraryStore.shared.tracksById[t.id]?.artworkURL, !ArtworkResolver.needsUpgrade(stored) { return stored }
    return t.artworkURL
  }

  func ensure(_ t: Track) async {
    guard t.sourceService != "Radio" else { return }
    guard upgraded[t.id] == nil, ArtworkResolver.needsUpgrade(url(for: t)), !pending.contains(t.id) else { return }
    pending.insert(t.id)
    defer { pending.remove(t.id) }
    if let cover = await ArtworkResolver.shared.albumCover(title: t.title, artist: LibraryStore.mainArtist(t.artist), album: t.album) {
      upgraded[t.id] = cover
      LibraryStore.shared.updateArtwork(cover, for: t.id)
      artworkUpdates.send((id: t.id, url: url(for: t)))
    }
  }

  func photo(for artist: String) -> String? {
    artistPhotos[LibraryStore.mainArtist(artist).lowercased()]
  }

  func register(_ artists: [ArtistInfo]) {
    for a in artists where !a.pictureURL.isEmpty {
      let key = a.name.lowercased()
      if artistPhotos[key] != a.pictureURL {
        artistPhotos[key] = a.pictureURL
        artistPhotoUpdates.send((key: key, url: a.pictureURL))
      }
    }
  }

  func ensurePhoto(_ artist: String) async {
    let name = LibraryStore.mainArtist(artist)
    let key = name.lowercased()
    guard !key.isEmpty, artistPhotos[key] == nil, !pendingArtists.contains(key), !missingArtists.contains(key) else { return }
    pendingArtists.insert(key)
    defer { pendingArtists.remove(key) }
    if let url = await ArtworkResolver.shared.artistPicture(name: name) {
      artistPhotos[key] = url
      artistPhotoUpdates.send((key: key, url: url))
    } else {
      missingArtists.insert(key)
    }
  }
}

/// Track artwork that upgrades itself to the real album cover when the source only has a video thumbnail.
/// HyperCore: escuta apenas notificações direcionadas ao seu próprio `track.id` (zero re-render em cascata).
struct TrackArtwork: View {
  let track: Track
  var cornerRadius: CGFloat = 10
  var maxPixel: CGFloat = 500
  @State private var resolvedURL: String

  init(track: Track, cornerRadius: CGFloat = 10, maxPixel: CGFloat = 500) {
    self.track = track
    self.cornerRadius = cornerRadius
    self.maxPixel = maxPixel
    _resolvedURL = State(initialValue: ArtworkStore.shared.url(for: track))
  }

  var body: some View {
    ArtworkImage(url: resolvedURL, cornerRadius: cornerRadius, maxPixel: maxPixel)
      .task(id: track.id) {
        let current = ArtworkStore.shared.url(for: track)
        if resolvedURL != current { resolvedURL = current }
        await ArtworkStore.shared.ensure(track)
        let after = ArtworkStore.shared.url(for: track)
        if resolvedURL != after { resolvedURL = after }
      }
      .onReceive(ArtworkStore.shared.artworkUpdates) { ev in
        if ev.id == track.id, resolvedURL != ev.url { resolvedURL = ev.url }
      }
  }
}

struct ArtistAvatar: View {
  @ObservedObject private var covers = PersonalCovers.shared
  let name: String
  var size: CGFloat = 32
  @State private var photoURL: String?

  private var artistKey: String { LibraryStore.mainArtist(name).lowercased() }

  init(name: String, size: CGFloat = 32) {
    self.name = name
    self.size = size
    _photoURL = State(initialValue: ArtworkStore.shared.photo(for: name))
  }

  var body: some View {
    ZStack {
      if let image = covers.image("artist:"+MusicStyle.key(name)) {
        Image(uiImage:image).resizable().scaledToFill()
      } else if let url = photoURL {
        ArtworkImage(url: url, cornerRadius: size / 2, maxPixel: max(120, size * 3), placeholderIcon: "person.fill")
      } else {
        Circle().fill(Theme.prismDiagonal.opacity(0.85))
        Text(String(LibraryStore.mainArtist(name).prefix(1)).uppercased())
          .font(.system(size: size * 0.42, weight: .bold, design: .rounded))
          .foregroundStyle(Theme.onPrism)
      }
    }
    .frame(width: size, height: size)
    .clipShape(Circle())
    .task(id: name) {
      let cur = ArtworkStore.shared.photo(for: name)
      if photoURL != cur { photoURL = cur }
      await ArtworkStore.shared.ensurePhoto(name)
      let after = ArtworkStore.shared.photo(for: name)
      if photoURL != after { photoURL = after }
    }
    .onReceive(ArtworkStore.shared.artistPhotoUpdates) { ev in
      if ev.key == artistKey, photoURL != ev.url { photoURL = ev.url }
    }
  }
}

// MARK: - Track context menu

struct TrackMenuItems: View {
  let track: Track
  var queue: [Track]? = nil
  var continuesList: Bool = false
  private var store: LibraryStore { LibraryStore.shared }
  private var downloads: DownloadManager { DownloadManager.shared }
  private var player: AudioPlayer { AudioPlayer.shared }
  private var app: AppModel { AppModel.shared }

  var body: some View {
    Button { player.playFromList(track, queue: queue, continuesList: continuesList) } label: { Label(L("Tocar agora"), systemImage: "play.fill") }
    Button { player.playNextInQueue(track) } label: { Label(L("Tocar a seguir"), systemImage: "text.line.first.and.arrowtriangle.forward") }
    Button { player.addToQueue(track); app.showToast(L("Adicionada à fila")) } label: { Label(L("Adicionar à fila"), systemImage: "text.line.last.and.arrowtriangle.forward") }
    Button { player.startRadio(from: track) } label: { Label(L("Iniciar rádio"), systemImage: "dot.radiowaves.left.and.right") }
    Divider()
    Button { store.toggleFavorite(track) } label: {
      Label(store.isFavorite(track.id) ? L("Remover das curtidas") : L("Curtir"), systemImage: store.isFavorite(track.id) ? "heart.slash" : "heart")
    }
    Button { app.playlistPickerTrack = track } label: { Label(L("Adicionar a uma playlist"), systemImage: "text.badge.plus") }
    if let dlId = store.resolvedDownloadedId(for: track) {
      Button(role: .destructive) { store.removeDownload(dlId) } label: { Label(L("Remover download"), systemImage: "trash") }
    } else if downloads.isDownloading(track.id) {
      Button { downloads.cancel(track.id) } label: { Label(L("Cancelar download"), systemImage: "xmark.circle") }
    } else {
      Button { downloads.download(track) } label: { Label(L("Baixar"), systemImage: "arrow.down.circle") }
    }
    Divider()
    Button { app.openArtist(track.artist) } label: { Label(L("Ver artista"), systemImage: "music.mic") }
  }
}

// MARK: - Track row (Apple Music style)

struct TrackRow: View {
  let track: Track
  var rank: Int? = nil
  var queue: [Track]? = nil
  /// true só em telas coerentes (álbum, artista, playlist, gênero, mix): a fila segue a lista. Padrão: música avulsa + rádio.
  var continuesList: Bool = false
  var showArtwork: Bool = true
  var onPlay: (() -> Void)? = nil

  @ObservedObject private var activeState = ActiveTrackState.shared

  var body: some View {
    let active = activeState.trackId == track.id
    let downloaded = LibraryStore.shared.isDownloaded(track)
    HStack(spacing: 12) {
      if let rank {
        Text("\(rank)")
          .font(Theme.font(14.5, .bold))
          .foregroundStyle(rankColor(rank))
          .monospacedDigit()
          .frame(width: 26)
      }
      if showArtwork {
        TrackArtwork(track: track, cornerRadius: 8, maxPixel: 200)
          .frame(width: 50, height: 50)
          .overlay {
            if active {
              RoundedRectangle(cornerRadius: 8, style: .continuous).fill(.black.opacity(0.35))
              Image(systemName: "waveform")
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(.white)
                .symbolEffect(.variableColor.iterative, isActive: activeState.isPlaying)
            }
          }
      }
      VStack(alignment: .leading, spacing: 2) {
        HStack(spacing: 5) {
          Text(track.title)
            .font(Theme.font(16, .regular))
            .foregroundStyle(active ? Theme.accent : Theme.text)
            .lineLimit(1)
          if track.isExplicit {
            Image(systemName: "e.square.fill").font(.system(size: 11)).foregroundStyle(Theme.tertiary)
          }
        }
        HStack(spacing: 5) {
          if downloaded {
            Image(systemName: "arrow.down.circle.fill").font(.system(size: 11)).foregroundStyle(Theme.secondary)
          }
          Text(track.artist)
            .font(Theme.font(13.5))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }
      }
      Spacer(minLength: 6)
      TrackDownloadIndicator(trackId: track.id)
      Menu {
        TrackMenuItems(track: track, queue: queue, continuesList: continuesList)
      } label: {
        Image(systemName: "ellipsis")
          .font(.system(size: 16, weight: .semibold))
          .foregroundStyle(Theme.secondary)
          .frame(width: 44, height: 44)
          .contentShape(Rectangle())
      }
      .accessibilityLabel(L("Mais opções"))
    }
    .padding(.vertical, 5)
    .contentShape(Rectangle())
    .onTapGesture {
      Haptics.light()
      if let onPlay { onPlay() } else { AudioPlayer.shared.playFromList(track, queue: queue, continuesList: continuesList) }
    }
    .contextMenu { TrackMenuItems(track: track, queue: queue, continuesList: continuesList) }
    .trackSwipe(track)
  }

  private func rankColor(_ rank: Int) -> Color { ChartRank.color(rank) }
}

/// Isola a assinatura do DownloadManager para não re-renderizar todas as linhas de música a cada tick.
private struct TrackDownloadIndicator: View {
  let trackId: String
  @ObservedObject private var downloads = DownloadManager.shared

  var body: some View {
    if let p = downloads.progressById[trackId] {
      Circle()
        .trim(from: 0, to: CGFloat(p))
        .stroke(Theme.accent, style: StrokeStyle(lineWidth: 2.2, lineCap: .round))
        .rotationEffect(.degrees(-90))
        .frame(width: 18, height: 18)
    }
  }
}

// MARK: - Tiles

struct AlbumTile: View {
  let album: AlbumShowcase
  var width: CGFloat = 150
  var showDate: Bool = false

  var body: some View {
    Button {
      Haptics.light()
      AppModel.shared.push(.album(album))
    } label: {
      VStack(alignment: .leading, spacing: 6) {
        ArtworkImage(url: album.artworkURL, cornerRadius: 12, maxPixel: 420)
          .frame(width: width, height: width)
          .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.hairline, lineWidth: 0.5))
          .lumeCardShadow(cornerRadius: 12, radius: 10, y: 6, opacity: 0.5)
        VStack(alignment: .leading, spacing: 1) {
          Text(album.title)
            .font(Theme.font(14, .medium))
            .foregroundStyle(Theme.text)
            .lineLimit(1)
          Text(showDate ? subtitleWithDate : album.artist)
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }
        .frame(width: width, alignment: .leading)
      }
    }
    .buttonStyle(PressableStyle())
  }

  private var subtitleWithDate: String {
    let d = Theme.shortDate(album.releaseDate)
    return d.isEmpty ? album.artist : "\(album.artist) · \(d)"
  }
}

struct ArtistBubble: View {
  @ObservedObject private var covers = PersonalCovers.shared
  let name: String
  var pictureURL: String? = nil
  var deezerId: Int? = nil
  var size: CGFloat = 86
  var rank: Int? = nil

  var body: some View {
    Button {
      Haptics.light()
      AppModel.shared.push(.artist(name, deezerId))
    } label: {
      VStack(spacing: 8) {
        Group {
          if let image = covers.image("artist:"+MusicStyle.key(name)) {
            Image(uiImage:image).resizable().scaledToFill()
          } else if let pictureURL, !pictureURL.isEmpty {
            ArtworkImage(url: pictureURL, cornerRadius: size / 2, maxPixel: size * 3, placeholderIcon: "person.fill")
          } else {
            ArtistAvatar(name: name, size: size)
          }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .overlay(Circle().stroke(Theme.hairline, lineWidth: 0.5))
        .lumeCircleShadow(radius: 10, y: 5, opacity: 0.45)
        .overlay(alignment: .topLeading) {
          if let rank {
            Text("#\(rank)")
              .font(Theme.font(10.5, .bold))
              .foregroundStyle(.white)
              .monospacedDigit()
              .padding(.horizontal, 6)
              .frame(height: 20)
              .background(Capsule().fill(badgeColor(rank)))
              .overlay(Capsule().stroke(.white.opacity(0.45), lineWidth: 0.6))
              .offset(x: -2, y: -2)
          }
        }
        Text(name)
          .font(Theme.font(13, .medium))
          .foregroundStyle(Theme.text)
          .lineLimit(1)
          .frame(width: size + 8)
      }
    }
    .buttonStyle(PressableStyle())
  }

  private func badgeColor(_ rank: Int) -> Color {
    switch rank {
    case 1: return Theme.hex(0xD97706)
    case 2: return Theme.hex(0x64748B)
    case 3: return Theme.hex(0xB45309)
    default: return Color.black.opacity(0.65)
    }
  }
}

/// Tall editorial card (Serene-inspired): full-bleed art, glass artist pill on top, bold title at the bottom.
struct TallTrackCard: View {
  let track: Track
  let rank: Int
  var caption: String = L("no Brasil")
  let onPlay: () -> Void

  var body: some View {
    Button {
      Haptics.medium()
      onPlay()
    } label: {
      ZStack(alignment: .bottomLeading) {
        TrackArtwork(track: track, cornerRadius: 0, maxPixel: 700)
          .frame(width: 206, height: 276)
        LinearGradient(
          stops: [
            .init(color: .black.opacity(0.28), location: 0),
            .init(color: .clear, location: 0.26),
            .init(color: .clear, location: 0.52),
            .init(color: .black.opacity(0.82), location: 1),
          ],
          startPoint: .top, endPoint: .bottom
        )
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 8) {
            ArtistAvatar(name: track.artist, size: 30)
            VStack(alignment: .leading, spacing: 0) {
              Text(LibraryStore.mainArtist(track.artist))
                .font(Theme.font(12.5, .semibold))
                .foregroundStyle(.white)
                .lineLimit(1)
              Text(L("Top {0} {1}", rank, caption))
                .font(Theme.font(10.5, .medium))
                .foregroundStyle(.white.opacity(0.75))
                .lineLimit(1)
            }
            Spacer(minLength: 0)
            Image(systemName: "play.fill")
              .font(.system(size: 10, weight: .bold))
              .foregroundStyle(.white)
          }
          .padding(.leading, 5)
          .padding(.trailing, 12)
          .frame(height: 40)
          .glassCapsule(clear: true)
          .environment(\.colorScheme, .dark)

          Spacer()

          HStack(spacing: 5) {
            Image(systemName: "chart.line.uptrend.xyaxis").font(.system(size: 11, weight: .bold))
            Text("#\(rank)").font(Theme.font(12, .semibold)).monospacedDigit()
          }
          .foregroundStyle(.white.opacity(0.85))
          .padding(.bottom, 4)
          Text(track.title.uppercased())
            .font(.system(size: 18, weight: .heavy))
            .foregroundStyle(.white)
            .lineLimit(2)
            .multilineTextAlignment(.leading)
            .minimumScaleFactor(0.8).trackSwipe(track)
        }
        .padding(12)
      }
      .frame(width: 206, height: 276)
      .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(Color.white.opacity(0.14), lineWidth: 0.8))
      .lumeCardShadow(cornerRadius: 26, radius: 16, y: 10, opacity: 0.6)
    }
    .buttonStyle(PressableStyle())
    .contextMenu { TrackMenuItems(track: track) }
  }
}

/// Serene "Recently played" card with a glass ▶ pill.
struct PlayCard: View {
  let track: Track
  let queue: [Track]
  var size: CGFloat = 132
  /// true só em telas coerentes: a fila segue a lista. Padrão: música avulsa + rádio parecida.
  var continuesList: Bool = false
  /// Ação própria ao tocar (ex.: "Continuar ouvindo" retoma da posição salva). nil = toca a faixa na lista.
  var onPlay: (() -> Void)? = nil
  var playLabel: String = L("Tocar")

  var body: some View {
    Button {
      Haptics.light()
      if let onPlay { onPlay() } else { AudioPlayer.shared.playFromList(track, queue: queue, continuesList: continuesList) }
    } label: {
      VStack(alignment: .leading, spacing: 6) {
        ZStack(alignment: .bottomLeading) {
          TrackArtwork(track: track, cornerRadius: 0, maxPixel: 400)
            .frame(width: size, height: size * 1.12)
          HStack(spacing: 4) {
            Image(systemName: "play.fill").font(.system(size: 9, weight: .bold))
            Text(playLabel).font(Theme.font(11, .semibold))
          }
          .foregroundStyle(.white)
          .padding(.horizontal, 10)
          .frame(height: 26)
          .glassCapsule(clear: true)
          .environment(\.colorScheme, .dark)
          .padding(8)
        }
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Theme.hairline, lineWidth: 0.5))
        .lumeCardShadow(cornerRadius: 20, radius: 10, y: 6, opacity: 0.45)
        Text(track.title).font(Theme.font(13.5, .medium)).foregroundStyle(Theme.text).lineLimit(1)
          .frame(width: size, alignment: .leading).trackSwipe(track)
        Text(track.artist).font(Theme.font(12.5)).foregroundStyle(Theme.secondary).lineLimit(1)
          .frame(width: size, alignment: .leading)
      }
    }
    .buttonStyle(PressableStyle())
    .contextMenu { TrackMenuItems(track: track, queue: queue, continuesList: continuesList) }
  }
}

// MARK: - Skeletons

/// Esqueleto "respirando". 5.0: antes era um gradiente com máscara deslizando para sempre (mask +
/// overlay redesenhados a cada quadro, mesmo nas abas ocultas). Agora só a opacidade pulsa — barato —
/// e fica parado com Reduzir Movimento, modo economia ou aparelho quente.
struct Shimmer: ViewModifier {
  @State private var dim = false
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  func body(content: Content) -> some View {
    content
      .opacity(dim ? 0.55 : 1)
      .onAppear {
        guard !reduceMotion, !PerfGovernor.shared.reduced else { return }
        withAnimation(.easeInOut(duration: 0.9).repeatForever(autoreverses: true)) { dim = true }
      }
      .onDisappear { dim = false }
  }
}

struct SkeletonBlock: View {
  var width: CGFloat? = nil
  var height: CGFloat
  var radius: CGFloat = 16
  var body: some View {
    RoundedRectangle(cornerRadius: radius, style: .continuous)
      .fill(Theme.fillStrong)
      .frame(width: width, height: height)
      .modifier(Shimmer())
  }
}

/// Horizontally scrolling row with standard margins.
struct HRow<Content: View>: View {
  var spacing: CGFloat = 14
  @ViewBuilder var content: () -> Content
  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      LazyHStack(alignment: .top, spacing: spacing) { content() }
        .padding(.horizontal, 20)
        .padding(.vertical, 6)
    }
    .scrollClipDisabled()
  }
}

// MARK: - Layout de fluxo alinhado à esquerda (6.4.0)

/// Itens lado a lado que QUEBRAM LINHA quando faltam pontos na largura (todos visíveis, nada cortado), alinhados à esquerda.
/// (O `FlowLayout` do onboarding centraliza cada linha; este é para listas de pílulas.)
struct WrapLayout: Layout {
  var spacing: CGFloat = 8
  var lineSpacing: CGFloat = 8

  private func rows(_ subviews: Subviews, maxWidth: CGFloat) -> [[Int]] {
    var rows: [[Int]] = [[]]
    var x: CGFloat = 0
    for (i, s) in subviews.enumerated() {
      let w = min(s.sizeThatFits(.unspecified).width, maxWidth)
      if x + w > maxWidth, !rows[rows.count - 1].isEmpty {
        rows.append([]); x = 0
      }
      rows[rows.count - 1].append(i)
      x += w + spacing
    }
    return rows
  }

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
    let maxW = proposal.width ?? 340
    let rs = rows(subviews, maxWidth: maxW)
    var h: CGFloat = 0
    for r in rs { h += (r.map { subviews[$0].sizeThatFits(.unspecified).height }.max() ?? 0) }
    h += CGFloat(max(0, rs.count - 1)) * lineSpacing
    return CGSize(width: maxW, height: h)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
    let rs = rows(subviews, maxWidth: bounds.width)
    var y = bounds.minY
    for r in rs {
      let sizes = r.map { subviews[$0].sizeThatFits(.unspecified) }
      let rowH = sizes.map(\.height).max() ?? 0
      var x = bounds.minX
      for (k, idx) in r.enumerated() {
        let w = min(sizes[k].width, bounds.width)
        subviews[idx].place(at: CGPoint(x: x, y: y + (rowH - sizes[k].height) / 2), proposal: ProposedViewSize(width: w, height: nil))
        x += w + spacing
      }
      y += rowH + lineSpacing
    }
  }
}
