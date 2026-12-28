import AVFoundation
import CryptoKit
import SwiftUI
import UIKit

// MARK: - Lume Link (6.5): Pareamento por QR Code para Windows & Android TV / Fire Stick

/// Dados lidos do QR Code ou digitados manualmente para conectar ao Lume Music Windows ou Android TV.
struct LumeLinkTarget: Equatable {
  let host: String
  let port: Int
  let token: String
  let deviceName: String
  let platform: String // "windows" | "tv" | "android"
  let hosts: [String]
  var linkKey: String? = nil

  var candidateHosts: [String] {
    var out: [String] = []
    for h in [host] + hosts {
      let clean = h.trimmingCharacters(in: .whitespacesAndNewlines)
      if !clean.isEmpty && !out.contains(clean) { out.append(clean) }
    }
    return out
  }

  // Both camera and paste must use the same protected Lume Link v2 target.
  static func protectedTarget(_ raw: String) -> LumeLinkTarget? {
    guard let t = parse(raw), let key = t.linkKey,
          key.range(of: "^[A-Za-z0-9_-]{32,128}$", options: .regularExpression) != nil,
          t.token.range(of: "^[A-Za-z0-9_-]{6,64}$", options: .regularExpression) != nil,
          !t.localHosts.isEmpty else { return nil }
    return t
  }

  var localHosts: [String] {
    candidateHosts.filter { host in
      let parts = host.components(separatedBy: ".")
      let ip = parts.compactMap { UInt8($0) }
      guard ip.count == 4, ip.map({ String($0) }) == parts else { return false }
      return ip[0] == 10 || (ip[0] == 192 && ip[1] == 168) || (ip[0] == 172 && (16...31).contains(ip[1]))
    }
  }

  static func parse(_ raw: String) -> LumeLinkTarget? {
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty else { return nil }
    if let url = URL(string: trimmed),
       url.scheme?.lowercased() == "lumelink", url.host?.lowercased() == "pair",
       let comps = URLComponents(url: url, resolvingAgainstBaseURL: false),
       let items = comps.queryItems {
      func q(_ name: String) -> String? { items.first(where: { $0.name == name })?.value }
      guard let host = q("host")?.trimmingCharacters(in: .whitespacesAndNewlines), !host.isEmpty,
            let portStr = q("port"), let port = Int(portStr), port > 0 && port < 65536,
            let token = q("token")?.trimmingCharacters(in: .whitespacesAndNewlines), !token.isEmpty else { return nil }
      let platform = q("platform") ?? "windows"
      let rawName = (q("name") ?? (platform == "windows" ? "Lume Music Windows" : "Lume Music TV"))
        .replacingOccurrences(of: "+", with: " ")
      let extraHosts = (q("hosts") ?? "")
        .split(separator: ",")
        .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        .filter { !$0.isEmpty }
      return LumeLinkTarget(host: host, port: port, token: token, deviceName: rawName, platform: platform, hosts: extraHosts, linkKey: q("key"))
    }

    // Entrada manual: "192.168.1.50:49821 ABCDEF123456" ou "192.168.1.50 49821 ABCDEF123456"
    let tokens = trimmed
      .replacingOccurrences(of: "|", with: " ")
      .replacingOccurrences(of: ",", with: " ")
      .split(whereSeparator: { $0.isWhitespace })
      .map(String.init)
    if tokens.count >= 2, tokens[0].contains(":") {
      let hp = tokens[0].split(separator: ":", maxSplits: 1).map(String.init)
      if hp.count == 2, let port = Int(hp[1]), port > 0 && port < 65536, !hp[0].isEmpty, !tokens[1].isEmpty {
        return LumeLinkTarget(host: hp[0], port: port, token: tokens[1].uppercased(), deviceName: "Lume Music TV", platform: "tv", hosts: [])
      }
    } else if tokens.count >= 3, let port = Int(tokens[1]), port > 0 && port < 65536, !tokens[0].isEmpty, !tokens[2].isEmpty {
      return LumeLinkTarget(host: tokens[0], port: port, token: tokens[2].uppercased(), deviceName: "Lume Music TV", platform: "tv", hosts: [])
    }
    return nil
  }
}

/// Snapshot completo da conta + reprodução ao vivo transferido pelo Lume Link (JSON compatível com iOS, Android, TV e Windows).
struct LumeLinkPayload: Codable {
  struct AccessTransfer: Codable {
    var lifetimeCode: String?
    var lifetimeOrder: String?
    var token: String?
    var plan: String?
    var isLifetime: Bool
    var hasAccess: Bool
    var deviceId: String
  }
  /// DTO compatível com Windows (Go) e Fire Stick / Android TV (Kotlin): datas em epoch ms inteiros!
  struct PlaylistTransfer: Codable {
    var id: String
    var name: String
    var subtitle: String
    var artworkURL: String
    var trackIds: [String]
    var sourceBadge: String
    var createdAt: Int64
    var updatedAt: Int64
    var partial: Bool?

    init(from p: MusicPlaylist) {
      self.id = p.id
      self.name = p.name
      self.subtitle = p.subtitle
      self.artworkURL = p.artworkURL
      self.trackIds = p.trackIds
      self.sourceBadge = p.sourceBadge
      self.partial = p.partial
      self.createdAt = Int64((p.createdAt.timeIntervalSince1970 * 1000.0).rounded())
      self.updatedAt = Int64(((p.updatedAt ?? p.createdAt).timeIntervalSince1970 * 1000.0).rounded())
    }
  }
  struct PreferencesTransfer: Codable {
    var crossfadeSeconds: Double
    var soundProfile: String
    var customEQGains: [Float]
    var turntableFinish: String
    var vinylEdition: String
    var turntable3D: Bool
    var cassetteStyle: String
    var visualizerStyle: String
    var economyMode: Bool
    var language: String
    var region: String
  }
  struct PlaybackTransfer: Codable {
    var currentTrack: Track?
    var queue: [Track]
    var currentIndex: Int
    var currentTime: Double
    var isPlaying: Bool
    var shuffleEnabled: Bool
    var repeatMode: String
    var contextTitle: String
  }

  var stage: PlayerStage? = nil
  var marks: [CloudMark]? = nil
  var historyClearedAt: Int64? = nil
  var syncKey: String? = nil
  var deletedPlaylists: [BackupTombstone] = []
  var downloadedTracks: [Track] = []
  var listenedAt: Int64 = 0
  var version: Int = 1
  var sentAt: Double
  var sourceDevice: String
  var userName: String
  var access: AccessTransfer
  var favorites: [Track]
  var recentTracks: [Track]
  /// Todas as faixas referenciadas pelas playlists e histórico de plays (sem isso, playlists importadas chegavam zeradas no Windows/TV!).
  var playlistTracks: [Track] = []
  var playlists: [PlaylistTransfer]
  var followedArtists: [String]
  var savedAlbums: [AlbumShowcase]
  var playCounts: [String: Int]
  var playedFingerprints: [String]
  var onboardingGenres: [String]
  var totalListeningSeconds: Double
  var preferences: PreferencesTransfer
  var playback: PlaybackTransfer
}

@MainActor
final class LumeLinkSender: ObservableObject {
  static let shared = LumeLinkSender()

  @Published var busy = false
  @Published var statusMessage: String?
  @Published var errorMessage: String?

  private init() {}

  func buildPayload(full: Bool = true) -> LumeLinkPayload {
    let store = LibraryStore.shared
    let player = AudioPlayer.shared
    let access = AccessService.shared

    let favTracks = (full ? store.favoriteIds : []).compactMap { store.tracksById[$0] }
    let recTracks = store.recentIds.prefix(120).compactMap { store.tracksById[$0] }
    let offset = max(0,player.currentIndex - 20)
    let queueSlice = Array(player.queue.dropFirst(offset).prefix(60))
    let clampedIndex = min(max(0, player.currentIndex - offset), max(0, queueSlice.count - 1))

    // Coleta 100% das faixas referenciadas em todas as playlists e playCounts (deduplicadas contra favoritos/recentes)
    // para que nenhuma playlist (ex.: 100+ músicas importadas do Spotify) chegue zerada ou incompleta no Windows/TV!
    var coveredIds = Set<String>()
    for t in favTracks { coveredIds.insert(t.id) }
    for t in recTracks { coveredIds.insert(t.id) }
    var extraTracks: [Track] = []
    for pl in full ? store.playlists : [] {
      for tid in pl.trackIds {
        if coveredIds.insert(tid).inserted, let tr = store.tracksById[tid] {
          extraTracks.append(tr)
        }
      }
    }
    for tid in full ? Array(store.playCounts.keys) : [] {
      if coveredIds.insert(tid).inserted, let tr = store.tracksById[tid] {
        extraTracks.append(tr)
      }
    }

    return LumeLinkPayload(
      stage: store.stage,
      marks: full ? store.cloudMarks : nil,
      historyClearedAt: store.historyClearedAt,
      deletedPlaylists: store.deletedPlaylists,
      downloadedTracks: (full ? store.downloadedIds.sorted() : []).compactMap { store.tracksById[$0] }.filter { !$0.deviceAudio },
      listenedAt: player.isPlaying ? EditClock.next(store.linkListenedAt,store.historyClearedAt) : store.linkListenedAt,
      sentAt: Date().timeIntervalSince1970,
      sourceDevice: UIDevice.current.name,
      userName: store.userName,
      access: LumeLinkPayload.AccessTransfer(
        lifetimeCode: access.lifetimeCode,
        lifetimeOrder: access.lifetimeOrder,
        token: access.token,
        plan: access.isLifetime ? "Vitalício" : nil,
        isLifetime: access.isLifetime,
        hasAccess: !access.needsCode || access.hasValidAccess || access.isLifetime || access.token != nil,
        deviceId: access.deviceId
      ),
      favorites: favTracks,
      recentTracks: recTracks,
      playlistTracks: extraTracks,
      playlists: (full ? store.playlists : []).map { LumeLinkPayload.PlaylistTransfer(from: $0) },
      followedArtists: store.followedArtists,
      savedAlbums: store.savedAlbums,
      playCounts: store.playCounts,
      playedFingerprints: LumeDNAEngine.shared.exportFingerprints(),
      onboardingGenres: (UserDefaults.standard.array(forKey: "lume.onboarding.genres") as? [String]) ?? [],
      totalListeningSeconds: store.totalListeningSeconds,
      preferences: .init(
        crossfadeSeconds: store.crossfadeSeconds,
        soundProfile: store.soundProfile.rawValue,
        customEQGains: store.customEQGains,
        turntableFinish: store.turntableFinish.rawValue,
        vinylEdition: store.vinylEdition.rawValue,
        turntable3D: store.turntable3D,
        cassetteStyle: store.cassetteStyle.rawValue,
        visualizerStyle: store.visualizerStyle.rawValue,
        economyMode: store.economyMode,
        language: LanguageManager.shared.resolvedCode,
        region: RegionService.current
      ),
      playback: .init(
        currentTrack: player.currentTrack,
        queue: queueSlice,
        currentIndex: clampedIndex,
        currentTime: PlaybackClock.shared.currentTime,
        isPlaying: player.isPlaying,
        shuffleEnabled: player.shuffleEnabled,
        repeatMode: player.repeatMode.rawValue,
        contextTitle: player.contextTitle
      )
    )
  }

  func pair(with target: LumeLinkTarget) async -> Bool {
    let access=AccessService.shared
    guard !busy,access.prepareLibrary() else { return false }
    let pairingProfile=access.libraryProfile
    busy = true
    errorMessage = nil
    statusMessage = L("Conectando a {0}…", target.deviceName)
    defer { busy = false }

    let hostsToTry = target.localHosts
    guard let key = target.linkKey, key.count >= 32, !hostsToTry.isEmpty else {
      errorMessage = L("Endereço de pareamento inválido.")
      return false
    }

    do {
      var payload = buildPayload()
      let secret = UUID().uuidString + UUID().uuidString
      // New receivers retain the scoped link key, not a reusable phone bearer.
      if payload.access.isLifetime {
        payload.access.token = nil
        guard ownerKey != nil else { throw URLError(.userAuthenticationRequired) }
        payload.syncKey = secret
      }
      let raw = try JSONEncoder().encode(payload)

      // Sessão efêmera sem cache/keep-alive antigo para suportar múltiplos pareamentos (Windows + Fire Stick + TVs) em sequência!
      let cfg = URLSessionConfiguration.ephemeral
      cfg.timeoutIntervalForRequest = 18
      cfg.timeoutIntervalForResource = 25
      cfg.waitsForConnectivity = false
      let session = URLSession(configuration: cfg)
      defer { session.invalidateAndCancel() }

      // No 1º pareamento no iOS, o alerta de "Rede Local" falha a primeira conexão imediatamente enquanto está na tela.
      // Fazemos até 4 rodadas com pausas progressivas (1.2s, 2.0s, 2.5s) cobrindo todos os IPs candidatos da TV/PC.
      let backoffNs: [UInt64] = [1_200_000_000, 2_000_000_000, 2_500_000_000]
      var lastError: Error?

      for round in 0...backoffNs.count {
        if round == 1 {
          statusMessage = L("Aguardando conexão na rede local (aceite o aviso do iPhone se aparecer)…")
        }
        for candidateHost in hostsToTry {
          guard let url = URL(string: "http://\(candidateHost):\(target.port)/lume-link/pair?token=\(target.token)") else { continue }
          var req = URLRequest(url: url, timeoutInterval: 15)
          req.httpMethod = "POST"
          req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
          req.setValue(target.token, forHTTPHeaderField: "X-Lume-Token")
          req.setValue("close", forHTTPHeaderField: "Connection")
          req.setValue("1", forHTTPHeaderField: "X-Lume-Secure")
          guard pairingProfile==access.libraryProfile,access.prepareLibrary() else {return false}
          // A lost reply must not turn the next attempt into a replay.
          let data = try LinkWire.seal(raw, key, "pair")
          req.httpBody = data

          do {
            let (respData, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse else {
              throw URLError(.badServerResponse)
            }
            if (200..<300).contains(http.statusCode) {
              guard pairingProfile==access.libraryProfile,access.prepareLibrary() else {return false}
              let reply = try LinkWire.open(respData, key, data)
              try applySyncBackIfPresent(reply)
              if payload.syncKey != nil, let owner = ownerKey {
                var list = peers(owner)
                list.removeAll { $0.host == candidateHost && $0.port == target.port }
                list.append(Peer(host: candidateHost, port: target.port, secret: secret))
                Keychain.set(try JSONEncoder().encode(Array(list.suffix(16))).base64EncodedString(), for: owner)
                guard peers(owner).contains(where: { $0.secret == secret }) else {
                  errorMessage = L("Não foi possível guardar a conexão. Leia o QR novamente.")
                  return false
                }
              }
              CloudLibrary.shared.changed()
              Task { await self.syncStage() }
              Haptics.success()
              statusMessage = L("Conta e reprodução enviadas para {0}!", target.deviceName)
              return true
            }
            let msg = String(data: respData, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            errorMessage = msg.isEmpty ? L("Não foi possível conectar ({0}). Verifique se os dois aparelhos estão no mesmo Wi-Fi.", http.statusCode) : msg
            return false
          } catch {
            lastError = error
          }
        }
        if round < backoffNs.count {
          try? await Task.sleep(nanoseconds: backoffNs[round])
        }
      }

      let nsErr = lastError as NSError?
      let detail = nsErr?.localizedDescription ?? ""
      let localNetworkHint = L("QR reconhecido. Confira o Wi-Fi, a permissão de Rede Local do Lume Music e o firewall da rede privada no PC.")
      errorMessage = detail.isEmpty
        ? L("Sem resposta de {0}. {1}", target.deviceName, localNetworkHint)
        : L("Sem resposta de {0} ({1}). {2}", target.deviceName, detail, localNetworkHint)
      return false
    } catch {
      errorMessage = L("Erro ao preparar dados da conta: {0}", error.localizedDescription)
      return false
    }
  }

  /// Sincronia bidirecional: se o Windows/TV devolveu `syncBack` no 200 OK, importa no iPhone playlists e curtidas criadas lá.
  private struct Peer: Codable { let host: String; let port: Int; let secret: String }
  private var ownerKey: String? {
    let a = AccessService.shared
    guard a.isLifetime, a.hasValidAccess, a.prepareLibrary(), let code = a.lifetimeCode, !code.isEmpty else { return nil }
    return "lume.link." + SHA256.hash(data: Data((a.deviceId + code).utf8)).prefix(16).map { String(format:"%02x",$0) }.joined()
  }
  private func peers(_ owner: String) -> [Peer] {
    guard let value = Keychain.get(owner), let d = Data(base64Encoded: value) else { return [] }
    return (try? JSONDecoder().decode([Peer].self, from:d)) ?? []
  }

  private func peerHashes(_ scope:String,_ owner:String) -> [String]? {
    // A transient Keychain failure must not clear the last valid list of receivers.
    guard let value=Keychain.get(owner), let raw=Data(base64Encoded:value),
          let list=try? JSONDecoder().decode([Peer].self,from:raw),list.count<=16,
          list.allSatisfy({$0.secret.count>=32 && (1...65535).contains($0.port)}) else { return nil }
    return list.map { actionHash(scope+"."+actionHash(scope+":v1:"+$0.secret)) }
  }

  func libraryPeers() -> [String]? {
    ownerKey.flatMap {peerHashes("library",$0)}
  }

  func disconnect(_ revoke:([String]) async throws -> Bool) async throws {
    guard !busy,let owner=ownerKey else {throw LibraryIssue(L("Não foi possível concluir. Tente novamente."))}
    busy=true
    defer {busy=false}
    let stored=Keychain.get(owner)
    let hashes=["library","stage","actions"].flatMap {peerHashes($0,owner) ?? []}
    guard try await revoke(hashes),ownerKey==owner,Keychain.get(owner)==stored,
          Keychain.remove(owner),Keychain.get(owner)==nil else {
      throw LibraryIssue(L("Não foi possível concluir. Tente novamente."))
    }
  }
  private var syncingActions = false
  private func actionHash(_ value:String) -> String {
    SHA256.hash(data:Data(value.utf8)).map { String(format:"%02x",$0) }.joined()
  }
  private func actionKey(_ token:String) -> String { "track.actions." + actionHash(token) }

  func record(_ t: Track, playlist: MusicPlaylist? = nil) {
    guard t.acceptsSwipe, !t.deviceAudio, AccessService.shared.prepareLibrary(),let token=AccessService.shared.token, !token.isEmpty,
          let data=try? JSONEncoder().encode(t), let track=try? JSONSerialization.jsonObject(with:data) else { return }
    let d=UserDefaults.standard, key=actionKey(token)
    let source=d.string(forKey:key+".source") ?? UUID().uuidString
    d.set(source,forKey:key+".source")
    var event:[String:Any]=["track":track,"at":playlist?.lastChangeMs ?? PlayerStage.now,"id":UUID().uuidString,"source":source]
    if let playlist { event["playlistId"]=playlist.id; event["playlistName"]=playlist.name }
    var pending=d.array(forKey:key) ?? []
    if let raw=try? JSONSerialization.data(withJSONObject:event) { pending.append(raw) }
    d.set(pending,forKey:key)
    Task { await syncActions() }
  }

  func syncActions() async {
    let a=AccessService.shared, store=LibraryStore.shared
    guard !syncingActions, a.prepareLibrary(),!store.offlineMode, let token=a.token, !token.isEmpty else { return }
    syncingActions=true
    defer { syncingActions=false }
    let d=UserDefaults.standard, key=actionKey(token)
    for _ in 0..<10 {
      var body:[String:Any]=["device":a.deviceId,"platform":AccessConfig.platform,"app":AccessConfig.appVersion,"cursor":d.integer(forKey:key+".cursor")]
      if let owner=ownerKey,let hashes=peerHashes("actions",owner) { body["peers"]=hashes }
      let raw=d.array(forKey:key)?.first as? Data
      if let raw { body["action"]=try? JSONSerialization.jsonObject(with:raw) }
      guard let (status,json)=try? await a.send("POST","/api/library/actions",body:body,bearer:token,timeout:7),
            token==a.token, !Task.isCancelled else { return }
      guard status==200, let events=json["events"] as? [[String:Any]] else {
        if status==400,raw != nil { d.set(Array((d.array(forKey:key) ?? []).dropFirst()),forKey:key) }
        return
      }
      for event in events {
        guard let seq=event["seq"] as? Int, let obj=event["track"] as? [String:Any],
              let data=try? JSONSerialization.data(withJSONObject:obj), let t=try? JSONDecoder().decode(Track.self,from:data),
              let at=event["at"] as? Int64 else { return }
        if event["source"] as? String != d.string(forKey:key+".source") {
          if let id=event["playlistId"] as? String,let name=event["playlistName"] as? String {
            store.receiveAddition(t,id:id,name:name,at:at)
          } else { AudioPlayer.shared.playNextInQueue(t,remote:true) }
        }
        d.set(seq,forKey:key+".cursor")
      }
      var pending=d.array(forKey:key) ?? []
      if raw != nil && !pending.isEmpty { pending.removeFirst(); d.set(pending,forKey:key) }
      if pending.isEmpty && events.count<50 { break }
    }
  }

  func syncStage() async {
    let a = AccessService.shared, store = LibraryStore.shared
    guard a.prepareLibrary(),!store.offlineMode, let token = a.token, !token.isEmpty else { return }
    var body: [String:Any] = ["device":a.deviceId,"platform":AccessConfig.platform,"app":AccessConfig.appVersion]
    if let owner=ownerKey,let hashes=peerHashes("stage",owner) { body["peers"]=hashes }
    if let stage = store.stage { body["stage"] = ["mode":Int64(stage.mode),"at":stage.at] }
    guard let (status,json) = try? await a.send("POST","/api/library/stage",body:body,bearer:token,timeout:6),
          status == 200, !Task.isCancelled, token == a.token, let obj = json["stage"] as? [String:Any],
          let mode = obj["mode"] as? Int, let at = obj["at"] as? NSNumber else { return }
    store.mergeStage(PlayerStage(mode:mode,at:at.int64Value))
  }

  func monitor() async {
    var acknowledged: [String:Int] = [:]
    var remoteRevision: [String:String] = [:]
    while !Task.isCancelled {
      if !busy, let owner = ownerKey, !LibraryStore.shared.offlineMode {
        for peer in peers(owner) {
          guard !Task.isCancelled,ownerKey==owner,!busy,peers(owner).contains(where:{$0.secret==peer.secret}) else {break}
          guard let url = URL(string:"http://\(peer.host):\(peer.port)/lume-link/sync") else { continue }
          do {
            let store = LibraryStore.shared
            let revision = store.linkRevision
            // A lightweight poll can still receive edits when nothing changed here.
            var payload: LumeLinkPayload?
            if acknowledged[peer.secret] != revision || AudioPlayer.shared.isPlaying {
              var p = buildPayload(full: acknowledged[peer.secret] != revision)
              p.access = .init(isLifetime:false,hasAccess:false,deviceId:"")
              if acknowledged[peer.secret] == revision {
                p.playlists = []; p.playlistTracks = []; p.downloadedTracks = []; p.favorites = []
                p.followedArtists = []; p.savedAlbums = []; p.deletedPlaylists = []
                p.playCounts = [:]; p.recentTracks = []
              }
              let local = p.playback.currentTrack.map { CloudPosition(currentTrack:$0,currentTime:p.playback.currentTime) }
              let position = CloudPosition.latest(local,store.cloudResume,playing:p.playback.isPlaying,
                listened:store.linkListenedAt,cleared:store.historyClearedAt)
              p.playback.currentTrack = position?.currentTrack
              p.playback.currentTime = position?.currentTime ?? 0
              if position == nil { p.playback.isPlaying = false }
              p.playback.queue = []
              p.playedFingerprints = []
              p.onboardingGenres = []
              payload = p
            }
            let snapshot = payload
            let data = try await Task.detached(priority:.utility) {
              let bytes = try snapshot.map { try JSONEncoder().encode($0) } ?? Data("{}".utf8)
              return try LinkWire.seal(bytes, peer.secret, "sync")
            }.value
            guard !busy,ownerKey==owner,peers(owner).contains(where:{$0.secret==peer.secret}) else {break}
            var req = URLRequest(url:url,timeoutInterval:8)
            req.httpMethod = "POST"; req.httpBody = data
            req.allowsCellularAccess = false
            req.setValue(remoteRevision[peer.secret], forHTTPHeaderField:"X-Lume-Revision")
            req.setValue("1", forHTTPHeaderField:"X-Lume-Secure")
            let (bytes, response) = try await URLSession.shared.data(for:req)
            guard !Task.isCancelled, ownerKey == owner, !busy,peers(owner).contains(where:{$0.secret==peer.secret}),
                  (response as? HTTPURLResponse)?.statusCode == 200 else { continue }
            let reply = try LinkWire.open(bytes,peer.secret,data)
            try applySyncBackIfPresent(reply)
            remoteRevision[peer.secret] = (response as? HTTPURLResponse)?.value(forHTTPHeaderField:"X-Lume-Revision")
            acknowledged[peer.secret] = revision
          } catch { acknowledged[peer.secret] = nil }
        }
      }
      try? await Task.sleep(for:.seconds(15))
    }
  }

  private struct PairSyncBackResponse: Decodable {
    struct SyncBack: Decodable {
      var stage: PlayerStage?
      var recentTracks: [Track]?
      var playCounts: [String:Int]?
      var totalListeningSeconds: Double?
      var listenedAt: Int64?
      var playback: LumeLinkPayload.PlaybackTransfer?
      var deletedPlaylists: [BackupTombstone]?
      var marks: [CloudMark]?
      var historyClearedAt: Int64?
      var downloadedTracks: [Track]?
      var favorites: [Track]?
      var playlistTracks: [Track]?
      var playlists: [IncomingPlaylist]?
      var followedArtists: [String]?
      var savedAlbums: [AlbumShowcase]?
    }
    struct IncomingPlaylist: Decodable {
      var id: String
      var name: String
      var subtitle: String?
      var artworkURL: String?
      var trackIds: [String]?
      var sourceBadge: String?
      var createdAt: Double?
      var updatedAt: Double?
      var partial: Bool?
    }
    var syncBack: SyncBack?
  }

  private func applySyncBackIfPresent(_ data: Data) throws {
    guard !data.isEmpty else { return }
    // Older PCs also omit empty album fields.
    var input = data
    if var root = try? JSONSerialization.jsonObject(with: data) as? [String:Any],
       var back = root["syncBack"] as? [String:Any], let albums = back["savedAlbums"] as? [[String:Any]], !albums.isEmpty {
      back["savedAlbums"] = albums.map { album -> [String:Any] in
        var a = album
        for key in ["year","genre","artworkURL"] { if a[key] == nil { a[key] = "" } }
        if a["tracks"] == nil || a["tracks"] is NSNull { a["tracks"] = [Any]() }
        return a
      }
      root["syncBack"] = back
      input = try JSONSerialization.data(withJSONObject: root)
    }
    guard let back = try JSONDecoder().decode(PairSyncBackResponse.self, from: input).syncBack else { return }
    LibraryStore.shared.mergeStage(back.stage)
    let converted: [MusicPlaylist] = (back.playlists ?? []).map { p in
      func toDate(_ v: Double?) -> Date {
        guard let v, v.isFinite, v > 0 else { return Date(timeIntervalSince1970: 0) }
        return Date(timeIntervalSince1970: v > 10_000_000_000 ? v / 1000.0 : v)
      }
      return MusicPlaylist(
        id: p.id.isEmpty ? UUID().uuidString : p.id,
        name: p.name.isEmpty ? "Playlist" : p.name,
        subtitle: p.subtitle ?? "",
        artworkURL: p.artworkURL ?? "",
        trackIds: p.trackIds ?? [],
        sourceBadge: p.sourceBadge ?? "Lume",
        createdAt: toDate(p.createdAt),
        updatedAt: p.updatedAt.map(toDate),partial:p.partial
      )
    }
    LibraryStore.shared.mergeFromLumeLink(
      favorites: back.favorites ?? [],
      playlistTracks: back.playlistTracks ?? [],
      incomingPlaylists: converted,
      followedArtists: back.followedArtists ?? [],
      savedAlbums: back.savedAlbums ?? [],
      deleted: back.deletedPlaylists ?? [], recents: back.recentTracks ?? [],
      counts: back.playCounts ?? [:], seconds: back.totalListeningSeconds ?? 0,
      listenedAt: back.listenedAt ?? 0, playback: back.playback, downloads: back.downloadedTracks ?? [], edits:back.marks ?? [],clearedAt:back.historyClearedAt ?? 0
    )
  }
}

// MARK: - Scanner de Câmera QR Code (AVFoundation)

struct LumeLinkScannerSheet: View {
  @Environment(\.dismiss) private var dismiss
  @ObservedObject private var sender = LumeLinkSender.shared
  @State private var detected: LumeLinkTarget?
  @State private var manualText = ""
  @State private var showManual = false
  @State private var cameraDenied = false
  @State private var pairedOK = false

  var body: some View {
    NavigationStack {
      ZStack {
        Theme.canvas.ignoresSafeArea()
        VStack(spacing: 18) {
          if pairedOK {
            VStack(spacing: 14) {
              Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 64))
                .foregroundStyle(Theme.mint)
              Text(L("Conectado com sucesso!"))
                .font(Theme.font(24, .bold))
                .foregroundStyle(Theme.text)
              if let msg = sender.statusMessage {
                Text(msg)
                  .font(Theme.font(15))
                  .foregroundStyle(Theme.secondary)
                  .multilineTextAlignment(.center)
              }
              PrismButton(title: L("Concluir")) { dismiss() }
                .padding(.top, 10)
            }
            .padding(28)
          } else if let target = detected {
            confirmCard(target)
          } else if showManual || cameraDenied {
            manualEntryView
          } else {
            cameraScannerView
          }
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 20)
      }
      .navigationTitle(L("Conectar TV ou Windows"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .topBarLeading) {
          Button(L("Fechar")) { dismiss() }
        }
        if !pairedOK && detected == nil {
          ToolbarItem(placement: .topBarTrailing) {
            Button(showManual ? L("Câmera") : L("Colar link")) {
              withAnimation { showManual.toggle() }
            }
          }
        }
      }
    }
  }

  private var cameraScannerView: some View {
    VStack(spacing: 16) {
      ZStack {
        QRScannerCameraView(
          onCode: { code in
            if let t = LumeLinkTarget.protectedTarget(code) {
              Haptics.success()
              withAnimation { detected = t }
            }
          },
          onDenied: { cameraDenied = true }
        )
        .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
        .overlay(
          RoundedRectangle(cornerRadius: 28, style: .continuous)
            .stroke(Theme.prismDiagonal, lineWidth: 2.5)
        )
        RoundedRectangle(cornerRadius: 18, style: .continuous)
          .stroke(Color.white.opacity(0.85), style: StrokeStyle(lineWidth: 2.5, dash: [18, 12]))
          .frame(width: 220, height: 220)
      }
      .frame(maxWidth: .infinity)
      .frame(height: 360)

      VStack(spacing: 6) {
        Text(L("Aponte para o QR Code na tela"))
          .font(Theme.font(18, .bold))
          .foregroundStyle(Theme.text)
        Text(L("Abra o Lume Music no Windows ou na sua TV Android / Fire Stick e escaneie o QR Code. Toda a sua conta, biblioteca e a música atual vão direto para lá."))
          .font(Theme.font(13.5))
          .foregroundStyle(Theme.secondary)
          .multilineTextAlignment(.center)
      }
      Spacer(minLength: 0)
    }
  }

  private func confirmCard(_ target: LumeLinkTarget) -> some View {
    VStack(spacing: 18) {
      Image(systemName: target.platform == "windows" ? "desktopcomputer" : "tv")
        .font(.system(size: 52, weight: .semibold))
        .foregroundStyle(Theme.prismDiagonal)
        .padding(.top, 18)

      Text(target.deviceName)
        .font(Theme.font(24, .bold))
        .foregroundStyle(Theme.text)

      Text(L("Conectar este aparelho e sincronizar suas playlists, curtidas, histórico e músicas baixadas enquanto os dois apps estiverem abertos na mesma rede?"))
        .font(Theme.font(14.5))
        .foregroundStyle(Theme.secondary)
        .multilineTextAlignment(.center)

      if let err = sender.errorMessage {
        Text(err)
          .font(Theme.font(13, .medium))
          .foregroundStyle(Color.red)
          .multilineTextAlignment(.center)
      }

      if sender.busy {
        ProgressView(sender.statusMessage ?? L("Enviando…"))
          .padding(.vertical, 8)
      } else {
        PrismButton(title: L("Conectar e sincronizar"), systemImage: "qrcode.viewfinder") {
          Task {
            if await sender.pair(with: target) {
              withAnimation { pairedOK = true }
            }
          }
        }
        GlassButton(title: L("Escanear outro")) {
          sender.errorMessage = nil
          withAnimation { detected = nil }
        }
      }
      Spacer(minLength: 0)
    }
  }

  private var manualEntryView: some View {
    VStack(spacing: 16) {
      Image(systemName: "keyboard")
        .font(.system(size: 42))
        .foregroundStyle(Theme.accent)
        .padding(.top, 20)
      Text(L("Conectar por endereço manual"))
        .font(Theme.font(20, .bold))
        .foregroundStyle(Theme.text)
      Text(L("Cole o link completo de “Copiar link” no seu computador. Só use o link do seu próprio aparelho e não compartilhe."))
        .font(Theme.font(13.5))
        .foregroundStyle(Theme.secondary)
        .multilineTextAlignment(.center)

      TextField("lumelink://pair?...", text: $manualText)
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Theme.fill))

      if let err = sender.errorMessage {
        Text(err).font(Theme.font(13)).foregroundStyle(.red)
      }

      PrismButton(title: L("Continuar")) {
        if let t = LumeLinkTarget.protectedTarget(manualText) {
          sender.errorMessage = nil
          withAnimation { detected = t }
        } else {
          sender.errorMessage = L("Use a câmera do Lume Music para ler o novo QR Code.")
        }
      }
      Spacer(minLength: 0)
    }
  }
}

/// Wrapper UIKit leve para `AVCaptureSession` focado exclusivamente em leitura instantânea de QR Code.
private struct QRScannerCameraView: UIViewControllerRepresentable {
  let onCode: (String) -> Void
  let onDenied: () -> Void

  func makeUIViewController(context: Context) -> QRScannerVC {
    let vc = QRScannerVC()
    vc.onCode = onCode
    vc.onDenied = onDenied
    return vc
  }

  func updateUIViewController(_ uiViewController: QRScannerVC, context: Context) {}

  final class QRScannerVC: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onCode: ((String) -> Void)?
    var onDenied: (() -> Void)?
    private let session = AVCaptureSession()
    private var preview: AVCaptureVideoPreviewLayer?
    private var fired = false
    private let cameraQueue = DispatchQueue(label: "lume.link.camera")

    override func viewDidLoad() {
      super.viewDidLoad()
      view.backgroundColor = .black
      switch AVCaptureDevice.authorizationStatus(for: .video) {
      case .authorized:
        setupCamera()
      case .notDetermined:
        AVCaptureDevice.requestAccess(for: .video) { [weak self] ok in
          DispatchQueue.main.async {
            if ok { self?.setupCamera() } else { self?.onDenied?() }
          }
        }
      default:
        DispatchQueue.main.async { [weak self] in self?.onDenied?() }
      }
    }

    private func setupCamera() {
      guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back)
              ?? AVCaptureDevice.default(for: .video),
            let input = try? AVCaptureDeviceInput(device: device) else {
        onDenied?()
        return
      }
      if device.isFocusModeSupported(.continuousAutoFocus), (try? device.lockForConfiguration()) != nil {
        device.focusMode = .continuousAutoFocus
        device.unlockForConfiguration()
      }
      session.beginConfiguration()
      if session.canSetSessionPreset(.high) { session.sessionPreset = .high }
      guard session.canAddInput(input) else {
        session.commitConfiguration()
        onDenied?()
        return
      }
      session.addInput(input)
      let output = AVCaptureMetadataOutput()
      guard session.canAddOutput(output) else {
        session.commitConfiguration()
        onDenied?()
        return
      }
      session.addOutput(output)
      output.setMetadataObjectsDelegate(self, queue: .main)
      guard output.availableMetadataObjectTypes.contains(.qr) else {
        session.commitConfiguration()
        onDenied?()
        return
      }
      output.metadataObjectTypes = [.qr]
      session.commitConfiguration()

      let layer = AVCaptureVideoPreviewLayer(session: session)
      layer.videoGravity = .resizeAspectFill
      layer.frame = view.bounds
      view.layer.insertSublayer(layer, at: 0)
      preview = layer

      if view.window != nil { startCapture() }
    }

    private func startCapture() {
      cameraQueue.async { [session] in
        if !session.isRunning { session.startRunning() }
      }
    }

    override func viewDidAppear(_ animated: Bool) {
      super.viewDidAppear(animated)
      preview?.frame = view.bounds
      if preview != nil && !fired { startCapture() }
    }

    override func viewDidLayoutSubviews() {
      super.viewDidLayoutSubviews()
      CATransaction.begin()
      CATransaction.setDisableActions(true)
      preview?.frame = view.bounds
      CATransaction.commit()
    }

    override func viewWillDisappear(_ animated: Bool) {
      super.viewWillDisappear(animated)
      cameraQueue.async { [session] in session.stopRunning() }
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
      guard !fired,
            let str = metadataObjects.compactMap({ ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue })
              .first(where: { LumeLinkTarget.protectedTarget($0) != nil }) else { return }
      fired = true
      cameraQueue.async { [session] in session.stopRunning() }
      onCode?(str)
    }
  }
}

// GCM combined = nonce de 12 bytes + JSON cifrado + tag de 16 bytes.
// A resposta só vale para o nonce da requisição correspondente.
enum LinkWire {
  static func key(_ secret: String) -> SymmetricKey {
    SymmetricKey(data: SHA256.hash(data: Data(secret.utf8)))
  }
  static func seal(_ data:Data, _ secret:String, _ purpose:String) throws -> Data {
    try AES.GCM.seal(data, using:key(secret), authenticating:Data(purpose.utf8)).combined!.base64EncodedData()
  }
  static func open(_ data:Data, _ secret:String, _ request:Data) throws -> Data {
    guard let bytes = Data(base64Encoded:data) else { throw URLError(.cannotDecodeRawData) }
    return try AES.GCM.open(AES.GCM.SealedBox(combined:bytes),using:key(secret),
                            authenticating:Data("reply:".utf8) + request.prefix(16))
  }
}
