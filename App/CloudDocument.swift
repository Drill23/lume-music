import Foundation
import CryptoKit

struct LibraryProfile: Equatable {
  let id:String
  let promote:String?
  init(device:String,code:String,lifetime:Bool,trial:Bool) {
    func hash(_ s:String)->String { SHA256.hash(data:Data(s.utf8)).map {String(format:"%02x",$0)}.joined() }
    let test=hash("trial|"+device)
    id=lifetime ? hash("lifetime|"+code) : trial ? test : hash("temporary|"+device+"|"+code)
    promote=lifetime ? test : nil
  }
}

/// Profile names outlive bearer renewal. The original file always belongs to the first account.
struct LibraryProfiles: Codable {
  private(set) var active:String?
  private var slots:[String:String]=[:]
  var file:String { active.flatMap {slots[$0]} ?? "library_v1.json" }
  init() {}
  mutating func select(_ account:LibraryProfile) {
    if active==account.id { return }
    if slots[account.id]==nil {
      if let previous=account.promote,active==previous,let slot=slots.removeValue(forKey:previous) {
        slots[account.id]=slot
      } else {
        slots[account.id]=slots.isEmpty ? "library_v1.json" : "library_"+UUID().uuidString+".json"
      }
    }
    active=account.id
  }
  var valid:Bool {
    if let active,slots[active]==nil {return false}
    return Set(slots.values).count==slots.count && slots.values.allSatisfy {
      $0=="library_v1.json" || ($0.hasPrefix("library_") && $0.hasSuffix(".json") && UUID(uuidString:String($0.dropFirst(8).dropLast(5))) != nil)
    }
  }
}

enum EditClock {
  static var now:Int64 { Int64((Date().timeIntervalSince1970*1000).rounded()) }
  static func next(_ previous:Int64...,now:Int64=now) -> Int64 {
    max(now,min(previous.max() ?? 0,now+299_999)+1)
  }
  static func date(_ stamp:Int64) -> Date { Date(timeIntervalSince1970:Double(stamp)/1000) }
}

extension Array {
  /// Keep unsent entries and the local download mirror in their original slots.
  func inAccountOrder(_ ids: [String], key: (Element) -> String) -> [Element] {
    guard count > 1, ids.count > 1 else { return self }
    let byID = Dictionary(map { (key($0), $0) }, uniquingKeysWith: { first, _ in first })
    var shared = Set<String>()
    let ordered = ids.filter { shared.insert($0).inserted }.compactMap { byID[$0] }
    guard ordered.count == filter({ shared.contains(key($0)) }).count else { return self }
    var index = 0
    return map { item in
      guard shared.contains(key(item)) else { return item }
      defer { index += 1 }
      return ordered[index]
    }
  }
}

enum PlaylistLinks {
  static let prefix = "https://lume-music-painel.adriano-s-almeida.chatgpt.site/p/#"
  static func url(_ key: String) -> String { prefix + key }
  static func key(_ text: String) -> String? {
    let s = text.trimmingCharacters(in:.whitespacesAndNewlines)
    for base in [prefix,prefix.replacingOccurrences(of:"/#",with:"#"),"lumemusic://playlist/"] where s.hasPrefix(base) {
      let token = String(s.dropFirst(base.count))
      guard token.utf8.count == 43, token.range(of:"^[a-zA-Z0-9_-]{43}$",options:.regularExpression) != nil else { return nil }
      return token
    }
    return nil
  }
  static func isOurs(_ text:String) -> Bool {
    text.localizedCaseInsensitiveContains("lumemusic://playlist") ||
      text.localizedCaseInsensitiveContains("lume-music-painel.adriano-s-almeida.chatgpt.site/p/")
  }
}

struct CloudMark: Codable, Hashable {
  let kind:String
  let id:String
  let removed:Bool
  let list:String?
  let at:Int64
  var name:String?
  init(_ kind:String, _ id:String, _ removed:Bool, _ list:String? = nil, at:Int64 = Int64((Date().timeIntervalSince1970*1000).rounded()),name:String?=nil) {
    self.kind=kind; self.id=id; self.removed=removed; self.list=list; self.at=at; self.name=name
  }
  func localEdit(_ marks:[CloudMark],after:Int64=0,now:Int64=EditClock.now) -> CloudMark {
    let previous=marks.first { $0.key==key }?.at ?? 0
    return CloudMark(kind,id,removed,list,at:EditClock.next(after,previous,now:now),name:name)
  }
  var key: [String] { [kind,list ?? "",kind=="artist" ? id.lowercased() : id] }
}

struct CloudEdits {
  private var latest = [[String]:CloudMark]()
  private var tracks = [String:[CloudMark]]()
  private(set) var marks: [CloudMark] = []
  init(_ local:[CloudMark],_ incoming:[CloudMark]) {
    var order = [[String]]()
    for m in local + incoming {
      let key=m.key
      if let old=latest[key] {
        if old.at>m.at || (old.at==m.at && !m.removed && m.kind != "rename") { continue }
      } else { order.append(key) }
      latest[key]=m
    }
    for key in order {
      guard let m=latest[key] else { continue }
      marks.append(m)
      if m.kind=="track", let list=m.list { tracks[list,default:[]].append(m) }
    }
  }
  func removed(_ kind:String, _ id:String) -> Bool {
    latest[[kind,"",kind=="artist" ? id.lowercased() : id]]?.removed == true
  }
  func resolve(_ p:MusicPlaylist,_ catalog:[String:Track]) -> MusicPlaylist {
    var result=p
    if let name=latest[["rename","",p.id]]?.name,!name.isEmpty { result.name=name }
    guard let edits=tracks[p.id] else { return result }
    result.trackIds.removeAll { latest[["track",p.id,$0]]?.removed == true }
    var seen=Set(result.trackIds)
    for m in edits where !m.removed && catalog[m.id] != nil && seen.insert(m.id).inserted {
      result.trackIds.append(m.id)
    }
    return result
  }
}

enum CatalogMetadata {
  static func validID(_ id:String) -> Bool {
    let key=id.lowercased()
    return !id.isEmpty && id.utf16.count<=512 && !id.unicodeScalars.contains(where:{$0.value<32})
      && !["__proto__","prototype","constructor"].contains(key)
      && !["device_","files_","ipod_","radio:","podcast:","ipod-library:","content:","file:","http:","https:","/"].contains(where:key.hasPrefix)
      && !key.contains(":\\")
  }
  static func cover(_ value:String) -> String {
    guard var url=URLComponents(string:value), url.scheme=="https",let host=url.host?.lowercased(),
          url.user==nil,url.password==nil,url.port==nil,
          ["ytimg.com","googleusercontent.com","ggpht.com","dzcdn.net","mzstatic.com","scdn.co","spotifycdn.com","deezer.com"]
          .contains(where:{ host==$0 || host.hasSuffix("."+$0) }) else { return "" }
    url.query=nil; url.fragment=nil
    return url.string ?? ""
  }
}

extension Track {
  var canCloudSync: Bool {
    CatalogMetadata.validID(id) && !title.isEmpty &&
      !["arquivos","aparelho","radio","podcast","local"].contains(sourceService.lowercased()) &&
      !["radio:","podcast:","ipod-library:"].contains(where:(videoId ?? "").hasPrefix)
  }
  func catalogMetadata(publicCopy:Bool=false) -> Track {
    let video=videoId.flatMap { $0.range(of:"^[a-zA-Z0-9_-]{11}$",options:.regularExpression) != nil ? $0 : nil }
    return Track(id:id,videoId:video,title:title,artist:artist,album:album,duration:duration.isFinite ? duration : 0,
      artworkURL:publicCopy ? "" : CatalogMetadata.cover(artworkURL),sourceService:sourceService,isExplicit:isExplicit)
  }
}

extension MusicPlaylist {
  var lastChangeMs:Int64 {
    let time=max(updatedAt ?? createdAt,createdAt)
    return Int64(max(1,(min(time,Date().addingTimeInterval(300)).timeIntervalSince1970*1000).rounded()))
  }
  func publicTracks(_ catalog:[String:Track]) -> [Track] {
    var ids=Set<String>()
    return trackIds.filter {ids.insert($0).inserted}.compactMap {catalog[$0]}.filter(\.canCloudSync).map { $0.catalogMetadata(publicCopy:true) }
  }
  func preservingPrivate(_ local:MusicPlaylist,_ catalog:[String:Track]) -> MusicPlaylist {
    if partial==true || local.partial==true {
      let preferOld=partial==true && local.partial != true
      var base=preferOld ? local : self
      var seen=Set(base.trackIds)
      base.trackIds.append(contentsOf:(preferOld ? self : local).trackIds.filter {seen.insert($0).inserted})
      base.updatedAt=EditClock.date(max(lastChangeMs,local.lastChangeMs))
      return base
    }
    var next=self
    var known=Set(trackIds)
    for (i,id) in local.trackIds.enumerated() where catalog[id]?.canCloudSync != true && known.insert(id).inserted {
      next.trackIds.insert(id,at:min(i,next.trackIds.count))
    }
    if next.artworkURL.isEmpty { next.artworkURL=local.artworkURL }
    return next
  }
}

// The cloud document has no account, receiver key, local downloads or playback queue.
struct CloudPlaylist: Codable {
  let id:String, name:String, subtitle:String, artworkURL:String, sourceBadge:String
  let trackIds:[String]
  let createdAt:Int64, updatedAt:Int64
  var partial:Bool?
  init(_ p:MusicPlaylist,_ ids:[String],incomplete:Bool=false) {
    partial=(p.partial==true || incomplete) ? true : nil
    id=p.id;name=p.name;subtitle=p.subtitle;artworkURL=CatalogMetadata.cover(p.artworkURL)
    sourceBadge=p.sourceBadge;trackIds=ids
    func timestamp(_ date:Date) -> Int64 {
      Int64(max(1,(min(date,Date().addingTimeInterval(300)).timeIntervalSince1970*1000).rounded()))
    }
    createdAt=timestamp(p.createdAt)
    updatedAt=max(createdAt,timestamp(p.updatedAt ?? p.createdAt))
  }
  var playlist:MusicPlaylist {
    MusicPlaylist(id:id,name:name,subtitle:subtitle,artworkURL:artworkURL,trackIds:trackIds,sourceBadge:sourceBadge,
      createdAt:Date(timeIntervalSince1970:Double(createdAt)/1000),updatedAt:Date(timeIntervalSince1970:Double(updatedAt)/1000),partial:partial)
  }
}

struct CloudPosition: Codable {
  let currentTrack: Track
  let currentTime: Double

  /// A paused local queue does not own a newer listening clock received from the account.
  static func latest(_ local:Self?,_ remote:Self?,playing:Bool,listened:Int64,cleared:Int64) -> Self? {
    if cleared > 0 && listened <= cleared { return nil }
    return playing ? local : (remote ?? local)
  }
}

struct CloudTick: Codable {
  let id:String
  let at:Int64
  let seconds:Double
}

struct CloudPrefs: Codable, Hashable {
  struct Name: Codable, Hashable { let value:String; let at:Int64 }
  struct Fade: Codable, Hashable { let value:Double; let at:Int64 }
  struct Sound: Codable, Hashable { let value:String; let gains:[Float]; let at:Int64 }
  var name:Name?
  var fade:Fade?
  var sound:Sound?

  func capture(_ raw:String,_ seconds:Double,_ profile:String,_ eq:[Float],now:Int64) -> Self {
    func stamp(_ prior:Int64?,_ custom:Bool) -> Int64 {
      if let prior { return EditClock.next(prior,now:now) }
      return custom ? 1 : 0
    }
    let text=String(raw.trimmingCharacters(in:.whitespacesAndNewlines).prefix(128))
    let mix=seconds.isFinite ? max(-1,min(12,seconds)) : 0
    let gains=(eq+[0,0,0,0,0]).prefix(5).map { $0.isFinite ? max(-12,min(12,$0)) : 0 }
    return Self(name:name?.value==text ? name : Name(value:text,at:stamp(name?.at,!text.isEmpty)),
      fade:fade?.value==mix ? fade : Fade(value:mix,at:stamp(fade?.at,mix != 0)),
      sound:sound?.value==profile && sound?.gains==gains ? sound : Sound(value:profile,gains:gains,at:stamp(sound?.at,profile != "Natural")))
  }
  func merging(_ incoming:Self) -> Self {
    var next=self
    if let x=incoming.name,x.at >= (name?.at ?? 0) { next.name=x }
    if let x=incoming.fade,x.at >= (fade?.at ?? 0) { next.fade=x }
    if let x=incoming.sound,x.at >= (sound?.at ?? 0),x.gains.count==5 { next.sound=x }
    return next
  }
}

struct CloudDocument: Codable {
  var playlists:[CloudPlaylist]
  var deletedPlaylists:[BackupTombstone]
  var playlistTracks:[Track]
  var favorites:[Track]
  var recentTracks:[Track]
  var playCounts:[String:Int]
  var totalListeningSeconds:Double
  var listenedAt:Int64
  var playback:CloudPosition?
  var followedArtists:[String]
  var savedAlbums:[AlbumShowcase]
  var marks:[CloudMark]
  var historyClearedAt:Int64?
  var prefs:CloudPrefs?
}

struct LibraryProjection {
  var catalog:[String:Track]
  var playlists:[MusicPlaylist]
  var deleted:[BackupTombstone]=[]
  var favoriteIds:[String]=[]
  var recentIds:[String]=[]
  var artists:[String]=[]
  var albums:[AlbumShowcase]=[]
  var playCounts:[String:Int]=[:]
  var total:Double=0
  var listenedAt:Int64=0
  var playback:CloudPosition?
  var marks:[CloudMark]=[]
  var historyClearedAt:Int64=0
  var prefs:CloudPrefs=CloudPrefs()

  func document() throws -> CloudDocument {
    func selected(_ ids:[String]) -> [Track] {
      ids.compactMap { catalog[$0] }.filter(\.canCloudSync).map { $0.catalogMetadata() }
    }
    var tracks:[Track]=[], known=Set<String>()
    func remember(_ t:Track) {
      if known.insert(t.id).inserted { tracks.append(t.catalogMetadata()) }
    }
    let lists=playlists.filter { $0.id != "lume_link_downloads" }.map { p in
      var seen=Set<String>(), ids:[String]=[], incomplete=false
      for id in p.trackIds where CatalogMetadata.validID(id) && seen.insert(id).inserted {
        guard let t=catalog[id] else { incomplete=true;continue }
        if t.canCloudSync { remember(t); ids.append(id) }
      }
      return CloudPlaylist(p,ids,incomplete:incomplete)
    }
    var counts=[String:Int]()
    for (id,n) in playCounts where n>0 {
      if let t=catalog[id], t.canCloudSync { remember(t); counts[id]=n }
    }
    var resume:CloudPosition?
    if let p=playback,p.currentTrack.canCloudSync,p.currentTime.isFinite {
      remember(p.currentTrack)
      resume=CloudPosition(currentTrack:p.currentTrack.catalogMetadata(),currentTime:max(0,p.currentTime))
    }
    let saved=albums.filter { CatalogMetadata.validID($0.id) }.map { album in
      AlbumShowcase(id:album.id,title:album.title,artist:album.artist,artworkURL:CatalogMetadata.cover(album.artworkURL),
        year:album.year,genre:album.genre,tracks:album.tracks.filter(\.canCloudSync).map { $0.catalogMetadata() },releaseDate:album.releaseDate)
    }
    let limit=EditClock.now+300_000
    let tombs=deleted.filter{$0.id != "lume_link_downloads"}.map { BackupTombstone(id:$0.id,at:max(0,min(limit,$0.at))) }
    let changes=marks.filter { $0.list != "lume_link_downloads" && ($0.kind=="artist" || CatalogMetadata.validID($0.id)) }.map {
      CloudMark($0.kind,$0.id,$0.removed,$0.list,at:max(0,min(limit,$0.at)),name:$0.name)
    }
    return CloudDocument(playlists:lists,deletedPlaylists:tombs,
      playlistTracks:tracks,favorites:selected(favoriteIds),recentTracks:selected(Array(recentIds.prefix(120))),
      playCounts:counts,totalListeningSeconds:total,listenedAt:max(0,min(listenedAt,limit)),
      playback:resume,followedArtists:artists,savedAlbums:saved,
      marks:changes,historyClearedAt:max(0,min(limit,historyClearedAt)),prefs:prefs)
  }
}
