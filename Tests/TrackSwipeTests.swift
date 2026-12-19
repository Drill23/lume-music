import XCTest
@testable import LumeMusic
final class TrackSwipeTests: XCTestCase {
  @MainActor func testMove() {
    let p=AudioPlayer.shared
    let tracks=["a","b","c","d"].map {Track(id:$0,title:$0,artist:"example")}
    let before=(p.queue,p.currentIndex,p.currentTrack)
    defer { (p.queue,p.currentIndex,p.currentTrack)=before }
    p.queue=tracks; p.currentIndex=1; p.currentTrack=tracks[1]
    p.playNextInQueue(tracks[3],remote:true)
    p.playNextInQueue(tracks[3],remote:true)
    p.playNextInQueue(Track(videoId:"radio:test",title:"Station",artist:"Test"),remote:true)
    XCTAssertEqual(p.queue.map(\.id),["a","b","d","c"])
    p.playNextInQueue(tracks[0],remote:true)
    XCTAssertEqual(p.currentIndex,0)
    XCTAssertEqual(p.queue.map(\.id),["b","a","d","c"])
    XCTAssertEqual(p.currentTrack?.id,"b")
  }
}
