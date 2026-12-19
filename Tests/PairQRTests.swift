import XCTest
@testable import LumeMusic

final class PairQRTests: XCTestCase {
  let url = "lumelink://pair?host=192.168.1.30&port=49821&token=ABCDEF123456"
  let key = String(repeating: "a", count: 64)

  func testCompactAndPreviousQR() throws {
    let compact = try XCTUnwrap(LumeLinkTarget.protectedTarget(url + "&key=" + key))
    XCTAssertEqual(compact.platform, "windows")
    let old = try XCTUnwrap(LumeLinkTarget.protectedTarget(url + "&name=PC%20Office&platform=windows&key=" + key))
    XCTAssertEqual(old.deviceName, "PC Office")
    let tv = try XCTUnwrap(LumeLinkTarget.protectedTarget(url + "&platform=tv&key=" + UUID().uuidString + UUID().uuidString + "&hosts=10.0.0.1,127.0.0.1"))
    XCTAssertEqual(tv.localHosts, ["192.168.1.30", "10.0.0.1"])
    XCTAssertEqual(tv.platform, "tv")
  }

  func testRejectIncompleteLinks() {
    for invalid in [url, url + "&key=short", "192.168.1.30:49821 ABCDEF123456",
                    url.replacingOccurrences(of: "pair?", with: "other?") + "&key=" + key,
                    url.replacingOccurrences(of: "192.168.1.30", with: "127.0.0.1") + "&key=" + key] {
      XCTAssertNil(LumeLinkTarget.protectedTarget(invalid))
    }
  }

  func testRetryGetsNewEnvelope() throws {
    let data = Data("{}".utf8)
    let first = try LinkWire.seal(data, key, "pair")
    let retry = try LinkWire.seal(data, key, "pair")
    XCTAssertNotEqual(first.prefix(16), retry.prefix(16))
  }
}
