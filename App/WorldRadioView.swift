import SwiftUI

// MARK: - 6.0 · Rádios Ao Vivo (Mundial via radio-browser.info — 59.000+ emissoras open source)

struct RadioStation: Identifiable, Codable, Hashable {
  let id: String           // stationuuid
  let name: String
  let streamURL: String
  let favicon: String
  let country: String
  let countryCode: String
  let state: String
  let tags: String
  let codec: String
  let bitrate: Int
  let votes: Int

  var displaySubtitle: String {
    let parts = [
      state.isEmpty ? country : "\(state), \(country)",
      firstTags
    ].filter { !$0.isEmpty }
    return parts.isEmpty ? L("Rádio ao vivo") : parts.joined(separator: " · ")
  }

  var firstTags: String {
    tags.split(separator: ",")
      .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
      .filter { !$0.isEmpty && $0.count <= 18 }
      .prefix(2)
      .joined(separator: " · ")
  }

  var badgeText: String {
    let c = codec.isEmpty ? "STREAM" : codec.uppercased()
    return bitrate > 0 ? "\(c) · \(bitrate)k" : c
  }

  /// Converte a rádio num Track compatível com AudioPlayer, Tela de Bloqueio, Widgets e Modo Carro.
  var asTrack: Track {
    Track(
      id: "radio_\(id)",
      videoId: "radio:\(streamURL)",
      title: name,
      artist: state.isEmpty ? (country.isEmpty ? L("Rádio ao vivo") : country) : "\(state) · \(country)",
      album: "\(L("Ao vivo")) · \(badgeText)",
      duration: 0,
      artworkURL: favicon,
      sourceService: "Radio"
    )
  }
}

struct RadioCountryOption: Identifiable, Hashable {
  let id: String        // ISO2 or "WORLD"
  let flag: String
  let name: String
}

struct RadioGenreOption: Identifiable, Hashable {
  let id: String        // tag sent to API (empty = all)
  let label: String
}

actor RadioBrowserService {
  static let shared = RadioBrowserService()

  private let mirrors = [
    "https://de1.api.radio-browser.info",
    "https://fi1.api.radio-browser.info",
    "https://at1.api.radio-browser.info",
  ]
  private var preferredMirrorIndex = 0
  private var cachedStats: (stations: Int, countries: Int)?

  static let countries: [RadioCountryOption] = [
    .init(id: "BR", flag: "🇧🇷", name: "Brasil"),
    .init(id: "WORLD", flag: "🌍", name: "Top Mundial"),
    .init(id: "US", flag: "🇺🇸", name: "EUA"),
    .init(id: "PT", flag: "🇵🇹", name: "Portugal"),
    .init(id: "GB", flag: "🇬🇧", name: "Reino Unido"),
    .init(id: "FR", flag: "🇫🇷", name: "França"),
    .init(id: "ES", flag: "🇪🇸", name: "Espanha"),
    .init(id: "AR", flag: "🇦🇷", name: "Argentina"),
    .init(id: "IT", flag: "🇮🇹", name: "Itália"),
    .init(id: "DE", flag: "🇩🇪", name: "Alemanha"),
    .init(id: "JP", flag: "🇯🇵", name: "Japão"),
  ]

  static let genres: [RadioGenreOption] = [
    .init(id: "", label: "Destaques"),
    .init(id: "sertanejo", label: "Sertanejo"),
    .init(id: "pop", label: "Pop"),
    .init(id: "mpb", label: "MPB"),
    .init(id: "rock", label: "Rock"),
    .init(id: "electronic", label: "Eletrônica"),
    .init(id: "lofi", label: "Lo-Fi"),
    .init(id: "jazz", label: "Jazz"),
    .init(id: "gospel", label: "Gospel"),
    .init(id: "news", label: "Notícias"),
    .init(id: "80s", label: "Anos 80"),
    .init(id: "hiphop", label: "Hip-Hop"),
    .init(id: "classical", label: "Clássica"),
  ]

  func stats() async -> (stations: Int, countries: Int) {
    if let cachedStats { return cachedStats }
    guard let data = await request(path: "/json/stats"),
          let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
          let stations = obj["stations"] as? Int,
          let countries = obj["countries"] as? Int
    else {
      return (59000, 220)
    }
    let res = (max(stations, 50000), max(countries, 200))
    cachedStats = res
    return res
  }

  func stations(countryCode: String, tag: String, query: String, limit: Int = 45) async -> [RadioStation] {
    let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
    var items: [URLQueryItem] = [
      URLQueryItem(name: "limit", value: "\(limit)"),
      URLQueryItem(name: "order", value: "clickcount"),
      URLQueryItem(name: "reverse", value: "true"),
      URLQueryItem(name: "hidebroken", value: "true"),
      URLQueryItem(name: "is_https", value: "true"),
    ]
    if !q.isEmpty {
      items.append(URLQueryItem(name: "name", value: q))
    }
    if countryCode != "WORLD" && !countryCode.isEmpty {
      items.append(URLQueryItem(name: "countrycode", value: countryCode))
    }
    if !tag.isEmpty {
      items.append(URLQueryItem(name: "tag", value: tag))
    }

    var comps = URLComponents()
    comps.path = "/json/stations/search"
    comps.queryItems = items
    guard let path = comps.string, let data = await request(path: path) else { return [] }
    return parseStations(data)
  }

  func registerClick(uuid: String) {
    guard !uuid.isEmpty else { return }
    Task { _ = await self.request(path: "/json/url/\(uuid)") }
  }

  private func request(path: String) async -> Data? {
    for offset in 0..<mirrors.count {
      let idx = (preferredMirrorIndex + offset) % mirrors.count
      guard let url = URL(string: mirrors[idx] + path) else { continue }
      var req = URLRequest(url: url)
      req.setValue("LumeMusic/6.0 (iOS)", forHTTPHeaderField: "User-Agent")
      req.timeoutInterval = 9
      if let (data, resp) = try? await URLSession.shared.data(for: req),
         let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) {
        preferredMirrorIndex = idx
        return data
      }
    }
    return nil
  }

  private func parseStations(_ data: Data) -> [RadioStation] {
    guard let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }
    var seen = Set<String>()
    var out: [RadioStation] = []
    for o in arr {
      guard let uuid = o["stationuuid"] as? String, !uuid.isEmpty else { continue }
      let rawName = ((o["name"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      let url = ((o["url_resolved"] as? String) ?? (o["url"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      guard !rawName.isEmpty, url.lowercased().hasPrefix("https://") else { continue }
      let dedupe = rawName.lowercased() + "|" + url.lowercased()
      guard seen.insert(dedupe).inserted else { continue }
      let favicon = ((o["favicon"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      out.append(RadioStation(
        id: uuid,
        name: rawName,
        streamURL: url,
        favicon: favicon.lowercased().hasPrefix("https://") ? favicon : "",
        country: (o["country"] as? String) ?? "",
        countryCode: (o["countrycode"] as? String) ?? "",
        state: (o["state"] as? String) ?? "",
        tags: (o["tags"] as? String) ?? "",
        codec: (o["codec"] as? String) ?? "",
        bitrate: (o["bitrate"] as? Int) ?? 0,
        votes: (o["votes"] as? Int) ?? 0
      ))
    }
    return out
  }
}

@MainActor
final class RadioFavoritesStore: ObservableObject {
  static let shared = RadioFavoritesStore()

  @Published private(set) var favorites: [RadioStation] = []
  private let key = "lume.favoriteRadios.v1"

  private init() {
    if let data = UserDefaults.standard.data(forKey: key),
       let decoded = try? JSONDecoder().decode([RadioStation].self, from: data) {
      favorites = decoded
    }
  }

  func isFavorite(_ station: RadioStation) -> Bool {
    favorites.contains(where: { $0.id == station.id })
  }

  func toggle(_ station: RadioStation) {
    Haptics.selection()
    if let idx = favorites.firstIndex(where: { $0.id == station.id }) {
      favorites.remove(at: idx)
    } else {
      favorites.insert(station, at: 0)
    }
    if let data = try? JSONEncoder().encode(favorites) {
      UserDefaults.standard.set(data, forKey: key)
    }
  }
}

// MARK: - Cartão elegante de entrada no Início (preservando o visual Liquid Glass)

struct WorldRadioHomeBanner: View {
  @ObservedObject private var app = AppModel.shared

  var body: some View {
    Button {
      Haptics.medium()
      app.push(.worldRadio)
    } label: {
      HStack(spacing: 14) {
        ZStack {
          Circle()
            .fill(Theme.prismDiagonal)
            .frame(width: 50, height: 50)
            .shadow(color: Theme.rose.opacity(0.35), radius: 10, y: 4)
          Image(systemName: "dot.radiowaves.left.and.right")
            .font(.system(size: 22, weight: .bold))
            .foregroundStyle(Theme.onPrism)
        }

        VStack(alignment: .leading, spacing: 3) {
          HStack(spacing: 6) {
            Text(L("Rádios Ao Vivo"))
              .font(Theme.font(16.5, .bold))
              .foregroundStyle(Theme.text)
            HStack(spacing: 4) {
              Circle().fill(Theme.rose).frame(width: 6, height: 6)
              Text(L("AO VIVO"))
                .font(Theme.font(9.5, .heavy))
                .tracking(0.6)
                .foregroundStyle(Theme.rose)
            }
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(Theme.rose.opacity(0.16), in: Capsule())
          }
          Text(L("Mais de 55.000 emissoras em 220+ países · Brasil e mundo"))
            .font(Theme.font(12.5, .medium))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        }

        Spacer(minLength: 4)

        Image(systemName: "chevron.right")
          .font(.system(size: 14, weight: .bold))
          .foregroundStyle(Theme.tertiary)
      }
      .padding(.horizontal, 16)
      .padding(.vertical, 14)
      .glass(24, interactive: true)
      .padding(.horizontal, 20)
    }
    .buttonStyle(PressableStyle(scale: 0.97))
  }
}

// MARK: - Tela Completa de Rádios Mundiais

struct WorldRadioView: View {
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var favs = RadioFavoritesStore.shared
  @ObservedObject private var app = AppModel.shared

  @State private var selectedCountry = "BR"
  @State private var selectedGenre = ""
  @State private var searchText = ""
  @State private var stations: [RadioStation] = []
  @State private var loading = true
  @State private var totalStations = 59000
  @State private var totalCountries = 226
  @State private var searchTask: Task<Void, Never>?

  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 20) {
        // Cabeçalho com estatística ao vivo do Radio Browser
        VStack(alignment: .leading, spacing: 8) {
          HStack(spacing: 8) {
            HStack(spacing: 5) {
              Circle().fill(Theme.rose).frame(width: 7, height: 7)
              Text(L("AO VIVO"))
                .font(Theme.font(11, .heavy))
                .tracking(0.8)
                .foregroundStyle(Theme.rose)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Theme.rose.opacity(0.16), in: Capsule())

            Text(L("{0}+ rádios · {1} países", formatCount(totalStations), totalCountries))
              .font(Theme.font(12, .semibold))
              .foregroundStyle(Theme.secondary)
          }

          Text(L("Ouça emissoras FM e digitais do Brasil e do mundo inteiro, em tempo real."))
            .font(Theme.font(14))
            .foregroundStyle(Theme.secondary)
        }
        .padding(.horizontal, 20)

        // Campo de busca em vidro
        HStack(spacing: 10) {
          Image(systemName: "magnifyingglass")
            .font(.system(size: 16, weight: .semibold))
            .foregroundStyle(Theme.secondary)
          TextField(L("Buscar rádio, cidade ou estilo…"), text: $searchText)
            .font(Theme.font(15))
            .foregroundStyle(Theme.text)
            .autocorrectionDisabled()
            .submitLabel(.search)
            .onSubmit { reload() }
          if !searchText.isEmpty {
            Button {
              searchText = ""
              reload()
            } label: {
              Image(systemName: "xmark.circle.fill")
                .foregroundStyle(Theme.secondary)
            }
            .buttonStyle(.plain)
          }
        }
        .padding(.horizontal, 16)
        .frame(height: 46)
        .glassCapsule()
        .padding(.horizontal, 20)
        .onChange(of: searchText) { _, _ in
          searchTask?.cancel()
          searchTask = Task {
            try? await Task.sleep(for: .milliseconds(380))
            guard !Task.isCancelled else { return }
            await fetchStations()
          }
        }

        // Países
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 8) {
            ForEach(RadioBrowserService.countries) { c in
              let active = selectedCountry == c.id
              Button {
                Haptics.selection()
                selectedCountry = c.id
                reload()
              } label: {
                HStack(spacing: 6) {
                  Text(c.flag)
                  Text(L(c.name))
                    .font(Theme.font(13.5, .semibold))
                }
                .foregroundStyle(active ? Theme.onPrism : Theme.text)
                .padding(.horizontal, 14)
                .frame(height: 36)
                .background { if active { Capsule().fill(Theme.prismDiagonal) } }
                .modifier(RadioChipGlass(enabled: !active))
              }
              .buttonStyle(.plain)
            }
          }
          .padding(.horizontal, 20)
        }

        // Estilos musicais
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 8) {
            ForEach(RadioBrowserService.genres) { g in
              let active = selectedGenre == g.id
              Button {
                Haptics.selection()
                selectedGenre = g.id
                reload()
              } label: {
                Text(L(g.label))
                  .font(Theme.font(13, .semibold))
                  .foregroundStyle(active ? Theme.accent : Theme.secondary)
                  .padding(.horizontal, 13)
                  .frame(height: 32)
                  .background(
                    Capsule().fill(active ? Theme.accent.opacity(0.18) : Theme.fill)
                  )
                  .overlay(Capsule().stroke(active ? Theme.accent.opacity(0.45) : Theme.hairline, lineWidth: 0.8))
              }
              .buttonStyle(.plain)
            }
          }
          .padding(.horizontal, 20)
        }

        // Favoritas de rádio
        if !favs.favorites.isEmpty && searchText.isEmpty {
          VStack(alignment: .leading, spacing: 10) {
            SectionHeader(title: L("Suas rádios favoritas"))
            ScrollView(.horizontal, showsIndicators: false) {
              HStack(spacing: 12) {
                ForEach(favs.favorites) { st in
                  Button { playStation(st, in: favs.favorites) } label: {
                    VStack(spacing: 8) {
                      RadioLogo(url: st.favicon, size: 58)
                      Text(st.name)
                        .font(Theme.font(12.5, .semibold))
                        .foregroundStyle(Theme.text)
                        .lineLimit(1)
                    }
                    .frame(width: 96)
                    .padding(.vertical, 12)
                    .padding(.horizontal, 8)
                    .glass(20, interactive: true)
                  }
                  .buttonStyle(PressableStyle(scale: 0.96))
                }
              }
              .padding(.horizontal, 20)
            }
          }
        }

        // Lista de emissoras
        VStack(alignment: .leading, spacing: 10) {
          SectionHeader(
            title: searchText.isEmpty ? L("Emissoras ao vivo") : L("Resultados da busca"),
            subtitle: loading ? L("Sintonizando…") : L("{0} estações prontas para tocar", stations.count)
          )

          if loading {
            VStack(spacing: 10) {
              ForEach(0..<6, id: \.self) { _ in
                SoftBlock(height: 70, radius: 20)
              }
            }
            .padding(.horizontal, 20)
          } else if stations.isEmpty {
            EmptyStateView(
              icon: "dot.radiowaves.left.and.right",
              title: L("Nenhuma emissora encontrada"),
              message: L("Tente outro nome, país ou estilo musical.")
            )
            .padding(.top, 20)
          } else {
            LazyVStack(spacing: 10) {
              ForEach(stations) { st in
                stationRow(st)
              }
            }
            .padding(.horizontal, 20)
          }
        }

        Text(L("Catálogo aberto via Radio Browser (radio-browser.info)"))
          .font(Theme.font(11.5))
          .foregroundStyle(Theme.tertiary)
          .frame(maxWidth: .infinity)
          .padding(.top, 8)
      }
      .padding(.top, 8)
      .padding(.bottom, 16)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L("Rádios Ao Vivo"), alwaysShowTitle: true)
    .task {
      async let st = RadioBrowserService.shared.stats()
      await fetchStations()
      let s = await st
      totalStations = s.stations
      totalCountries = s.countries
    }
  }

  private func stationRow(_ st: RadioStation) -> some View {
    let isCurrent = player.currentTrack?.id == "radio_\(st.id)"
    let isFav = favs.isFavorite(st)
    return HStack(spacing: 12) {
      RadioLogo(url: st.favicon, size: 50)
      VStack(alignment: .leading, spacing: 3) {
        HStack(spacing: 6) {
          Text(st.name)
            .font(Theme.font(15.5, .bold))
            .foregroundStyle(isCurrent ? Theme.accent : Theme.text)
            .lineLimit(1)
          if isCurrent {
            Image(systemName: "waveform")
              .font(.system(size: 12, weight: .bold))
              .foregroundStyle(Theme.accent)
              .symbolEffect(.variableColor.iterative, isActive: player.isPlaying)
          }
        }
        Text(st.displaySubtitle)
          .font(Theme.font(12.5))
          .foregroundStyle(Theme.secondary)
          .lineLimit(1)
        Text(st.badgeText)
          .font(Theme.font(10.5, .semibold))
          .foregroundStyle(Theme.tertiary)
      }
      Spacer(minLength: 4)
      Button {
        favs.toggle(st)
      } label: {
        Image(systemName: isFav ? "heart.fill" : "heart")
          .font(.system(size: 17, weight: .semibold))
          .foregroundStyle(isFav ? Theme.rose : Theme.secondary)
          .frame(width: 40, height: 40)
          .contentShape(Circle())
      }
      .buttonStyle(.plain)
    }
    .padding(.horizontal, 14)
    .padding(.vertical, 10)
    .glass(20, interactive: true)
    .overlay(
      RoundedRectangle(cornerRadius: 20, style: .continuous)
        .stroke(isCurrent ? Theme.accent.opacity(0.6) : .clear, lineWidth: 1.2)
    )
    .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    .onTapGesture { playStation(st, in: stations) }
  }

  private func playStation(_ st: RadioStation, in list: [RadioStation]) {
    Haptics.medium()
    Task { await RadioBrowserService.shared.registerClick(uuid: st.id) }
    let tracks = list.map(\.asTrack)
    player.play(st.asTrack, in: tracks, context: "Rádio · \(st.country.isEmpty ? L("Ao vivo") : st.country)")
    if !app.showCarMode {
      app.showPlayer = true
    }
  }

  private func reload() {
    searchTask?.cancel()
    searchTask = Task { await fetchStations() }
  }

  private func fetchStations() async {
    loading = true
    let list = await RadioBrowserService.shared.stations(countryCode: selectedCountry, tag: selectedGenre, query: searchText)
    guard !Task.isCancelled else { return }
    stations = list
    loading = false
  }

  private func formatCount(_ n: Int) -> String {
    let rounded = (n / 1000) * 1000
    let nf = NumberFormatter()
    nf.numberStyle = .decimal
    nf.groupingSeparator = "."
    return nf.string(from: NSNumber(value: rounded)) ?? "\(rounded)"
  }
}

private struct RadioLogo: View {
  let url: String
  let size: CGFloat

  var body: some View {
    Group {
      if !url.isEmpty {
        ArtworkImage(url: url, cornerRadius: 12, maxPixel: 200, placeholderIcon: "dot.radiowaves.left.and.right")
      } else {
        ZStack {
          RoundedRectangle(cornerRadius: 12, style: .continuous)
            .fill(Theme.prismDiagonal.opacity(0.85))
          Image(systemName: "dot.radiowaves.left.and.right")
            .font(.system(size: size * 0.42, weight: .bold))
            .foregroundStyle(Theme.onPrism)
        }
      }
    }
    .frame(width: size, height: size)
    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
  }
}

private struct RadioChipGlass: ViewModifier {
  let enabled: Bool
  func body(content: Content) -> some View {
    if enabled { content.glassCapsule(interactive: true) } else { content }
  }
}
