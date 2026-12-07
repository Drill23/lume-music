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
  private var sessionSkippedFingerprints: Set<String> = []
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
  nonisolated private static let nonAlnumRegex = try! NSRegularExpression(pattern: #"[^a-z0-9\s]"#)

  nonisolated static func normalizeText(_ raw: String) -> String {
    var s = raw.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US_POSIX")).lowercased()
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
    let existing = persistedFingerprints
    Task.detached(priority: .utility) { [weak self] in
      var fresh: [String] = []
      for (t, a) in tracks {
        let fp = LumeDNAEngine.fingerprint(title: t, artist: a)
        if !existing.contains(fp) { fresh.append(fp) }
      }
      guard !fresh.isEmpty else { return }
      await MainActor.run { [weak self] in
        guard let self else { return }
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
  func hasPlayed(_ track: Track) -> Bool {
    let store = LibraryStore.shared
    if (store.playCounts[track.id] ?? 0) > 0 { return true }
    if store.recentIds.contains(track.id) { return true }
    if AudioPlayer.shared.currentTrack?.id == track.id { return true }
    let fp = Self.fingerprint(for: track)
    if persistedFingerprints.contains(fp) { return true }
    if sessionSkippedFingerprints.contains(fp) { return true }
    return false
  }

  /// Marca temporariamente faixas já exibidas na rodada anterior para o botão "Girar Radar" trazer novidades reais.
  func markShownInRound(_ tracks: [Track]) {
    for t in tracks { sessionSkippedFingerprints.insert(Self.fingerprint(for: t)) }
    if sessionSkippedFingerprints.count > 240 { sessionSkippedFingerprints.removeAll() }
  }

  func resetRoundMemory() {
    sessionSkippedFingerprints.removeAll()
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
    "lauana prado", "clayton & romario", "ze felipe", "mari fernandez", "nattan",
    "luan pereira", "diego & victor hugo", "felipe araujo", "fernando & sorocaba",
    "marcos & belutti", "joao bosco & vinicius", "munhoz & mariano", "pedro paulo & alex",
    "yasmin santos", "matheus fernandes", "rai saia rodada", "dilsinho", "henrique & diego",
    "luiza & maurilio", "zeneto", "leo & raphael", "fred & fabricio", "rayane & rafaela",
    "joao gomes", "manu bahtidao", "countrybeat", "traia veia", "matogrosso", "gustavo tubarao"
  ]

  nonisolated static func classifySertanejo(_ track: Track) -> SertanejoSubgenre {
    let art = normalizeText(track.artist)
    let title = normalizeText(track.title)
    let album = normalizeText(track.album)
    let combined = "\(art) \(title) \(album)"

    let isModaoArtist = modaoArtists.contains { art.contains($0) }
    let isModaoKw = modaoKeywords.contains { combined.contains($0) }
    let isUnivArtist = universitarioArtists.contains { art.contains($0) }

    if isModaoArtist && !isUnivArtist { return .modao }
    if isUnivArtist && !isModaoKw { return .universitario }
    if isModaoKw { return .modao }
    if combined.contains("universitario") || combined.contains("agronejo") || combined.contains("sofrencia") || combined.contains("balada") {
      return .universitario
    }
    return .universitario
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
      return hit.items.filter { !hasPlayed($0.track) }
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
    await withTaskGroup(of: [Track].self) { group in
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
      for await batch in group { pool.append(contentsOf: batch) }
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

  func discoverUnheard(for genre: MusicGenre, subgenre: SertanejoSubgenre = .all, seedOffset: Int = 0, limit: Int = 24) async -> [DNADiscoveryItem] {
    let cacheKey = "genre|\(genre.id)|\(subgenre.rawValue)|\(seedOffset)"
    if let hit = cache[cacheKey], Date().timeIntervalSince(hit.at) < 180 {
      return hit.items.filter { !hasPlayed($0.track) }
    }

    let queries = Self.deepQueries(for: genre.id, sertanejoSub: subgenre, offset: seedOffset)

    // Coleta profunda em paralelo: buscas temáticas + playlists editoriais Deezer + catálogo do gênero
    var pool: [Track] = []
    await withTaskGroup(of: [Track].self) { group in
      for q in queries {
        group.addTask { await MusicEngine.shared.searchSongs(query: q, limit: 22) }
      }
      // Também busca faixas mais profundas (além do Top 15) de playlists editoriais do estilo
      let plQuery = (genre.id == "sertanejo" && subgenre == .modao)
        ? "modao sertanejo raiz"
        : (genre.id == "sertanejo" && subgenre == .universitario)
          ? "sertanejo universitario"
          : genre.playlistQuery
      group.addTask {
        let pls = await SearchService.shared.playlists(plQuery, limit: 4)
        var out: [Track] = []
        for pl in pls.prefix(2) {
          let trs = await CatalogExplorerService.shared.playlistTracks(deezerId: pl.deezerId)
          // Pega também faixas do meio/fundo da playlist (não só o Top 10 batido!)
          out.append(contentsOf: trs.dropFirst(min(10, trs.count / 3)).prefix(25))
        }
        return out
      }
      for await batch in group { pool.append(contentsOf: batch) }
    }

    let items = rankAndFilterUnheard(
      candidates: pool,
      genre: genre,
      subgenre: subgenre,
      seedOffset: seedOffset,
      limit: limit
    )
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
          await self.discoverUnheard(for: g, subgenre: sub, seedOffset: seedOffset + idx, limit: 10)
        }
      }
      for art in seedArtists {
        group.addTask {
          let queries = [
            "musicas parecidas com \(art)",
            "\(art) melhores musicas lado b"
          ]
          var pool: [Track] = []
          for q in queries {
            pool.append(contentsOf: await MusicEngine.shared.searchSongs(query: q, limit: 14))
          }
          var seen = Set<String>()
          var out: [DNADiscoveryItem] = []
          for tr in pool where tr.duration <= 720 && !tr.title.isEmpty && !tr.artist.isEmpty {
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
    while merged.count < limit {
      var anyAdded = false
      for b in buckets where idx < b.count {
        let item = b[idx]
        let fp = Self.fingerprint(for: item.track)
        if !hasPlayed(item.track), seenFp.insert(fp).inserted {
          merged.append(item)
          anyAdded = true
          if merged.count >= limit { break }
        }
      }
      if !anyAdded { break }
      idx += 1
    }
    return merged
  }

  // MARK: - Lume GenreLock (Trava rigorosa de estilo — impede vazamento entre gêneros!)

  /// Detecta qual gênero conhecido uma faixa pertence com base em artista, título e álbum.
  /// Retorna `nil` quando a faixa é desconhecida/neutra (não conflita com nenhum outro gênero).
  nonisolated static func detectKnownGenre(for track: Track) -> String? {
    let art = normalizeText(track.artist)
    let title = normalizeText(track.title)
    let album = normalizeText(track.album)
    let combined = "\(art) \(title) \(album)"

    if modaoArtists.contains(where: { art.contains($0) }) || universitarioArtists.contains(where: { art.contains($0) }) {
      return "sertanejo"
    }
    if combined.contains("sertanejo") || combined.contains("modao") || combined.contains("moda de viola") || combined.contains("agronejo") {
      return "sertanejo"
    }
    // 1) Checa artista primeiro (alta precisão!)
    for hint in genreArtistHints {
      if hint.keywords.contains(where: { kw in
        if kw.hasSuffix(" ") { return art.hasPrefix(kw) || art.contains(" \(kw)") }
        return art.contains(kw)
      }) {
        return hint.genreId
      }
    }
    // 2) Checa palavras inequívocas de gênero no título/álbum
    let titleMarkers: [(String, [String])] = [
      ("country", ["country", "nashville", "honky tonk", "cowboy"]),
      ("funk_br", ["baile funk", "funk mandela", "automotivo", "proibidao", "mtgs"]),
      ("eletronica", ["remix", "edm", "deep house", "tech house", "techno", "trance", "dubstep", "phonk", "brazilian bass"]),
      ("reggae", ["reggae", "dub roots"]),
      ("pagode", ["pagode", "roda de samba"]),
      ("forro", ["forro", "piseiro", "pisadinha", "vaquejada"]),
      ("gospel", ["louvor", "adoracao", "worship", "gospel", "aleluia"]),
      ("kpop", ["k-pop", "kpop"]),
      ("latina", ["reggaeton", "bachata", "cumbia"]),
      ("classica", ["symphony", "sinfonia", "concerto", "sonata", "nocturne", "op."]),
      ("metal", ["heavy metal", "thrash metal", "death metal"]),
    ]
    for (gid, markers) in titleMarkers {
      if markers.contains(where: { combined.contains($0) }) { return gid }
    }
    return nil
  }

  /// Verifica se `track` respeita rigorosamente a trava do gênero selecionado (`Lume GenreLock`).
  /// Retorna `(allowed: Bool, exactMatch: Bool)`.
  nonisolated static func checkGenreLock(track: Track, targetGenreId: String, subgenre: SertanejoSubgenre) -> (allowed: Bool, exactMatch: Bool) {
    // Gêneros customizados livres ("custom_...") usam relevância textual sem veto cruzado rígido
    if targetGenreId.hasPrefix("custom_") { return (true, false) }

    let normTarget = targetGenreId == "electronic" ? "eletronica" : (targetGenreId == "latin" ? "latina" : targetGenreId)
    let detected = detectKnownGenre(for: track)

    // Caso especial Sertanejo (separa Modão & Raiz vs Universitário com rigor absoluto!)
    if normTarget == "sertanejo" {
      if let d = detected, d != "sertanejo" { return (false, false) }
      let art = normalizeText(track.artist)
      let isModaoArt = modaoArtists.contains { art.contains($0) }
      let isUnivArt = universitarioArtists.contains { art.contains($0) }
      let cls = classifySertanejo(track)
      if subgenre == .modao {
        if isUnivArt { return (false, false) }
        return (cls == .modao, isModaoArt)
      }
      if subgenre == .universitario {
        if isModaoArt { return (false, false) }
        return (cls == .universitario, isUnivArt)
      }
      return (true, isModaoArt || isUnivArt || detected == "sertanejo")
    }

    // Se identificamos claramente a faixa como pertencente a OUTRO gênero → VETO IMEDIATO!
    if let d = detected, d != normTarget {
      // Únicas afinidades irmãs permitidas: hiphop↔rnb apenas se o alvo for hiphop; NUNCA country/disco_funk/funk/sertanejo/eletronica em R&B!
      return (false, false)
    }

    // Se a faixa bate diretamente no gênero alvo → aprovação máxima!
    if detected == normTarget { return (true, true) }

    // Para faixas de artistas ainda não listados, permite apenas se não houver nenhum conflito
    return (true, false)
  }

  // MARK: - Filtragem, classificação e diversidade de artistas

  private func rankAndFilterUnheard(
    candidates: [Track],
    genre: MusicGenre,
    subgenre: SertanejoSubgenre,
    seedOffset: Int,
    limit: Int
  ) -> [DNADiscoveryItem] {
    let store = LibraryStore.shared
    let favArtists = Set(
      store.favoriteIds.compactMap { store.tracksById[$0] }.map { Self.normalizeText(LibraryStore.mainArtist($0.artist)) }
        + store.followedArtists.map { Self.normalizeText($0) }
    )

    var seenFp = Set<String>()
    var artistCounts: [String: Int] = [:]
    var scored: [(item: DNADiscoveryItem, score: Double)] = []

    for (i, tr) in candidates.enumerated() {
      guard !tr.title.isEmpty, !tr.artist.isEmpty else { continue }
      // Filtra fora mixes de 1 hora / lives inteiras
      if tr.duration > 720 { continue }
      let lowTitle = Self.normalizeText(tr.title)
      if lowTitle.contains("1 hora") || lowTitle.contains("playlist") || lowTitle.contains("megamix") || lowTitle.contains("top 50") { continue }

      // REGRA DE OURO DO LUME DNA: nunca recomenda o que já tocou na conta!
      if hasPlayed(tr) { continue }

      let fp = Self.fingerprint(for: tr)
      guard seenFp.insert(fp).inserted else { continue }

      // TRAVA RIGOROSA DE ESTILO (Lume GenreLock): impede vazamento entre gêneros!
      let lock = Self.checkGenreLock(track: tr, targetGenreId: genre.id, subgenre: subgenre)
      guard lock.allowed else { continue }

      var badge = L(genre.title)
      if genre.id == "sertanejo" {
        badge = Self.classifySertanejo(tr).shortBadge
      }

      let mainArt = Self.normalizeText(LibraryStore.mainArtist(tr.artist))
      // Máximo 2 músicas por artista para garantir descoberta variada
      if (artistCounts[mainArt] ?? 0) >= 2 { continue }
      artistCounts[mainArt, default: 0] += 1

      // Pontuação personalizada (exatidão do gênero + afinidade de artista + frescor)
      var score = lock.exactMatch ? 5.0 : 1.0
      var reason = L("Inédita · Trava {0}", badge)
      if favArtists.contains(mainArt) {
        score += 3.5
        reason = L("Inédita de {0} · {1}", LibraryStore.mainArtist(tr.artist), badge)
      }
      // Pequeno jitter determinístico baseado no seedOffset para renovar a ordem ao girar o radar
      let hashVal = abs(fp.hashValue &+ seedOffset &* 31 &+ i) % 100
      score += Double(hashVal) / 100.0

      scored.append((DNADiscoveryItem(track: tr, genreId: genre.id, badge: badge, reason: reason), score))
    }

    return scored
      .sorted { $0.score > $1.score }
      .prefix(limit)
      .map(\.item)
  }
}
