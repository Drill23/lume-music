import XCTest
import AVFoundation
@testable import LumeMusic

final class CoverPlaybackTests: XCTestCase {
  @MainActor func testOfflinePlayback() async throws {
    let store = LibraryStore.shared
    let player = AudioPlayer.shared
    let reserve = OfflineReserve.shared
    let t1 = Track(videoId:"reserve0001",title:"Luz da manhã",artist:"Teste A",artworkURL:"http://127.0.0.1:8964/prisma.jpg")
    let t2 = Track(videoId:"reserve0002",title:"Brisa",artist:"Teste B",artworkURL:"http://127.0.0.1:8964/iris.jpg")
    let t3 = Track(videoId:"reserve0003",title:"Manual",artist:"Teste C")
    let previous = (store.recentIds, store.playCounts, store.offlineMode)
    store.recentIds = []
    store.offlineMode = false
    let manual = store.localAudioURL(for:t3.id)
    let dir = URL.cachesDirectory.appendingPathComponent("LumeOfflineReserve",isDirectory:true)
    XCTAssertFalse(reserve.enabled)
    XCTAssertFalse(FileManager.default.fileExists(atPath:manual.path))
    defer {
      reserve.setEnabled(false)
      store.recentIds = previous.0
      store.playCounts = previous.1
      store.offlineMode = previous.2
      store.removeDownload(t3.id)
    }
    func wait(_ predicate: ()->Bool) async throws {
      for _ in 0..<2400 {
        if predicate() { return }
        try await Task.sleep(for:.milliseconds(75))
      }
      XCTFail("Timeout \(reserve.status) \(reserve.summary) \(player.currentTrack?.title ?? "-") \(player.errorToast ?? "-") \(player.currentTime)")
    }
    try Data(count:66000).write(to:manual)
    store.markDownloaded(t3,fileSize:66000)
    store.recordPlay(t3)
    store.recordPlay(t2)
    store.recordPlay(t1)
    reserve.setEnabled(true)
    try await wait { reserve.tracks.count == 2 && reserve.cover(for:t1) != nil && reserve.cover(for:t2) != nil }
    let files = try JSONDecoder().decode([ReserveFile].self,from:Data(contentsOf:dir.appendingPathComponent("index.json")))
    XCTAssertEqual(files.map(\.track.id),[t1.id,t2.id])
    XCTAssertEqual(reserve.tracks.count,2)
    XCTAssertEqual(store.downloadedIds,[t3.id])
    let file1 = try XCTUnwrap(reserve.url(for:t1))
    let file2 = try XCTUnwrap(reserve.url(for:t2))
    XCTAssertNotEqual(file1,file2)
    XCTAssertNotEqual(try Data(contentsOf:file1),try Data(contentsOf:file2))
    print("Reserva pronta",reserve.tracks.map(\.title), reserve.tracks.map(\.duration))
    let a = try XCTUnwrap(reserve.cover(for:t1))
    let b = try XCTUnwrap(reserve.cover(for:t2))
    XCTAssertNotEqual(a.web, b.web)
    XCTAssertNotEqual(a.thumbnail, b.thumbnail)
    XCTAssertTrue(a.web.hasPrefix("data:image/jpeg;base64,"))
    XCTAssertLessThan(a.thumbnail.count, a.web.count)
    XCTAssertEqual(ReserveCover.load(a.local)?.web, a.web)
    XCTAssertEqual(ArtworkStore.shared.url(for:t1), a.local.absoluteString)
    XCTAssertEqual(ArtworkStore.shared.url(for:t2), b.local.absoluteString)
    await ImagePipeline.shared.clearCache()
    let firstDecode = await ImagePipeline.shared.image(a.local.absoluteString, maxPixel: 700)
    XCTAssertNotNil(firstDecode)
    try FileManager.default.removeItem(at:a.local)
    XCTAssertNil(ReserveCover.diskSize(a.local))
    reserve.refresh()
    XCTAssertNil(reserve.cover(for:t1))
    try await wait { reserve.cover(for:t1) != nil && FileManager.default.fileExists(atPath:a.local.path) }
    XCTAssertEqual(file1, reserve.url(for:t1))
    XCTAssertEqual(file2, reserve.url(for:t2))
    let recovered = try XCTUnwrap(reserve.cover(for:t1))
    XCTAssertEqual(ReserveCover.diskSize(recovered.local), recovered.bytes)
    XCTAssertEqual(recovered.web, ReserveCover.load(recovered.local)?.web)
    XCTAssertNotEqual(recovered.web, b.web)
    print("Capas restauradas sem baixar áudio novamente")
    store.offlineMode = true
    await ImagePipeline.shared.clearCache()
    let decoded = await ImagePipeline.shared.image(a.local.absoluteString, maxPixel: 700)
    XCTAssertNotNil(decoded)
    print("Capa local disponível após limpeza do cache comum")
    player.play(t1,in:reserve.tracks,context:"Reserva offline",reserve:true)
    try await wait {player.currentTrack?.id == t1.id && player.currentTime > 0.05}
    XCTAssertEqual(player.currentBitrateLabel, L("Reserva offline"))
    XCTAssertEqual(player.currentArtwork, a.local.absoluteString)
    print("Sem rede, primeira faixa",player.currentTime)
    try await wait {player.currentTrack?.id == t2.id && player.currentTime > 0.05}
    XCTAssertEqual(player.currentIndex,1)
    XCTAssertEqual(player.queue.count,2)
    XCTAssertEqual(player.currentBitrateLabel, L("Reserva offline"))
    XCTAssertEqual(player.currentArtwork, b.local.absoluteString)
    print("Avanço automático sem rede",player.currentTrack?.title ?? "-",player.currentTime)
    player.togglePlayPause()
    try FileManager.default.removeItem(at:file1)
    reserve.refresh()
    XCTAssertEqual(reserve.tracks.map(\.id), [t2.id])
    XCTAssertFalse(FileManager.default.fileExists(atPath:a.local.path))
    reserve.setEnabled(false)
    XCTAssertFalse(FileManager.default.fileExists(atPath:dir.path))
    XCTAssertTrue(FileManager.default.fileExists(atPath:manual.path))
    XCTAssertTrue(store.isDownloaded(t3))
    print("Remoção do cache e preservação do download manual OK")
  }
}
