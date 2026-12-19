import SwiftUI

/// Buscar — autocomplete ao vivo, músicas, artistas, álbuns, playlists, busca por letra e navegador completo.
struct SearchView: View {
  // 7.0.5: não observa AppModel inteiro (assina apenas os tokens de foco/busca por letra).
  private var app: AppModel { AppModel.shared }
  @ObservedObject private var store = LibraryStore.shared
  // 120 Hz: SearchView só chama ações no player (nunca lê estado no body); observar AudioPlayer
  // re-renderizava esta aba oculta em background toda vez que o player mudava.
  private var player: AudioPlayer { AudioPlayer.shared }
  @ObservedObject private var recents = RecentSearchStore.shared

  @State private var showAllRecents = false
  @State private var query = ""
  @State private var scope: Scope = .all
  @State private var browseTab: BrowseTab = .genres
  @State private var songs: [Track] = []
  @State private var artists: [ArtistInfo] = []
  @State private var albums: [AlbumShowcase] = []
  @State private var playlists: [RemotePlaylist] = []
  @State private var lyricHits: [LyricSearchHit] = []
  @State private var suggestions: [String] = []
  @State private var loading = false
  @State private var resultsFor = ""
  @State private var committedQuery = ""
  @State private var suppressSuggestions = false
  @FocusState private var focused: Bool

  enum Scope: String, CaseIterable, Identifiable {
    case all = "Tudo"
    case songs = "Músicas"
    case artists = "Artistas"
    case albums = "Álbuns"
    case playlists = "Playlists"
    case lyrics = "Letras"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .all: return L("Tudo")
      case .songs: return L("Músicas")
      case .artists: return L("Artistas")
      case .albums: return L("Álbuns")
      case .playlists: return L("Playlists")
      case .lyrics: return L("Letras")
      }
    }
  }

  enum BrowseTab: String, CaseIterable, Identifiable {
    case genres = "Gêneros"
    case moods = "Climas"
    case countries = "Países"
    case decades = "Décadas"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .genres: return L("Gêneros")
      case .moods: return L("Climas")
      case .countries: return L("Países")
      case .decades: return L("Décadas")
      }
    }
  }

  private var trimmed: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }
  private var hasResults: Bool {
    !songs.isEmpty || !artists.isEmpty || !albums.isEmpty || !playlists.isEmpty || !lyricHits.isEmpty
  }

  var body: some View {
    LumeScroll {
      LazyVStack(alignment: .leading, spacing: 24) {
        VStack(alignment: .leading, spacing: 12) {
          searchRow
          if trimmed.isEmpty { lyricsPill } else { chips }
        }
        .padding(.horizontal, 20)

        if trimmed.isEmpty {
          idleContent
        } else {
          if !visibleSuggestions.isEmpty && !suppressSuggestions && trimmed != committedQuery {
            suggestionsBlock
          }
          resultsContent
        }
      }
      .padding(.top, 10)
      .padding(.bottom, 16)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .task(id: trimmed) { await runSearch() }
    .onChange(of: query) { _, newValue in
      let clean = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
      if clean != committedQuery {
        suppressSuggestions = false
      }
    }
    .onReceive(AppModel.shared.$searchFocusToken.dropFirst()) { _ in focused = true }
    .onReceive(AppModel.shared.$searchLyricsToken.dropFirst()) { _ in
      scope = .lyrics
      focused = true
    }
    .onReceive(AppModel.shared.$debugSearchText) { text in
      if let text { query = text; focused = true; AppModel.shared.debugSearchText = nil }
    }
  }

  // MARK: Campo de busca

  /// Campo + "Cancelar" (rosa) enquanto o campo está focado.
  private var searchRow: some View {
    HStack(spacing: 12) {
      searchField
      if focused {
        Button {
          Haptics.light()
          cancelSearch()
        } label: {
          Text(L("Cancelar"))
            .font(Theme.font(16))
            .foregroundStyle(Theme.accent)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .transition(.move(edge: .trailing).combined(with: .opacity))
      }
    }
    .animation(.easeOut(duration: 0.2), value: focused)
  }

  /// Limpa o texto, volta ao modo normal e tira o foco (o teclado fecha e o dock volta).
  private func cancelSearch() {
    query = ""
    committedQuery = ""
    suppressSuggestions = false
    suggestions = []
    scope = .all
    focused = false
  }

  /// Busca por letra sempre à vista (antes era o botão "Letra" da barra da tela inicial).
  private var lyricsPill: some View {
    HStack(spacing: 0) {
      PrismChip(title: L("Buscar por letra"), systemImage: "quote.bubble.fill", active: scope == .lyrics) {
        scope = scope == .lyrics ? .all : .lyrics
        focused = true
      }
      Spacer(minLength: 0)
    }
  }

  private var searchField: some View {
    HStack(spacing: 10) {
      Image(systemName: scope == .lyrics ? "quote.bubble.fill" : "magnifyingglass")
        .font(.system(size: 16, weight: .semibold))
        .foregroundStyle(scope == .lyrics ? Theme.accent : Theme.secondary)
      TextField(scope == .lyrics ? L("Digite um verso da música…") : L("Música, artista ou letra"), text: $query)
        .font(Theme.font(16))
        .foregroundStyle(Theme.text)
        .focused($focused)
        .submitLabel(.search)
        .autocorrectionDisabled()
        .textInputAutocapitalization(.never)
        .onSubmit {
          let clean = trimmed
          committedQuery = clean
          suppressSuggestions = true
          rememberQuery(clean)
          focused = false
        }
      if !query.isEmpty {
        Button {
          Haptics.light()
          query = ""
          committedQuery = ""
          suppressSuggestions = false
          suggestions = []
          focused = true
        } label: {
          Image(systemName: "xmark.circle.fill")
            .font(.system(size: 17))
            .foregroundStyle(Theme.tertiary)
            .frame(width: 30, height: 40)
            .contentShape(Rectangle())
        }
        .accessibilityLabel(L("Limpar busca"))
      }
    }
    .padding(.horizontal, 18)
    .frame(height: 50)
    .glassCapsule()
    .overlay(Capsule().stroke(Theme.accent.opacity(0.9), lineWidth: 1.2).opacity(focused ? 1 : 0))
    .animation(.easeOut(duration: 0.18), value: focused)
  }

  // MARK: Buscas recentes (chave lume.search.recent.v1)

  /// Termo digitado e confirmado (Enter ou sugestão): vira item "busca" (ou "busca por letra" no modo letra).
  private func rememberQuery(_ term: String) {
    let clean = term.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !clean.isEmpty else { return }
    recents.add(.query(clean, lyrics: scope == .lyrics))
    store.addSearchTerm(clean)
  }

  /// Algo foi aberto/tocado a partir da busca.
  private func remember(_ item: RecentSearchItem) {
    recents.add(item)
    if !trimmed.isEmpty { store.addSearchTerm(trimmed) }
  }

  private func openRecent(_ item: RecentSearchItem) {
    Haptics.light()
    switch item.kind {
    case .artist:
      focused = false
      app.push(.artist(item.title, item.deezerId))
    case .track:
      focused = false
      if let t = item.track { player.playSingle(t, fallbackList: [t]) }
    case .album:
      focused = false
      if let a = item.album { app.push(.album(a)) }
    case .playlist:
      focused = false
      if let pl = item.playlist { app.push(.remotePlaylist(pl)) }
    case .query, .lyrics:
      scope = item.kind == .lyrics ? .lyrics : .all
      committedQuery = item.title
      suppressSuggestions = true
      query = item.title
      focused = false
    }
    recents.add(item)
  }

  private func recentSubtitle(_ item: RecentSearchItem) -> String {
    switch item.kind {
    case .artist: return L("Artista")
    case .track: return item.subtitle.isEmpty ? L("Música") : L("Música · {0}", item.subtitle)
    case .album: return item.subtitle.isEmpty ? L("Álbum") : L("Álbum · {0}", item.subtitle)
    case .playlist: return L("Playlist")
    case .lyrics: return L("Busca por letra")
    case .query: return L("Busca")
    }
  }

  @ViewBuilder
  private func recentThumb(_ item: RecentSearchItem) -> some View {
    switch item.kind {
    case .artist:
      Group {
        if item.imageURL.isEmpty {
          ArtistAvatar(name: item.title, size: 46)
        } else {
          ArtworkImage(url: item.imageURL, cornerRadius: 23, maxPixel: 160, placeholderIcon: "person.fill")
        }
      }
      .frame(width: 46, height: 46)
      .clipShape(Circle())
      .overlay(Circle().stroke(Theme.hairline, lineWidth: 0.5))
    case .track:
      if let t = item.track {
        TrackArtwork(track: t, cornerRadius: 8, maxPixel: 160)
          .frame(width: 46, height: 46)
      } else {
        ArtworkImage(url: item.imageURL, cornerRadius: 8, maxPixel: 160)
          .frame(width: 46, height: 46)
      }
    case .album, .playlist:
      ArtworkImage(url: item.imageURL, cornerRadius: 8, maxPixel: 160)
        .frame(width: 46, height: 46)
    case .lyrics, .query:
      Image(systemName: item.kind == .lyrics ? "quote.bubble.fill" : "magnifyingglass")
        .font(.system(size: 17, weight: .semibold))
        .foregroundStyle(item.kind == .lyrics ? Theme.accent : Theme.secondary)
        .frame(width: 46, height: 46)
        .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Theme.fillStrong))
    }
  }

  private var recentsSection: some View {
    let all = recents.items
    let shown = showAllRecents ? all : Array(all.prefix(5))
    return VStack(alignment: .leading, spacing: 6) {
      HStack(alignment: .firstTextBaseline) {
        Text(L("Buscas recentes"))
          .font(Theme.font(20, .bold))
          .foregroundStyle(Theme.text)
          .accessibilityAddTraits(.isHeader)
        Spacer()
        Button {
          Haptics.light()
          withAnimation(.snappy) {
            recents.clear()
            store.searchHistory.removeAll()
            store.save()
          }
        } label: {
          Text(L("Limpar"))
            .font(Theme.font(14, .medium))
            .foregroundStyle(Theme.secondary)
            .frame(minHeight: 32)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
      .padding(.horizontal, 20)

      VStack(spacing: 0) {
        ForEach(shown) { item in
          HStack(spacing: 12) {
            recentThumb(item)
            VStack(alignment: .leading, spacing: 2) {
              Text(item.title)
                .font(Theme.font(16, .semibold))
                .foregroundStyle(Theme.text)
                .lineLimit(1)
              Text(recentSubtitle(item))
                .font(Theme.font(13))
                .foregroundStyle(Theme.secondary)
                .lineLimit(1)
            }
            Spacer(minLength: 6)
            Button {
              Haptics.light()
              withAnimation(.snappy) { recents.remove(item) }
            } label: {
              Image(systemName: "xmark")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(Theme.tertiary)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L("Remover {0}", item.title))
          }
          .frame(minHeight: 56)
          .padding(.horizontal, 20)
          .contentShape(Rectangle())
          .onTapGesture { openRecent(item) }
        }
      }

      if all.count > 5 && !showAllRecents {
        Button {
          Haptics.light()
          withAnimation(.snappy) { showAllRecents = true }
        } label: {
          Text(L("Ver tudo"))
            .font(Theme.font(14, .medium))
            .foregroundStyle(Theme.secondary)
            .frame(minHeight: 36)
            .padding(.horizontal, 20)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
    }
  }

  // MARK: Em alta nas buscas: nome curto

  private struct HotSearch: Identifiable {
    let full: String
    let short: String
    var id: String { full }
  }

  /// Tira " (feat. …)", " (with …)", " (part. …)" e " [..]" do texto exibido (a busca usa o nome completo).
  static func shortName(_ full: String) -> String {
    var t = full
    t = t.replacingOccurrences(
      of: #"\s*[\(\[]\s*(?:feat|ft|with|part|participa[çc][ãa]o)\b[^\)\]]*[\)\]]?"#,
      with: "", options: [.regularExpression, .caseInsensitive])
    t = t.replacingOccurrences(of: #"\s+[-–]\s*(?:feat|ft)\b.*$"#, with: "", options: [.regularExpression, .caseInsensitive])
    t = t.replacingOccurrences(of: #"\s*\[[^\]]*\]?"#, with: "", options: .regularExpression)
    t = t.trimmingCharacters(in: .whitespacesAndNewlines)
    return t.isEmpty ? full : t
  }

  private var chips: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 8) {
        ForEach(Scope.allCases) { s in
          PrismChip(title: s.label, active: scope == s) { scope = s }
        }
      }
      .padding(.vertical, 4)
    }
    .scrollClipDisabled()
  }

  // MARK: Sugestões ao vivo

  private var visibleSuggestions: [String] {
    let qLower = trimmed.lowercased()
    return suggestions.uniqued().filter { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() != qLower }.prefix(6).map { $0 }
  }

  private var suggestionsBlock: some View {
    let list = visibleSuggestions
    return VStack(spacing: 0) {
      ForEach(Array(list.enumerated()), id: \.element) { idx, sug in
        HStack(spacing: 0) {
          Button {
            Haptics.light()
            committedQuery = sug
            suppressSuggestions = true
            query = sug
            rememberQuery(sug)
            focused = false
          } label: {
            HStack(spacing: 12) {
              Image(systemName: "magnifyingglass")
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(Theme.secondary)
                .frame(width: 22)
              Text(sug)
                .font(Theme.font(15.5))
                .foregroundStyle(Theme.text)
                .lineLimit(1)
              Spacer(minLength: 8)
            }
            .frame(minHeight: 46)
            .padding(.leading, 16)
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)

          Button {
            Haptics.light()
            committedQuery = ""
            suppressSuggestions = false
            query = sug + " "
            focused = true
          } label: {
            Image(systemName: "arrow.up.left")
              .font(.system(size: 13, weight: .semibold))
              .foregroundStyle(Theme.tertiary)
              .frame(width: 44, height: 46)
              .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityLabel(L("Completar busca com {0}", sug))
        }
        if idx < list.count - 1 {
          Divider().overlay(Theme.hairline).padding(.leading, 50)
        }
      }
    }
    .glass(26, tint: Theme.sky.opacity(0.1))
    .padding(.horizontal, 20)
  }

  // MARK: Estado Vazio

  @ViewBuilder
  private var idleContent: some View {
    if !recents.items.isEmpty {
      recentsSection
    }

    if let feed = app.feed, !feed.topBrazil.isEmpty {
      let hot: [HotSearch] = {
        var seen = Set<String>()
        var out: [HotSearch] = []
        for tr in feed.topBrazil.prefix(10).uniqueById() {
          let short = Self.shortName(tr.title)
          if seen.insert(short.lowercased()).inserted { out.append(HotSearch(full: tr.title, short: short)) }
        }
        return Array(out.prefix(8))
      }()
      VStack(alignment: .leading, spacing: 10) {
        SectionHeader(title: L("Em alta nas buscas"))
        WrapLayout(spacing: 8, lineSpacing: 10) {
          ForEach(hot) { item in
            Button {
              Haptics.light()
              committedQuery = item.full
              suppressSuggestions = true
              query = item.full
              focused = false
            } label: {
              HStack(spacing: 6) {
                Image(systemName: "arrow.up.right")
                  .font(.system(size: 11, weight: .bold))
                  .foregroundStyle(Theme.secondary)
                Text(item.short)
                  .font(Theme.font(14.5, .medium))
                  .foregroundStyle(Theme.text)
                  .lineLimit(1)
              }
              .padding(.horizontal, 14)
              .frame(height: 38)
              .background(Capsule().fill(Theme.fillStrong.opacity(0.7)))
              .overlay(Capsule().stroke(Theme.hairline, lineWidth: 0.7))
              .contentShape(Capsule())
            }
            .buttonStyle(PressableStyle(scale: 0.96))
          }
        }
        .padding(.horizontal, 20)
      }
    }

    VStack(alignment: .leading, spacing: 14) {
      SectionHeader(title: L("Navegar por categorias"))
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
          ForEach(BrowseTab.allCases) { tab in
            PrismChip(title: tab.label, active: browseTab == tab) { browseTab = tab }
          }
        }
        .padding(.horizontal, 20)
      }
      .scrollClipDisabled()

      switch browseTab {
      case .genres:
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
          ForEach(MusicGenre.local + MusicGenre.shown) { g in GenreCard(genre: g) }
        }
        .padding(.horizontal, 20)
      case .moods:
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
          ForEach(MoodCategory.activities) { m in MoodCard(mood: m) }
        }
        .padding(.horizontal, 20)
      case .countries:
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
          ForEach(ChartCountry.all) { c in CountryFlagCard(country: c, width: nil) }
        }
        .padding(.horizontal, 20)
      case .decades:
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
          ForEach(MoodCategory.decades) { m in MoodCard(mood: m) }
        }
        .padding(.horizontal, 20)
      }
    }
  }

  // MARK: Resultados

  @ViewBuilder
  private var resultsContent: some View {
    if !hasResults {
      if loading || resultsFor != trimmed {
        ProgressView()
          .controlSize(.large)
          .frame(maxWidth: .infinity)
          .padding(.top, 60)
      } else {
        EmptyStateView(icon: "magnifyingglass", title: L("Nada encontrado"), message: L("Não achamos resultados para “{0}”. Confira a grafia ou tente outro termo.", trimmed))
          .padding(.top, 20)
      }
    } else {
      switch scope {
      case .all: allResults
      case .songs: songsList(songs)
      case .artists: artistsGrid
      case .albums: albumsGrid
      case .playlists: playlistsGrid
      case .lyrics: lyricsList
      }
    }
  }

  @ViewBuilder
  private var allResults: some View {
    if let best = bestResult { bestCard(best) }

    if !songs.isEmpty {
      VStack(alignment: .leading, spacing: 8) {
        SectionHeader(title: L("Músicas"), actionLabel: songs.count > 6 ? L("Ver tudo") : nil, action: songs.count > 6 ? { scope = .songs } : nil)
        VStack(spacing: 0) {
          ForEach(songs.prefix(6).uniqueById()) { tr in
            TrackRow(track: tr, queue: songs) {
              remember(.track(tr))
              player.playSingle(tr, fallbackList: songs)
            }
          }
        }
        .padding(.horizontal, 20)
      }
    }

    if !artists.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Artistas"), actionLabel: artists.count > 3 ? L("Ver tudo") : nil, action: artists.count > 3 ? { scope = .artists } : nil)
        HRow(spacing: 16) {
          ForEach(artists.uniqueById()) { a in
            ArtistBubble(name: a.name, pictureURL: a.pictureURL, deezerId: a.deezerId)
              .simultaneousGesture(TapGesture().onEnded { remember(.artist(a)) })
          }
        }
      }
    }

    if !albums.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Álbuns"), actionLabel: albums.count > 2 ? L("Ver tudo") : nil, action: albums.count > 2 ? { scope = .albums } : nil)
        HRow {
          ForEach(albums.uniqueById()) { a in
            AlbumTile(album: a, width: 150)
              .simultaneousGesture(TapGesture().onEnded { remember(.album(a)) })
          }
        }
      }
    }

    if !playlists.isEmpty {
      VStack(alignment: .leading, spacing: 12) {
        SectionHeader(title: L("Playlists"), actionLabel: playlists.count > 2 ? L("Ver tudo") : nil, action: playlists.count > 2 ? { scope = .playlists } : nil)
        HRow {
          ForEach(playlists.uniqueById()) { pl in
            RemotePlaylistCard(playlist: pl)
              .simultaneousGesture(TapGesture().onEnded { remember(.playlist(pl)) })
          }
        }
      }
    }

    if !lyricHits.isEmpty {
      VStack(alignment: .leading, spacing: 10) {
        SectionHeader(title: L("Trechos de letras"), actionLabel: lyricHits.count > 3 ? L("Ver tudo") : nil, action: lyricHits.count > 3 ? { scope = .lyrics } : nil)
        VStack(spacing: 10) {
          ForEach(lyricHits.prefix(3).uniqueById()) { hit in
            lyricHitCard(hit)
          }
        }
        .padding(.horizontal, 20)
      }
    }
  }

  private func songsList(_ list: [Track]) -> some View {
    VStack(spacing: 0) {
      ForEach(list.uniqueById()) { tr in
        TrackRow(track: tr, queue: list) {
          remember(.track(tr))
          player.playSingle(tr, fallbackList: list)
        }
      }
    }
    .padding(.horizontal, 20)
  }

  @ViewBuilder
  private var artistsGrid: some View {
    if artists.isEmpty {
      EmptyStateView(icon: "music.mic", title: L("Nenhum artista"), message: L("Não encontramos artistas para essa busca."))
    } else {
      LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 22) {
        ForEach(artists.uniqueById()) { a in
          ArtistBubble(name: a.name, pictureURL: a.pictureURL, deezerId: a.deezerId, size: 96)
            .simultaneousGesture(TapGesture().onEnded { remember(.artist(a)) })
        }
      }
      .padding(.horizontal, 16)
    }
  }

  @ViewBuilder
  private var albumsGrid: some View {
    if albums.isEmpty {
      EmptyStateView(icon: "square.stack", title: L("Nenhum álbum"), message: L("Não encontramos álbuns para essa busca."))
    } else {
      LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], spacing: 20) {
        ForEach(albums.uniqueById()) { a in
          GeometryReader { g in
            AlbumTile(album: a, width: g.size.width)
          }
          .aspectRatio(0.84, contentMode: .fit)
          .simultaneousGesture(TapGesture().onEnded { remember(.album(a)) })
        }
      }
      .padding(.horizontal, 20)
    }
  }

  @ViewBuilder
  private var playlistsGrid: some View {
    if playlists.isEmpty {
      EmptyStateView(icon: "music.note.list", title: L("Nenhuma playlist"), message: L("Não encontramos playlists para essa busca."))
    } else {
      LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], spacing: 20) {
        ForEach(playlists.uniqueById()) { pl in
          GeometryReader { g in
            RemotePlaylistCard(playlist: pl, width: g.size.width)
          }
          .aspectRatio(0.80, contentMode: .fit)
          .simultaneousGesture(TapGesture().onEnded { remember(.playlist(pl)) })
        }
      }
      .padding(.horizontal, 20)
    }
  }

  @ViewBuilder
  private var lyricsList: some View {
    if lyricHits.isEmpty {
      EmptyStateView(icon: "quote.bubble", title: L("Nenhuma letra encontrada"), message: L("Digite algumas palavras exatas de um verso da música."))
    } else {
      VStack(spacing: 12) {
        ForEach(lyricHits.uniqueById()) { hit in
          lyricHitCard(hit)
        }
      }
      .padding(.horizontal, 20)
    }
  }

  private func lyricHitCard(_ hit: LyricSearchHit) -> some View {
    Button {
      Haptics.medium()
      recents.add(.query(trimmed, lyrics: true))
      store.addSearchTerm(trimmed)
      player.playSingle(hit.track, fallbackList: lyricHits.map(\.track))
    } label: {
      HStack(spacing: 12) {
        TrackArtwork(track: hit.track, cornerRadius: 10, maxPixel: 200)
          .frame(width: 54, height: 54)
        VStack(alignment: .leading, spacing: 3) {
          Text(hit.track.title)
            .font(Theme.font(15.5, .semibold))
            .foregroundStyle(Theme.text)
            .lineLimit(1)
          Text(hit.track.artist)
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
          if !hit.snippet.isEmpty {
            Text("“\(hit.snippet)”")
              .font(Theme.font(12.5, .medium))
              .foregroundStyle(Theme.accent)
              .lineLimit(2)
          }
        }
        Spacer(minLength: 4)
        Image(systemName: "play.fill")
          .font(.system(size: 13, weight: .bold))
          .foregroundStyle(Theme.text)
          .frame(width: 34, height: 34)
          .glassCircle()
      }
      .padding(12)
      .frame(maxWidth: .infinity, alignment: .leading)
      .glass(28, tint: Theme.sky.opacity(0.11), interactive: true)
    }
    .buttonStyle(PressableStyle(scale: 0.98))
    .contextMenu { TrackMenuItems(track: hit.track) }.trackSwipe(hit.track)
  }

  // MARK: Melhor resultado

  private enum Best {
    case artist(ArtistInfo)
    case song(Track)
  }

  private var bestResult: Best? {
    if let a = artists.first, Self.similar(a.name, trimmed) { return .artist(a) }
    if let s = songs.first { return .song(s) }
    if let a = artists.first { return .artist(a) }
    return nil
  }

  private static func fold(_ s: String) -> String {
    s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "pt_BR"))
      .trimmingCharacters(in: .whitespacesAndNewlines)
  }

  private static func similar(_ name: String, _ q: String) -> Bool {
    let n = fold(name), s = fold(q)
    guard !n.isEmpty, !s.isEmpty else { return false }
    if n == s { return true }
    if s.count >= 3 && (n.hasPrefix(s) || s.hasPrefix(n)) { return true }
    return false
  }

  @ViewBuilder
  private func bestCard(_ best: Best) -> some View {
    VStack(alignment: .leading, spacing: 10) {
      SectionHeader(title: L("Melhor resultado"))
      switch best {
      case .artist(let a):
        Button {
          Haptics.light()
          remember(.artist(a))
          focused = false
          app.push(.artist(a.name, a.deezerId))
        } label: {
          HStack(spacing: 16) {
            ArtworkImage(url: a.pictureURL, cornerRadius: 42, maxPixel: 300, placeholderIcon: "person.fill")
              .frame(width: 84, height: 84)
              .clipShape(Circle())
              .overlay(Circle().stroke(Theme.hairline, lineWidth: 0.5))
            VStack(alignment: .leading, spacing: 3) {
              Text(a.name)
                .font(Theme.font(20, .bold))
                .foregroundStyle(Theme.text)
                .lineLimit(2)
              Text(L("Artista"))
                .font(Theme.font(14))
                .foregroundStyle(Theme.secondary)
            }
            Spacer(minLength: 4)
            Image(systemName: "chevron.forward")
              .font(.system(size: 13, weight: .semibold))
              .foregroundStyle(Theme.tertiary)
          }
          .padding(16)
          .frame(maxWidth: .infinity, alignment: .leading)
          .glass(24, interactive: true)
          .contentShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
        .buttonStyle(PressableStyle(scale: 0.98))
        .padding(.horizontal, 20)
      case .song(let t):
        Button {
          Haptics.medium()
          remember(.track(t))
          focused = false
          player.playSingle(t, fallbackList: songs)
        } label: {
          HStack(spacing: 16) {
            TrackArtwork(track: t, cornerRadius: 14, maxPixel: 300)
              .frame(width: 84, height: 84)
              .lumeShadow(10, y: 6, opacity: 0.5)
            VStack(alignment: .leading, spacing: 3) {
              Text(t.title)
                .font(Theme.font(19, .bold))
                .foregroundStyle(Theme.text)
                .lineLimit(2)
              Text(L("Música · {0}", t.artist))
                .font(Theme.font(14))
                .foregroundStyle(Theme.secondary)
                .lineLimit(1)
            }
            Spacer(minLength: 4)
            Image(systemName: "play.fill")
              .font(.system(size: 16, weight: .bold))
              .foregroundStyle(Theme.onPrism)
              .frame(width: 46, height: 46)
              .background(Circle().fill(Theme.prismDiagonal))
              .overlay(Circle().stroke(.white.opacity(0.5), lineWidth: 0.8))
          }
          .padding(16)
          .frame(maxWidth: .infinity, alignment: .leading)
          .glass(24, interactive: true)
          .contentShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
        .buttonStyle(PressableStyle(scale: 0.98)).trackSwipe(t)
        .padding(.horizontal, 20)
      }
    }
  }

  // MARK: Busca com debounce + sugestões instantâneas

  private func runSearch() async {
    let q = trimmed
    if q.isEmpty {
      songs = []; artists = []; albums = []; playlists = []; lyricHits = []; suggestions = []
      loading = false
      resultsFor = ""
      return
    }
    loading = true

    // 1. Sugestões instantâneas aparecem rápido e permanecem visíveis até o usuário escolher uma ou confirmar a busca.
    let sugJob = Task { () -> [String] in
      try? await Task.sleep(for: .milliseconds(110))
      guard !Task.isCancelled else { return [] }
      return await SearchService.shared.suggestions(q)
    }
    Task { @MainActor in
      let foundSug = await sugJob.value
      guard !Task.isCancelled, self.trimmed == q else { return }
      if !foundSug.isEmpty || self.suggestions.isEmpty {
        self.suggestions = foundSug
      }
    }

    try? await Task.sleep(for: .milliseconds(340))
    if Task.isCancelled { sugJob.cancel(); return }

    // Limpa resultados obsoletos antes de iniciar a nova busca.
    songs = []; artists = []; albums = []; playlists = []; lyricHits = []
    resultsFor = ""

    // 2. Publica cada fonte assim que responder (músicas/artistas/álbuns não ficam presos esperando letra).
    await withTaskGroup(of: Void.self) { group in
      group.addTask {
        let foundSongs = await MusicEngine.shared.searchSongs(query: q, limit: 25)
        await MainActor.run {
          guard !Task.isCancelled, self.trimmed == q else { return }
          self.songs = foundSongs
          self.resultsFor = q
        }
      }
      group.addTask {
        let foundArtists = await SearchService.shared.artists(q)
        await MainActor.run {
          guard !Task.isCancelled, self.trimmed == q else { return }
          ArtworkStore.shared.register(foundArtists)
          self.artists = foundArtists
          self.resultsFor = q
        }
      }
      group.addTask {
        let foundAlbums = await SearchService.shared.albums(q)
        await MainActor.run {
          guard !Task.isCancelled, self.trimmed == q else { return }
          self.albums = foundAlbums
          self.resultsFor = q
        }
      }
      group.addTask {
        let foundPlaylists = await SearchService.shared.playlists(q, limit: 12)
        await MainActor.run {
          guard !Task.isCancelled, self.trimmed == q else { return }
          self.playlists = foundPlaylists
          self.resultsFor = q
        }
      }
      group.addTask {
        let foundLyrics = await SearchService.shared.searchByLyrics(q)
        await MainActor.run {
          guard !Task.isCancelled, self.trimmed == q else { return }
          self.lyricHits = foundLyrics
          self.resultsFor = q
        }
      }
    }
    if Task.isCancelled { return }
    resultsFor = q
    loading = false
  }
}


// MARK: - Buscas recentes (6.4.0)

/// Item da lista "Buscas recentes": o que a pessoa buscou ou abriu pela busca.
struct RecentSearchItem: Codable, Identifiable, Hashable {
  enum Kind: String, Codable { case query, lyrics, artist, track, album, playlist }

  var kind: Kind
  /// Nome do artista/álbum/música/playlist ou o termo buscado.
  var title: String
  /// Artista (música e álbum). Cru, sem tradução: o tipo mostrado vem de `kind`.
  var subtitle: String = ""
  var imageURL: String = ""
  var deezerId: Int? = nil
  var track: Track? = nil
  var album: AlbumShowcase? = nil
  var playlist: RemotePlaylist? = nil

  var id: String {
    switch kind {
    case .artist: return "artist:\(title.lowercased())"
    case .track: return "track:\(track?.id ?? title.lowercased())"
    case .album: return "album:\(album?.id ?? title.lowercased())"
    case .playlist: return "playlist:\(playlist?.id ?? title.lowercased())"
    case .query: return "query:\(title.lowercased())"
    case .lyrics: return "lyrics:\(title.lowercased())"
    }
  }

  static func query(_ term: String, lyrics: Bool) -> RecentSearchItem {
    RecentSearchItem(kind: lyrics ? .lyrics : .query, title: term)
  }

  static func artist(_ a: ArtistInfo) -> RecentSearchItem {
    RecentSearchItem(kind: .artist, title: a.name, imageURL: a.pictureURL, deezerId: a.deezerId)
  }

  static func track(_ t: Track) -> RecentSearchItem {
    RecentSearchItem(kind: .track, title: t.title, subtitle: t.artist, imageURL: t.artworkURL, track: t)
  }

  static func album(_ a: AlbumShowcase) -> RecentSearchItem {
    var slim = a
    slim.tracks = []   // economiza espaço; a tela do álbum recarrega as faixas
    return RecentSearchItem(kind: .album, title: a.title, subtitle: a.artist, imageURL: a.artworkURL, album: slim)
  }

  static func playlist(_ p: RemotePlaylist) -> RecentSearchItem {
    RecentSearchItem(kind: .playlist, title: p.title, subtitle: p.creator, imageURL: p.artworkURL, playlist: p)
  }
}

/// Guarda até 12 itens em `lume.search.recent.v1` (UserDefaults).
@MainActor
final class RecentSearchStore: ObservableObject {
  static let shared = RecentSearchStore()
  static let key = "lume.search.recent.v1"
  static let limit = 12

  @Published private(set) var items: [RecentSearchItem] = []

  private init() {
    let d = UserDefaults.standard
    if let data = d.data(forKey: Self.key) {
      items = (try? JSONDecoder().decode([RecentSearchItem].self, from: data)) ?? []
    } else {
      // Primeira vez: aproveita os termos que a busca antiga já guardava.
      let old = LibraryStore.shared.searchHistory.uniqued().prefix(Self.limit)
      items = old.map { RecentSearchItem.query($0, lyrics: false) }
      persist()
    }
  }

  func add(_ item: RecentSearchItem) {
    items.removeAll { $0.id == item.id }
    items.insert(item, at: 0)
    if items.count > Self.limit { items = Array(items.prefix(Self.limit)) }
    persist()
  }

  func remove(_ item: RecentSearchItem) {
    items.removeAll { $0.id == item.id }
    persist()
  }

  func clear() {
    items = []
    persist()
  }

  private func persist() {
    if let data = try? JSONEncoder().encode(items) {
      UserDefaults.standard.set(data, forKey: Self.key)
    }
  }
}
