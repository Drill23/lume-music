import AVFoundation
import XCTest
@testable import LumeMusic

final class PotiguarRadioTests: XCTestCase {
  func testBundledRN() async {
    let service = RadioBrowserService.shared
    let list = await service.stations(countryCode:"BR",tag:"br-rn",query:"")
    XCTAssertEqual(list.count,11)
    XCTAssertEqual(Set(list.map(\.id)).count,11)
    XCTAssertTrue(list.allSatisfy { $0.asTrack.videoId == "radio:" + $0.streamURL })
    for (query,count) in [("Natal",6),("87.9",2),("Olho d'Agua",1),("95,0",1),("97.0",1),("Pipa",1)] {
      let subset = await service.stations(countryCode:"BR",tag:"br-rn",query:query)
      XCTAssertEqual(subset.count,count,query)
    }
    XCTAssertTrue(RadioBrowserService.curatedStations.contains { $0.id == "curated_98fm_prudente" })
  }

  @MainActor func testRNLive() async throws {
    guard ProcessInfo.processInfo.environment["RN_LIVE"] == "1" else { throw XCTSkip("Opt-in live stations") }
    let stations = RadioBrowserService.potiguar
    XCTAssertEqual(stations.count,11)
    for start in stride(from:0,to:stations.count,by:4) {
      let players = stations.dropFirst(start).prefix(4).map { st -> (String,AVPlayer) in
        let asset = AVURLAsset(url:URL(string:st.streamURL)!,options:["AVURLAssetHTTPHeaderFieldsKey":["Icy-MetaData":"1","User-Agent":"LumeMusic/6.2 (iOS)"]])
        let player = AVPlayer(playerItem:AVPlayerItem(asset:asset))
        player.isMuted = true
        player.play()
        return (st.id,player)
      }
      for _ in 0..<80 {
        if players.allSatisfy({ $0.1.currentTime().seconds > 0.5 }) { break }
        try await Task.sleep(for:.milliseconds(250))
      }
      for (id,p) in players {
        print("RNPLAY",id,p.currentTime().seconds,p.currentItem?.error?.localizedDescription ?? "")
        XCTAssertGreaterThan(p.currentTime().seconds,0.5,id)
        p.pause()
        p.replaceCurrentItem(with:nil)
      }
    }
  }
}
