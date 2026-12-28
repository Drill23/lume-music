import Combine
import Foundation
import SwiftUI

// MARK: - Lume DNA (6.5): Algoritmo Pessoal de Descoberta Inédita + Modão vs Universitário

/// Subgênero dedicado para Sertanejo (separa Modão & Raiz do Sertanejo Universitário).
enum SertanejoSubgenre: String, CaseIterable, Identifiable {
  case all = "all"
  case modao = "modao"
  case universitario = "universitario"

  var id: String { rawValue }

  var title: String {
    switch self {
    case .all: return L("Todos")
    case .modao: return L("Modão & Raiz")
    case .universitario: return L("Universitário")
    }
  }

  var shortBadge: String {
    switch self {
    case .all: return L("Sertanejo")
    case .modao: return L("Modão & Raiz")
    case .universitario: return L("Universitário")
    }
  }
}

/// Uma faixa recomendada pelo Lume DNA com o motivo personalizado da escolha.
struct DNADiscoveryItem: Identifiable, Hashable {
  let track: Track
  let genreId: String
  let badge: String
  let reason: String
  var id: String { track.id }
}

/// Filtro de estilo dentro da aba "Feito para [Nome]".
struct DNAFilterChip: Identifiable, Hashable {
  let id: String          // "all", "sertanejo_modao", "sertanejo_univ", ou genre.id
  let title: String
  let icon: String
  let genreId: String?
  let sertanejoSub: SertanejoSubgenre
}

/// Motor local e privado de afinidade musical (Lume DNA).
///
/// Como funciona:
///  1. Cria uma impressão digital acústica normalizada (`titulo|artistaPrincipal`) para CADA faixa já ouvida na conta
///     (histórico, playCounts, curtidas e sessão atual) — mesmo se a mesma música vier de outro álbum ou vídeo,
///     o Lume DNA reconhece que você já ouviu e remove da fila de inéditas.
///  2. Calcula o vetor de afinidade do usuário (estilos do onboarding + artistas mais ouvidos + curtidas + playlists).
///  3. Busca faixas profundas fora do Top 30 repetitivo (playlists editoriais Deezer, buscas temáticas, artistas relacionados)
///     e classifica Sertanejo separadamente em **Modão & Raiz** vs **Sertanejo Universitário**.
@MainActor
final class LumeDNAEngine: ObservableObject {
  static let shared = LumeDNAEngine()

  private static let playedKey = "lume.dna.playedFingerprints.v1"
  private static let maxStoredFingerprints = 4000

  @Published private(set) var playedCount: Int = 0
  private var persistedFingerprints: Set<String> = []
  private var profileGeneration=0
  private var sessionSkippedFingerprints: Set<String> = []
  private var shownOrder: [String] = []
  private var cache: [String: (items: [DNADiscoveryItem], at: Date)] = [:]
  private var cachedChipsKey: String = ""
  private var cachedChips: [DNAFilterChip] = []

  private init() {
    if let saved = UserDefaults.standard.array(forKey: Self.playedKey) as? [String] {
      persistedFingerprints = Set(saved)
      playedCount = persistedFingerprints.count
    }
    hydrateFromLibraryAsync()
  }

  // MARK: - Impressão digital (identidade normalizada de faixa)

  nonisolated private static let bracketSuffixRegex = try! NSRegularExpression(
    pattern: #"\s*[\(\[][^\)\]]*(ao vivo|live|official|video|clipe|audio|lyric|letra|remaster|acustico|acoustic|feat\.?|part\.?|versao|version|edit|radio)[^\)\]]*[\)\]]"#
  )
  nonisolated private static let dashSuffixRegex = try! NSRegularExpression(
    pattern: #"\s*-\s*(ao vivo|live|single|remaster.*|acustico.*)$"#
  )
  nonisolated private static let nonAlnumRegex = try! NSRegularExpression(pattern: #"[^\p{L}\p{N}\p{M}\s]"#)

  nonisolated static func normalizeText(_ raw: String) -> String {
    var s = raw.decomposedStringWithCanonicalMapping
      .replacingOccurrences(of: #"(?<=[a-zA-Z])[\u0300-\u036f]+"#, with: "", options: .regularExpression)
      .precomposedStringWithCanonicalMapping.lowercased()
    // Remove sufixos comuns que duplicam a mesma música ("(Ao Vivo)", "(Official Video)", "[Remastered]", etc.)
    s = bracketSuffixRegex.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: "")
    s = dashSuffixRegex.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: "")
    s = nonAlnumRegex.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: " ")
    return s.split(whereSeparator: { $0.isWhitespace }).joined(separator: " ")
  }

  nonisolated static func fingerprint(title: String, artist: String) -> String {
    let mainArt = LibraryStore.mainArtist(artist)
    return "\(normalizeText(title))|\(normalizeText(mainArt))"
  }

  nonisolated static func fingerprint(for track: Track) -> String {
    fingerprint(title: track.title, artist: track.artist)
  }

  /// 7.0.5: hidrata fora da Main Thread (antes rodava 3 regexes por faixa sincronicamente ao abrir Explorar).
  func hydrateFromLibraryAsync() {
    let store = LibraryStore.shared
    var tracks: [(String, String)] = []
    tracks.reserveCapacity(store.playCounts.count + store.recentIds.count)
    for (id, count) in store.playCounts where count > 0 {
      if let tr = store.tracksById[id] { tracks.append((tr.title, tr.artist)) }
    }
    for id in store.recentIds {
      if let tr = store.tracksById[id] { tracks.append((tr.title, tr.artist)) }
    }
    guard !tracks.isEmpty else { return }
    let generation=profileGeneration
    let existing = persistedFingerprints
    Task.detached(priority: .utility) { [weak self] in
      var fresh: [String] = []
      for (t, a) in tracks {
        let fp = LumeDNAEngine.fingerprint(title: t, artist: a)
        if !existing.contains(fp) { fresh.append(fp) }
      }
      guard !fresh.isEmpty else { return }
      await MainActor.run { [weak self] in
        guard let self,self.profileGeneration==generation else { return }
        let before = self.persistedFingerprints.count
        self.persistedFingerprints.formUnion(fresh)
        if self.persistedFingerprints.count != before {
          self.playedCount = self.persistedFingerprints.count
          self.persistFingerprints()
        }
      }
    }
  }

  func hydrateFromLibrary() {
    hydrateFromLibraryAsync()
  }

  func markPlayed(_ track: Track) {
    let fp = Self.fingerprint(for: track)
    if persistedFingerprints.insert(fp).inserted {
      playedCount = persistedFingerprints.count
      persistFingerprints()
    }
  }

  func exportFingerprints() -> [String] {
    Array(persistedFingerprints.prefix(Self.maxStoredFingerprints))
  }

  func switchLibrary(_ fingerprints:[String]) {
    profileGeneration &+= 1
    persistedFingerprints=Set(fingerprints);playedCount=persistedFingerprints.count
    sessionSkippedFingerprints.removeAll();shownOrder=[];cache.removeAll();cachedChipsKey="";cachedChips=[]
    persistFingerprints()
    hydrateFromLibraryAsync()
  }
  func importFingerprints(_ list: [String]) {
    guard !list.isEmpty else { return }
    persistedFingerprints.formUnion(list)
    playedCount = persistedFingerprints.count
    persistFingerprints()
  }

  private func persistFingerprints() {
    let arr = Array(persistedFingerprints.prefix(Self.maxStoredFingerprints))
    UserDefaults.standard.set(arr, forKey: Self.playedKey)
  }

  /// Retorna `true` se a música já foi reproduzida na conta (por ID OU por título+artista normalizado).
  func hasPlayed(_ track: Track, includeSession: Bool = true) -> Bool {
    let store = LibraryStore.shared
    if (store.playCounts[track.id] ?? 0) > 0 { return true }
    if store.recentIds.contains(track.id) { return true }
    if AudioPlayer.shared.currentTrack?.id == track.id { return true }
    let fp = Self.fingerprint(for: track)
    if persistedFingerprints.contains(fp) { return true }
    if includeSession && sessionSkippedFingerprints.contains(fp) { return true }
    return false
  }

  private func searchCatalog(query: String, timeout: TimeInterval = 5) async -> [Track] {
    let dzUrl = "https://api.deezer.com/search?q=\(DiscNet.enc(query))&limit=24"
    if let json = await DiscNet.json(dzUrl, timeout: timeout) as? [String: Any],
       json["error"] == nil,
       let songs = json["data"] as? [[String: Any]], !songs.isEmpty {
      let tracks = songs.compactMap { DiscoveryService.deezerTrack($0, fallbackArtist: query) }
      if !tracks.isEmpty { return tracks }
    }
    let country = RegionService.storefront
    let itUrl = "https://itunes.apple.com/search?term=\(DiscNet.enc(query))&entity=song&country=\(country)&limit=25"
    guard let obj = await DiscNet.json(itUrl, timeout: timeout) as? [String: Any],
          let results = obj["results"] as? [[String: Any]] else { return [] }
    return results.compactMap { r in
      guard let title = r["trackName"] as? String, !title.isEmpty,
            let artist = r["artistName"] as? String, !artist.isEmpty else { return nil }
      let art = ((r["artworkUrl100"] as? String) ?? "").replacingOccurrences(of: "100x100bb", with: "600x600bb")
      let ms = (r["trackTimeMillis"] as? Double) ?? Double((r["trackTimeMillis"] as? Int) ?? 0)
      return Track(
        title: title,
        artist: artist,
        album: (r["collectionName"] as? String) ?? "",
        duration: ms / 1000.0,
        artworkURL: art,
        sourceService: "iTunes"
      )
    }
  }

  /// Marca temporariamente faixas já exibidas na rodada anterior para o botão "Girar Radar" trazer novidades reais.
  func markShownInRound(_ tracks: [Track]) {
    for track in tracks {
      let key = Self.fingerprint(for: track)
      if sessionSkippedFingerprints.insert(key).inserted { shownOrder.append(key) }
    }
    while shownOrder.count > 240 { sessionSkippedFingerprints.remove(shownOrder.removeFirst()) }
  }

  func resetRoundMemory() {
    sessionSkippedFingerprints.removeAll()
    shownOrder.removeAll()
    cache.removeAll()
  }

  // MARK: - Classificador Sertanejo: Modão & Raiz vs Universitário

  nonisolated private static let modaoArtists: [String] = [
    "chitaozinho", "xororo", "zeze di camargo", "bruno & marrone", "bruno e marrone",
    "milionario", "jose rico", "trio parada dura", "tiao carreiro", "pardinho",
    "leandro & leonardo", "leandro e leonardo", "leonardo", "daniel", "sergio reis",
    "almir sater", "eduardo costa", "gian & giovani", "gian e giovani",
    "mato grosso", "mathias", "joao paulo & daniel", "amado batista",
    "roberta miranda", "rionegro", "rio negro & solimoes", "cezar & paulinho",
    "joao mineiro", "marciano", "gino & geno", "guilherme & santiago",
    "rick & renner", "chrystian & ralf", "christian & ralf", "teodoro & sampaio",
    "pena branca", "xavantinho", "lourenco & lourival", "ze rico", "carmen silva",
    "cesar menotti", "victor & leo", "victor e leo", "as marcianas", "paula fernandes",
    "joao carreiro", "capataz", "jads & jadson", "bruno & barretto", "di paullo & paulino",
    "liu & leu", "tonico & tinoco", "inoezita", "inezita", "moacyr franco"
  ]

  nonisolated private static let modaoKeywords: [String] = [
    "modao", "moda de viola", "raiz", "classico", "viola caipira", "boteco",
    "evidencias", "boate azul", "fio de cabelo", "dormi na praca", "telefone mudo",
    "majestade o sabia", "estrada da vida", "sinonimos", "chalana", "saudade da minha terra",
    "menino da porteira", "chico mineiro", "pagode em brasilia", "galopeira", "cabecinha no ombro"
  ]

  nonisolated private static let universitarioArtists: [String] = [
    "jorge & mateus", "jorge e mateus", "henrique & juliano", "henrique e juliano",
    "gusttavo lima", "marilia mendonca", "ze neto & cristiano", "ze neto e cristiano",
    "maiara & maraisa", "maiara e maraisa", "matheus & kauan", "matheus e kauan",
    "ana castela", "luan santana", "hugo & guilherme", "murilo huff", "simone mendes",
    "simone & simaria", "israel & rodolffo", "gustavo mioto", "guilherme & benuto",
    "lauana prado", "clayton & romario", "ze felipe",
    "luan pereira", "diego & victor hugo", "felipe araujo", "fernando & sorocaba",
    "marcos & belutti", "joao bosco & vinicius", "munhoz & mariano", "pedro paulo & alex",
    "yasmin santos", "dilsinho", "henrique & diego",
    "luiza & maurilio", "zeneto", "leo & raphael", "fred & fabricio", "rayane & rafaela",
    "countrybeat", "traia veia", "matogrosso", "gustavo tubarao"
  ]

  nonisolated static func classifySertanejo(_ track: Track) -> SertanejoSubgenre {
    switch MusicStyle.genre(track) {
    case "sertanejo_modao": return .modao
    case "sertanejo_univ": return .universitario
    default: return .all
    }
  }

  // MARK: - Queries profundas por gênero (para fugir do Top 30 repetitivo)

  private static func deepQueries(for genreId: String, sertanejoSub: SertanejoSubgenre, offset: Int) -> [String] {
    let pool: [String]
    switch genreId {
    case "sertanejo":
      switch sertanejoSub {
      case .modao:
        pool = [
          "modao sertanejo raiz classicos",
          "moda de viola sertanejo antigo melhores",
          "chitaozinho xororo zeze di camargo bruno marrone",
          "milionario jose rico trio parada dura tiao carreiro",
          "sertanejo raiz anos 90 2000 boteco",
          "mato grosso mathias gian giovani joao paulo daniel"
        ]
      case .universitario:
        pool = [
          "sertanejo universitario descobertas novas",
          "sertanejo universitario lado b sucessos",
          "jorge mateus henrique juliano hugo guilherme",
          "ana castela lauana prado murilo huff gustavo mioto",
          "matheus kauan ze neto cristiano clayton romario",
          "agronejo sertanejo novo 2025 2026"
        ]
      case .all:
        pool = [
          "sertanejo descobertas novas brasil",
          "modao sertanejo raiz classicos",
          "sertanejo universitario lado b melhores",
          "sertanejo acustico boteco novidades"
        ]
      }
    case "funk_br":
      pool = [
        "mc hariel mc ryan sp mc ig funk",
        "mc poze do rodo mc cabelinho mc paiva funk",
        "mc livinho mc kevin mc pedrinho funk",
        "mc davI mc don juan mc daniel funk brasil",
        "mc gp mc luuky mc ph funk consciente"
      ]
    case "pagode":
      pool = [
        "grupo menos e mais ferrugem sorrIso maroto pagode",
        "pericles thiaguinho turma do pagode samba",
        "exaltasamba revelacao pixote pagode raiz",
        "dilsinho belo jeito moleque pagode",
        "zeca pagodinho fundo de quintal alcione samba"
      ]
    case "mpb":
      pool = [
        "djavan caetano veloso chico buarque mpb",
        "elis regina marisa monte milton nascimento mpb",
        "seu jorge tim maia gilberto gil mpb",
        "tom jobim vinicius de moraes bossa nova",
        "anavitoria rubel silva maria gadu nova mpb"
      ]
    case "forro":
      pool = [
        "joao gomes nattan mari fernandez piseiro forro",
        "wesley safadao xand aviao tarcisio do acordeon forro",
        "calcinha preta desejos de menina limao com mel forro",
        "falamansa luiz gonzaga dominguinhos forro pe de serra",
        "vitor fernandes baroes da pisadinha ze vaqueiro forro"
      ]
    case "gospel":
      pool = [
        "gabriela rocha aline barros fernandinho louvor gospel",
        "morada isaias saad casa worship gospel brasil",
        "thalles roberto anderson freire midian lima louvor",
        "fhop music drops ina ministerio zoe adoracao",
        "damares eyshila cassiane bruna karla gospel"
      ]
    case "reggae":
      pool = [
        "natiruts maneva planta e raiz reggae brasil",
        "armandinho ponto de equilibrio chimarruts reggae",
        "bob marley peter tosh steel pulse reggae roots",
        "cidade negra edson gomes tribo de jah maskavo reggae",
        "soja sticky fingers damian marley stephen marley reggae",
        "ub40 inner circle sublime alpha blondy reggae"
      ]
    case "rock":
      pool = [
        "queen pink floyd led zeppelin classic rock",
        "nirvana foo fighters red hot chili peppers rock",
        "legiao urbana charlie brown jr capital inicial rock nacional",
        "engenheiros do hawaii paralamas titas cpm 22 rock brasil",
        "linkin park green day pearl jam soundgarden rock"
      ]
    case "pop":
      pool = [
        "dua lipa billie eilish olivia rodrigo pop",
        "taylor swift sabrina carpenter ariana grande pop",
        "ed sheeran harry styles shawn mendes pop",
        "lady gaga katy perry bruno mars pop",
        "luisa sonza iza jao pop brasil"
      ]
    case "hiphop":
      pool = [
        "kendrick lamar drake j cole hip hop rap",
        "eminem 50 cent tupac snoop dogg rap",
        "travis scott metro boomin future trap rap",
        "racionais mcs emicida djonga bk rap nacional",
        "filipe ret l7nnon criolo sabotage rap brasil"
      ]
    case "rnb":
      pool = [
        "sza frank ocean daniel caesar r&b soul",
        "the weeknd usher alicia keys r&b",
        "summer walker giveon brent faiyaz r&b",
        "bryson tiller khalid h.e.r. neo soul r&b",
        "jhene aiko victoria monet miguel r&b"
      ]
    case "eletronica", "electronic":
      pool = [
        "alok vintage culture mochakk house electronic",
        "calvin harris david guetta martin garrix edm",
        "tiesto avicii kygo melodic house electronic",
        "fred again disclosure Rufus du sol electronic",
        "daft punk deadmau5 skrillex electronic dance"
      ]
    case "country":
      pool = [
        "morgan wallen luke combs chris stapleton country",
        "zach bryan tyler childers jelly roll country",
        "shania twain alan jackson george strait country",
        "johnny cash dolly parton willie nelson country",
        "carrie underwood tim mcgraw keith urban country"
      ]
    case "latina", "latin":
      pool = [
        "bad bunny karol g feid reggaeton",
        "j balvin maluma rauw alejandro reggaeton",
        "daddy yankee ozuna nicky jam reggaeton",
        "shakira peso pluma quevedo musica latina",
        "romeo santos marc anthony bachata salsa"
      ]
    case "kpop":
      pool = [
        "bts blackpink stray kids kpop",
        "newjeans seventeen aespa twice kpop",
        "ive le sserafim txt enhypen kpop",
        "exo red velvet itzy jung kook kpop"
      ]
    case "metal":
      pool = [
        "metallica iron maiden megadeth heavy metal",
        "slipknot system of a down korn metal",
        "black sabbath judas priest slayer heavy metal",
        "sepultura angra avenged sevenfold metal",
        "deftones rammstein tool gojira metal"
      ]
    case "indie":
      pool = [
        "arctic monkeys tame impala the neighbourhood indie",
        "lana del rey cigarettes after sex mac demarco indie",
        "clairo mitski phoebe bridgers indie pop",
        "the strokes vampire weekend cage the elephant indie rock",
        "wallows rex orange county men i trust indie"
      ]
    case "jazz":
      pool = [
        "miles davis john coltrane chet baker jazz",
        "ella fitzgerald louis armstrong billie holiday jazz",
        "frank sinatra nina simone norah jones jazz",
        "bill evans herbie hancock kamasi washington jazz"
      ]
    case "classica":
      pool = [
        "beethoven mozart chopin classical piano",
        "vivaldi bach tchaikovsky classical orchestra",
        "debussy rachmaninoff liszt classical",
        "ludovico einaudi max richter olafur arnalds piano"
      ]
    case "soundtrack":
      pool = [
        "hans zimmer john williams movie soundtrack",
        "joe hisaishi ramin djawadi epic score",
        "ludwig goransson howard shore film score",
        "hiroyuki sawano yoko shimomura anime game ost"
      ]
    default:
      let g = MusicGenre.all.first { $0.id == genreId }
      pool = [g?.searchQuery ?? "\(genreId) music", "\(g?.title ?? genreId) melhores musicas"]
    }
    guard !pool.isEmpty else { return [] }
    let start = abs(offset) % pool.count
    var out: [String] = []
    for i in 0..<min(3, pool.count) {
      out.append(pool[(start + i) % pool.count])
    }
    return out
  }

  // MARK: - Perfil de gostos do usuário (TODOS os estilos + afinidade dinâmica por artista)

  nonisolated private static let genreArtistHints: [(genreId: String, keywords: [String])] = [
    ("reggae", ["bob marley", "natiruts", "maneva", "planta e raiz", "armandinho", "ponto de equilibrio", "cidade negra", "chimarruts", "edson gomes", "tribo de jah", "maskavo", "soja", "sublime", "ub40", "damian marley", "stephen marley", "peter tosh", "steel pulse", "sticky fingers", "reggae", "dub", "roots"]),
    ("funk_br", ["mc ", "anitta", "ludmilla", "kevin", "hariel", "ryan sp", "ig ", "livinho", "pedrinho", "poze", "orochi", "matue", "teto", "wiu", "funk", "baile", "mandela"]),
    ("pagode", ["menos e mais", "ferrugem", "pericles", "sorriso maroto", "turma do pagode", "exaltasamba", "belo", "thiaguinho", "dilsinho", "zeca pagodinho", "alcione", "revelacao", "pixote", "jeito moleque", "pagode", "samba"]),
    ("forro", ["joao gomes", "nattan", "mari fernandez", "wesley safadao", "xand aviao", "falamansa", "calcinha preta", "luiz gonzaga", "dominguinhos", "baroes da pisadinha", "tarcisio do acordeon", "vitor fernandes", "forro", "piseiro", "pisadinha", "vaquejada"]),
    ("gospel", ["gabriela rocha", "aline barros", "fernandinho", "morada", "isaias saad", "casa worship", "thalles roberto", "anderson freire", "damares", "eyshila", "midian lima", "hillsong", "elevation worship", "gospel", "louvor", "adoracao", "worship"]),
    ("mpb", ["djavan", "caetano veloso", "chico buarque", "gilberto gil", "elis regina", "marisa monte", "seu jorge", "tim maia", "milton nascimento", "gal costa", "maria bethania", "alceu valenca", "tom jobim", "anavitoria", "rubel", "silva", "mpb", "bossa nova"]),
    ("rock", ["queen", "pink floyd", "led zeppelin", "nirvana", "foo fighters", "red hot chili", "linkin park", "coldplay", "imagine dragons", "legiao urbana", "charlie brown", "capital inicial", "engenheiros do hawaii", "paralamas", "titas", "cpm 22", "pitty", "rock", "punk"]),
    ("metal", ["metallica", "iron maiden", "slipknot", "system of a down", "megadeth", "black sabbath", "avenged sevenfold", "rammstein", "sepultura", "angra", "korn", "deftones", "bring me the horizon", "metal"]),
    ("hiphop", ["eminem", "drake", "kendrick lamar", "travis scott", "kanye west", "tupac", "2pac", "notorious", "50 cent", "snoop dogg", "racionais", "emicida", "djonga", "bk ", "criolo", "sabotage", "filipe ret", "l7nnon", "hip hop", "rap", "trap"]),
    ("eletronica", ["alok", "vintage culture", "calvin harris", "david guetta", "martin garrix", "tiesto", "avicii", "skrillex", "daft punk", "kygo", "marshmello", "fred again", "mochakk", "illenium", "eletronica", "electronic", "house", "techno", "edm", "dance", "phonk"]),
    ("rnb", ["the weeknd", "sza", "frank ocean", "bruno mars", "alicia keys", "usher", "chris brown", "beyonce", "daniel caesar", "h.e.r.", "summer walker", "giveon", "brent faiyaz", "bryson tiller", "khalid", "jhene aiko", "victoria monet", "miguel", "erykah badu", "d'angelo", "mary j blige", "ne-yo", "trey songz", "kehlani", "partynextdoor", "snoh aalegra", "r&b", "rnb", "neo soul"]),
    ("disco_funk", ["kool & the gang", "kool and the gang", "earth wind", "chic", "bee gees", "kc and the sunshine", "donna summer", "gloria gaynor", "village people", "rick james", "commodores", "disco"]),
    ("pop", ["taylor swift", "dua lipa", "billie eilish", "ariana grande", "justin bieber", "ed sheeran", "harry styles", "olivia rodrigo", "sabrina carpenter", "lady gaga", "katy perry", "shawn mendes", "pop"]),
    ("latina", ["bad bunny", "karol g", "j balvin", "maluma", "feid", "daddy yankee", "ozuna", "rauw alejandro", "shakira", "peso pluma", "reggaeton", "salsa", "bachata", "latin"]),
    ("kpop", ["bts", "blackpink", "stray kids", "twice", "newjeans", "seventeen", "aespa", "exo", "jung kook", "lisa", "jennie", "ive", "le sserafim", "k-pop", "kpop"]),
    ("indie", ["arctic monkeys", "tame impala", "lana del rey", "the neighbourhood", "cigarettes after sex", "mac demarco", "clairo", "mitski", "phoebe bridgers", "cage the elephant", "indie", "alt"]),
    ("jazz", ["miles davis", "john coltrane", "frank sinatra", "ella fitzgerald", "louis armstrong", "chet baker", "nina simone", "norah jones", "kamasi washington", "jazz", "blues"]),
    ("classica", ["beethoven", "mozart", "chopin", "bach", "vivaldi", "tchaikovsky", "debussy", "ludovico einaudi", "max richter", "classica", "classical", "orchestra", "sinfonia"]),
    ("country", ["morgan wallen", "luke combs", "chris stapleton", "zach bryan", "shania twain", "johnny cash", "dolly parton", "carrie underwood", "alan jackson", "country"]),
    ("soundtrack", ["hans zimmer", "john williams", "joe hisaishi", "ramin djawadi", "hiroyuki sawano", "soundtrack", "ost", "anime", "theme"])
  ]

  private static func visibleGenres() -> [MusicGenre] {
    RegionService.current == "br" ? MusicGenre.all : MusicGenre.all.filter { $0.group != .brasil }
  }

  /// Extrai os artistas mais ouvidos/curtidos na conta para descoberta dinâmica de QUALQUER estilo (até estilos nichados!).
  func topUserArtists(limit: Int = 6) -> [String] {
    let store = LibraryStore.shared
    var weights: [String: (display: String, score: Double)] = [:]

    func add(_ rawArtist: String, weight: Double) {
      let clean = LibraryStore.mainArtist(rawArtist).trimmingCharacters(in: .whitespacesAndNewlines)
      let key = Self.normalizeText(clean)
      guard key.count >= 2 else { return }
      let cur = weights[key]
      weights[key] = (cur?.display ?? clean, (cur?.score ?? 0) + weight)
    }

    for (id, cnt) in store.playCounts where cnt > 0 {
      if let tr = store.tracksById[id] { add(tr.artist, weight: Double(min(cnt, 25)) * 1.5) }
    }
    for id in store.favoriteIds.prefix(60) {
      if let tr = store.tracksById[id] { add(tr.artist, weight: 4.0) }
    }
    for id in store.recentIds.prefix(50) {
      if let tr = store.tracksById[id] { add(tr.artist, weight: 2.0) }
    }
    for art in store.followedArtists.prefix(30) {
      add(art, weight: 5.0)
    }
    return weights.values.sorted { $0.score > $1.score }.prefix(limit).map(\.display)
  }

  func preferredGenres() -> [MusicGenre] {
    let available = Self.visibleGenres()
    let byId = Dictionary(uniqueKeysWithValues: available.map { ($0.id, $0) })
    var scores: [String: Double] = [:]

    // 1. Gêneros escolhidos no onboarding
    let onboard = (UserDefaults.standard.array(forKey: "lume.onboarding.genres") as? [String]) ?? []
    for id in onboard { scores[id, default: 0] += 8.0 }

    // 2. Artistas e faixas do histórico, playCounts, curtidas e playlists (ponderados por reprodução!)
    let store = LibraryStore.shared
    var weightedTracks: [(Track, Double)] = []
    for (id, cnt) in store.playCounts where cnt > 0 {
      if let tr = store.tracksById[id] { weightedTracks.append((tr, min(Double(cnt), 10.0) * 1.2)) }
    }
    for id in store.favoriteIds.prefix(60) {
      if let tr = store.tracksById[id] { weightedTracks.append((tr, 2.5)) }
    }
    for id in store.recentIds.prefix(50) {
      if let tr = store.tracksById[id] { weightedTracks.append((tr, 1.5)) }
    }

    for (tr, w) in weightedTracks {
      let combined = Self.normalizeText("\(tr.sourceService) \(tr.artist) \(tr.album) \(tr.title)")
      let art = Self.normalizeText(tr.artist)
      if combined.contains("sertanejo") || Self.modaoArtists.contains(where: { art.contains($0) }) || Self.universitarioArtists.contains(where: { art.contains($0) }) {
        scores["sertanejo", default: 0] += 2.2 * w
        continue
      }
      for hint in Self.genreArtistHints {
        if hint.keywords.contains(where: { combined.contains($0) }) {
          scores[hint.genreId, default: 0] += 2.0 * w
          break
        }
      }
    }

    // Artistas seguidos também puxam seu gênero para o topo
    for fa in store.followedArtists {
      let norm = Self.normalizeText(fa)
      if Self.modaoArtists.contains(where: { norm.contains($0) }) || Self.universitarioArtists.contains(where: { norm.contains($0) }) {
        scores["sertanejo", default: 0] += 4.0
      } else {
        for hint in Self.genreArtistHints {
          if hint.keywords.contains(where: { norm.contains($0) }) {
            scores[hint.genreId, default: 0] += 4.0
            break
          }
        }
      }
    }

    var ranked = scores.sorted { $0.value > $1.value }.compactMap { byId[$0.key] }
    let defaults = RegionService.current == "br"
      ? ["sertanejo", "reggae", "funk_br", "pop", "rock", "pagode", "mpb", "forro", "gospel", "eletronica", "rnb", "hiphop", "country", "latina", "indie", "metal", "kpop", "jazz", "classica", "soundtrack"]
      : ["pop", "rock", "reggae", "hiphop", "rnb", "eletronica", "country", "indie", "latina", "metal", "kpop", "jazz", "classica", "soundtrack"]
    for d in defaults {
      if let g = byId[d], !ranked.contains(where: { $0.id == g.id }) {
        ranked.append(g)
      }
    }
    for g in available where !ranked.contains(where: { $0.id == g.id }) {
      ranked.append(g)
    }
    return ranked
  }

  /// Chips disponíveis na aba "Feito para [Nome]": "Mix Para você" (mistura estilos) + TODOS os estilos com Trava de Gênero (Lume GenreLock)!
  func discoveryFilterChips() -> [DNAFilterChip] {
    let store = LibraryStore.shared
    let key = "\(RegionService.current)|\(LumeI18n.currentCode)|\(store.playCounts.count)|\(store.favoriteIds.count)|\(store.followedArtists.count)"
    if key == cachedChipsKey && !cachedChips.isEmpty { return cachedChips }
    var chips: [DNAFilterChip] = [
      DNAFilterChip(id: "all", title: L("Mix Para você"), icon: "sparkles", genreId: nil, sertanejoSub: .all)
    ]
    let ordered = preferredGenres()
    let isBR = RegionService.current == "br"
    var sertanejoAdded = false
    for g in ordered {
      if g.id == "sertanejo" {
        if !sertanejoAdded {
          sertanejoAdded = true
          chips.append(DNAFilterChip(id: "sertanejo_modao", title: L("Modão & Raiz"), icon: "guitars.fill", genreId: "sertanejo", sertanejoSub: .modao))
          chips.append(DNAFilterChip(id: "sertanejo_univ", title: L("Sertanejo Univ."), icon: "music.mic", genreId: "sertanejo", sertanejoSub: .universitario))
        }
      } else {
        chips.append(DNAFilterChip(id: g.id, title: L(g.title), icon: g.icon, genreId: g.id, sertanejoSub: .all))
      }
    }
    if isBR && !sertanejoAdded {
      chips.insert(DNAFilterChip(id: "sertanejo_univ", title: L("Sertanejo Univ."), icon: "music.mic", genreId: "sertanejo", sertanejoSub: .universitario), at: 1)
      chips.insert(DNAFilterChip(id: "sertanejo_modao", title: L("Modão & Raiz"), icon: "guitars.fill", genreId: "sertanejo", sertanejoSub: .modao), at: 1)
    }
    cachedChipsKey = key
    cachedChips = chips
    return chips
  }

  /// Descoberta inédita para QUALQUER estilo livre digitado pela pessoa (ex: "Reggae Roots", "Brega Funk", "Blues", "Lo-Fi", "Phonk").
  func discoverCustomStyle(_ rawStyle: String, seedOffset: Int = 0, limit: Int = 24) async -> [DNADiscoveryItem] {
    let style = rawStyle.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !style.isEmpty else { return [] }
    let cacheKey = "custom|\(Self.normalizeText(style))|\(seedOffset)"
    if let hit = cache[cacheKey], Date().timeIntervalSince(hit.at) < 180 {
      let fresh = hit.items.filter { !hasPlayed($0.track) && !MusicStyle.hidden($0.track) }
      if fresh.count >= min(4, limit) { return Array(fresh.prefix(limit)) }
    }
    let variants = [
      "\(style) melhores musicas descobertas",
      "\(style) novidades 2025 2026",
      "\(style) classicos lado b",
      "\(style) hidden gems"
    ]
    let start = abs(seedOffset) % variants.count
    let queries = (0..<3).map { variants[(start + $0) % variants.count] }
    var pool: [Track] = []
    await withTaskGroup(of: [Track]?.self) { group in
      group.addTask { try? await Task.sleep(for: .seconds(5)); return nil }
      var pending = queries.count + 1
      for q in queries {
        group.addTask { await MusicEngine.shared.searchSongs(query: q, limit: 22) }
      }
      group.addTask {
        let pls = await SearchService.shared.playlists(style, limit: 3)
        var out: [Track] = []
        for pl in pls.prefix(2) {
          let trs = await CatalogExplorerService.shared.playlistTracks(deezerId: pl.deezerId)
          out.append(contentsOf: trs.dropFirst(min(6, trs.count / 4)).prefix(25))
        }
        return out
      }
      for await batch in group {
        guard let batch else { break }
        pool.append(contentsOf: batch)
        pending -= 1
        if pending == 0 { break }
      }
      group.cancelAll()
    }
    let syntheticGenre = MusicGenre(
      id: "custom_\(Self.normalizeText(style))",
      title: style,
      subtitle: style,
      group: .internacional,
      appleGenreId: nil,
      appleCountry: RegionService.current,
      searchQuery: style,
      playlistQuery: style,
      icon: "sparkles",
      hexA: 0xA855F7,
      hexB: 0x06B6D4
    )
    let items = rankAndFilterUnheard(candidates: pool, genre: syntheticGenre, subgenre: .all, seedOffset: seedOffset, limit: limit)
    if !items.isEmpty { cache[cacheKey] = (items, Date()) }
    return items
  }

  // MARK: - Descoberta Inédita dentro de UM gênero (com suporte a Modão vs Universitário)

  func discoverUnheard(for genre: MusicGenre, subgenre: SertanejoSubgenre = .all, seedOffset: Int = 0, limit: Int = 24, mixing: Bool = false) async -> [DNADiscoveryItem] {
    let cacheKey = "genre|\(mixing)|\(limit)|\(genre.id)|\(subgenre.rawValue)|\(seedOffset)"
    if let hit = cache[cacheKey], Date().timeIntervalSince(hit.at) < 180 {
      let fresh = hit.items.filter { !hasPlayed($0.track) && !MusicStyle.hidden($0.track) }
      if fresh.count >= min(12, limit) { return Array(fresh.prefix(limit)) }
    }

    let style: String = {
      switch genre.id {
      case "sertanejo":
        return (subgenre == .modao || (subgenre == .all && seedOffset % 2 == 1)) ? "sertanejo_modao" : "sertanejo_univ"
      case "electronic": return "eletronica"
      case "latin": return "latina"
      default: return genre.id
      }
    }()
    let count = mixing ? 2 : 4
    let names = MusicStyle.radarArtists(style, offset: seedOffset * count)
    let deep = Self.deepQueries(for: genre.id, sertanejoSub: subgenre, offset: seedOffset)
    var seenQ = Set<String>()
    let queries = (Array(names.prefix(count)) + Array(deep.prefix(max(0, count - names.count)))).filter { seenQ.insert($0).inserted }
    let budgetMs = mixing ? 4200 : 5200

    // Never let a short home preview populate the full Radar. Read the validated
    // genre chart in parallel with direct artist searches. Prefer playable hits.
    var pool: [Track] = []
    await withTaskGroup(of: [Track]?.self) { group in
      group.addTask { try? await Task.sleep(for: .milliseconds(budgetMs)); return nil }
      var pending = queries.count
      for (index, q) in queries.enumerated() {
        let useYT = index < (mixing ? 1 : 2)
        group.addTask {
          if useYT { return await MusicEngine.shared.searchSongs(query: q, limit: 18) }
          return await self.searchCatalog(query: q, timeout: 5)
        }
      }
      if !mixing {
        pending += 1
        group.addTask {
          let songs = await ChartsService.shared.genreSongs(genre)
          return songs.compactMap { MusicStyle.chartTrack($0, genre.id, subgenre) }
        }
      }
      for await batch in group {
        guard let batch else { break }
        pool.append(contentsOf: batch)
        pending -= 1
        if pending == 0 { break }
      }
      group.cancelAll()
    }
    guard !Task.isCancelled else { return [] }
    pool = pool.filter { $0.videoId != nil } + pool.filter { $0.videoId == nil }

    var ranked = rankAndFilterUnheard(
      candidates: pool,
      genre: genre,
      subgenre: subgenre,
      seedOffset: seedOffset,
      limit: limit
    )
    let targetMin = min(mixing ? 6 : 12, limit)
    if ranked.count < targetMin && !Task.isCancelled {
      let extraNames = MusicStyle.radarArtists(style, offset: (seedOffset + 1) * count + 2).filter { !seenQ.contains($0) }
      let extraDeep = Self.deepQueries(for: genre.id, sertanejoSub: subgenre, offset: seedOffset + 1).filter { !seenQ.contains($0) }
      let extraQueries = Array(extraNames.prefix(2)) + Array(extraDeep.prefix(1))
      if !extraQueries.isEmpty {
        var extraPool: [Track] = []
        await withTaskGroup(of: [Track]?.self) { group in
          group.addTask { try? await Task.sleep(for: .milliseconds(5500)); return nil }
          var pending = extraQueries.count
          for (idx, q) in extraQueries.enumerated() {
            group.addTask {
              if idx == 0 { return await MusicEngine.shared.searchSongs(query: q, limit: 20) }
              return await self.searchCatalog(query: q, timeout: 5)
            }
          }
          for await batch in group {
            guard let batch else { break }
            extraPool.append(contentsOf: batch)
            pending -= 1
            if pending == 0 { break }
          }
          group.cancelAll()
        }
        if !extraPool.isEmpty {
          pool.append(contentsOf: extraPool)
          pool = pool.filter { $0.videoId != nil } + pool.filter { $0.videoId == nil }
          ranked = rankAndFilterUnheard(
            candidates: pool,
            genre: genre,
            subgenre: subgenre,
            seedOffset: seedOffset,
            limit: limit
          )
        }
      }
    }
    if ranked.count < min(4, limit) && !pool.isEmpty {
      let relaxed = rankAndFilterUnheard(
        candidates: pool,
        genre: genre,
        subgenre: subgenre,
        seedOffset: seedOffset,
        limit: limit,
        includeSession: false
      )
      if relaxed.count > ranked.count { ranked = relaxed }
    }
    // The queue filters by station, so give search and chart hits the same classification.
    let items = mixing ? ranked : ranked.map { item in
      var track = item.track
      track.radioGenre = MusicStyle.station(track)
      return DNADiscoveryItem(track: track, genreId: item.genreId, badge: item.badge, reason: item.reason)
    }
    if !items.isEmpty {
      cache[cacheKey] = (items, Date())
    }
    return items
  }

  // MARK: - Aba "Feito para [Nome]" no Explorar (Multi-gênero inédito)

  func discoverForYou(filter: DNAFilterChip, seedOffset: Int = 0, limit: Int = 28) async -> [DNADiscoveryItem] {
    if let gid = filter.genreId, let genre = MusicGenre.all.first(where: { $0.id == gid }) {
      return await discoverUnheard(for: genre, subgenre: filter.sertanejoSub, seedOffset: seedOffset, limit: limit)
    }

    // Modo "Para você": mistura faixas inéditas dos estilos preferidos + descoberta dinâmica pelos artistas mais ouvidos (funciona para QUALQUER estilo!)
    let genres = Array(preferredGenres().prefix(4))
    let seedArtists = Array(topUserArtists(limit: 4).dropFirst(seedOffset % 2).prefix(2))
    var buckets: [[DNADiscoveryItem]] = []
    await withTaskGroup(of: [DNADiscoveryItem].self) { group in
      for (idx, g) in genres.enumerated() {
        let sub: SertanejoSubgenre = (g.id == "sertanejo")
          ? (seedOffset % 2 == 0 ? .universitario : .modao)
          : .all
        group.addTask {
          await self.discoverUnheard(for: g, subgenre: sub, seedOffset: seedOffset + idx, limit: 10, mixing: true)
        }
      }
      for art in seedArtists {
        group.addTask {
          let queries = [
            "musicas parecidas com \(art)",
            "\(art) melhores musicas lado b"
          ]
          var pool: [Track] = []
          pool = await MusicEngine.shared.searchSongs(query: queries[seedOffset % queries.count], limit: 14)
          var seen = Set<String>()
          var out: [DNADiscoveryItem] = []
          for tr in pool where tr.duration <= 720 && !tr.title.isEmpty && !tr.artist.isEmpty {
            if MusicStyle.hidden(tr) { continue }
            if await self.hasPlayed(tr) { continue }
            let fp = Self.fingerprint(for: tr)
            if seen.insert(fp).inserted {
              out.append(DNADiscoveryItem(
                track: tr,
                genreId: "affinity",
                badge: art,
                reason: L("Inédita · Porque você ouve {0}", art)
              ))
              if out.count >= 8 { break }
            }
          }
          return out
        }
      }
      for await b in group { if !b.isEmpty { buckets.append(b) } }
    }

    // Intercala os estilos para oferecer variedade real (nunca um bloco monótono)
    var merged: [DNADiscoveryItem] = []
    var seenFp = Set<String>()
    var idx = 0
    let rows = buckets.map { $0.count }.max() ?? 0
    while idx < rows && merged.count < limit {
      for b in buckets where idx < b.count {
        let item = b[idx]
        let fp = Self.fingerprint(for: item.track)
        if !hasPlayed(item.track), seenFp.insert(fp).inserted {
          merged.append(item)
          if merged.count >= limit { break }
        }
      }
      idx += 1
    }
    // Only the unrestricted mix may draw from the regional chart.
    if merged.count < min(6, limit), !Task.isCancelled,
       let country = ChartCountry.all.first(where: { $0.code == RegionService.current }),
       let chart = await CatalogExplorerService.shared.countryChartFast(for: country) {
      for tr in chart.topSongs where merged.count < limit {
        if tr.title.isEmpty || tr.artist.isEmpty || tr.duration > 720 || MusicStyle.hidden(tr) || hasPlayed(tr) { continue }
        if seenFp.insert(Self.fingerprint(for: tr)).inserted {
          merged.append(DNADiscoveryItem(track: tr, genreId: "mix", badge: country.localizedName,
            reason: L("Inédita · Mix {0}", country.localizedName)))
        }
      }
    }
    return merged
  }

  // MARK: - Lume GenreLock (Trava rigorosa de estilo — impede vazamento entre gêneros!)

  nonisolated static func detectKnownGenre(for track: Track) -> String? {
    guard let genre = MusicStyle.genre(track) else { return nil }
    return genre.hasPrefix("sertanejo_") ? "sertanejo" : genre
  }

  nonisolated static func checkGenreLock(track: Track, targetGenreId: String, subgenre: SertanejoSubgenre) -> (allowed: Bool, exactMatch: Bool) {
    let ok = MusicStyle.allows(track, targetGenreId, subgenre)
    return (ok, ok)
  }

  // MARK: - Filtragem, classificação e diversidade de artistas

  private func rankAndFilterUnheard(
    candidates: [Track],
    genre: MusicGenre,
    subgenre: SertanejoSubgenre,
    seedOffset: Int,
    limit: Int,
    includeSession: Bool = true
  ) -> [DNADiscoveryItem] {
    let store = LibraryStore.shared
    let favArtists = Set(
      store.favoriteIds.compactMap { store.tracksById[$0] }.map { Self.normalizeText(LibraryStore.mainArtist($0.artist)) }
        + store.followedArtists.map { Self.normalizeText($0) }
    )

    var seenFp = Set<String>()
    var artistCounts: [String: Int] = [:]
    var scored: [(item: DNADiscoveryItem, score: Double, layer: Int, energy: Int)] = []

    for (i, tr) in candidates.enumerated() {
      guard !tr.title.isEmpty, !tr.artist.isEmpty else { continue }
      // Filtra fora mixes de 1 hora / lives inteiras
      if tr.duration > 720 { continue }
      let lowTitle = Self.normalizeText(tr.title)
      if lowTitle.contains("1 hora") || lowTitle.contains("playlist") || lowTitle.contains("megamix") || lowTitle.contains("top 50") { continue }

      // REGRA DE OURO DO LUME DNA: nunca recomenda o que já tocou na conta!
      if hasPlayed(tr, includeSession: includeSession) { continue }

      let fp = Self.fingerprint(for: tr)

      // TRAVA RIGOROSA DE ESTILO (Lume GenreLock): impede vazamento entre gêneros!
      let lock = Self.checkGenreLock(track: tr, targetGenreId: genre.id, subgenre: subgenre)
      let chartFunk = genre.id == "funk_br" && tr.radioGenre == genre.id && MusicStyle.genre(tr) == nil && !MusicStyle.hidden(tr)
      guard lock.allowed || chartFunk, seenFp.insert(fp).inserted else { continue }

      var badge = L(genre.title)
      if genre.id == "sertanejo" {
        badge = Self.classifySertanejo(tr).shortBadge
      }

      let mainArt = Self.normalizeText(LibraryStore.mainArtist(tr.artist))
      // Prioritize two per artist, then use deeper tracks when a source is missing.
      let layer = (artistCounts[mainArt] ?? 0) / 2
      artistCounts[mainArt, default: 0] += 1

      // Pontuação personalizada (exatidão do gênero + afinidade de artista + frescor)
      var score = (tr.videoId == nil ? 0.0 : 1.5) + (lock.exactMatch ? 5.0 : 1.0)
      var reason = L("Inédita · Trava {0}", badge)
      if favArtists.contains(mainArt) {
        score += 3.5
        reason = L("Inédita de {0} · {1}", LibraryStore.mainArtist(tr.artist), badge)
      }
      // Pequeno jitter determinístico baseado no seedOffset para renovar a ordem ao girar o radar
      let hashVal = (fp.hashValue &+ seedOffset &* 31 &+ i).magnitude % 100
      score += Double(hashVal) / 100.0

      scored.append((DNADiscoveryItem(track: tr, genreId: genre.id, badge: badge, reason: reason), score, layer, MusicStyle.energy(tr)))
    }

    let mood = scored.max { $0.score < $1.score }?.energy ?? 0
    return scored
      .sorted {
        if $0.layer != $1.layer { return $0.layer < $1.layer }
        let a = abs($0.energy - mood)
        let b = abs($1.energy - mood)
        return a == b ? $0.score > $1.score : a < b
      }
      .prefix(limit)
      .map(\.item)
  }
}
