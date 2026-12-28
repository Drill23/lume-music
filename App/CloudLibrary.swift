import Foundation
import Combine
import UIKit

struct PlaylistCopy: Codable {
  let name:String
  let tracks:[Track]
}

private final class LibraryConnection: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
  func urlSession(_ session:URLSession,task:URLSessionTask,
    willPerformHTTPRedirection response:HTTPURLResponse,newRequest request:URLRequest,
    completionHandler:@escaping (URLRequest?)->Void) {
    completionHandler(nil)
  }
}

private struct LibraryRequest: Encodable {
  var device:String?
  var platform:String?
  var app:String?
  var peers:[String]?
  var retired:[String]?
  var v:Int?
  var revision:Int?
  var library:CloudDocument?
  var tick:CloudTick?
  var key:String?
  var playlistId:String?
  var name:String?
  var tracks:[Track]?
}

private struct LibraryReply: Decodable {
  let ok:Bool
  var revision:Int?
  var library:CloudDocument?
  var tick:CloudTick?
  var key:String?
  var playlist:PlaylistCopy?
  var unchanged:Bool?
  var disconnected:Bool?
}

struct LibraryIssue: LocalizedError {
  let message:String
  init(_ message:String){ self.message=message }
  var errorDescription:String? { message }
}

@MainActor
final class CloudLibrary: ObservableObject {
  static let shared=CloudLibrary()
  private let session:URLSession
  @Published private(set) var status=""
  private var revision=0
  private var accepted:Int?
  private var owner:String?
  private var lastTick:Int?
  private var lastTrack:String?
  private var busy=false
  private var queued=false
  private var scheduled:Task<Void,Never>?
  private init() {
    let cfg=URLSessionConfiguration.ephemeral
    cfg.urlCache=nil;cfg.httpCookieStorage=nil
    cfg.timeoutIntervalForRequest=18;cfg.timeoutIntervalForResource=25
    session=URLSession(configuration:cfg,delegate:LibraryConnection(),delegateQueue:nil)
  }
  private func identity() throws -> String {
    let a=AccessService.shared
    guard a.prepareLibrary() else {throw LibraryIssue(L("Abra o Lume Music atualizado no celular para validar a conta."))}
    if LibraryStore.shared.offlineMode { throw LibraryIssue(L("Conecte o Lume Music à internet.")) }
    guard a.hasValidAccess,let token=a.token,!token.isEmpty else {
      throw LibraryIssue(L("Abra o Lume Music atualizado no celular para validar a conta."))
    }
    return token
  }
  private func body() -> LibraryRequest {
    LibraryRequest(device:AccessService.shared.deviceId,platform:AccessConfig.platform,app:AccessConfig.appVersion)
  }
  private func send(_ path:String,_ token:String?,_ input:LibraryRequest,_ projection:LibraryProjection?=nil) async throws -> LibraryReply {
    let bytes=try await Task.detached(priority:.utility) {
      var document=input
      document.library=try projection?.document()
      return try JSONEncoder().encode(document)
    }.value
    try Task.checkCancellation()
    if let token, token != AccessService.shared.token { throw CancellationError() }
    if bytes.count>8_100_000 {throw LibraryIssue(L("A lista ultrapassa o limite. Os dados locais estão salvos."))}
    let url=URL(string:"https://lume-music-painel.adriano-s-almeida.chatgpt.site/api/"+path)!
    var request=URLRequest(url:url)
    request.httpMethod="POST"
    request.setValue("application/json",forHTTPHeaderField:"Content-Type")
    if let token { request.setValue("Bearer "+token,forHTTPHeaderField:"Authorization") }
    request.httpBody=bytes
    let (data,response)=try await session.data(for:request)
    try Task.checkCancellation()
    if let token, token != AccessService.shared.token { throw CancellationError() }
    switch (response as? HTTPURLResponse)?.statusCode {
    case 200: break
    case 401,403:throw LibraryIssue(L("Abra o Lume Music atualizado no celular para validar a conta."))
    case 404:throw LibraryIssue(path=="playlists/read" ? L("Link expirado, cancelado ou inválido.") : L("Recurso indisponível nesta versão do servidor."))
    case 413:throw LibraryIssue(L("A lista ultrapassa o limite. Os dados locais estão salvos."))
    case 429:throw LibraryIssue(path=="library/sync" ? L("Muitas alterações. A sincronização será retomada em breve.") : L("Limite de links atingido. Tente novamente mais tarde."))
    default:throw LibraryIssue(L("Não foi possível concluir. Tente novamente."))
    }
    return try await Task.detached(priority:.utility) {
      guard data.count<=8_200_000 else { throw URLError(.dataLengthExceedsMaximum) }
      let value=try JSONDecoder().decode(LibraryReply.self,from:data)
      guard value.ok else {throw URLError(.badServerResponse)}
      return value
    }.value
  }
  func changed() {
    guard scheduled==nil else {return}
    scheduled=Task {
      try? await Task.sleep(for:.milliseconds(650))
      scheduled=nil
      if !Task.isCancelled { await exchange() }
    }
  }
  func monitor() async {
    while !Task.isCancelled {
      await exchange()
      try? await Task.sleep(for:.seconds(20))
    }
  }
  private func capture() -> LibraryProjection {
    let s=LibraryStore.shared, player=AudioPlayer.shared
    let playing=player.isPlaying
    let current=player.currentTrack.map { CloudPosition(currentTrack:$0,currentTime:PlaybackClock.shared.currentTime) }
    return LibraryProjection(catalog:s.tracksById,playlists:s.playlists,deleted:s.deletedPlaylists,
      favoriteIds:s.favoriteIds,recentIds:s.recentIds,artists:s.followedArtists,albums:s.savedAlbums,playCounts:s.playCounts,
      total:s.totalListeningSeconds,listenedAt:playing ? EditClock.next(s.linkListenedAt,s.historyClearedAt) : s.linkListenedAt,
      playback:CloudPosition.latest(current,s.cloudResume,playing:playing,listened:s.linkListenedAt,cleared:s.historyClearedAt),
      marks:s.cloudMarks,historyClearedAt:s.historyClearedAt,prefs:s.cloudPrefs)
  }
  private var backgroundID:UIBackgroundTaskIdentifier = .invalid
  private var backgroundTask:Task<Void,Never>?
  private func endBackgroundTask() {
    guard backgroundID != .invalid else {return}
    UIApplication.shared.endBackgroundTask(backgroundID)
    backgroundID = .invalid
  }
  func onBackground() {
    guard let token=try? identity(), backgroundTask==nil,
          owner != token || accepted != LibraryStore.shared.linkRevision || AudioPlayer.shared.isPlaying else {return}
    backgroundID=UIApplication.shared.beginBackgroundTask(withName:"lume.library") { [weak self] in
      MainActor.assumeIsolated { self?.backgroundTask?.cancel(); self?.endBackgroundTask() }
    }
    backgroundTask=Task {
      defer { backgroundTask=nil;endBackgroundTask() }
      while busy && !Task.isCancelled { try? await Task.sleep(for:.milliseconds(80)) }
      guard !Task.isCancelled, token==AccessService.shared.token else {return}
      await exchange(flush:true)
    }
  }
  private func exchange(flush:Bool=false) async {
    if busy {queued=true;return}
    busy=true
    defer {busy=false;if queued {queued=false;changed()} }
    do {
      let token=try identity(), s=LibraryStore.shared
      if token != owner { owner=token;revision=0;accepted=nil;lastTick=nil;lastTrack=nil }
      let stamp=s.linkRevision, tick=Int(PlaybackClock.shared.currentTime/20)
      let playing=AudioPlayer.shared.isPlaying
      let track=AudioPlayer.shared.currentTrack
      let upload=accepted != stamp || (playing && track?.id != lastTrack)
      var payload=body()
      if !upload, playing, (flush || tick != lastTick), let track, track.canCloudSync, s.linkListenedAt>0 {
        payload.tick=CloudTick(id:track.id,at:EditClock.next(s.linkListenedAt,s.historyClearedAt),seconds:max(0,min(86400,PlaybackClock.shared.currentTime)))
      }
      payload.v=1;payload.revision=revision
      payload.peers=LumeLinkSender.shared.libraryPeers()
      let result=try await send("library/sync",token,payload,upload ? capture() : nil)
      try Task.checkCancellation()
      guard token==AccessService.shared.token,stamp==s.linkRevision else {queued=true;return}
      if let d=result.library {
        let pb=d.playback.map { LumeLinkPayload.PlaybackTransfer(currentTrack:$0.currentTrack,queue:[],currentIndex:0,
          currentTime:$0.currentTime,isPlaying:false,shuffleEnabled:false,repeatMode:"off",contextTitle:"") }
        s.mergeFromLumeLink(favorites:d.favorites,playlistTracks:d.playlistTracks,incomingPlaylists:d.playlists.map(\.playlist),
          followedArtists:d.followedArtists,savedAlbums:d.savedAlbums,deleted:d.deletedPlaylists,recents:d.recentTracks,
          counts:d.playCounts,seconds:d.totalListeningSeconds,listenedAt:d.listenedAt,playback:pb,edits:d.marks,canonical:true,
          clearedAt:d.historyClearedAt ?? 0,prefs:d.prefs)
        accepted=s.linkRevision
        lastTick=tick
        lastTrack=track?.id
      } else {
        if upload && result.unchanged==true { accepted=stamp;lastTick=tick;lastTrack=track?.id }
        if let update=result.tick { s.receiveTick(update) }
        if payload.tick != nil { lastTick=tick }
      }
      revision=result.revision ?? 0
      if revision==0 {accepted=nil}
      status=L("Biblioteca sincronizada com a conta.")
    } catch is CancellationError { return }
      catch let issue as LibraryIssue { status=issue.message }
      catch { status=L("Sincronização pendente. Vamos tentar de novo.") }
  }
  func disconnectDevices() async throws {
    let token=try identity()
    try await LumeLinkSender.shared.disconnect { hashes in
      var request=self.body()
      request.peers=[]
      request.retired=hashes
      let result=try await self.send("library/disconnect",token,request)
      return result.disconnected==true && token==AccessService.shared.token
    }
    changed()
  }
  func publish(_ p:MusicPlaylist) async throws -> URL {
    let token=try identity()
    guard LibraryStore.shared.playlists.contains(where:{$0.id==p.id}) else {throw CancellationError()}
    let catalog=LibraryStore.shared.tracksById
    var request=body()
    request.playlistId=p.id;request.name=p.name
    let tracks=await Task.detached(priority:.userInitiated) {
      p.publicTracks(catalog)
    }.value
    guard !tracks.isEmpty else { throw LibraryIssue(L("Só é possível compartilhar músicas do catálogo.")) }
    try Task.checkCancellation()
    guard token==AccessService.shared.token else {throw CancellationError()}
    request.tracks=tracks
    let result=try await send("playlists/share",token,request)
    guard token==AccessService.shared.token else {throw CancellationError()}
    guard let key=result.key,PlaylistLinks.key(PlaylistLinks.url(key)) != nil,let url=URL(string:PlaylistLinks.url(key)) else { throw URLError(.badServerResponse) }
    return url
  }
  func revoke(_ id:String) async throws {
    let token=try identity()
    var request=body()
    request.playlistId=id
    _=try await send("playlists/revoke",token,request)
    guard token==AccessService.shared.token else {throw CancellationError()}
  }
  func read(_ key:String) async throws -> PlaylistCopy {
    guard !LibraryStore.shared.offlineMode else {throw LibraryIssue(L("Conecte o Lume Music à internet."))}
    let value=try await send("playlists/read",nil,LibraryRequest(key:key))
    guard let p=value.playlist,!p.tracks.isEmpty,p.tracks.allSatisfy(\.canCloudSync) else {throw LibraryIssue(L("Link expirado, cancelado ou inválido."))}
    return p
  }
  @discardableResult
  func addCopy(_ p:PlaylistCopy,favorites:Bool) -> MusicPlaylist {
    let s=LibraryStore.shared
    let ids=p.tracks.map(\.id)
    let match=s.playlists.first { $0.name==p.name && $0.trackIds==ids }
    let list=match ?? s.createPlaylist(name:p.name,sourceBadge:"Lume Music",tracks:p.tracks)
    if favorites {s.addFavorites(p.tracks)}
    changed()
    return list
  }
}
