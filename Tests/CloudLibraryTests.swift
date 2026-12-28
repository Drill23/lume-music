import XCTest
@testable import LumeMusic

final class CloudLibraryTests: XCTestCase {
  func testPlaybackReportsMatchTheClockAndRespectHistoryClear() {
    let local = CloudPosition(currentTrack: Track(id:"a",title:"Um",artist:"Teste"), currentTime:18)
    let newer = CloudPosition(currentTrack: Track(id:"b",title:"Dois",artist:"Teste"), currentTime:39)
    XCTAssertEqual(CloudPosition.latest(local,newer,playing:false,listened:150,cleared:90)?.currentTrack.id,"b")
    XCTAssertEqual(CloudPosition.latest(local,newer,playing:true,listened:150,cleared:90)?.currentTrack.id,"a")
    XCTAssertEqual(CloudPosition.latest(local,nil,playing:false,listened:150,cleared:90)?.currentTime,18)
    XCTAssertNil(CloudPosition.latest(local,newer,playing:false,listened:90,cleared:90))
    XCTAssertNil(CloudPosition.latest(local,nil,playing:false,listened:0,cleared:90))
  }

  func testAccountOrderKeepsPrivateEntriesInPlace() {
    let values = ["old","private","new","unsent"]
    let remote = ["new","deleted","new","old"]
    let ordered = values.inAccountOrder(remote) { $0 }
    XCTAssertEqual(ordered,["new","private","old","unsent"])
    XCTAssertEqual(ordered,ordered.inAccountOrder(remote) { $0 })
  }

  func testIndependentSettingsAndHistoryClock() throws {
    let initial = CloudPrefs().capture("Ana",0,"Natural",[0,0,0,0,0],now:15)
    XCTAssertEqual(initial.name?.at,1)
    XCTAssertEqual(initial.fade?.at,0)
    let changed=initial.capture("Ana",6,"Natural",[0,0,0,0,0],now:85)
    XCTAssertEqual(changed.fade?.at,85)
    XCTAssertEqual(changed.name?.at,1)
    let updated=initial.capture("Ana",0,"Personalizado",[1,-1,0,1,0],now:90)
    let merged=changed.merging(updated)
    XCTAssertEqual(merged.fade?.value,6)
    XCTAssertEqual(merged.sound?.at,90)
    let doc=try LibraryProjection(catalog:[:],playlists:[],historyClearedAt:77,prefs:merged).document()
    let copy=try JSONDecoder().decode(CloudDocument.self,from:JSONEncoder().encode(doc))
    XCTAssertEqual(copy.historyClearedAt,77)
    XCTAssertEqual(copy.prefs,merged)
  }
  func testDifferentAccountDoesNotReuseAnArchiveOrThePreviousRemovalMarks() throws {
    let trial=LibraryProfile(device:"D1",code:"TEST01",lifetime:false,trial:true)
    let paid=LibraryProfile(device:"D1",code:"CODE1A",lifetime:true,trial:false)
    let other=LibraryProfile(device:"D1",code:"CODE2B",lifetime:true,trial:false)
    let temporary=LibraryProfile(device:"D1",code:"TEMP01",lifetime:false,trial:false)
    var profiles=LibraryProfiles()
    profiles.select(trial)
    profiles.select(paid)
    XCTAssertEqual(profiles.file,"library_v1.json")
    let raw=try JSONEncoder().encode(profiles)
    XCTAssertFalse(String(decoding:raw,as:UTF8.self).contains("CODE1A"))
    var restored=try JSONDecoder().decode(LibraryProfiles.self,from:raw)
    restored.select(other)
    let second=restored.file
    XCTAssertNotEqual(second,"library_v1.json")
    restored.select(temporary)
    XCTAssertNotEqual(restored.file,second)
    restored.select(paid)
    XCTAssertEqual(restored.file,"library_v1.json")
    restored.select(other)
    XCTAssertEqual(restored.file,second)
    XCTAssertTrue(restored.valid)
    restored.select(trial)
    XCTAssertNotEqual(restored.file,second)
    XCTAssertNotEqual(restored.file,"library_v1.json")
    XCTAssertNotEqual(trial.id,LibraryProfile(device:"D2",code:"CODE1A",lifetime:true,trial:false).promote)
  }
  func testExactLinks() throws {
    let key=String(repeating:"A",count:43)
    XCTAssertEqual(PlaylistLinks.key(PlaylistLinks.url(key)),key)
    XCTAssertEqual(PlaylistLinks.key("lumemusic://playlist/"+key),key)
    for bad in ["https://invalid.test/p/#"+key,PlaylistLinks.url(key)+"?x=y","lumemusic://playlist/short","file:///playlist/"+key] {
      XCTAssertNil(PlaylistLinks.key(bad))
    }
  }

  func testProjectionAndEpoch() throws {
    let local=Track(id:"device_a",title:"Local",artist:"Offline",artworkURL:"file:///sensitive")
    let one=Track(id:"a",title:"Um",artist:"Teste",artworkURL:"file:///sensitive")
    let two=Track(id:"b",title:"Dois",artist:"Teste",animatedArtworkURL:"sensitive")
    let p=MusicPlaylist(id:"lista",name:"Exemplo",trackIds:["b","device_a","a"],createdAt:Date(timeIntervalSince1970:1_600_000_000))
    let data=try LibraryProjection(catalog:[one.id:one,two.id:two,local.id:local],playlists:[p],
      favoriteIds:["device_a","b"],playCounts:["device_a":9,"b":2]).document()
    XCTAssertEqual(data.playlists.first?.createdAt,1_600_000_000_000)
    XCTAssertEqual(data.playlists.first?.trackIds,["b","a"])
    XCTAssertEqual(data.favorites.map(\.id),["b"])
    let raw=try JSONEncoder().encode(data)
    for value in ["access","device_","token","file:","sensitive","syncKey","downloadedTracks"] {
      XCTAssertFalse(String(decoding:raw,as:UTF8.self).contains(value))
    }
    let round=try JSONDecoder().decode(CloudDocument.self,from:raw)
    XCTAssertEqual(round.playlists[0].playlist.createdAt,p.createdAt)
    let partial=try LibraryProjection(catalog:["b":two],playlists:[p,MusicPlaylist(name:"Outra",trackIds:["b"])]).document()
    XCTAssertEqual(partial.playlists.map(\.trackIds),[["b"],["b"]])
    XCTAssertEqual(partial.playlists[0].partial,true)
    XCTAssertEqual(p.publicTracks(["b":two]).map(\.id),["b"])
    XCTAssertEqual(partial.playlists[0].playlist.preservingPrivate(p,["b":two]).trackIds,p.trackIds)
    XCTAssertTrue(try LibraryProjection(catalog:[:],playlists:[p]).document().playlists[0].trackIds.isEmpty)
  }
  func testFastClockStaysIntactDuringProjection() throws {
    let at=Int64(Date().timeIntervalSince1970*1000)+10000
    let p=MusicPlaylist(name:"Adiantada",createdAt:Date(timeIntervalSince1970:Double(at)/1000))
    let data=try LibraryProjection(catalog:[:],playlists:[p],listenedAt:at).document()
    XCTAssertEqual(data.playlists[0].updatedAt,at);XCTAssertEqual(data.listenedAt,at)
  }

  func testClockTenSecondsBehindAdvancesEachLocalChange() {
    let ahead:Int64=100_000, now=ahead-10_000
    for (kind,id,list) in [("favorite","a",nil),("track","a","playlist"),("rename","playlist",nil)] {
      let existing=CloudMark(kind,id,false,list,at:ahead)
      let fresh=CloudMark(kind,id,kind != "rename",list,name:kind=="rename" ? "Novo" : nil).localEdit([existing],after:ahead,now:now)
      XCTAssertEqual(fresh.at,ahead+1)
      XCTAssertEqual(CloudEdits([fresh],[existing]).marks,[fresh])
    }
    XCTAssertEqual(EditClock.next(ahead,ahead+1,now:now),ahead+2)
    XCTAssertEqual(EditClock.next(Int64.max,now:now),now+300000)
  }
  func testEventOnlyListCannotReplaceTheFullPlaylist() {
    let full=MusicPlaylist(id:"pl",name:"Completa",trackIds:["a"],createdAt:EditClock.date(100))
    let partial=MusicPlaylist(id:"pl",name:"Ação",trackIds:["b"],createdAt:EditClock.date(1),updatedAt:EditClock.date(230),partial:true)
    for result in [partial.preservingPrivate(full,[:]),full.preservingPrivate(partial,[:])] {
      XCTAssertEqual(result.name,"Completa");XCTAssertEqual(result.trackIds,["a","b"])
      XCTAssertEqual(result.lastChangeMs,230);XCTAssertNotEqual(result.partial,true)
    }
  }
  func testExplicitRemovalsAndLocalFiles() {
    let saved=MusicPlaylist(id:"p",name:"Antes",trackIds:["a","device_a","b"])
    let other=MusicPlaylist(id:"p",name:"Nova",trackIds:["a"])
    let catalog=["a":Track(id:"a",title:"Um",artist:"Teste"),"b":Track(id:"b",title:"Dois",artist:"Teste")]
    let changes=CloudEdits([CloudMark("track","a",true,"p",at:9),CloudMark("track","b",false,"p",at:9),
      CloudMark("artist","Trio",true,at:6)], [CloudMark("track","a",false,"p",at:8)])
    let result=changes.resolve(other.preservingPrivate(saved,catalog),catalog)
    XCTAssertEqual(result.trackIds,["device_a","b"])
    XCTAssertEqual(result.name,"Nova")
    let title=CloudEdits([CloudMark("rename","p",false,at:12,name:"Renomeada")],[])
    XCTAssertEqual(title.resolve(other,catalog).name,"Renomeada")
    XCTAssertTrue(changes.removed("artist","TRIO"))
  }
  func testLargePlaylistAndUntrustedVideoID() throws {
    let tracks=(0..<3200).map {i in Track(id:"t\(i)",videoId:"file://not-video",title:"Faixa \(i)",artist:"Exemplo") }
    let catalog=Dictionary(uniqueKeysWithValues:tracks.map { ($0.id,$0) })
    let lists=[MusicPlaylist(name:"Completa",trackIds:tracks.map(\.id)),MusicPlaylist(name:"Vazia")]
    let data=try LibraryProjection(catalog:catalog,playlists:lists).document()
    XCTAssertEqual(data.playlistTracks.count,3200)
    XCTAssertEqual(data.playlists[0].trackIds,tracks.map(\.id))
    XCTAssertEqual(data.playlists[1].trackIds,[])
    XCTAssertNil(data.playlistTracks.first?.videoId)
  }
}
