import Combine
import SwiftUI

// MARK: - Routes

enum LumeRoute: Hashable {
  case album(AlbumShowcase)
  case playlist(String)
  case remotePlaylist(RemotePlaylist)
  case artist(String, Int?)
  case importHub
  case mood(MoodCategory)
  case country(ChartCountry)
  case genre(MusicGenre)
  case mix(PersonalizedMix)
  case releases
  case downloads
  case replay
  case equalizer
  case settings
  case language
  case region
  case worldRadio
  case podcasts
  case podcastDetail(PodcastShow)
  case tracks(String, [Track], showRank: Bool = true)
  case albums(String, [AlbumShowcase])
  case artists(String, [ArtistInfo])
}

// MARK: - App state

@MainActor
final class AppModel: ObservableObject {
  static let shared = AppModel()

  @Published var tab: AppTab = .home
  @Published var homePath = NavigationPath()
  @Published var explorePath = NavigationPath()
  @Published var libraryPath = NavigationPath()
  @Published var searchPath = NavigationPath()

  @Published var feed: DiscoverFeed?
  @Published var loadingFeed = false
  @Published var artistReleases: [AlbumShowcase] = []

  @Published var showPlayer = false
  @Published var playerTab: PlayerSurfaceTab = .artwork
  /// Style chosen in Settings for the Now Playing stage (Capa, Vinil, K7, Ondas 3D).
  @Published var playerStyle: PlayerSurfaceTab = {
    let saved = PlayerSurfaceTab(rawValue: UserDefaults.standard.string(forKey: "lume.playerStyle") ?? "") ?? .artwork
    return saved == .waves ? .artwork : saved
  }() {
    didSet {
      if playerStyle == .lyrics { playerStyle = .artwork }
      UserDefaults.standard.set(playerStyle.rawValue, forKey: "lume.playerStyle")
      if playerTab != .lyrics { playerTab = playerStyle }
      AudioPlayer.shared.refreshLockScreenArtwork()
    }
  }
  @Published var showCoverFlow = false
  @Published var showCarMode = false
  @Published var playlistPickerTrack: Track?
  @Published var toast: String?
  @Published var hasActiveTrack = false
  @Published var searchFocusToken = 0
  @Published var searchLyricsToken = 0
  /// Depuração (`-LMDebugRoute search:<texto>`): texto que a busca deve preencher ao abrir.
  @Published var debugSearchText: String?
  /// Depuração (`-LMDebugRoute queue`): o Tocando agora abre já com a fila.
  @Published var debugOpenQueue = false

  private var bag = Set<AnyCancellable>()
  private var toastTask: Task<Void, Never>?

  private init() {
    hasActiveTrack = AudioPlayer.shared.currentTrack != nil
    // Assinaturas únicas (no ciclo de vida do singleton): nunca recriam .removeDuplicates() dentro de View.body,
    // o que causava loop infinito na Main Thread assim que downloads.lastMessage ou player.errorToast ficava não-nulo.
    DownloadManager.shared.$lastMessage
      .dropFirst()
      .compactMap { $0 }
      .sink { [weak self] msg in
        MainActor.assumeIsolated { self?.showToast(msg) }
      }
      .store(in: &bag)
    AudioPlayer.shared.$errorToast
      .dropFirst()
      .compactMap { $0 }
      .sink { [weak self] msg in
        MainActor.assumeIsolated { self?.showToast(msg) }
      }
      .store(in: &bag)
    AudioPlayer.shared.$currentTrack
      .map { $0 != nil }
      .removeDuplicates()
      .sink { [weak self] active in
        MainActor.assumeIsolated {
          guard let self, self.hasActiveTrack != active else { return }
          self.hasActiveTrack = active
        }
      }
      .store(in: &bag)
  }

  func openLyricsSearch() {
    tab = .search
    searchPath = NavigationPath()
    searchLyricsToken += 1
    searchFocusToken += 1
  }

  /// Abre o Modo Carro instantaneamente no 1º toque (sem corrida de fullScreenCover do UIKit).
  func openCarMode() {
    Haptics.medium()
    withAnimation(.easeInOut(duration: 0.22)) {
      showCarMode = true
    }
    if showPlayer { showPlayer = false }
    if showCoverFlow { showCoverFlow = false }
  }

  private var lastFeedLoad: Date?

  /// País da música mudou: descarta o feed do país antigo e carrega o do novo.
  func regionChanged() {
    feed = nil
    lastFeedLoad = nil
    artistReleases = []
    Task {
      await loadFeed(force: true)
      await refreshArtistReleases()
    }
  }

  /// `-LMDebugRoute <rota>` abre direto uma tela, para conferir no simulador:
  ///   artist:<nome> · album:<busca> · search:<texto> (teclado aberto) · library · settings · queue
  /// Também aceitos: home, explore, downloads, replay, releases, import, equalizer, genres, charts:<país>.
  func runDebugRouteIfNeeded() {
    let args = ProcessInfo.processInfo.arguments
    guard let i = args.firstIndex(of: "-LMDebugRoute"), i + 1 < args.count else { return }
    let raw = args[i + 1]
    let parts = raw.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false)
    let kind = String(parts.first ?? "").lowercased()
    let value = parts.count > 1 ? String(parts[1]) : ""
    Task { @MainActor in
      try? await Task.sleep(for: .milliseconds(900))
      switch kind {
      case "home": tab = .home
      case "explore": tab = .explore
      case "artist":
        tab = .home
        push(.artist(value.isEmpty ? "Anitta" : value, nil))
      case "album":
        tab = .home
        let found = await SearchService.shared.albums(value.isEmpty ? "Anitta" : value)
        if let a = found.first { push(.album(a)) } else { showToast(L("Álbum não encontrado: {0}", value)) }
      case "search":
        debugSearchText = value
        tab = .search
        searchFocusToken += 1
      case "library": tab = .library
      case "settings":
        tab = .library
        push(.settings)
      case "downloads":
        tab = .library
        push(.downloads)
      case "replay":
        tab = .library
        push(.replay)
      case "releases":
        tab = .home
        push(.releases)
      case "import":
        tab = .library
        push(.importHub)
      case "equalizer":
        tab = .library
        push(.equalizer)
      case "queue":
        debugOpenQueue = true
        for _ in 0..<30 where AudioPlayer.shared.currentTrack == nil && feed == nil {
          try? await Task.sleep(for: .milliseconds(300))
        }
        openPlayer()
      default: break
      }
    }
  }

  var hasUnseenReleases: Bool {
    let seen = LibraryStore.shared.seenReleaseIds
    return artistReleases.contains { !seen.contains($0.id) }
  }

  func markReleasesSeen() {
    let store = LibraryStore.shared
    for r in artistReleases { store.seenReleaseIds.insert(r.id) }
    store.save()
    objectWillChange.send()
  }

  // MARK: Navigation

  func path(for t: AppTab) -> Binding<NavigationPath> {
    Binding(
      get: {
        switch t {
        case .home: return self.homePath
        case .explore: return self.explorePath
        case .library: return self.libraryPath
        case .search: return self.searchPath
        }
      },
      set: { newValue in
        switch t {
        case .home: self.homePath = newValue
        case .explore: self.explorePath = newValue
        case .library: self.libraryPath = newValue
        case .search: self.searchPath = newValue
        }
      }
    )
  }

  /// Quantas telas de detalhe estão empilhadas na aba atual (0 = tela-raiz da aba).
  var currentDepth: Int {
    switch tab {
    case .home: return homePath.count
    case .explore: return explorePath.count
    case .library: return libraryPath.count
    case .search: return searchPath.count
    }
  }

  func push(_ route: LumeRoute) {
    switch tab {
    case .home: homePath.append(route)
    case .explore: explorePath.append(route)
    case .library: libraryPath.append(route)
    case .search: searchPath.append(route)
    }
  }

  // MARK: Casinha e abas — subir a tela / voltar ao começo (5.5.0)

  private var lastHomeTap: Date?

  /// 1 toque: rola a tela visível até o topo; se já está no topo, vai para a raiz do Início.
  /// 2 toques rápidos (até 0,4 s): sempre vai para a raiz do Início (pilha zerada) e rola o Início até o topo.
  func homeTapped() {
    Haptics.selection()
    let now = Date()
    let isDouble = lastHomeTap.map { now.timeIntervalSince($0) <= 0.4 } ?? false
    lastHomeTap = isDouble ? nil : now
    if !isDouble, let visible = ScrollTopRegistry.shared.visibleItem(tab: tab), !visible.isAtTop {
      visible.scrollToTop()
      return
    }
    goHomeRoot()
  }

  private func goHomeRoot() {
    let hadStack = !homePath.isEmpty
    let switchedTab = tab != .home
    if switchedTab { tab = .home }
    if hadStack { withAnimation(.snappy) { homePath = NavigationPath() } }
    Task { @MainActor in
      if hadStack || switchedTab {
        try? await Task.sleep(for: .milliseconds(hadStack ? 320 : 80))
      }
      if let root = ScrollTopRegistry.shared.rootItem(tab: .home), !root.isAtTop {
        root.scrollToTop()
      }
    }
  }

  func select(_ t: AppTab) {
    if t == .home { homeTapped(); return }
    Haptics.selection()
    if tab == t {
      // Na aba já ativa: se rolou para baixo, sobe suavemente primeiro; se já está no topo, volta à raiz.
      if let visible = ScrollTopRegistry.shared.visibleItem(tab: t), !visible.isAtTop {
        visible.scrollToTop()
        return
      }
      let hadStack: Bool
      switch t {
      case .home: hadStack = !homePath.isEmpty
      case .explore: hadStack = !explorePath.isEmpty
      case .library: hadStack = !libraryPath.isEmpty
      case .search: hadStack = !searchPath.isEmpty
      }
      if hadStack {
        withAnimation(.snappy) {
          switch t {
          case .home: homePath = NavigationPath()
          case .explore: explorePath = NavigationPath()
          case .library: libraryPath = NavigationPath()
          case .search: searchPath = NavigationPath()
          }
        }
        Task { @MainActor in
          try? await Task.sleep(for: .milliseconds(320))
          if let root = ScrollTopRegistry.shared.rootItem(tab: t), !root.isAtTop { root.scrollToTop() }
        }
      }
    } else {
      tab = t
    }
  }

  /// Navigate from inside the full-screen player (dismiss first, then push).
  func navigateFromPlayer(_ route: LumeRoute) {
    showPlayer = false
    Task {
      try? await Task.sleep(for: .milliseconds(420))
      push(route)
    }
  }

  func openArtist(_ name: String, deezerId: Int? = nil) {
    push(.artist(LibraryStore.mainArtist(name), deezerId))
  }

  // MARK: Feed

  func loadFeed(force: Bool = false) async {
    if feed == nil, let cached = await DiscoveryService.shared.cachedFeed() {
      feed = cached
    }
    if !force, let last = lastFeedLoad, Date().timeIntervalSince(last) < 600 { return }
    loadingFeed = feed == nil
    let fresh = force ? await DiscoveryService.shared.refresh() : await DiscoveryService.shared.feed()
    feed = fresh
    loadingFeed = false
    lastFeedLoad = Date()
  }

  func refreshArtistReleases() async {
    var names = Array(LibraryStore.shared.topListenedArtists.prefix(12))
    if names.isEmpty, let top = feed?.topArtists.prefix(6) { names = top.map(\.name) }
    guard !names.isEmpty else { return }
    let found = await DiscoveryService.shared.newReleases(forArtists: names)
    if !found.isEmpty { artistReleases = found }
  }

  // MARK: Player helpers

  func openPlayer(_ mode: PlayerSurfaceTab? = nil) {
    if let mode { playerTab = mode } else if playerTab != .lyrics { playerTab = playerStyle }
    let player = AudioPlayer.shared
    if player.currentTrack == nil {
      let list = feed?.topBrazil ?? []
      if let first = list.first { player.playSingle(first, fallbackList: list) } else {
        showToast(L("Escolha uma música para começar"))
        return
      }
    }
    showCoverFlow = false
    showPlayer = true
  }

  /// "Lume Flow": an endless radio seeded by what you love (Deezer Flow–style).
  func startFlow() {
    let store = LibraryStore.shared
    var seeds = Array(store.mostPlayedTracks.prefix(12)) + Array(store.favoriteTracks.prefix(12)) + Array(store.recentTracks.prefix(8))
    if seeds.isEmpty { seeds = Array((feed?.topBrazil ?? []).prefix(15)) }
    guard let seed = seeds.randomElement() else {
      showToast(L("Carregando as paradas… tente de novo em instantes"))
      return
    }
    let player = AudioPlayer.shared
    player.autoplayRadio = true
    player.playSingle(seed, context: "Rádio · \(LibraryStore.mainArtist(seed.artist))")
    showToast(L("Lume Flow ligado · rádio infinita a partir de {0}", seed.artist))
    showCoverFlow = false
    showPlayer = true
  }

  func showToast(_ text: String) {
    toastTask?.cancel()
    if toast != text {
      withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) { toast = text }
    }
    toastTask = Task { [weak self] in
      try? await Task.sleep(for: .seconds(2.8))
      guard !Task.isCancelled, let self, self.toast == text else { return }
      withAnimation(.easeOut(duration: 0.25)) { self.toast = nil }
    }
  }
}

// MARK: - Root view

struct RootView: View {
  // 7.0.5 (desempenho): RootView não observa AppModel/AudioPlayer diretamente — cada camada
  // (abas, véu, dock, toast, fullScreenCovers) assina só o campo exato de que precisa,
  // evitando re-renderizar o app inteiro ao abrir/fechar o player, exibir toast ou navegar.
  @Environment(\.scenePhase) private var scenePhase

  var body: some View {
    ZStack(alignment: .bottom) {
      Theme.canvas.ignoresSafeArea()

      TabSwitcherHost()

      // Véu da barra de status: só aparece na raiz das abas (depth == 0).
      StatusBarVeil()

      // Véu da base: degradê do fundo atrás do dock (não captura toques).
      DockBackdrop()

      // O dock fica no pé da tela, não sobe com o teclado e some enquanto ele está aberto.
      BottomBar()
        .ignoresSafeArea(.keyboard)

      ToastOverlay()
    }
    .modifier(PlayerPresentationHost())
    .modifier(CoverFlowPresentationHost())
    .modifier(PlaylistPickerHost())
    .task {
      LumeKeyboard.install()
      AudioPlayer.shared.runDebugHooksIfNeeded()
      AppModel.shared.runDebugRouteIfNeeded()
      await AppModel.shared.loadFeed()
      await AppModel.shared.refreshArtistReleases()
    }
    .onChange(of: scenePhase) { _, phase in
      PerfGovernor.shared.syncScenePhase(phase)
      if phase == .active { Task { await AppModel.shared.loadFeed() } }
    }
  }
}

/// Montagem preguiçosa e isolada das abas:
/// - No boot, apenas `Início` é montada (0 trabalho para Explorar/Biblioteca/Buscar).
/// - Depois de visitada, cada aba preserva sua posição de rolagem e pilha sem animação nas 4 árvores
///   e sem conflito de UITabBarController/Liquid Glass do iOS 26.
private struct TabSwitcherHost: View {
  @State private var activeTab: AppTab = AppModel.shared.tab
  @State private var visited: Set<AppTab> = [AppModel.shared.tab]

  var body: some View {
    ZStack {
      ForEach(AppTab.allCases) { tab in
        if visited.contains(tab) {
          let active = activeTab == tab
          TabStackHost(tab: tab)
            .opacity(active ? 1 : 0)
            .allowsHitTesting(active)
            .accessibilityHidden(!active)
            .zIndex(active ? 1 : 0)
        }
      }
    }
    .onReceive(AppModel.shared.$tab.removeDuplicates()) { next in
      if !visited.contains(next) { visited.insert(next) }
      if activeTab != next { activeTab = next }
    }
  }
}

/// Pilha isolada de uma única aba: navegações em Início nunca invalidam Explorar, Biblioteca ou Buscar.
private struct TabStackHost: View {
  let tab: AppTab
  @State private var path: NavigationPath
  @State private var hasTrack: Bool = AppModel.shared.hasActiveTrack

  init(tab: AppTab) {
    self.tab = tab
    let app = AppModel.shared
    switch tab {
    case .home: _path = State(initialValue: app.homePath)
    case .explore: _path = State(initialValue: app.explorePath)
    case .library: _path = State(initialValue: app.libraryPath)
    case .search: _path = State(initialValue: app.searchPath)
    }
  }

  private var pathPublisher: AnyPublisher<NavigationPath, Never> {
    let app = AppModel.shared
    switch tab {
    case .home: return app.$homePath.eraseToAnyPublisher()
    case .explore: return app.$explorePath.eraseToAnyPublisher()
    case .library: return app.$libraryPath.eraseToAnyPublisher()
    case .search: return app.$searchPath.eraseToAnyPublisher()
    }
  }

  private var pathBinding: Binding<NavigationPath> {
    Binding(
      get: { path },
      set: { newValue in
        path = newValue
        let app = AppModel.shared
        switch tab {
        case .home: if app.homePath != newValue { app.homePath = newValue }
        case .explore: if app.explorePath != newValue { app.explorePath = newValue }
        case .library: if app.libraryPath != newValue { app.libraryPath = newValue }
        case .search: if app.searchPath != newValue { app.searchPath = newValue }
        }
      }
    )
  }

  var body: some View {
    NavigationStack(path: pathBinding) {
      Group {
        switch tab {
        case .home: HomeView()
        case .explore: ExploreView()
        case .library: LibraryView()
        case .search: SearchView()
        }
      }
      .toolbar(.hidden, for: .navigationBar)
      .navigationDestination(for: LumeRoute.self) { route in
        RouteView(route: route)
      }
    }
    .environment(\.lumeHasMiniPlayer, hasTrack)
    .environment(\.lumeTab, tab)
    .tint(Theme.text)
    .onReceive(pathPublisher) { updated in
      if path != updated { path = updated }
    }
    .onReceive(AppModel.shared.$hasActiveTrack.removeDuplicates()) { active in
      if hasTrack != active { hasTrack = active }
    }
  }
}

private struct StatusBarVeil: View {
  @State private var atRoot = AppModel.shared.currentDepth == 0

  var body: some View {
    VStack(spacing: 0) {
      GeometryReader { g in
        LinearGradient(
          stops: [
            .init(color: Theme.canvas, location: 0),
            .init(color: Theme.canvas.opacity(0.92), location: 0.55),
            .init(color: Theme.canvas.opacity(0), location: 1),
          ],
          startPoint: .top, endPoint: .bottom)
          .frame(height: g.safeAreaInsets.top + 14)
          .offset(y: -g.safeAreaInsets.top)
          .opacity(atRoot ? 1 : 0)
          .animation(.easeOut(duration: 0.2), value: atRoot)
      }
      .frame(height: 0)
      Spacer()
    }
    .allowsHitTesting(false)
    .accessibilityHidden(true)
    .onReceive(
      Publishers.CombineLatest4(
        AppModel.shared.$tab,
        AppModel.shared.$homePath.map(\.count),
        AppModel.shared.$explorePath.map(\.count),
        Publishers.CombineLatest(AppModel.shared.$libraryPath.map(\.count), AppModel.shared.$searchPath.map(\.count))
      )
      .map { tab, h, e, ls -> Bool in
        switch tab {
        case .home: return h == 0
        case .explore: return e == 0
        case .library: return ls.0 == 0
        case .search: return ls.1 == 0
        }
      }
      .removeDuplicates()
    ) { isRoot in
      if atRoot != isRoot { atRoot = isRoot }
    }
  }
}

private struct ToastOverlay: View {
  @State private var msg: String? = AppModel.shared.toast

  var body: some View {
    Group {
      if let msg {
        VStack {
          Text(L(msg))
            .font(Theme.font(14, .semibold))
            .foregroundStyle(Theme.text)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 18)
            .padding(.vertical, 12)
            .glassCapsule()
            .lumeShadow(16, y: 6, opacity: 0.6)
            .padding(.horizontal, 24)
            .padding(.top, 6)
          Spacer()
        }
        .transition(.move(edge: .top).combined(with: .opacity))
        .allowsHitTesting(false)
        .zIndex(50)
      }
    }
    .onReceive(AppModel.shared.$toast.removeDuplicates()) { next in
      withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) { msg = next }
    }
  }
}

private struct PlayerPresentationHost: ViewModifier {
  @State private var isPresented = AppModel.shared.showPlayer

  func body(content: Content) -> some View {
    content
      .fullScreenCover(isPresented: Binding(
        get: { isPresented },
        set: { v in
          isPresented = v
          if AppModel.shared.showPlayer != v { AppModel.shared.showPlayer = v }
          PerfGovernor.shared.setPlayerFullScreen(v)
        }
      )) {
        NowPlayingView()
      }
      .onReceive(AppModel.shared.$showPlayer.removeDuplicates()) { open in
        if isPresented != open { isPresented = open }
        PerfGovernor.shared.setPlayerFullScreen(open)
      }
  }
}

private struct CoverFlowPresentationHost: ViewModifier {
  @State private var isPresented = AppModel.shared.showCoverFlow

  func body(content: Content) -> some View {
    content
      .background(
        Color.clear
          .allowsHitTesting(false)
          .fullScreenCover(isPresented: Binding(
            get: { isPresented },
            set: { v in
              isPresented = v
              if AppModel.shared.showCoverFlow != v { AppModel.shared.showCoverFlow = v }
            }
          )) {
            CoverFlowScreen()
          }
      )
      .onReceive(AppModel.shared.$showCoverFlow.removeDuplicates()) { open in
        if isPresented != open { isPresented = open }
      }
  }
}

private struct PlaylistPickerHost: ViewModifier {
  @State private var track: Track? = AppModel.shared.playlistPickerTrack

  func body(content: Content) -> some View {
    content
      .sheet(item: Binding(
        get: { track },
        set: { v in
          track = v
          if AppModel.shared.playlistPickerTrack?.id != v?.id { AppModel.shared.playlistPickerTrack = v }
        }
      )) { tr in
        AddToPlaylistSheet(track: tr)
          .presentationDetents([.medium, .large])
          .presentationDragIndicator(.visible)
      }
      .onReceive(AppModel.shared.$playlistPickerTrack) { next in
        if track?.id != next?.id { track = next }
      }
  }
}

struct RouteView: View {
  let route: LumeRoute

  var body: some View {
    Group {
      switch route {
      case .album(let a): AlbumView(album: a)
      case .playlist(let id): PlaylistView(playlistId: id)
      case .remotePlaylist(let pl): RemotePlaylistView(playlist: pl)
      case .artist(let name, let dz): ArtistView(name: name, deezerId: dz)
      case .importHub: ImportView()
      case .worldRadio: WorldRadioView()
      case .podcasts: PodcastsHubView()
      case .podcastDetail(let show): PodcastDetailView(show: show)
      case .mood(let m): MoodView(mood: m)
      case .country(let c): CountryChartView(country: c)
      case .genre(let g): GenreHubView(genre: g)
      case .mix(let mix): MixDetailView(mix: mix)
      case .releases: ReleasesView()
      case .downloads: DownloadsCenterView()
      case .replay: ReplayView()
      case .equalizer: EqualizerView()
      case .settings: SettingsView()
      case .language: LanguageSettingsScreen()
      case .region: RegionSettingsScreen()
      case .tracks(let title, let tracks, let showRank): TrackListView(title: title, tracks: tracks, showRank: showRank)
      case .albums(let title, let albums): AlbumGridView(title: title, albums: albums)
      case .artists(let title, let artists): ArtistGridView(title: title, artists: artists)
      }
    }
  }
}

// MARK: - Dock único (6.4.0): mini player em cima + 4 abas embaixo, numa só peça de vidro

/// Degradê do fundo atrás do dock. Isola teclado e faixa ativa (zero re-render no RootView).
private struct DockBackdrop: View {
  @State private var hasTrack = AppModel.shared.hasActiveTrack
  @ObservedObject private var keyboard = KeyboardState.shared

  var body: some View {
    VStack(spacing: 0) {
      Spacer()
      GeometryReader { g in
        let dockH = LumeLayout.dockHeight(hasMiniPlayer: hasTrack)
        LinearGradient(
          stops: [
            .init(color: Theme.canvas.opacity(0), location: 0),
            .init(color: Theme.canvas.opacity(0.72), location: 0.45),
            .init(color: Theme.canvas.opacity(0.96), location: 1),
          ],
          startPoint: .top, endPoint: .bottom)
          .frame(height: dockH + g.safeAreaInsets.bottom + 36)
          .frame(maxWidth: .infinity)
          .offset(y: -(dockH + 36))
      }
      .frame(height: 0)
    }
    .ignoresSafeArea(.keyboard)
    .opacity(keyboard.visible ? 0 : 1)
    .animation(.easeInOut(duration: 0.24), value: keyboard.visible)
    .animation(.spring(response: 0.42, dampingFraction: 0.86), value: hasTrack)
    .allowsHitTesting(false)
    .accessibilityHidden(true)
    .onReceive(AppModel.shared.$hasActiveTrack.removeDuplicates()) { active in
      if hasTrack != active { hasTrack = active }
    }
  }
}

struct BottomBar: View {
  // 7.0.5: não observa AppModel nem AudioPlayer inteiros — apenas aba ativa, faixa atual e teclado.
  @State private var activeTab: AppTab = AppModel.shared.tab
  @State private var currentTrack: Track? = AudioPlayer.shared.currentTrack
  @ObservedObject private var keyboard = KeyboardState.shared

  var body: some View {
    let hidden = keyboard.visible
    VStack(spacing: 0) {
      if let tr = currentTrack {
        MiniPlayer(track: tr)
          .transition(.opacity)
        Rectangle()
          .fill(Theme.hairline)
          .frame(height: 0.7)
          .padding(.horizontal, 18)
      }
      tabsRow
    }
    // Dense material below the dock prevents scrolling titles bleeding through its labels.
    .background {
      let shape = RoundedRectangle(cornerRadius: 32, style: .continuous)
      ZStack {
        if !opaque { shape.fill(.regularMaterial) }
        shape.fill(Theme.canvasRaised.opacity(opaque ? 1 : 0.94))
        if !opaque {
          shape.fill(LinearGradient(colors: [.white.opacity(0.075), .white.opacity(0.012), .clear], startPoint: .top, endPoint: .center))
        }
      }.allowsHitTesting(false)
    }
    .overlay(RoundedRectangle(cornerRadius: 32, style: .continuous).strokeBorder(Theme.glassStroke, lineWidth: 0.8).allowsHitTesting(false))
    .shadow(color: .black.opacity(opaque ? 0 : 0.22), radius: 18, y: 8)
    .padding(.horizontal, 14)
    .padding(.bottom, LumeLayout.tabBarHeight - 56)
    .opacity(hidden ? 0 : 1)
    .offset(y: hidden ? 28 : 0)
    .allowsHitTesting(!hidden)
    .accessibilityHidden(hidden)
    .animation(.easeInOut(duration: 0.24), value: hidden)
    .animation(calm ? nil : .spring(response: 0.34, dampingFraction: 0.82), value: activeTab)
    .animation(.spring(response: 0.42, dampingFraction: 0.86), value: currentTrack?.id)
    .onReceive(AppModel.shared.$tab.removeDuplicates()) { next in
      if activeTab != next { activeTab = next }
    }
    .onReceive(AudioPlayer.shared.$currentTrack) { next in
      if currentTrack?.id != next?.id || currentTrack?.title != next?.title || currentTrack?.artist != next?.artist {
        currentTrack = next
      }
    }
  }

  @Environment(\.accessibilityReduceTransparency) private var opaque
  @Namespace private var tabLens
  @Environment(\.accessibilityReduceMotion) private var calm

  private var tabsRow: some View {
    HStack(spacing: 2) {
      ForEach(AppTab.allCases) { t in
        let active = activeTab == t
        Button { AppModel.shared.select(t) } label: {
          HStack(spacing: 7) {
            Image(systemName: active ? t.icon : t.icon.replacingOccurrences(of: ".fill", with: ""))
              .font(.system(size: 19, weight: active ? .semibold : .regular))
              .frame(width: 24)
            if active {
              Text(t.label).font(Theme.font(13, .semibold)).tracking(-0.1)
                .lineLimit(1).minimumScaleFactor(0.73).transition(.opacity)
            }
          }
          .padding(.horizontal, active ? 11 : 0)
          .frame(minWidth: 44, maxWidth: active ? .infinity : 48, minHeight: 44)
          .foregroundStyle(active ? Theme.text : Theme.tertiary)
          .background {
            if active {
              // 8.0.1 · aba ativa vira lente de vidro neutra (antes: pílula em degradê prisma).
              Capsule().fill(Theme.glassLens)
                .overlay(Capsule().fill(LinearGradient(colors: [.white.opacity(0.16), .clear], startPoint: .top, endPoint: .center)))
                .overlay(Capsule().strokeBorder(Theme.glassStroke, lineWidth: 0.8))
                .matchedGeometryEffect(id: "lens", in: tabLens)
            }
          }
          .contentShape(Capsule())
        }
        .buttonStyle(PressableStyle(scale: 0.96))
        .accessibilityLabel(t.label)
        .accessibilityAddTraits(active ? .isSelected : [])
      }
    }
    .frame(maxWidth: 500, minHeight: 56)
    .padding(.horizontal, 7)
    .transaction { if calm { $0.disablesAnimations = true } }
  }
}

/// Linha do mini player dentro do dock (sem vidro próprio: o vidro é do dock).
/// 7.0.5: isolado de AppModel, LibraryStore e dos 25 @Published do AudioPlayer (zero re-render por letra/paleta/timer).
struct MiniPlayer: View {
  let track: Track
  @State private var isPlaying = AudioPlayer.shared.isPlaying
  @State private var isLoading = AudioPlayer.shared.isLoading
  @State private var artworkURL: String = AudioPlayer.shared.displayArtwork(for: AudioPlayer.shared.currentTrack ?? Track(title: "", artist: ""))
  @State private var liveRadio: String? = AudioPlayer.shared.liveRadioNowPlaying
  @State private var dragX: CGFloat = 0

  var body: some View {
    HStack(spacing: 11) {
      ArtworkImage(url: artworkURL.isEmpty ? track.artworkURL : artworkURL, cornerRadius: 13, maxPixel: 160)
        .frame(width: 46, height: 46)
        .shadow(color: .black.opacity(0.25), radius: 4, y: 2)

      VStack(alignment: .leading, spacing: 1) {
        Text(track.title)
          .font(Theme.font(15, .semibold))
          .tracking(-0.2)
          .foregroundStyle(Theme.text)
          .lineLimit(1)
        if track.sourceService == "Radio", let live = liveRadio, !live.isEmpty {
          HStack(spacing: 4) {
            Circle().fill(Theme.rose).frame(width: 5, height: 5)
            Text(live)
              .font(Theme.font(12.5, .medium))
              .foregroundStyle(Theme.rose)
              .lineLimit(1)
          }
        } else {
          Text(track.artist)
            .font(Theme.font(13, .medium))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }
      }
      .offset(x: dragX * 0.4)
      .opacity(1 - Double(min(abs(dragX), 120) / 240))

      Spacer(minLength: 2)

      MiniPlayerHeartButton(track: track)

      HStack(spacing: 0) {
        Button { AudioPlayer.shared.togglePlayPause() } label: {
          ZStack {
            if isLoading {
              ProgressView().controlSize(.small).tint(Theme.onPrimaryFace)
            } else {
              Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(Theme.onPrimaryFace)
                .contentTransition(.symbolEffect(.replace))
            }
          }
          .frame(width: 44, height: 44)
          // 8.0.1 · play "tinted glass": face clara com brilho no topo e aro fino (antes: degradê roxo).
          .background(
            Circle().fill(Theme.primaryFace)
              .overlay(Circle().fill(LinearGradient(colors: [.white.opacity(0.35), .clear], startPoint: .top, endPoint: .center)))
              .overlay(Circle().strokeBorder(.white.opacity(0.5), lineWidth: 0.6))
              .shadow(color: .black.opacity(0.22), radius: 6, y: 3)
              .padding(4)
          )
          .contentShape(Rectangle())
        }
        .buttonStyle(PressableStyle(scale: 0.85))

        Button { AudioPlayer.shared.nextTrack() } label: {
          Image(systemName: "forward.fill")
            .font(.system(size: 18, weight: .semibold))
            .foregroundStyle(Theme.text)
            .frame(width: 44, height: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressableStyle(scale: 0.85))
      }
      .environment(\.layoutDirection, .leftToRight)
    }
    .padding(.leading, 9)
    .padding(.trailing, 8)
    .frame(height: 60)
    .background(LinearGradient(colors: [.white.opacity(0.045), .white.opacity(0.0)], startPoint: .top, endPoint: .bottom).clipShape(RoundedRectangle(cornerRadius: 27, style: .continuous)))
    .overlay(alignment: .bottom) {
      // Progresso fininho em degradê prisma na base da linha, começando depois da capa.
      MiniPlayerProgressBar()
        .padding(.leading, 62)
        .padding(.trailing, 16)
        .padding(.bottom, 1)
        .allowsHitTesting(false)
    }
    .contentShape(Rectangle())
    .onTapGesture { Haptics.light(); AppModel.shared.openPlayer() }
    .gesture(
      DragGesture(minimumDistance: 16)
        .onChanged { v in if abs(v.translation.width) > abs(v.translation.height) { dragX = v.translation.width } }
        .onEnded { v in
          if v.translation.width < -60 { AudioPlayer.shared.nextTrack() }
          else if v.translation.width > 60 { AudioPlayer.shared.previousTrack() }
          else if v.translation.height < -30 { AppModel.shared.openPlayer() }
          withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) { dragX = 0 }
        }
    )
    .onAppear {
      artworkURL = AudioPlayer.shared.displayArtwork(for: track)
      isPlaying = AudioPlayer.shared.isPlaying
      isLoading = AudioPlayer.shared.isLoading
      liveRadio = AudioPlayer.shared.liveRadioNowPlaying
    }
    .onChange(of: track.id) { _, _ in
      artworkURL = AudioPlayer.shared.displayArtwork(for: track)
    }
    .onReceive(AudioPlayer.shared.$isPlaying.removeDuplicates()) { v in if isPlaying != v { isPlaying = v } }
    .onReceive(AudioPlayer.shared.$isLoading.removeDuplicates()) { v in if isLoading != v { isLoading = v } }
    .onReceive(AudioPlayer.shared.$currentArtwork.removeDuplicates()) { _ in
      let next = AudioPlayer.shared.displayArtwork(for: track)
      if artworkURL != next { artworkURL = next }
    }
    .onReceive(AudioPlayer.shared.$liveRadioNowPlaying.removeDuplicates()) { v in if liveRadio != v { liveRadio = v } }
    .accessibilityElement(children: .combine)
    .accessibilityLabel(L("Tocando agora: {0}, {1}", track.title, track.artist))
    .accessibilityAddTraits(.isButton)
  }
}

private struct MiniPlayerHeartButton: View {
  let track: Track
  @State private var fav = false

  var body: some View {
    Button {
      LibraryStore.shared.toggleFavorite(track)
    } label: {
      Image(systemName: fav ? "heart.fill" : "heart")
        .font(.system(size: 16, weight: .semibold))
        .foregroundStyle(fav ? Theme.text : Theme.tertiary)
        .symbolEffect(.bounce, value: fav)
        .frame(width: 34, height: 44)
        .contentShape(Rectangle())
    }
    .buttonStyle(PressableStyle(scale: 0.85))
    .accessibilityLabel(fav ? L("Remover das curtidas") : L("Curtir"))
    .onAppear { fav = LibraryStore.shared.isFavorite(track.id) }
    .onChange(of: track.id) { _, id in fav = LibraryStore.shared.isFavorite(id) }
    .onReceive(LibraryStore.shared.$favoriteIds) { ids in
      let next = ids.contains(track.id)
      if fav != next { fav = next }
    }
  }
}

private struct MiniPlayerProgressBar: View {
  @ObservedObject private var clock = PlaybackClock.shared

  var body: some View {
    // 120 Hz / iOS 26: `scaleEffect(x:)` move só a matriz GPU sem invalidar o layout do dock `.glass(30)` 6,7x/s.
    let frac = clock.duration > 0 ? max(0, min(1, clock.currentTime / clock.duration)) : 0
    Capsule()
      .fill(Theme.text.opacity(0.09))
      .overlay {
        Capsule()
          .fill(Theme.text.opacity(0.78))
          .scaleEffect(x: frac, y: 1, anchor: .leading)
      }
      .clipShape(Capsule())
      .environment(\.layoutDirection, .leftToRight)
      .frame(height: 2)
  }
}
