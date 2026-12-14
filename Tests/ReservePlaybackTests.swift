import XCTest
import AVFoundation
@testable import LumeMusic

final class ReservePlaybackTests: XCTestCase {
  @MainActor func testOfflinePlayback() async throws {
    let store = LibraryStore.shared
    let player = AudioPlayer.shared
    let reserve = OfflineReserve.shared
    let t1 = Track(videoId:"reserve0001",title:"Luz da manhã",artist:"Teste A")
    let t2 = Track(videoId:"reserve0002",title:"Brisa",artist:"Teste B")
    let t3 = Track(videoId:"reserve0003",title:"Manual",artist:"Teste C")
    let manual = store.localAudioURL(for:t3.id)
    let dir = URL.cachesDirectory.appendingPathComponent("LumeOfflineReserve",isDirectory:true)
    XCTAssertFalse(reserve.enabled)
    XCTAssertFalse(FileManager.default.fileExists(atPath:manual.path))
    defer {
      reserve.setEnabled(false)
      store.offlineMode = false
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
    try await wait { reserve.tracks.count == 2 }
    let files = try JSONDecoder().decode([ReserveFile].self,from:Data(contentsOf:dir.appendingPathComponent("index.json")))
    XCTAssertEqual(files.map(\.track.id),[t1.id,t2.id])
    XCTAssertEqual(reserve.tracks.count,2)
    XCTAssertEqual(store.downloadedIds,[t3.id])
    let file1 = try XCTUnwrap(reserve.url(for:t1))
    let file2 = try XCTUnwrap(reserve.url(for:t2))
    XCTAssertNotEqual(file1,file2)
    XCTAssertNotEqual(try Data(contentsOf:file1),try Data(contentsOf:file2))
    print("Reserva pronta",reserve.tracks.map(\.title), reserve.tracks.map(\.duration))
    store.offlineMode = true
    player.play(t1,in:reserve.tracks,context:"Reserva offline",reserve:true)
    try await wait {player.currentTrack?.id == t1.id && player.currentTime > 0.05}
    XCTAssertEqual(player.currentBitrateLabel, L("Reserva offline"))
    print("Sem rede, primeira faixa",player.currentTime)
    try await wait {player.currentTrack?.id == t2.id && player.currentTime > 0.05}
    XCTAssertEqual(player.currentIndex,1)
    XCTAssertEqual(player.queue.count,2)
    XCTAssertEqual(player.currentBitrateLabel, L("Reserva offline"))
    print("Avanço automático sem rede",player.currentTrack?.title ?? "-",player.currentTime)
    player.togglePlayPause()
    try FileManager.default.removeItem(at:file1)
    reserve.refresh()
    XCTAssertEqual(reserve.tracks.map(\.id), [t2.id])
    reserve.setEnabled(false)
    XCTAssertFalse(FileManager.default.fileExists(atPath:dir.path))
    XCTAssertTrue(FileManager.default.fileExists(atPath:manual.path))
    XCTAssertTrue(store.isDownloaded(t3))
    print("Remoção do cache e preservação do download manual OK")
  }
}
