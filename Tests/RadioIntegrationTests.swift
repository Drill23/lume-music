import XCTest
import AVFoundation
@testable import LumeMusic
final class RadioIntegrationTests: XCTestCase {
  @MainActor func testFromChartAndSearch() async throws {
    let player=AudioPlayer.shared
    let artist="DG e Batidão Stronda"
    let home=Track(title:"Resenha 011 (feat. DLIMA7)",artist:artist+", MC Livinho",sourceService:"Apple")
    let search=Track(videoId:"fixture0001",title:"Resenha 011",artist:artist,sourceService:"YouTube Music")
    let other=Track(videoId:"fixture0003",title:"Resenha 062",artist:artist)
    func wait(_ predicate: ()->Bool) async throws {
      for _ in 0..<180 {
        if predicate() {return}
        try await Task.sleep(for:.milliseconds(75))
      }
      XCTFail("Timeout: \(player.currentTrack?.title ?? "-") - \(player.errorToast ?? "-"), \(player.currentTime), \(player.queue.map(\.title))")
    }
    player.playSingle(other)
    try await wait {player.radioLoading}
    try await Task.sleep(for:.milliseconds(100))
    player.playFromList(home,queue:[other,home],continuesList:false)
    try await wait {player.queue.count==2 && player.currentTime>0.05}
    XCTAssertEqual(player.currentTrack?.videoId,"fixture0001")
    XCTAssertEqual(player.queue.last?.videoId,"fixture0002")
    XCTAssertEqual(player.queue.last?.title,"Patricinha")
    print("Início",player.queue.map(\.title))
    player.playSingle(search)
    try await wait {player.queue.count==2 && player.currentTime>0.05}
    XCTAssertEqual(player.queue.last?.videoId,"fixture0002")
    print("Busca",player.queue.map(\.title))
    try await wait {player.currentTrack?.videoId == "fixture0002" && player.currentTime>0.05}
    XCTAssertEqual(player.currentIndex,1)
    print("Avanço natural",player.currentTrack?.title ?? "-",player.currentTime)
    player.togglePlayPause()
  }
}
