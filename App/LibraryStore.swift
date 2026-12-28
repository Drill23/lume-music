import Foundation
import SwiftUI

struct PlayerStage: Codable, Hashable {
  let mode: Int
  let at: Int64
  static let options = [(0,"Capa"),(1,"Vinil"),(3,"Cassete"),(13,"Álbum"),(15,"CD Prisma"),(16,"CD Carpas"),(17,"Espiral"),(18,"Água-viva"),(19,"Betta"),(20,"Íris")]
  var classic: PlayerSurfaceTab { mode == 1 ? .vinyl : mode == 3 ? .cassette : .artwork }
  var valid: Bool { Self.options.contains { $0.0 == mode } && at > 0 && at <= Self.now + 300_000 }
  static var now: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
  func wins(over other: Self?) -> Bool {
    valid && (other == nil || at > other!.at || (at == other!.at && mode > other!.mode))
  }
  static func restore() -> Self? {
    let d = UserDefaults.standard
    if let raw = d.data(forKey: "lume.stage.v1"), let saved = try? JSONDecoder().decode(Self.self, from: raw), saved.valid { return saved }
    if let mode = ["Capa":0,"Vinil":1,"K7":3][d.string(forKey:"lume.playerStyle") ?? ""] {
      return Self(mode:mode,at:2)
    }
    if let raw = d.string(forKey:"studio8"), let obj = try? JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String:Any],
       let mode = obj["mode"] as? Int, options.contains(where: { $0.0 == mode }) { return Self(mode:mode,at:1) }
    return nil
  }
}

/// Persistent local store for user library, playlists, favorites, listening history,
/// resolved videoIds, and offline download metadata.
@MainActor
final class LibraryStore: ObservableObject {
  static let shared = LibraryStore()

  /// 7.0.5: não é `@Published` para evitar tempestade de re-render em todas as abas a cada `register`/upgrade de capa.
  /// Listas observáveis (`favoriteIds`, `recentIds`, `playlists`, `downloadedIds`, `playCounts`) já disparam as telas certas.
  var tracksById: [String: Track] = [:]
  @Published var favoriteIds: [String] = [] { didSet { invalidateDerivedCaches() } }
  @Published var recentIds: [String] = []
  @Published var playlists: [MusicPlaylist] = []
  @Published var downloadedIds: Set<String> = [] { didSet { invalidateDerivedCaches() } }
  @Published var searchHistory: [String] = []
  @Published var followedArtists: [String] = [] { didSet { invalidateDerivedCaches() } }
  @Published var playCounts: [String: Int] = [:] { didSet { invalidateDerivedCaches() } }
  @Published var seenReleaseIds: Set<String> = []
  @Published var savedAlbums: [AlbumShowcase] = []

  // User preferences
  @Published var visualizerStyle: VisualizerStyle = .ares { didSet { save() } }
  @Published var soundProfile: SoundProfile = .natural { didSet { save() } }
  @Published var animatedArtEnabled: Bool = true { didSet { save() } }
  @Published var autoTranslateLyrics: Bool = false { didSet { save() } }
  @Published var customEQGains: [Float] = [0, 0, 0, 0, 0] { didSet { save() } }
  @Published var crossfadeSeconds: Double = 0 { didSet { save() } }
  @Published var offlineMode: Bool = false { didSet { save() } }
  @Published var autoDownloadFavorites: Bool = false { didSet { save() } }
  @Published var turntableFinish: TurntableFinish = .obsidian { didSet { save() } }
  @Published var vinylEdition: VinylEdition = .classicBlack {
    didSet {
      save()
      guard bookkeepingReady else { return }
      AudioPlayer.shared.refreshLockScreenArtwork()
      WidgetBridge.shared.refreshArtworkStyles()
    }
  }
  @Published var turntable3D: Bool = true { didSet { save() } }
  @Published var cassetteStyle: CassetteStyle = .smokedStudio {
    didSet {
      save()
      guard bookkeepingReady else { return }
      AudioPlayer.shared.refreshLockScreenArtwork()
      WidgetBridge.shared.refreshArtworkStyles()
    }
  }
  @Published var introEnabled: Bool = true { didSet { save() } }
  @Published var totalListeningSeconds: Double = 0

  // Preferências 5.0 (UserDefaults: não mexem no formato do snapshot da biblioteca)
  /// Modo economia: menos quadros por segundo e efeitos mais leves em todo o app.
  @Published var economyMode: Bool = UserDefaults.standard.bool(forKey: "lume.economyMode") {
    didSet { UserDefaults.standard.set(economyMode, forKey: "lume.economyMode") }
  }
  /// 6.5: nome pessoal do usuário (personaliza saudação e aba "Feito para [Nome]" no Explorar).
  @Published var userName: String = UserDefaults.standard.string(forKey: "lume.profile.userName") ?? "" {
    didSet { UserDefaults.standard.set(userName.trimmingCharacters(in: .whitespacesAndNewlines), forKey: "lume.profile.userName"); save() }
  }
  /// Arte da tela de bloqueio: Automático (segue o palco), Capa, Vinil ou Fita K7.
  @Published var lockArtStyle: LockArtStyle = LockArtStyle(rawValue: UserDefaults.standard.string(forKey: "lume.lockArtStyle") ?? "") ?? .automatic {
    didSet { UserDefaults.standard.set(lockArtStyle.rawValue, forKey: "lume.lockArtStyle") }
  }
  /// 6.0: ajuste fino de sincronia das letras por faixa (em segundos, ex.: -0.5, +1.0).
  @Published var lyricsOffsets: [String: Double] = {
    (UserDefaults.standard.dictionary(forKey: "lume.lyricsOffsets") as? [String: Double]) ?? [:]
  }()

  func lyricsOffset(for trackId: String) -> Double {
    guard !trackId.isEmpty else { return 0 }
    return lyricsOffsets[trackId] ?? 0
  }

  func setLyricsOffset(_ offset: Double, for trackId: String) {
    guard !trackId.isEmpty else { return }
    let snapped = (min(10.0, max(-10.0, offset)) * 2.0).rounded() / 2.0
    if abs(snapped) < 0.05 {
      lyricsOffsets.removeValue(forKey: trackId)
    } else {
      lyricsOffsets[trackId] = snapped
    }
    UserDefaults.standard.set(lyricsOffsets, forKey: "lume.lyricsOffsets")
  }

  /// Estilo efetivo: no Automático, segue o estilo escolhido no Tocando agora (Capa, Vinil ou Fita K7).
  var resolvedLockArtStyle: LockArtStyle {
    guard lockArtStyle == .automatic else { return lockArtStyle }
    let stage = UserDefaults.standard.string(forKey: "lume.playerStyle") ?? ""
    switch stage {
    case PlayerSurfaceTab.cassette.rawValue: return .cassette
    case PlayerSurfaceTab.artwork.rawValue: return .cover
    default: return .vinyl
    }
  }

  struct ReplaySummary {
    let totalPlays: Int
    let totalMinutes: Int
    let uniqueTracks: Int
    let uniqueArtists: Int
    let topTracks: [(track: Track, count: Int)]
    let topArtists: [(name: String, count: Int)]
  }

  private struct Snapshot: Codable {
    var tracksById: [String: Track]
    var favoriteIds: [String]
    var recentIds: [String]
    var playlists: [MusicPlaylist]
    var downloadedIds: [String]
    var searchHistory: [String]
    var visualizerStyle: VisualizerStyle
    var soundProfile: SoundProfile
    var animatedArtEnabled: Bool
    var autoTranslateLyrics: Bool
    var followedArtists: [String]?
    var playCounts: [String: Int]?
    var seenReleaseIds: [String]?
    var savedAlbums: [AlbumShowcase]?
    var customEQGains: [Float]?
    var crossfadeSeconds: Double?
    var offlineMode: Bool?
    var autoDownloadFavorites: Bool?
    var totalListeningSeconds: Double?
    var turntableFinish: TurntableFinish?
    var vinylEdition: VinylEdition?
    var turntable3D: Bool?
    var cassetteStyle: CassetteStyle?
    var introEnabled: Bool?
    /// 5.2: playlists apagadas (para o backup não trazê-las de volta).
    var deletedPlaylists: [BackupTombstone]?
    var cloudMarks: [CloudMark]?
    var cloudResume: CloudPosition?
    var historyClearedAt: Int64?
    var cloudPrefs: CloudPrefs?
    var profileListenedAt:Int64?
    var profileStage:PlayerStage?
    var profilePlayed:[String]?
  }

  /// 5.2: playlists apagadas deste aparelho (lápide com data), usadas na mesclagem do backup.
  private(set) var deletedPlaylists: [BackupTombstone] = []
  private(set) var cloudMarks: [CloudMark] = []
  private(set) var historyClearedAt:Int64=0
  private(set) var cloudPrefs=CloudPrefs()
  private var applyingPrefs=false
  private func capturePrefs() {
    cloudPrefs=cloudPrefs.capture(userName,crossfadeSeconds,soundProfile.rawValue,effectiveEQGains,now:PlayerStage.now)
  }
  private func applyPrefs(_ incoming:CloudPrefs) -> Bool {
    let next=cloudPrefs.merging(incoming)
    guard next != cloudPrefs else {return false}
    applyingPrefs=true
    defer {applyingPrefs=false}
    cloudPrefs=next
    if let name=next.name, userName != name.value { userName=name.value }
    if let fade=next.fade { crossfadeSeconds=fade.value }
    if let sound=next.sound, let mode=SoundProfile(rawValue:sound.value) {
      soundProfile=mode
      if mode == .custom {customEQGains=sound.gains}
    }
    AudioPlayer.shared.audioPrefsChanged()
    return true
  }
  func receiveTick(_ t:CloudTick) {
    guard t.at>max(linkListenedAt,historyClearedAt),tracksById[t.id] != nil,!AudioPlayer.shared.isPlaying else { return }
    linkListenedAt=t.at
    remoteResume=(t.id,t.seconds)
    save(metadataOnly:true)
  }
  private func mark(_ kind:String,_ id:String,_ removed:Bool,_ playlist:String?=nil) {
    guard kind=="artist" || CatalogMetadata.validID(id) else { return }
    let index=playlist.flatMap { list in playlists.firstIndex { $0.id==list } }
    let change=CloudMark(kind,id,removed,playlist).localEdit(cloudMarks,after:index.map {playlists[$0].lastChangeMs} ?? 0)
    if let index { playlists[index].updatedAt=EditClock.date(change.at) }
    cloudMarks=CloudEdits(cloudMarks,[change]).marks
  }
  @discardableResult private func applyEdits(_ incoming:[CloudMark]) -> Bool {
    guard !cloudMarks.isEmpty || !incoming.isEmpty else { return false }
    let edits=CloudEdits(cloudMarks,incoming)
    var changed=false
    if edits.marks != cloudMarks { cloudMarks=edits.marks;changed=true }
    let favorites=favoriteIds.filter { !edits.removed("favorite",$0) }
    let followed=followedArtists.filter { !edits.removed("artist",$0) }
    let albums=savedAlbums.filter { !edits.removed("album",$0.id) }
    let lists=playlists.map { edits.resolve($0,tracksById) }
    if favorites != favoriteIds {favoriteIds=favorites;changed=true}
    if followed != followedArtists {followedArtists=followed;changed=true}
    if albums != savedAlbums {savedAlbums=albums;changed=true}
    if lists != playlists {playlists=lists;changed=true}
    return changed
  }
  private var playlistHashes: [String: Int] = [:]
  private var playlistTimes: [String: Int64] = [:]
  private var librarySignature = 0
  private var bookkeepingReady = false
  @Published private(set) var offlineStorageBytes: Int64 = 0
  private var cachedFileSizes: [String: Int64] = [:]
  // 7.0.5: caches O(1) para propriedades derivadas O(N log N) lidas em View.body (Biblioteca / Downloads / Replay).
  private var cachedReplaySummary: ReplaySummary?
  private var cachedMostPlayed: [Track]?
  private var cachedDownloadedTracks: [Track]?
  private var cachedTopArtists: [String]?
  private var downloadedIdByVideoId: [String: String] = [:]
  private var downloadedIdByStableId: [String: String] = [:]

  private func invalidateDerivedCaches() {
    cachedReplaySummary = nil
    cachedMostPlayed = nil
    cachedDownloadedTracks = nil
    cachedTopArtists = nil
    rebuildDownloadIndexes()
  }

  private func rebuildDownloadIndexes() {
    var byVid: [String: String] = [:]
    var byStable: [String: String] = [:]
    for id in downloadedIds {
      if let tr = tracksById[id] {
        if let v = tr.videoId, !v.isEmpty { byVid[v] = id }
        let st = Track.stableId(title: tr.title, artist: tr.artist)
        if !st.isEmpty { byStable[st] = id }
      } else {
        byVid[id] = id
      }
    }
    downloadedIdByVideoId = byVid
    downloadedIdByStableId = byStable
  }

  private var profiles=LibraryProfiles()
  private var profileIndexReadable=true
  private let libraryWriter=NSLock()
  private var libraryDirectory:URL {
    let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
      .appendingPathComponent("LumeMusic", isDirectory: true)
    try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    return dir
  }
  private var storeURL:URL { libraryDirectory.appendingPathComponent(profiles.file) }
  private var indexURL:URL { libraryDirectory.appendingPathComponent("library_profiles.json") }
  var activeProfile:String? { profiles.active }

  /// No cloud, backup or LAN request may capture another account's pending changes.
  @discardableResult func selectProfile(_ profile:LibraryProfile)->Bool {
    guard profileIndexReadable else {return false}
    if profiles.active==profile.id {return true}
    var next=profiles
    next.select(profile)
    guard next.valid else {return false}
    do {
      let switching=next.file != profiles.file
      var target:Snapshot?
      if switching {
        let url=libraryDirectory.appendingPathComponent(next.file)
        if FileManager.default.fileExists(atPath:url.path) {
          target=try JSONDecoder().decode(Snapshot.self,from:Data(contentsOf:url))
        } else {
          target=Snapshot(tracksById:[:],favoriteIds:[],recentIds:[],playlists:[],downloadedIds:[],
            searchHistory:[],visualizerStyle:.ares,soundProfile:.natural,animatedArtEnabled:true,autoTranslateLyrics:false)
        }
        // Finish or cancel old delayed writes before archiving the exact current state.
        saveTask?.cancel()
        var previous=snapshot()
        previous.profilePlayed=LumeDNAEngine.shared.exportFingerprints()
        let bytes=try JSONEncoder().encode(previous)
        try libraryWriter.withLock { try bytes.write(to:storeURL,options:.atomic) }
      }
      try JSONEncoder().encode(next).write(to:indexURL,options:.atomic)
      profiles=next
      if let target {
        bookkeepingReady=false
        AudioPlayer.shared.leaveLibraryProfile()
        DownloadManager.shared.cancelAll()
        cachedFileSizes.removeAll();offlineStorageBytes=0;userName=""
        applySnapshot(target)
        stage=target.profileStage
        let defaults=UserDefaults.standard
        if let stage { defaults.set(try? JSONEncoder().encode(stage),forKey:"lume.stage.v1") }
        else { defaults.removeObject(forKey:"lume.stage.v1") }
        linkListenedAt=target.profileListenedAt ?? 0
        LumeDNAEngine.shared.switchLibrary(target.profilePlayed ?? [])
        capturePrefs();refreshBookkeeping()
        bookkeepingReady=true
        reconcileOfflineFiles()
      }
      save(metadataOnly:true)
      // The first assignment and a trial upgrade retain the same file and its pending backup.
      if switching { LibraryBackupService.shared.profileChanged() }
      return true
    } catch {return false}
  }

  var offlineDir: URL {
    let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
      .appendingPathComponent("OfflineAudio", isDirectory: true)
    try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    return dir
  }

  private init() {
    if FileManager.default.fileExists(atPath:indexURL.path) {
      if let raw=try? Data(contentsOf:indexURL),let value=try? JSONDecoder().decode(LibraryProfiles.self,from:raw),value.valid {
        profiles=value
      } else {profileIndexReadable=false}
    }
    if profileIndexReadable {load();reconcileOfflineFiles()}
    refreshBookkeeping()
    capturePrefs()
    bookkeepingReady = true
  }

  /// Resolve o ID baixado correspondente a uma faixa (por `track.id`, `videoId` ou `stableId(title, artist)`).
  /// Garante que músicas baixadas toquem offline mesmo se abertas pela Busca, Rádio ou após restauração de backup.
  func resolvedDownloadedId(for track: Track) -> String? {
    if downloadedIds.contains(track.id) { return track.id }
    if let v = track.videoId, !v.isEmpty {
      if downloadedIds.contains(v) { return v }
      if let hit = downloadedIdByVideoId[v] { return hit }
    }
    let st = Track.stableId(title: track.title, artist: track.artist)
    if downloadedIds.contains(st) { return st }
    if let hit = downloadedIdByStableId[st] { return hit }
    return nil
  }

  func isDownloaded(_ track: Track) -> Bool {
    resolvedDownloadedId(for: track) != nil
  }

  func localAudioURL(for track: Track) -> URL {
    let resolvedId = resolvedDownloadedId(for: track) ?? track.id
    return localAudioURL(for: resolvedId)
  }

  func localAudioURL(for trackId: String) -> URL {
    let base = safeName(trackId)
    let m4a = offlineDir.appendingPathComponent("\(base).m4a")
    if FileManager.default.fileExists(atPath: m4a.path) { return m4a }
    let mp4 = offlineDir.appendingPathComponent("\(base).mp4")
    if FileManager.default.fileExists(atPath: mp4.path) { return mp4 }
    let mp3 = offlineDir.appendingPathComponent("\(base).mp3")
    if FileManager.default.fileExists(atPath: mp3.path) { return mp3 }
    return m4a
  }

  func removeDownload(_ trackId: String) {
    let base = safeName(trackId)
    let dir = offlineDir
    let known = cachedFileSizes.removeValue(forKey: trackId)
    if let known {
      offlineStorageBytes = max(0, offlineStorageBytes - known)
    }
    downloadedIds.remove(trackId)
    save()
    Task.detached(priority: .utility) {
      let fm = FileManager.default
      try? fm.removeItem(at: dir.appendingPathComponent("\(base).m4a"))
      try? fm.removeItem(at: dir.appendingPathComponent("\(base).mp4"))
      try? fm.removeItem(at: dir.appendingPathComponent("\(base).mp3"))
      try? fm.removeItem(at: dir.appendingPathComponent("\(base).part"))
      try? fm.removeItem(at: dir.appendingPathComponent("\(base).dl.mp4"))
    }
  }

  /// O(1) em memória (sem syscalls de disco na thread principal a cada célula da lista).
  func isDownloaded(_ trackId: String) -> Bool {
    downloadedIds.contains(trackId)
  }

  func register(_ track: Track) {
    if var existing = tracksById[track.id] {
      var changed = false
      if existing.videoId == nil, let v = track.videoId { existing.videoId = v; changed = true }
      if !track.artworkURL.isEmpty && (existing.artworkURL.isEmpty || (ArtworkResolver.needsUpgrade(existing.artworkURL) && !ArtworkResolver.needsUpgrade(track.artworkURL))) {
        existing.artworkURL = track.artworkURL
        changed = true
      }
      if existing.animatedArtworkURL == nil, let a = track.animatedArtworkURL { existing.animatedArtworkURL = a; changed = true }
      if existing.duration <= 0, track.duration > 0 { existing.duration = track.duration; changed = true }
      if existing.album.isEmpty, !track.album.isEmpty { existing.album = track.album; changed = true }
      if changed { tracksById[track.id] = existing }
    } else {
      var saved = track
      saved.radioGenre = nil
      tracksById[track.id] = saved
    }
  }

  func updateVideoId(_ videoId: String, for trackId: String) {
    guard var tr = tracksById[trackId], tr.videoId != videoId else { return }
    tr.videoId = videoId
    tracksById[trackId] = tr
    if downloadedIds.contains(trackId) { downloadedIdByVideoId[videoId] = trackId }
    save(metadataOnly: true)
  }

  func updateAnimatedArt(_ url: String, for trackId: String) {
    guard var tr = tracksById[trackId], tr.animatedArtworkURL != url else { return }
    tr.animatedArtworkURL = url
    tracksById[trackId] = tr
    save(metadataOnly: true)
  }

  func isFavorite(_ trackId: String) -> Bool {
    favoriteIds.contains(trackId)
  }

  func toggleFavorite(_ track: Track) {
    register(track)
    if let idx = favoriteIds.firstIndex(of: track.id) {
      favoriteIds.remove(at: idx)
    } else {
      favoriteIds.insert(track.id, at: 0)
      Haptics.success()
      if autoDownloadFavorites && !isDownloaded(track) {
        DownloadManager.shared.download(track)
      }
    }
    mark("favorite",track.id,!favoriteIds.contains(track.id))
    save()
  }

  /// Adiciona uma lista de faixas em Músicas Curtidas de uma vez (sem duplicar e com um único `save()`).
  func addFavorites(_ tracks: [Track]) {
    guard !tracks.isEmpty else { return }
    var existing = Set(favoriteIds)
    var toPrepend: [String] = []
    for t in tracks {
      register(t)
      if existing.insert(t.id).inserted {
        toPrepend.append(t.id)
      }
    }
    guard !toPrepend.isEmpty else { return }
    favoriteIds = toPrepend + favoriteIds
    let now=PlayerStage.now
    let prior=Dictionary(cloudMarks.filter {$0.kind=="favorite"}.map {($0.id,$0.at)},uniquingKeysWith:max)
    cloudMarks=CloudEdits(cloudMarks,toPrepend.filter(CatalogMetadata.validID).map {
      CloudMark("favorite",$0,false,at:EditClock.next(prior[$0] ?? 0,now:now))
    }).marks
    save()
  }

  var linkListenedAt: Int64 {
    get { Int64(UserDefaults.standard.double(forKey:"link.listenedAt")) }
    set { UserDefaults.standard.set(Double(newValue),forKey:"link.listenedAt") }
  }
  private var remoteResume: (String, Double)?
  var cloudResume: CloudPosition? {
    guard let (id,pos)=remoteResume, let t=tracksById[id] else { return nil }
    return CloudPosition(currentTrack:t,currentTime:pos)
  }
  func consumeLinkPosition(_ track: Track) -> Double {
    guard let (id, pos) = remoteResume, id == track.id else { return 0 }
    remoteResume = nil
    return pos > 2 && (track.duration == 0 || pos < track.duration - 5) ? pos : 0
  }
  @Published private(set) var stage = PlayerStage.restore()
  func selectStage(_ mode: Int) {
    mergeStage(PlayerStage(mode:mode, at:max(PlayerStage.now,(stage?.at ?? 0)+1)))
    Task { await LumeLinkSender.shared.syncStage() }
  }
  func mergeStage(_ choice: PlayerStage?) {
    guard let choice, choice.wins(over:stage) else { return }
    stage = choice
    UserDefaults.standard.set(try? JSONEncoder().encode(choice),forKey:"lume.stage.v1")
    AppModel.shared.playerStyle = choice.classic
  }
  var linkRevision: Int {
    var h = Hasher()
    h.combine(stage); h.combine(cloudPrefs); h.combine(historyClearedAt); h.combine(librarySignature); h.combine(cloudMarks); h.combine(recentIds); h.combine(playCounts)
    h.combine(downloadedIds); h.combine(savedAlbums.map(\.id)); h.combine(deletedPlaylists.map(\.at))
    return h.finalize()
  }
  func clearListeningHistory() {
    historyClearedAt=EditClock.next(linkListenedAt,historyClearedAt)
    linkListenedAt=0;remoteResume=nil;recentIds=[];playCounts=[:];totalListeningSeconds=0
    save()
  }
  func recordPlay(_ track: Track) {
    remoteResume = nil
    linkListenedAt = EditClock.next(linkListenedAt,historyClearedAt)
    register(track)
    recentIds.removeAll { $0 == track.id }
    recentIds.insert(track.id, at: 0)
    if recentIds.count > 120 { recentIds = Array(recentIds.prefix(120)) }
    playCounts[track.id, default: 0] += 1
    totalListeningSeconds += track.duration > 0 ? track.duration : 195
    LumeDNAEngine.shared.markPlayed(track)
    save()
  }

  var effectiveEQGains: [Float] {
    let g = soundProfile == .custom ? customEQGains : soundProfile.defaultGains
    // Sempre 5 bandas (biblioteca antiga/corrompida com lista curta quebraria os sliders).
    return Array((g + [Float](repeating: 0, count: 5)).prefix(5))
  }

  func isAlbumSaved(_ id: String) -> Bool {
    savedAlbums.contains { $0.id == id }
  }

  func toggleSaveAlbum(_ album: AlbumShowcase, tracks: [Track] = []) {
    if let idx = savedAlbums.firstIndex(where: { $0.id == album.id }) {
      savedAlbums.remove(at: idx)
    } else {
      var copy = album
      if copy.tracks.isEmpty && !tracks.isEmpty { copy.tracks = tracks }
      for t in copy.tracks { register(t) }
      savedAlbums.insert(copy, at: 0)
      Haptics.success()
    }
    mark("album",album.id,!savedAlbums.contains(where:{$0.id==album.id}))
    save()
  }

  func reorderPlaylist(_ playlistId: String, from: IndexSet, to: Int) {
    guard let idx = playlists.firstIndex(where: { $0.id == playlistId }) else { return }
    playlists[idx].trackIds.move(fromOffsets: from, toOffset: to)
    save()
  }

  func fileSizeBytes(for trackId: String) -> Int64 {
    if let cached = cachedFileSizes[trackId], cached > 0 { return cached }
    let url = localAudioURL(for: trackId)
    guard FileManager.default.fileExists(atPath: url.path) else { return 0 }
    let sz = Int64((try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
    if sz > 0 { cachedFileSizes[trackId] = sz }
    return sz
  }

  func fileSizeFormatted(for trackId: String) -> String {
    let bytes = fileSizeBytes(for: trackId)
    guard bytes > 0 else { return "" }
    let mb = Double(bytes) / (1024.0 * 1024.0)
    return Self.formatMB(mb)
  }

  func removeAllDownloads() {
    let dir = offlineDir
    let bases = downloadedIds.map { safeName($0) }
    downloadedIds.removeAll()
    cachedFileSizes.removeAll()
    offlineStorageBytes = 0
    save()
    Task.detached(priority: .utility) {
      let fm = FileManager.default
      for base in bases {
        try? fm.removeItem(at: dir.appendingPathComponent("\(base).mp4"))
        try? fm.removeItem(at: dir.appendingPathComponent("\(base).m4a"))
        try? fm.removeItem(at: dir.appendingPathComponent("\(base).mp3"))
        try? fm.removeItem(at: dir.appendingPathComponent("\(base).part"))
        try? fm.removeItem(at: dir.appendingPathComponent("\(base).dl.mp4"))
      }
    }
  }

  var replaySummary: ReplaySummary {
    if let cached = cachedReplaySummary { return cached }
    let totalPlays = playCounts.values.reduce(0, +)
    let mins = max(Int((totalListeningSeconds / 60.0).rounded()), totalPlays * 3)
    let topTracks: [(track: Track, count: Int)] = playCounts
      .sorted { $0.value > $1.value }
      .compactMap { k, v in
        guard let t = tracksById[k] else { return nil }
        return (t, v)
      }
      .prefix(10)
      .map { $0 }

    var artistScore: [String: (name: String, count: Int)] = [:]
    for (id, n) in playCounts {
      guard let t = tracksById[id] else { continue }
      let main = Self.mainArtist(t.artist)
      guard !main.isEmpty, main != "Artista" else { continue }
      let key = main.lowercased()
      artistScore[key] = (main, (artistScore[key]?.count ?? 0) + n)
    }
    let topArtists = artistScore.values.sorted { $0.count > $1.count }.prefix(10).map { ($0.name, $0.count) }
    let summary = ReplaySummary(
      totalPlays: totalPlays,
      totalMinutes: mins,
      uniqueTracks: playCounts.count,
      uniqueArtists: artistScore.count,
      topTracks: topTracks,
      topArtists: topArtists
    )
    cachedReplaySummary = summary
    return summary
  }

  // MARK: - Artists (follow + listening stats)

  func isFollowing(_ artist: String) -> Bool {
    followedArtists.contains { ArtistAliases.key($0) == ArtistAliases.key(artist) }
  }

  func toggleFollow(_ artist: String) {
    let clean = artist.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !clean.isEmpty else { return }
    if isFollowing(clean) {
      followedArtists.removeAll { ArtistAliases.key($0) == ArtistAliases.key(clean) }
    } else {
      followedArtists.insert(clean, at: 0)
      Haptics.success()
    }
    mark("artist",clean,!isFollowing(clean))
    save()
  }

  /// Tracks ranked by how many times they were played.
  var mostPlayedTracks: [Track] {
    if let cached = cachedMostPlayed { return cached }
    let list = playCounts.sorted { $0.value > $1.value }.compactMap { tracksById[$0.key] }
    cachedMostPlayed = list
    return list
  }

  /// Artists ranked by plays (main artist only), followed artists first.
  var topListenedArtists: [String] {
    if let cached = cachedTopArtists { return cached }
    var score: [String: Int] = [:]
    var display: [String: String] = [:]
    for (id, n) in playCounts {
      guard let t = tracksById[id] else { continue }
      let main = Self.mainArtist(t.artist)
      guard !main.isEmpty, main != "Artista" else { continue }
      score[main.lowercased(), default: 0] += n
      display[main.lowercased()] = main
    }
    for id in favoriteIds {
      guard let t = tracksById[id] else { continue }
      let main = Self.mainArtist(t.artist)
      guard !main.isEmpty, main != "Artista" else { continue }
      score[main.lowercased(), default: 0] += 2
      display[main.lowercased()] = main
    }
    let ranked = score.sorted { $0.value > $1.value }.compactMap { display[$0.key] }
    var out = followedArtists
    for a in ranked where !out.contains(where: { $0.caseInsensitiveCompare(a) == .orderedSame }) { out.append(a) }
    cachedTopArtists = out
    return out
  }

  nonisolated static func mainArtist(_ s: String) -> String {
    // Keep duo names intact ("Henrique e Juliano", "Jorge & Mateus"); only split real collaborations.
    let seps = [",", " feat", " ft.", " x ", " part.", " (", " com "]
    var out = s
    for sep in seps {
      if let r = out.range(of: sep, options: .caseInsensitive) { out = String(out[..<r.lowerBound]) }
    }
    return out.replacingOccurrences(of: " - Topic", with: "").trimmingCharacters(in: .whitespacesAndNewlines)
  }

  func updateArtwork(_ url: String, for trackId: String) {
    guard var tr = tracksById[trackId], tr.artworkURL != url else { return }
    tr.artworkURL = url
    tracksById[trackId] = tr
    save(metadataOnly: true)
  }

  func addSearchTerm(_ q: String) {
    let clean = q.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !clean.isEmpty else { return }
    searchHistory.removeAll { $0.caseInsensitiveCompare(clean) == .orderedSame }
    searchHistory.insert(clean, at: 0)
    if searchHistory.count > 12 { searchHistory = Array(searchHistory.prefix(12)) }
    save()
  }

  @discardableResult
  func createPlaylist(name: String, subtitle: String = "", sourceBadge: String = "Lume", artworkURL: String = "", tracks: [Track] = []) -> MusicPlaylist {
    var ids: [String] = []
    var seen = Set<String>()
    for t in tracks {
      register(t)
      if seen.insert(t.id).inserted { ids.append(t.id) }
    }
    let cover = artworkURL.isEmpty ? (tracks.first(where: { !$0.artworkURL.isEmpty })?.artworkURL ?? "") : artworkURL
    let pl = MusicPlaylist(name: name, subtitle: subtitle, artworkURL: cover, trackIds: ids, sourceBadge: sourceBadge)
    playlists.insert(pl, at: 0)
    save()
    return pl
  }

  /// Mescla playlists, curtidas e faixas recebidas de volta pelo Lume Link (sincronia bidirecional Celular ↔ Windows).
  func mergeFromLumeLink(
    favorites: [Track],
    playlistTracks: [Track],
    incomingPlaylists: [MusicPlaylist],
    followedArtists extraArtists: [String] = [],
    savedAlbums extraAlbums: [AlbumShowcase] = [],
    deleted: [BackupTombstone] = [], recents: [Track] = [], counts: [String:Int] = [:],
    seconds: Double = 0, listenedAt: Int64 = 0, playback: LumeLinkPayload.PlaybackTransfer? = nil,
    downloads: [Track] = [], edits:[CloudMark] = [], canonical:Bool = false,
    clearedAt:Int64=0,prefs:CloudPrefs?=nil
  ) {
    var changed = prefs.map { applyPrefs($0) } ?? false
    if clearedAt>historyClearedAt {
      historyClearedAt=clearedAt
      recentIds=[];playCounts=[:];totalListeningSeconds=0
      linkListenedAt=0;remoteResume=nil
      changed=true
    }
    let priorCatalog=tracksById
    for t in playlistTracks { register(t) }
    if playlistTracks.contains(where:{priorCatalog[$0.id]==nil}) { changed=true }
    for t in favorites { register(t) }

    if !favorites.isEmpty {
      var seen = Set(favoriteIds)
      var appended: [String] = []
      for t in favorites where seen.insert(t.id).inserted {
        appended.append(t.id)
      }
      if !appended.isEmpty {
        favoriteIds.append(contentsOf: appended)
        changed = true
      }
    }

    let tomb = Dictionary((deletedPlaylists + deleted).map { ($0.id,$0.at) }, uniquingKeysWith:max)
    let mergedTombs = tomb.map { BackupTombstone(id:$0.key,at:$0.value) }.sorted { $0.id < $1.id }
    if mergedTombs != deletedPlaylists { deletedPlaylists = mergedTombs; changed = true }
    var next = playlists
    var index = Dictionary(next.enumerated().map { ($1.id,$0) }, uniquingKeysWith:min)
    for item in incomingPlaylists {
      if let i = index[item.id] {
        let incoming=Self.ms(item.updatedAt ?? item.createdAt), current=Self.ms(next[i].updatedAt ?? next[i].createdAt)
        if item.partial==true || next[i].partial==true || incoming>current || (canonical && incoming==current) {
          next[i] = item.preservingPrivate(next[i],priorCatalog)
        }
      } else { index[item.id] = next.count; next.append(item) }
    }
    next.removeAll { (tomb[$0.id] ?? -1) >= Self.ms($0.updatedAt ?? $0.createdAt) }
    // Remote audio is playable immediately, but is never tagged as a local file.
    for t in downloads { register(t) }
    if !downloads.isEmpty {
      let id = "lume_link_downloads"
      if let i = next.firstIndex(where: { $0.id == id }) {
        var seen = Set(next[i].trackIds)
        let additions = downloads.map(\.id).filter { seen.insert($0).inserted }
        if !additions.isEmpty { next[i].trackIds += additions; next[i].updatedAt = Date() }
      } else if tomb[id] == nil {
        next.append(MusicPlaylist(id:id,name:"Baixadas · Lume Link",trackIds:downloads.map(\.id),sourceBadge:"Lume Link"))
      }
    }
    if canonical { next = next.inAccountOrder(incomingPlaylists.map(\.id)) { $0.id } }
    if next != playlists { playlists = next; changed = true }
    for t in recents { register(t) }
    if clearedAt==historyClearedAt {
    var ids = recents.map(\.id)
    let newer = listenedAt > max(linkListenedAt,historyClearedAt) && !AudioPlayer.shared.isPlaying
    if newer {
      linkListenedAt = listenedAt
      changed = true
      if let pb = playback, let t = pb.currentTrack {
        register(t); ids.insert(t.id,at:0)
        remoteResume = (t.id,pb.currentTime)
      }
    }
    var seenRec = Set<String>()
    let history = Array((newer ? ids + recentIds : recentIds + ids).filter { seenRec.insert($0).inserted }.prefix(120))
    if history != recentIds { recentIds = history; changed = true }
    let plays = playCounts.merging(counts,uniquingKeysWith:max)
    if plays != playCounts { playCounts = plays; changed = true }
    if seconds > totalListeningSeconds { totalListeningSeconds = seconds; changed = true }
    }

    if !extraArtists.isEmpty {
      var seen = Set(followedArtists.map { $0.lowercased() })
      for a in extraArtists where !a.isEmpty && seen.insert(a.lowercased()).inserted {
        followedArtists.append(a)
        changed = true
      }
    }

    if !extraAlbums.isEmpty {
      var seen = Set(savedAlbums.map(\.id))
      for alb in extraAlbums where seen.insert(alb.id).inserted {
        savedAlbums.append(alb)
        changed = true
      }
    }

    if applyEdits(edits) { changed=true }
    if canonical {
      let ids = favoriteIds.inAccountOrder(favorites.map(\.id)) { $0 }
      let artists = followedArtists.inAccountOrder(extraArtists.map { $0.lowercased() }) { $0.lowercased() }
      let albums = savedAlbums.inAccountOrder(extraAlbums.map(\.id)) { $0.id }
      if ids != favoriteIds { favoriteIds = ids; changed = true }
      if artists != followedArtists { followedArtists = artists; changed = true }
      if albums != savedAlbums { savedAlbums = albums; changed = true }
    }
    if changed {
      // Preserve the original edit clock (do not re-stamp an incoming edit as a new local one).
      refreshBookkeeping()
      save(metadataOnly:canonical)
      NotificationCenter.default.post(name:.lumeLibraryChanged,object:nil)
    }
  }

  func renamePlaylist(_ id:String, to name:String) {
    let clean=name.trimmingCharacters(in:.whitespacesAndNewlines)
    guard !clean.isEmpty,let idx=playlists.firstIndex(where:{ $0.id==id }) else { return }
    playlists[idx].name=clean
    let change=CloudMark("rename",id,false,name:clean).localEdit(cloudMarks,after:playlists[idx].lastChangeMs)
    playlists[idx].updatedAt=EditClock.date(change.at)
    cloudMarks=CloudEdits(cloudMarks,[change]).marks
    save()
  }

  func receiveAddition(_ t: Track, id: String, name: String, at: Int64) {
    guard t.canCloudSync, at>0,!deletedPlaylists.contains(where: { $0.id==id }) else { return }
    let stamp=min(at,EditClock.now+300_000)
    let prior=cloudMarks.first { $0.kind=="track" && $0.list==id && $0.id==t.id }
    guard (prior?.at ?? 0)<stamp else { return }
    if let i = playlists.firstIndex(where: { $0.id == id }) {
      let old=playlists[i]
      if !old.trackIds.contains(t.id) {
        guard prior != nil || old.partial==true || old.lastChangeMs<=stamp else {return}
        playlists[i].trackIds.append(t.id)
      }
      playlists[i].updatedAt=EditClock.date(max(stamp,old.lastChangeMs))
      if playlists[i].artworkURL.isEmpty { playlists[i].artworkURL = t.artworkURL }
    } else {
      playlists.append(MusicPlaylist(id:id,name:name,artworkURL:t.artworkURL,trackIds:[t.id],
        createdAt:EditClock.date(1),updatedAt:EditClock.date(stamp),partial:true))
    }
    cloudMarks=CloudEdits(cloudMarks,[CloudMark("track",t.id,false,id,at:stamp)]).marks
    register(t)
    refreshBookkeeping()
    save()
    NotificationCenter.default.post(name:.lumeLibraryChanged,object:nil)
  }

  func addTrack(_ track: Track, toPlaylist playlistId: String) {
    register(track)
    guard let idx = playlists.firstIndex(where: { $0.id == playlistId }) else { return }
    if !playlists[idx].trackIds.contains(track.id) {
      playlists[idx].trackIds.append(track.id)
      if playlists[idx].artworkURL.isEmpty && !track.artworkURL.isEmpty {
        playlists[idx].artworkURL = track.artworkURL
      }
      mark("track",track.id,false,playlistId)
      save()
      LumeLinkSender.shared.record(track,playlist:playlists[idx])
    }
  }

  func removeTrack(_ trackId: String, fromPlaylist playlistId: String) {
    guard let idx = playlists.firstIndex(where: { $0.id == playlistId }) else { return }
    guard playlists[idx].trackIds.contains(trackId) else {return}
    playlists[idx].trackIds.removeAll { $0 == trackId }
    mark("track",trackId,true,playlistId)
    save()
  }

  func deletePlaylist(_ playlistId: String) {
    playlists.removeAll { $0.id == playlistId }
    save()
  }

  func markDownloaded(_ track: Track, fileSize: Int64? = nil) {
    register(track)
    downloadedIds.insert(track.id)
    if let sz = fileSize, sz > 0 {
      let prev = cachedFileSizes[track.id] ?? 0
      cachedFileSizes[track.id] = sz
      offlineStorageBytes = max(0, offlineStorageBytes - prev + sz)
    } else {
      refreshOfflineStorageInBackground()
    }
    save()
  }

  var favoriteTracks: [Track] { favoriteIds.compactMap { tracksById[$0] } }
  var recentTracks: [Track] { recentIds.compactMap { tracksById[$0] } }
  var downloadedTracks: [Track] {
    if let cached = cachedDownloadedTracks { return cached }
    let list = downloadedIds.compactMap { tracksById[$0] }
      .sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending }
    cachedDownloadedTracks = list
    return list
  }

  func tracks(in playlist: MusicPlaylist) -> [Track] {
    playlist.trackIds.compactMap { tracksById[$0] }
  }

  var offlineStorageFormatted: String {
    let mb = Double(offlineStorageBytes) / (1024.0 * 1024.0)
    return Self.formatMB(mb)
  }

  private func reconcileOfflineFiles() {
    let destination=storeURL
    let dir = offlineDir
    let currentIds = downloadedIds
    let knownIds = currentIds.union(tracksById.keys)
    Task.detached(priority: .utility) { [weak self] in
      let fm = FileManager.default
      var valid = Set<String>()
      var sizes: [String: Int64] = [:]
      var total: Int64 = 0
      guard let files = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: [.fileSizeKey]) else { return }
      let names = Set(files.map(\.lastPathComponent))
      for id in knownIds {
        let base = self?.safeName(id) ?? ""
        let target = ["m4a", "mp4", "mp3"].map { "\(base).\($0)" }
          .first(where: names.contains).map { dir.appendingPathComponent($0) }
        if let target {
          let sz = Int64((try? target.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
          if sz > 4096 {
            valid.insert(id)
            sizes[id] = sz
            total += sz
          } else {
            try? fm.removeItem(at: target)
          }
        }
      }
      // Remove arquivos temporários órfãos de downloads interrompidos
      if let files = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
        for f in files where f.pathExtension == "part" || f.lastPathComponent.hasSuffix(".dl.mp4") {
          try? fm.removeItem(at: f)
        }
      }
      let finalValid = valid
      let finalSizes = sizes
      let finalTotal = total
      await MainActor.run { [weak self] in
        guard let self,self.storeURL==destination else { return }
        // Preserva downloads adicionados enquanto a varredura rodava
        let newlyAdded = self.downloadedIds.subtracting(currentIds)
        let merged = finalValid.subtracting(currentIds.subtracting(self.downloadedIds)).union(newlyAdded)
        if merged != self.downloadedIds {
          self.downloadedIds = merged
          if !currentIds.isEmpty && merged.isEmpty && self.offlineMode {
            self.offlineMode = false
          }
          self.save()
        }
        for (id, sz) in finalSizes { self.cachedFileSizes[id] = sz }
        var sum = finalTotal
        for id in newlyAdded { sum += self.cachedFileSizes[id] ?? 0 }
        self.offlineStorageBytes = sum
      }
    }
  }

  private func refreshOfflineStorageInBackground() {
    let dir = offlineDir
    Task.detached(priority: .utility) { [weak self] in
      let fm = FileManager.default
      guard let files = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: [.fileSizeKey]) else { return }
      let total = files.reduce(Int64(0)) { acc, u in
        guard u.pathExtension == "m4a" || u.pathExtension == "mp4" || u.pathExtension == "mp3" else { return acc }
        let sz = (try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
        return acc + Int64(sz)
      }
      await MainActor.run { [weak self] in
        self?.offlineStorageBytes = total
      }
    }
  }

  nonisolated private func safeName(_ id: String) -> String {
    id.replacingOccurrences(of: "[^A-Za-z0-9_-]", with: "_", options: .regularExpression)
  }

  private func load() {
    guard FileManager.default.fileExists(atPath:storeURL.path) else { return }
    guard let data = try? Data(contentsOf: storeURL),
          let snap = try? JSONDecoder().decode(Snapshot.self, from: data) else { profileIndexReadable=false;return }
    applySnapshot(snap)
    if let at=snap.profileListenedAt {linkListenedAt=at}
    if profiles.active != nil {stage=snap.profileStage}
  }
  private func applySnapshot(_ snap:Snapshot) {
    tracksById = snap.tracksById
    favoriteIds = snap.favoriteIds
    recentIds = snap.recentIds
    playlists = snap.playlists
    downloadedIds = Set(snap.downloadedIds)
    searchHistory = snap.searchHistory
    visualizerStyle = snap.visualizerStyle.resolved
    soundProfile = snap.soundProfile
    animatedArtEnabled = snap.animatedArtEnabled
    autoTranslateLyrics = snap.autoTranslateLyrics
    followedArtists = snap.followedArtists ?? []
    playCounts = snap.playCounts ?? [:]
    seenReleaseIds = Set(snap.seenReleaseIds ?? [])
    savedAlbums = snap.savedAlbums ?? []
    customEQGains = snap.customEQGains ?? [0, 0, 0, 0, 0]
    crossfadeSeconds = snap.crossfadeSeconds ?? 0
    offlineMode = snap.offlineMode ?? false
    autoDownloadFavorites = snap.autoDownloadFavorites ?? false
    totalListeningSeconds = snap.totalListeningSeconds ?? 0
    turntableFinish = snap.turntableFinish ?? .obsidian
    vinylEdition = snap.vinylEdition ?? .classicBlack
    turntable3D = snap.turntable3D ?? true
    cassetteStyle = snap.cassetteStyle ?? .smokedStudio
    introEnabled = snap.introEnabled ?? true
    deletedPlaylists = snap.deletedPlaylists ?? []
    cloudMarks=snap.cloudMarks ?? []
    historyClearedAt=snap.historyClearedAt ?? 0
    cloudPrefs=snap.cloudPrefs ?? CloudPrefs()
    if let name=cloudPrefs.name { userName=name.value }
    remoteResume=snap.cloudResume.map { ($0.currentTrack.id,$0.currentTime) }
    applyEdits([])
    invalidateDerivedCaches()
  }

  private var saveTask: Task<Void, Never>?

  private func snapshot()->Snapshot {
    Snapshot(
      tracksById: tracksById,
      favoriteIds: favoriteIds,
      recentIds: recentIds,
      playlists: playlists,
      downloadedIds: Array(downloadedIds),
      searchHistory: searchHistory,
      visualizerStyle: visualizerStyle,
      soundProfile: soundProfile,
      animatedArtEnabled: animatedArtEnabled,
      autoTranslateLyrics: autoTranslateLyrics,
      followedArtists: followedArtists,
      playCounts: playCounts,
      seenReleaseIds: Array(seenReleaseIds),
      savedAlbums: savedAlbums,
      customEQGains: customEQGains,
      crossfadeSeconds: crossfadeSeconds,
      offlineMode: offlineMode,
      autoDownloadFavorites: autoDownloadFavorites,
      totalListeningSeconds: totalListeningSeconds,
      turntableFinish: turntableFinish,
      vinylEdition: vinylEdition,
      turntable3D: turntable3D,
      cassetteStyle: cassetteStyle,
      introEnabled: introEnabled,
      deletedPlaylists: deletedPlaylists,
      cloudMarks: cloudMarks, cloudResume: cloudResume,historyClearedAt:historyClearedAt,cloudPrefs:cloudPrefs,
      profileListenedAt:linkListenedAt,profileStage:stage
    )
  }
  func save(metadataOnly: Bool = false) {
    guard bookkeepingReady && !applyingPrefs && profileIndexReadable else { return }
    if !metadataOnly { capturePrefs(); trackLibraryChanges(); CloudLibrary.shared.changed() }
    let snap=snapshot()
    let writer=libraryWriter
    let url = storeURL
    let delayMs = metadataOnly ? 900 : 160
    saveTask?.cancel()
    saveTask = Task.detached(priority: .utility) {
      try? await Task.sleep(for: .milliseconds(delayMs))
      if Task.isCancelled { return }
      if let data = try? JSONEncoder().encode(snap) {
        writer.withLock { if !Task.isCancelled {try? data.write(to:url,options:.atomic)} }
      }
    }
  }
}

extension LibraryStore {
  private static var cachedFmtCode = ""
  private static var cachedGbFmt: NumberFormatter?
  private static var cachedMbFmt: NumberFormatter?

  private static func ensureFormatters() {
    let code = LumeI18n.currentCode
    guard code != cachedFmtCode || cachedGbFmt == nil || cachedMbFmt == nil else { return }
    cachedFmtCode = code
    let loc = Locale(identifier: code)
    let gb = NumberFormatter()
    gb.locale = loc
    gb.numberStyle = .decimal
    gb.minimumFractionDigits = 2
    gb.maximumFractionDigits = 2
    cachedGbFmt = gb
    let mb = NumberFormatter()
    mb.locale = loc
    mb.numberStyle = .decimal
    mb.minimumFractionDigits = 0
    mb.maximumFractionDigits = 1
    cachedMbFmt = mb
  }

  /// "0 MB", "12,4 MB", "1,25 GB" (vírgula decimal pt-BR).
  static func formatMB(_ mb: Double) -> String {
    if mb < 0.05 { return "0 MB" }
    ensureFormatters()
    if mb >= 1024 {
      return (cachedGbFmt?.string(from: NSNumber(value: mb / 1024)) ?? "0") + " GB"
    }
    return (cachedMbFmt?.string(from: NSNumber(value: mb)) ?? "0") + " MB"
  }
}

// MARK: - Backup da biblioteca (contrato 5.2 A)

extension LibraryStore {
  static func ms(_ d: Date) -> Int64 { Int64((d.timeIntervalSince1970 * 1000).rounded()) }
  static func date(ms: Int64) -> Date { Date(timeIntervalSince1970: Double(ms) / 1000) }

  private static func playlistHash(_ p: MusicPlaylist) -> Int {
    var h = Hasher()
    h.combine(p.name)
    h.combine(p.trackIds)
    return h.finalize()
  }

  /// Guarda o "retrato" atual das playlists/curtidas/seguidos como referência para detectar mudanças.
  fileprivate func refreshBookkeeping() {
    var hashes: [String: Int] = [:]
    var sig = Hasher()
    for p in playlists {
      let h = Self.playlistHash(p)
      hashes[p.id] = h
      sig.combine(p.id); sig.combine(h)
    }
    sig.combine(favoriteIds)
    sig.combine(followedArtists.map { $0.lowercased() })
    playlistHashes = hashes
    playlistTimes = Dictionary(playlists.map { ($0.id,$0.lastChangeMs) },uniquingKeysWith:max)
    librarySignature = sig.finalize()
  }

  /// Chamado em todo `save()`: carimba `updatedAt` nas playlists que mudaram, registra as apagadas e, se algo do
  /// que vai no backup mudou, avisa o serviço de backup (que espera 20 s antes de enviar).
  fileprivate func trackLibraryChanges() {
    guard bookkeepingReady else { return }
    let nowMs = EditClock.now
    var copy = playlists
    var stamped = false
    var seen = Set<String>()
    for i in copy.indices {
      let p = copy[i]
      seen.insert(p.id)
      let h = Self.playlistHash(p)
      if playlistHashes[p.id] != h {
        let prev=playlistTimes[p.id] ?? p.lastChangeMs
        let at=max(p.lastChangeMs,EditClock.next(prev,now:nowMs))
        copy[i].updatedAt = EditClock.date(at)
        stamped = true
      } else if p.updatedAt == nil {
        copy[i].updatedAt = p.createdAt
        stamped = true
      }
    }
    var tombs = deletedPlaylists
    for id in playlistHashes.keys where !seen.contains(id) {
      let at=EditClock.next(playlistTimes[id] ?? 0,tombs.first { $0.id==id }?.at ?? 0,now:nowMs)
      tombs.removeAll { $0.id == id }
      tombs.append(BackupTombstone(id:id,at:at))
    }
    tombs = tombs.filter { nowMs - $0.at < LibraryMerge.tombstoneTTLms }
    if tombs != deletedPlaylists { deletedPlaylists = tombs }
    if stamped { playlists = copy }

    let before = librarySignature
    refreshBookkeeping()
    if before != librarySignature {
      NotificationCenter.default.post(name: .lumeLibraryChanged, object: nil)
    }
  }

  /// Foto da biblioteca no formato do backup. Faixas sem videoId (arquivos locais) não entram.
  func exportBackup() -> LibraryV1 {
    func bt(_ t: Track) -> BackupTrack? {
      guard let v = t.videoId, !v.isEmpty else { return nil }
      return BackupTrack(
        videoId: v, title: t.title, artist: t.artist,
        album: t.album.isEmpty ? nil : t.album,
        durationSec: t.duration > 0 ? t.duration.rounded() : nil,
        artworkUrl: t.artworkURL.hasPrefix("http") ? t.artworkURL : nil)
    }
    func unique(_ list: [BackupTrack]) -> [BackupTrack] {
      var seen = Set<String>()
      return list.filter { seen.insert($0.videoId).inserted }
    }
    let lists = playlists.map { p -> BackupPlaylist in
      BackupPlaylist(
        id: p.id, name: p.name, created: Self.ms(p.createdAt), updated: Self.ms(p.updatedAt ?? p.createdAt),
        tracks: unique(p.trackIds.compactMap { tracksById[$0] }.compactMap(bt)))
    }
    return LibraryV1(
      exportedAt: Self.ms(Date()), platform: AccessConfig.platform, app: AccessConfig.appVersion,
      playlists: lists,
      liked: unique(favoriteIds.compactMap { tracksById[$0] }.compactMap(bt)),
      followed: followedArtists,
      deletedPlaylists: deletedPlaylists)
  }

  struct BackupApplySummary: Equatable {
    var addedPlaylists = 0
    var updatedPlaylists = 0
    var removedPlaylists = 0
    var addedLiked = 0
    var addedFollowed = 0
    var changed: Bool { addedPlaylists + updatedPlaylists + removedPlaylists + addedLiked + addedFollowed > 0 }
  }

  /// Mescla o backup do painel com a biblioteca local (nunca apaga nada sem motivo; ver `LibraryMerge`).
  @discardableResult
  func applyBackupMerge(_ remote: LibraryV1) -> BackupApplySummary {
    var summary = BackupApplySummary()
    let local = exportBackup()
    let merged = LibraryMerge.merge(local: local, remote: remote, now: Self.ms(Date()))
    let localEntries = Dictionary(local.playlists.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })

    var idByVideo: [String: String] = [:]
    for (id, t) in tracksById {
      guard let v = t.videoId, !v.isEmpty else { continue }
      if id == v || idByVideo[v] == nil { idByVideo[v] = id }
    }
    func localId(_ b: BackupTrack) -> String {
      if let id = idByVideo[b.videoId] { return id }
      let t = Track(id: b.videoId, videoId: b.videoId, title: b.title, artist: b.artist, album: b.album ?? "",
                    duration: b.durationSec ?? 0, artworkURL: b.artworkUrl ?? "")
      register(t)
      idByVideo[b.videoId] = t.id
      return t.id
    }

    // Playlists
    let mergedIds = Set(merged.playlists.map(\.id))
    var result: [MusicPlaylist] = []
    for lp in playlists {
      guard mergedIds.contains(lp.id) else { summary.removedPlaylists += 1; continue }
      guard let mp = merged.playlists.first(where: { $0.id == lp.id }), mp != localEntries[lp.id] else { result.append(lp); continue }
      // A versão do backup é mais nova: nome e faixas dela, mas faixas locais sem videoId ficam no fim.
      var upd = lp
      var ids = mp.tracks.map(localId)
      for id in lp.trackIds where !ids.contains(id) {
        let hasVideo = (tracksById[id]?.videoId).map { !$0.isEmpty } ?? false
        if !hasVideo { ids.append(id) }
      }
      upd.name = mp.name
      upd.trackIds = ids
      upd.updatedAt = Self.date(ms: mp.updated)
      if upd.artworkURL.isEmpty { upd.artworkURL = mp.tracks.compactMap(\.artworkUrl).first ?? "" }
      result.append(upd)
      summary.updatedPlaylists += 1
    }
    let have = Set(playlists.map(\.id))
    for mp in merged.playlists where !have.contains(mp.id) {
      result.append(MusicPlaylist(
        id: mp.id, name: mp.name, artworkURL: mp.tracks.compactMap(\.artworkUrl).first ?? "",
        trackIds: mp.tracks.map(localId), sourceBadge: "Lume",
        createdAt: Self.date(ms: mp.created), updatedAt: Self.date(ms: mp.updated)))
      summary.addedPlaylists += 1
    }
    if summary.addedPlaylists + summary.updatedPlaylists + summary.removedPlaylists > 0 { playlists = result }
    deletedPlaylists = merged.deletedPlaylists

    // Curtidas: mantém a ordem local e acrescenta as que faltam no fim.
    var haveVideos = Set(favoriteIds.compactMap { tracksById[$0]?.videoId })
    let haveIds = Set(favoriteIds)
    for b in merged.liked where !haveVideos.contains(b.videoId) {
      let id = localId(b)
      if !haveIds.contains(id) { favoriteIds.append(id); summary.addedLiked += 1 }
      haveVideos.insert(b.videoId)
    }

    // Seguidos
    for a in merged.followed where !isFollowing(a) {
      followedArtists.append(a)
      summary.addedFollowed += 1
    }

    applyEdits([])
    refreshBookkeeping()
    if summary.changed || deletedPlaylists != local.deletedPlaylists { save() }
    return summary
  }
}

extension Notification.Name {
  /// Playlists, curtidas ou artistas seguidos mudaram (o backup dispara 20 s depois).
  static let lumeLibraryChanged = Notification.Name("lume.library.changed")
  /// Um acesso vitalício foi ativado, transferido ou restaurado neste aparelho.
  static let lumeLifetimeAdopted = Notification.Name("lume.access.lifetimeAdopted")
}
