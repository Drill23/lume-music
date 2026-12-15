import Foundation
import SwiftUI
import PhotosUI
import CryptoKit

enum MusicStyle {
  private static let rules: [String: [String: [String]]] = {
    guard let url = Bundle.main.url(forResource: "genres", withExtension: "json"),
          let data = try? Data(contentsOf: url),
          let table = try? JSONDecoder().decode([String: [String: [String]]].self, from: data)
    else { return [:] }
    return table
  }()

  static func key(_ raw: String) -> String {
    ArtistAliases.key(raw).decomposedStringWithCanonicalMapping
      .replacingOccurrences(of: #"(?<=[a-zA-Z])[\u0300-\u036f]+"#, with: "", options: .regularExpression)
      .precomposedStringWithCanonicalMapping
      .lowercased().replacingOccurrences(of: "&", with: " e ")
      .split { !$0.isLetter && !$0.isNumber }.joined(separator: " ")
  }
  private static func matches(_ group: String, _ value: String) -> Set<String> {
    let text = " " + key(value) + " "
    return Set((rules[group] ?? [:]).compactMap { id, words in
      words.contains(where: { text.contains(" " + $0 + " ") }) ? id : nil
    })
  }
  private static let classifications: NSCache<NSString, NSString> = {
    let cache = NSCache<NSString, NSString>()
    cache.countLimit = 1024
    return cache
  }()
  static func genre(_ t: Track) -> String? {
    let id = "\(t.artist)\u{0}\(t.title)\u{0}\(t.album)" as NSString
    if let value = classifications.object(forKey: id) { return value.length == 0 ? nil : value as String }
    var artists = matches("artists", t.artist)
    if artists.contains("hiphop") && artists.contains("funk_br") {
      let artText = " " + key(t.artist) + " "
      let nonMcFunk = (rules["artists"]?["funk_br"] ?? []).contains { $0 != "mc" && artText.contains(" " + $0 + " ") }
      if !nonMcFunk { artists.remove("funk_br") }
    }
    var tags = matches("markers", t.title + " " + t.album)
    if tags.contains("kpop") { tags.remove("pop") }
    if tags.contains("sertanejo_modao") { tags.remove("sertanejo_univ") }
    if artists.contains("funk_br") && !artists.contains("hiphop") { tags.remove("hiphop") }
    let genres = artists.union(tags)
    let value = genres.count > 1 ? "conflict" : genres.first
    classifications.setObject((value ?? "") as NSString, forKey: id)
    return value
  }
  // The validated chart can classify an unfamiliar artist. Free search results cannot.
  static func chartTrack(_ t: Track, _ id: String, _ sub: SertanejoSubgenre) -> Track? {
    guard !hidden(t) else { return nil }
    var result = t
    let style = genre(t)
    if id == "sertanejo" {
      switch sub {
      case .modao:
        guard style == "sertanejo_modao" else { return nil }
        result.radioGenre = "sertanejo_modao"
      case .universitario:
        guard style == nil || style == "sertanejo_univ" else { return nil }
        result.radioGenre = "sertanejo_univ"
      case .all:
        guard style == nil || style?.hasPrefix("sertanejo_") == true else { return nil }
        result.radioGenre = style
      }
    } else if rules["artists"]?[id] != nil {
      guard style == nil || style == id else { return nil }
      result.radioGenre = id
    }
    return result
  }

  static func station(_ track: Track) -> String? {
    guard let id = track.radioGenre ?? genre(track), rules["artists"]?[id] != nil else { return nil }
    return id
  }

  static func radarArtists(_ id: String, offset: Int) -> [String] {
    guard let names = rules["radar"]?[id], !names.isEmpty else { return artists(id, offset: offset) }
    return (0..<min(5, names.count)).map { names[(offset + $0) % names.count] }
  }

  static func artists(_ id: String, offset: Int) -> [String] {
    let names = (rules["artists"]?[id] ?? []).filter { $0.count > 2 }
    return (0..<min(5,names.count)).map { names[(offset + $0) % names.count] }
  }

  static func energy(_ t: Track) -> Int {
    let tags = matches("energy", t.title + " " + t.album)
    return tags.contains("soft") ? -1 : tags.contains("up") ? 1 : 0
  }
  static func allows(_ t: Track, _ id: String, _ sub: SertanejoSubgenre) -> Bool {
    let style = genre(t)
    if style == "conflict" || hidden(t) { return false }
    switch id {
    case "electronic": return style == "eletronica"
    case "latin": return style == "latina"
    case "sertanejo":
      if sub == .all { return style?.hasPrefix("sertanejo_") == true }
      return style == (sub == .modao ? "sertanejo_modao" : "sertanejo_univ")
    default:
      if id.hasPrefix("custom_") || id.hasPrefix("loc_") || id.hasPrefix("local_") {
        let label = id.replacingOccurrences(of: "custom_", with: "")
        let hints = matches("markers", label)
        if hints.count == 1 { return style == hints.first }
        return style == nil || (id.hasPrefix("custom_") && key(t.artist+" "+t.title+" "+t.album).contains(key(label)))
      }
      return style == id
    }
  }
  private static let automotivoMarkers: Set<String> = [
    "automotivo", "mandelao", "mandela", "mtg", "montagem", "bruxaria", "paredao",
    "ritmada", "mega funk", "mega montagem", "pancadao", "putaria", "vuk", "fluxo"
  ]

  static func substyle(_ t: Track) -> String? {
    let meta = " " + key(t.title + " " + t.album) + " "
    let full = t.artist + " " + t.title + " " + t.album
    let hits = matches("substyles", full)
    if hits.contains("funk_automotivo"), automotivoMarkers.contains(where: { meta.contains(" " + $0 + " ") }) {
      return "funk_automotivo"
    }
    if hits.count == 1 { return hits.first }
    if hits.contains("funk_automotivo") && !hits.contains("funk_pop") { return "funk_automotivo" }
    if hits.contains("funk_pop") && !hits.contains("funk_automotivo") { return "funk_pop" }
    let art = " " + key(t.artist) + " "
    if genre(t) == "funk_br" && art.contains(" dj ") && !hits.contains("funk_pop") { return "funk_automotivo" }
    return nil
  }

  static func follow(_ seed: Track, _ candidates: [Track]) -> [Track] {
    let style = genre(seed), seedSub = substyle(seed), mood = energy(seed)
    let artist = key(LibraryStore.mainArtist(seed.artist))
    // O lote já vem de artistas relacionados. Metadados incompletos são comuns
    // nas paradas. Só use a reserva se não houver nenhuma correspondência estrita.
    var strict: [(track: Track, distance: Int)] = []
    var backup: [Track] = []
    for t in candidates where !hidden(t) {
      let other = genre(t), otherSub = substyle(t), level = energy(t)
      guard other != "conflict", level * mood >= 0 else { continue }
      if let sSub = seedSub, let oSub = otherSub, oSub != sSub { continue }
      if style == other && (style != nil || (!artist.isEmpty && artist == key(LibraryStore.mainArtist(t.artist)))) {
        strict.append((t, abs(level - mood)))
      } else if style == nil || style == "conflict" || other == nil {
        backup.append(t)
      }
    }
    if strict.isEmpty { return Array(backup.prefix(5)) }
    return strict.sorted { $0.distance < $1.distance }.map(\.track)
  }

  /// Coerência para rádio baseada na música/artista (YouTube RDAMVM + Deezer relacionados).
  /// Bloqueia vazamento entre gêneros e sub-ritmos (ex.: Anitta/Ludmilla em Funk Automotivo;
  /// Sertanejo/Funk/Anime/Eletrônica em Pop), preservando artistas co-ouvidos fora do dicionário estático.
  static func followCoherent(_ seed: Track, _ candidates: [Track]) -> [Track] {
    let rawStyle = genre(seed)
    let style: String? = rawStyle == "conflict" ? nil : rawStyle
    let seedSub = substyle(seed)
    let mood = energy(seed)
    var out: [(track: Track, rank: Int, diff: Int, order: Int)] = []
    for (idx, t) in candidates.enumerated() where !hidden(t) {
      let other = genre(t)
      if other == "conflict" { continue }
      if let s = style, let o = other, o != s { continue }
      let otherSub = substyle(t)
      if let sSub = seedSub, let oSub = otherSub, oSub != sSub { continue }
      let level = energy(t)
      if mood * level < 0 { continue }
      let rank: Int
      if let sSub = seedSub, otherSub == sSub { rank = 0 }
      else if let s = style, other == s { rank = 1 }
      else { rank = 2 }
      out.append((t, rank, abs(level - mood), idx))
    }
    return out.sorted {
      if $0.rank != $1.rank { return $0.rank < $1.rank }
      if $0.diff != $1.diff { return $0.diff < $1.diff }
      return $0.order < $1.order
    }.map(\.track)
  }
  static var blocked: Set<String> {
    get { Set((UserDefaults.standard.stringArray(forKey:"blockedArtists") ?? []).map(ArtistAliases.key)) }
    set { UserDefaults.standard.set(Array(newValue), forKey:"blockedArtists") }
  }
  static func hidden(_ t: Track) -> Bool {
    if ["Radio","Podcast"].contains(t.sourceService) { return false }
    let names = blocked
    if names.isEmpty { return false }
    let art = " " + key(t.artist) + " "
    return names.contains { art.contains(" " + $0 + " ") }
  }
}

// Local, downsampled photos stay out of account sync and offline audio.
@MainActor final class PersonalCovers: ObservableObject {
  static let shared = PersonalCovers()
  @Published var revision = 0
  private let cache = NSCache<NSString, UIImage>()
  private func file(_ key: String) -> URL {
    let name = SHA256.hash(data: Data(key.utf8)).map { String(format:"%02x",$0) }.joined()
    return URL.applicationSupportDirectory.appending(path:"PersonalCovers").appending(path:name + ".jpg")
  }
  func image(_ key: String) -> UIImage? {
    if let image = cache.object(forKey:key as NSString) { return image }
    guard let image = UIImage(contentsOfFile:file(key).path) else { return nil }
    cache.countLimit = 14
    cache.setObject(image, forKey:key as NSString)
    return image
  }
  func save(_ key: String, _ bytes: Data?) throws {
    let url = file(key)
    if let bytes {
      try FileManager.default.createDirectory(at:url.deletingLastPathComponent(), withIntermediateDirectories:true)
      try bytes.write(to:url,options:.atomic)
    } else { try FileManager.default.removeItem(at:url) }
    cache.removeObject(forKey:key as NSString)
    revision += 1
  }
}
struct CoverActions: View {
  let id: String
  var artist: String? = nil
  @ObservedObject var covers = PersonalCovers.shared
  @State private var photo: PhotosPickerItem?
  @State private var error = false
  var body: some View {
    VStack {
      HStack(spacing: 12) {
        PhotosPicker(selection:$photo,matching:.images) { Label("Escolher capa",systemImage:"photo") }
        if let artist {
          let key = MusicStyle.key(artist)
          let blocked = MusicStyle.blocked.contains(key)
          Button(blocked ? "Desbloquear artista" : "Bloquear artista") {
            if blocked { MusicStyle.blocked.remove(key) }
            else { MusicStyle.blocked.insert(key); AudioPlayer.shared.refreshArtistBlock() }
            covers.revision += 1
          }.tint(blocked ? .secondary : .red)
        }
      }.buttonStyle(.bordered)
      if covers.image(id) != nil {
        Button("Restaurar capa original") { do { try covers.save(id,nil) } catch { self.error = true } }
      }
    }
    .font(.subheadline).padding(.horizontal,16)
    .alert("Não foi possível alterar a capa", isPresented:$error) { Button("OK",role:.cancel) {} }
    .task(id: photo) {
      guard let photo else { return }
      defer { if self.photo == photo { self.photo = nil } }
      guard let data = try? await photo.loadTransferable(type:Data.self),
            let image = UIImage(data:data),
            let thumb = await image.byPreparingThumbnail(ofSize:CGSize(width:900,height:900)),
            let jpg = thumb.jpegData(compressionQuality:0.86) else { if !Task.isCancelled { error = true }; return }
      guard !Task.isCancelled else { return }
      do { try covers.save(id,jpg) } catch { self.error = true }
    }
  }
}
