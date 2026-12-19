import WebKit
import XCTest
@testable import LumeMusic

final class StudioLaunchTests: XCTestCase {
  @MainActor func testFirstFrameUsesAccountStage() async throws {
    let url = try XCTUnwrap(Bundle.main.url(forResource: "studio", withExtension: "html"))
    let view = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
    view.loadHTMLString(try String(contentsOf: url, encoding: .utf8), baseURL: nil)
    for _ in 0..<100 {
      if (try? await view.evaluateJavaScript("typeof window.lume === 'function'")) as? Bool == true { break }
      try await Task.sleep(nanoseconds: 50_000_000)
    }
    let empty = try await view.evaluateJavaScript("window.lume({time:0})")
    XCTAssertEqual(empty as? Bool, false)
    let ready = try await view.evaluateJavaScript("""
      window.lume({id:'qa',title:'Teste',artist:'Lume',lang:'pt-BR',appearance:'light',
        stage:{mode:1,at:10},prefs:JSON.stringify({mode:0,theme:'Adaptativo'}),playing:false})
      """)
    XCTAssertEqual(ready as? Bool, true)
    let mode = try await view.evaluateJavaScript("document.body.dataset.mode")
    XCTAssertEqual(mode as? String, "1")
  }
}
