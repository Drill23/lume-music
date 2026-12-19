import CryptoKit
import Foundation

import XCTest
import SwiftUI
import WebKit
@testable import LumeMusic
final class LumeMusicTests: XCTestCase {
  func testLinkWindowsTrackAndEnvelope() throws {
    let old = Data(#"{"id":"sp_test","title":"Canção","artist":"Lume"}"#.utf8)
    let track = try JSONDecoder().decode(Track.self,from:old)
    XCTAssertFalse(track.isExplicit)
    let secret = String(repeating:"a", count:64)
    let request = try LinkWire.seal(old, secret, "sync")
    let reply = try LinkWire.seal(old, secret, "reply:" + String(decoding:request.prefix(16),as:UTF8.self))
    XCTAssertEqual(try LinkWire.open(reply,secret,request),old)
    XCTAssertThrowsError(try LinkWire.open(reply,secret+"x",request))
    XCTAssertThrowsError(try LinkWire.open(reply,secret,Data("different".utf8)))
  }


  @MainActor func testLiveRadarRotation() async throws {
    guard ProcessInfo.processInfo.environment["LUME_LIVE_TEST"] == "1" else { throw XCTSkip("Opt-in network test") }
    let previous = RegionService.manual
    defer { RegionService.manual = previous }
    RegionService.manual = "br"
    let dna = LumeDNAEngine.shared
    var prior = Set<String>()
    for key in ["all","funk_br","sertanejo_univ"] {
      let chip = try XCTUnwrap(dna.discoveryFilterChips().first { $0.id == key })
      for seed in 0...2 {
        let start = Date()
        let tracks = await dna.discoverForYou(filter: chip, seedOffset: seed, limit: 25).map(\.track)
        print("RADAR \(key) \(seed) tracks=\(tracks.count) time=\(Date().timeIntervalSince(start))")
        XCTAssertGreaterThanOrEqual(tracks.count, 12)
        for track in tracks {
          XCTAssertTrue(prior.insert(LumeDNAEngine.fingerprint(for: track)).inserted)
          if key != "all" { XCTAssertEqual(track.radioGenre, key) }
        }
        dna.markShownInRound(tracks)
      }
    }
    let t = Track(title: "Tiro Certo (Ao Vivo)", artist: "Zé Felipe", duration: 178)
    guard let id = await MusicEngine.shared.resolveVideoId(for: t),
          let stream = await MusicEngine.shared.resolveStream(videoId: id) else { return XCTFail("No audio") }
    var request = URLRequest(url: stream.url)
    request.allHTTPHeaderFields = stream.headers
    request.setValue("bytes=224000-256767", forHTTPHeaderField: "Range")
    let (data, response) = try await URLSession.shared.data(for: request)
    XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 206)
    XCTAssertEqual(data.count, 32768)
  }

  func testHomeAndSearchQueueIdentity() async throws {
    let artist = "DG e Batidão Stronda"
    let seed = Track(videoId: "start000011", title: "Resenha 011 (feat. DLIMA7)", artist: artist + ", MC Livinho")
    let titles = ["Carro de Malandro", "Patricinha", "Preta do Cabelo Cacheado", "Resenha 062", "Mãe Solteira (part. MC G15)"]
    let suggestions = titles.map { Track(title: $0, artist: artist, sourceService: "Deezer") }
    let hits = titles.enumerated().map { i, name in
      Track(videoId: "match00000" + String(i), title: DiscText.searchTitle(name), artist: artist)
    }
    var played = Set<String>()
    for (i, suggestion) in suggestions.enumerated() {
      XCTAssertNil(MusicEngine.matchingVideoId(for: suggestion, in: [seed]))
      let id = try XCTUnwrap(MusicEngine.matchingVideoId(for: suggestion, in: [seed] + hits))
      XCTAssertEqual(id, hits[i].videoId)
      XCTAssertTrue(played.insert(id).inserted)
    }
    let home = try XCTUnwrap(ChartParsers.appleSongs([["name": seed.title, "artistName": seed.artist]], label: "Apple").first)
    XCTAssertNil(home.videoId)
    let resolved = MusicEngine.matchingVideoId(for: home, in: hits + [seed])
    let fromSearch = await MusicEngine.shared.resolveVideoId(for: seed)
    XCTAssertEqual(resolved, fromSearch)
    let duplicate = Track(id: "other", videoId: seed.videoId, title: "Outro nome", artist: artist)
    XCTAssertEqual(SmartRadio.fresh([seed, duplicate] + hits + suggestions, excluding: [seed]), hits)
  }

  func testQueueCoherenceSubstyleAndPopFirewall() {
    let blocked = MusicStyle.blocked
    defer { MusicStyle.blocked = blocked }
    MusicStyle.blocked = []

    let autoSeed = Track(title: "Automotivo Sentabilidade Das Taradas", artist: "dj vitinho br")
    XCTAssertEqual(MusicStyle.genre(autoSeed), "funk_br")
    XCTAssertEqual(MusicStyle.substyle(autoSeed), "funk_automotivo")
    let autoPool = [
      Track(title: "Eu vou ficar", artist: "Anitta"),
      Track(title: "Favela chegou", artist: "LUDMILLA"),
      Track(title: "SEQUÊNCIA FEITICEIRA", artist: "PEDRO SAMPAIO"),
      Track(title: "Passinho do Japonês", artist: "MC Loma"),
      Track(title: "Maçã Verde", artist: "MC Hariel"),
      Track(title: "Pode Chorar", artist: "Jorge & Mateus"),
      Track(title: "Paredão do Alemão", artist: "DJ Kennedy OBraboo"),
      Track(title: "Tiger Sport", artist: "DJ Matheus da Sul"),
      Track(title: "Automotivo Relíquias Da Putaria", artist: "Dj vinni zs"),
    ]
    let autoOut = MusicStyle.followCoherent(autoSeed, autoPool)
    XCTAssertEqual(Set(autoOut.map(\.artist)), Set(["DJ Kennedy OBraboo", "DJ Matheus da Sul", "Dj vinni zs"]))

    let taylor = Track(title: "Long Live", artist: "Taylor Swift")
    let popPool = [
      Track(title: "Pode Chorar", artist: "Jorge & Mateus"),
      Track(title: "Tô Pra Toda Inveja", artist: "DJ Glenner"),
      Track(title: "Titanium", artist: "David Guetta"),
      Track(title: "Contagem Regressiva", artist: "MC IG"),
      Track(title: "Naruto Shippuden Opening 6", artist: "FLOW"),
      Track(title: "Complicated", artist: "Avril Lavigne"),
      Track(title: "Wide Awake", artist: "Katy Perry"),
    ]
    let popOut = MusicStyle.followCoherent(taylor, popPool)
    XCTAssertEqual(Set(popOut.map(\.artist)), Set(["Avril Lavigne", "Katy Perry"]))
  }

  func testMissingGenreDoesNotEraseRelatedQueue() {
    let seed = Track(title: "Resenha 011", artist: "DG e Batidão Stronda")
    let related = Track(title: "Outra", artist: "MC Livinho")
    let same = Track(title: "Patricinha", artist: seed.artist)
    let blocked = MusicStyle.blocked
    defer { MusicStyle.blocked = blocked }
    MusicStyle.blocked = []
    XCTAssertEqual(MusicStyle.follow(seed, [related]), [related])
    XCTAssertEqual(MusicStyle.follow(seed, [related, same]), [same])
    let key = SmartRadio.primaryArtistKey(for: seed.artist)
    XCTAssertEqual(SmartRadio.interleave([(same, key)], seedKey: key, tailArtists: [key], limit: 5), [same])
    MusicStyle.blocked = [MusicStyle.key(related.artist)]
    XCTAssertTrue(MusicStyle.follow(seed, [related]).isEmpty)
    XCTAssertTrue(SmartRadio.fresh([related], excluding: [seed]).isEmpty)
  }

  @MainActor func testRecognizedReinstallPreservesIdentity() throws {
    let domain = "Lume.reinstall.tests." + UUID().uuidString
    let prefs = try XCTUnwrap(UserDefaults(suiteName: domain))
    defer { prefs.removePersistentDomain(forName: domain) }
    let local = MemorySecretStore()
    let original = AccessService(defaults: prefs, secrets: local).deviceId
    prefs.removePersistentDomain(forName: domain)
    XCTAssertEqual(AccessService(defaults: prefs, secrets: local).deviceId, original)
    prefs.removePersistentDomain(forName: domain)
    XCTAssertNotEqual(AccessService(defaults: prefs, secrets: MemorySecretStore()).deviceId, original)
  }

  @MainActor func testReviewedCatalogIdentity() {
    func artist(_ id: Int, _ name: String) -> ArtistInfo {
      ArtistInfo(id: "dz_\(id)", name: name, pictureURL: "", deezerId: id, fans: nil, rank: nil)
    }
    let latin = artist(301436251, "Maki Goto")
    let japanese = artist(274150501, "後藤真希")
    let unrelated = artist(17, "Maki Goto")
    XCTAssertEqual(ArtistAliases.members(274150501), [301436251, 274150501])
    XCTAssertEqual(ArtistAliases.unique([japanese, latin, unrelated]).map(\.id), [japanese.id, unrelated.id])
    XCTAssertEqual(ArtistAliases.key(latin.name), ArtistAliases.key(japanese.name))
  }

  @MainActor func testStudioLocalMaterials() async throws {
    let renderer = StudioView(close: {}, classic: { XCTFail("Studio unexpectedly requested the classic renderer") })
    let bridge = renderer.makeCoordinator()
    let config = WKWebViewConfiguration()
    config.websiteDataStore = .nonPersistent()
    config.userContentController.add(bridge, name: "lume")
    let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: config)
    web.navigationDelegate = bridge
    bridge.web = web
    // WKWebView can suspend image decoding when it has never entered a window.
    let host = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap { $0.windows }.first { $0.isKeyWindow })
    host.addSubview(web)
    defer { web.removeFromSuperview() }
    defer { StudioView.dismantleUIView(web, coordinator: bridge) }
    let url = try XCTUnwrap(Bundle.main.url(forResource: "studio", withExtension: "html"))
    web.loadHTMLString(try String(contentsOf: url, encoding: .utf8), baseURL: nil)
    func waitFor(_ code: String) async throws -> Bool {
      let end = Date().addingTimeInterval(18)
      repeat {
        if let ready = try? await web.evaluateJavaScript(code) as? Bool, ready { return true }
        try await Task.sleep(nanoseconds: 100_000_000)
      } while Date() < end
      return false
    }
    guard try await waitFor("typeof window.lume === 'function' && stageOrder.length === 10") else {
      return XCTFail("Studio did not initialize")
    }
    bridge.timer?.invalidate()
    let upNext = try await web.evaluateJavaScript("""
      window.lume({id:'start',title:'Resenha 011',artist:'Test',queue:[],queueLoading:true});
      queue();
      const loading = $('content').textContent.includes(tr('Carregando…'));
      window.lume({queueLoading:false,queue:[[1,'Carro de Malandro','Test',''],[2,'Patricinha','Test','']]});
      const names = Array.from(document.querySelectorAll('.songName strong'), b => b.textContent);
      window.lume({queue:[],queueLoading:true});
      window.lume({queueLoading:false});
      const empty = $('content').textContent.includes(tr('Fila vazia'));
      hide();
      loading && names.join('|') === 'Carro de Malandro|Patricinha' && empty
      """) as? Bool
    XCTAssertEqual(upNext, true)
    for mode in [15,16,17,18,19,20,0,1,3,13] {
      let js = """
      window.lume({id:'fixture-\(mode)',stage:{mode:\(mode),at:100},title:'Lume',artist:'Test',time:0,duration:180,playing:false,
        prefs:JSON.stringify({mode:13,theme:'Adaptativo'})});true
      """
      _ = try await web.evaluateJavaScript(js)
      let loaded = try await waitFor("pref.mode === \(mode) && !artPending && (!artFiles[pref.mode] || texImage?.naturalWidth > 0)")
      XCTAssertTrue(loaded, "Failed to decode the asset for scene \(mode)")
      if !loaded {break}
    }
    _ = try await web.evaluateJavaScript("""
      window.lume({time:4, synced:true, lines:[[1,"Um"],[4,"Dois","Two"],[7,"Três"]]});
      lyrics(); true
      """)
    for (time, index) in [(4,1), (8,2), (1,0), (0,-1)] {
      let matched = try await web.evaluateJavaScript("""
        window.lume({time:\(time),playing:false});
        (function(){
          const current = document.querySelectorAll('.ly.active[aria-current=true]');
          return \(index) === -1 ? !current.length :
            current.length === 1 && current[0] === document.querySelectorAll('.ly')[\(index)];
        })()
        """) as? Bool
      XCTAssertEqual(matched, true)
    }
    let plain = try await web.evaluateJavaScript("""
      window.lume({synced:false, lines:[[-1,"Um"],[-1,"Dois"]]});
      !document.querySelector('.ly.active') && document.querySelectorAll('.ly').length === 2
      """) as? Bool
    XCTAssertEqual(plain, true)
    _ = try await web.evaluateJavaScript("scenes();true")
    let menus = try await waitFor("""
      document.querySelectorAll('.stageGrid .sample').length===10 &&
      document.fonts.check('16px "Lume Inter"') && document.fonts.size>=1 &&
      getComputedStyle(document.querySelector('[data-stage="16"] .sample')).backgroundImage.indexOf('data:image/')>=0
      """)
    XCTAssertTrue(menus)
    for mode in [0,13,1,3,15,16,17,18,19,20] {
      let ok = try await web.evaluateJavaScript("""
        // Both native clients create a new renderer per selection. First packet includes metadata.
        window.lume({carStage:\(mode), id:'fixture', title:'Lume', artist:'Test', playing:false, prefs:JSON.stringify({mode:13,auto:true})});
        window.lume({carStage:\(mode), time:3, playing:false});
        document.body.classList.contains('carArt') &&
        Number(document.body.dataset.mode) === \(mode) &&
        getComputedStyle(document.querySelector('#dock')).display === 'none'
        """) as? Bool
      XCTAssertEqual(ok, true, "Car stage \(mode)")
    }
  }


  @MainActor func testDockAndQueue() async throws {
    let engine = AudioPlayer.shared
    let saved = (engine.currentTrack, engine.currentIndex, engine.queue)
    let item = Track(id:"ui-fixture", title:"Maré Alta", artist:"Lume Music")
    let samples = ["Início","Primeira","Segunda","Terceira"].map { Track(title: $0, artist: "Teste") }
    defer { engine.currentTrack = saved.0; engine.currentIndex = saved.1; engine.queue = saved.2 }
    engine.currentTrack = item
    engine.queue = [item, samples[0], item] + Array(samples.dropFirst())
    engine.currentIndex = 2
    engine.moveQueue(from:IndexSet(integer:3),to:6)
    XCTAssertEqual(engine.currentIndex,2)
    XCTAssertEqual(engine.queue.last?.title,"Primeira")
    engine.moveQueue(from:IndexSet(integer:5),to:3)
    XCTAssertEqual(engine.currentIndex,2)
    XCTAssertEqual(engine.queue[3].title,"Primeira")
    let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene:scene)
    window.frame = CGRect(x:0,y:0,width:390,height:844)
    defer { window.isHidden=true; window.rootViewController=nil }
    for dark in [true,false] {
      let sample = ZStack(alignment:.bottom) {
        (dark ? Color.black : Color.white).ignoresSafeArea()
        VStack(alignment:.leading,spacing:0) {
          ForEach(0..<15, id:\.self) { index in
            HStack {
              RoundedRectangle(cornerRadius:8).fill(index.isMultiple(of:2) ? Color.orange : Color.cyan).frame(width:46,height:46)
              Text("Música no fundo · \(index)").foregroundStyle(dark ? Color.white : .black).font(.title2)
              Spacer()
            }.padding(.horizontal,16).frame(height:60)
          }
        }
        BottomBar()
      }.environment(\.colorScheme,dark ? .dark : .light)
      let host = UIHostingController(rootView:sample)
      window.overrideUserInterfaceStyle = dark ? .dark : .light
      window.rootViewController=host
      window.isHidden=false
      try await Task.sleep(nanoseconds:480_000_000)
      window.layoutIfNeeded()
      let shot=UIGraphicsImageRenderer(bounds:window.bounds).image { _ in
        window.drawHierarchy(in:window.bounds,afterScreenUpdates:true)
      }
      let proof=XCTAttachment(image:shot)
      proof.name=dark ? "DockDark" : "DockLight"
      proof.lifetime = .keepAlways
      add(proof)
      XCTAssertGreaterThan(shot.size.width,300)
    }
  }


  @MainActor func testMusicCore() async {
    var passed = 0
    func expect(_ cond: Bool, _ msg: String) {
      XCTAssertTrue(cond, msg)
      passed += 1
    }

    // 1. Track stableId determinism & normalization
    let id1 = Track.stableId(title: "  Blinding Lights ", artist: "The Weeknd")
    let id2 = Track.stableId(title: "blinding lights", artist: "the weeknd ")
    expect(id1 == id2 && id1.hasPrefix("tr_"), "Track.stableId deterministic")

    // 2. Clock parsing
    expect(MusicEngine.parseClock("3:20") == 200, "parseClock mm:ss")
    expect(MusicEngine.parseClock("1:02:05") == 3725, "parseClock hh:mm:ss")
    expect(MusicEngine.parseClock("abc") == nil, "parseClock invalid")

    // 3. LRC Synced lyrics parsing
    let sampleLRC = """
    [00:12.50]I've been tryna call
    [00:15.20]I've been on my own for long enough
    [01:02.00]Ooh, I'm blinded by the lights
    """
    let lines = LyricsService.parseLRC(sampleLRC)
    expect(lines.count == 3, "parseLRC count")
    guard lines.count == 3 else { return }
    expect(abs(lines[0].time - 12.5) < 0.01 && lines[0].text == "I've been tryna call", "parseLRC line 0")
    expect(abs(lines[2].time - 62.0) < 0.01, "parseLRC line 2")

    // 4. Title & Artist cleanup for better lyrics matches
    expect(LyricsService.cleanTitle("Blinding Lights (Official Audio) [HD]") == "Blinding Lights", "cleanTitle strips tags")
    expect(LyricsService.cleanArtist("The Weeknd - Topic") == "The Weeknd", "cleanArtist strips Topic")

    // 5. RepeatMode cycling
    expect(RepeatMode.off.next == .all && RepeatMode.all.next == .one && RepeatMode.one.next == .off, "RepeatMode cycle")

    // 6. Plain text / M3U import parsing
    let text = """
    #EXTM3U
    #EXTINF:200,The Weeknd - Blinding Lights
    https://ignored.example/stream.mp3
    Daft Punk - Instant Crush
    Bohemian Rhapsody
    """
    let res = await ImportService.shared.importFromText(text, name: "Teste")
    expect(res.tracks.count == 3, "Import text track count")
    guard res.tracks.count == 3 else { return }
    expect(res.tracks[0].artist == "The Weeknd" && res.tracks[0].title == "Blinding Lights", "M3U EXTINF parse")
    expect(res.tracks[1].artist == "Daft Punk" && res.tracks[1].title == "Instant Crush", "Text Artist - Title parse")
    expect(res.tracks[2].title == "Bohemian Rhapsody", "Plain title parse")

    // 7. 18 countries & 20 music genres configured
    expect(ChartCountry.all.count == 18, "18 countries configured")
    expect(MusicGenre.all.count == 20, "20 genres configured")
    expect(MusicGenre.all.filter { $0.group == .brasil }.count == 6, "6 Brazilian genres")

    // 8. SoundProfile 5-band EQ presets
    for profile in SoundProfile.allCases {
      expect(profile.defaultGains.count == 5, "SoundProfile \(profile.rawValue) has 5 EQ bands")
    }

    // 9. Lyrics snippet extraction
    let snippet = SearchService.extractSnippet(
      query: "por toda a minha vida",
      plain: "Eu sei que vou te amar\nPor toda a minha vida eu vou te amar\nA cada despedida",
      synced: ""
    )
    expect(snippet.contains("Por toda a minha vida"), "Lyrics snippet extracts matching verse")

    // 10. Personalized mixes builder works even with feed fallback
    let sampleTrack = Track(title: "Evidências", artist: "Chitãozinho & Xororó", artworkURL: "https://example.com/a.jpg")
    let sampleFeed = DiscoverFeed(
      updatedAt: Date(),
      newReleases: [],
      brazilReleases: [],
      topBrazil: [sampleTrack],
      topGlobal: [sampleTrack],
      topArtists: [],
      trending: [sampleTrack]
    )
    let mixes = CatalogExplorerService.buildPersonalizedMixes(
      mostPlayed: [sampleTrack],
      favorites: [sampleTrack],
      recent: [sampleTrack],
      topArtists: ["Chitãozinho & Xororó"],
      feed: sampleFeed
    )
    expect(mixes.count >= 4, "Personalized mixes generated")

    // 11. VisualizerStyle preserves old rawValues & has 7 active styles
    expect(VisualizerStyle.ares.rawValue == "Ondas Ares", "VisualizerStyle.ares rawValue preserved")
    expect(VisualizerStyle.aurora.rawValue == "Espectro", "VisualizerStyle.aurora rawValue preserved")
    expect(VisualizerStyle.orb.rawValue == "Orbe", "VisualizerStyle.orb rawValue preserved")
    expect(VisualizerStyle.off.rawValue == "Desligado", "VisualizerStyle.off rawValue preserved")
    expect(VisualizerStyle.activeStyles == [.ares, .aurora, .orb, .oscilloscope, .nebula, .pulse, .horizon], "7 active visualizers")

    // 12. Turntable / Vinyl / Cassette customization enums
    expect(TurntableFinish.allCases.count == 4, "4 turntable finishes")
    expect(VinylEdition.allCases.count == 4, "4 vinyl editions")
    expect(CassetteStyle.allCases.count == 4, "4 cassette styles")

    // 13. O(1) Law-of-Cosines tonearm geometry check
    let side = 400.0
    let pivotX = side * 0.845, pivotY = side * 0.185
    let centerX = side * 0.43, centerY = side * 0.50
    let len = side * 0.60
    let targetR = side * 0.365
    let dx = pivotX - centerX, dy = centerY - pivotY
    let d = hypot(dx, dy)
    let phi = atan2(dx, dy)
    let cosTheta = min(1.0, max(-1.0, (d * d + len * len - targetR * targetR) / (2.0 * d * len)))
    let angleDeg = (phi - acos(cosTheta)) * 180.0 / .pi
    let rad = angleDeg * .pi / 180.0
    let tipX = pivotX - len * sin(rad)
    let tipY = pivotY + len * cos(rad)
    let computedR = hypot(tipX - centerX, tipY - centerY)
    expect(abs(computedR - targetR) < 0.01, "O(1) Law-of-Cosines tonearm geometry exact")

    // 14. Pergunta de recuperação do PIN: normalização e hash local (SHA-256 "lume|<device>|rec|<resposta normalizada>")
    expect(PurchaseService.normalizeAnswer("  Bób ") == "bob", "normalizeAnswer \"  Bób \" -> bob")
    expect(PurchaseService.normalizeAnswer("São   Paulo\n") == "sao paulo", "normalizeAnswer espaços repetidos")
    let digest = PurchaseService.recoveryDigest(answer: "  BÓB ", deviceId: "dev1")
    let expected = SHA256.hash(data: Data("lume|dev1|rec|bob".utf8)).map { String(format: "%02x", $0) }.joined()
    expect(digest == expected && digest.count == 64, "recoveryDigest = SHA256(lume|device|rec|resposta normalizada)")
    expect(digest != PurchaseService.recoveryDigest(answer: "bob", deviceId: "dev2"), "recoveryDigest depende do aparelho")

    print("Lume assertions: \(passed)")
  }
}

extension LumeMusicTests {
  func testReserveBalancesFrequencyAndRecency() {
    let songs = (0..<45).map { Track(id: "t\($0)", title: "Melodia \($0)", artist: "Lume \($0)") }
    var counts = Dictionary(uniqueKeysWithValues: songs.suffix(35).map { ($0.id, 6) })
    counts["t18"] = 15
    counts["t44"] = 50
    counts["t9"] = 5
    let picks = ReservePolicy.picks(songs, counts: counts)
    XCTAssertEqual(picks.count, 20)
    XCTAssertEqual(picks.first?.id, "t18")
    XCTAssertEqual(picks.suffix(6).map(\.id), songs.prefix(6).map(\.id))
    XCTAssertFalse(picks.contains(songs[44]))
    XCTAssertEqual(ReservePolicy.picks([songs[0]], counts: [:]), [songs[0]])
  }

  func testReserveSkipsOtherSourcesAndProtectsTrackIdentity() {
    let song = Track(videoId: "video000001", title: "Carro de Malandro", artist: "DG e Batidão Stronda")
    let alias = Track(id: "chart", title: song.title, artist: song.artist)
    let other = Track(videoId: "video000002", title: "Patricinha", artist: song.artist)
    let skip = [Track(id: "files_test", title: "Local", artist: "Local"),
                Track(title: "Estação", artist: "Ao vivo", sourceService: "Radio"),
                Track(title: "Episódio", artist: "Série", sourceService: "Podcast")]
    XCTAssertTrue(ReservePolicy.same(song, alias))
    XCTAssertFalse(ReservePolicy.same(song, other))
    XCTAssertEqual(ReservePolicy.picks(skip + [song, alias, other], counts: [:]), [song, other])
  }

  func testReserveRejectsPartialFilesAndSystemEviction() throws {
    XCTAssertTrue(ReservePolicy.complete(status: 206, range: "bytes 0-65535/65536", bytes: 65536, expected: 65536))
    XCTAssertFalse(ReservePolicy.complete(status: 206, range: "bytes 0-65535/70000", bytes: 65536, expected: 65536))
    XCTAssertFalse(ReservePolicy.complete(status: 200, range: nil, bytes: 65535, expected: 65536))
    XCTAssertFalse(ReservePolicy.complete(status: 200, range: nil, bytes: ReservePolicy.fileLimit + 1, expected: -1))
    let folder = FileManager.default.temporaryDirectory
    let f = ReserveFile(track: Track(title: "Luz", artist: "Teste"), id: UUID(), ext: "m4a", bytes: 65536)
    let file = f.url(in: folder)
    defer { try? FileManager.default.removeItem(at: file) }
    try Data(count: 65536).write(to: file)
    let restored = try JSONDecoder().decode(ReserveFile.self, from: JSONEncoder().encode(f))
    XCTAssertTrue(restored.valid(in: folder))
    try Data(count: 45000).write(to: file)
    XCTAssertFalse(restored.valid(in: folder))
    try FileManager.default.removeItem(at: file)
    XCTAssertFalse(restored.valid(in: folder))
  }
}

extension LumeMusicTests {
  func testContinuousStation() throws {
    let alicia = Track(title: "If I Ain't Got You", artist: "Alicia Keys")
    let seed = try XCTUnwrap(MusicStyle.chartTrack(alicia, "rnb", .all))
    XCTAssertEqual(MusicStyle.station(seed), "rnb")
    let pagode = Track(title: "Teste", artist: "Ferrugem")
    let viola = Track(title: "Modão", artist: "Tião Carreiro")
    let univ = Track(title: "Teste", artist: "Jorge & Mateus")
    let funk = Track(title: "Baile funk", artist: "MC Livinho")
    XCTAssertNil(MusicStyle.chartTrack(pagode, "rnb", .all))
    XCTAssertNil(MusicStyle.chartTrack(alicia, "pagode", .all))
    XCTAssertNil(MusicStyle.chartTrack(univ, "sertanejo", .modao))
    XCTAssertNil(MusicStyle.chartTrack(viola, "sertanejo", .universitario))
    XCTAssertNil(MusicStyle.chartTrack(funk, "sertanejo", .universitario))
    XCTAssertEqual(MusicStyle.station(univ), "sertanejo_univ")
    XCTAssertEqual(MusicStyle.station(viola), "sertanejo_modao")
    let names = ["Alicia Keys","Usher","SZA","Sade","Frank Ocean","Daniel Caesar"]
    let chart = (0..<87).compactMap { i in
      MusicStyle.chartTrack(Track(title: "Faixa " + String(i), artist: "Nome " + String(i % 20)), "rnb", .all)
    }
    let start = SmartRadio.opening(seed, chart: [seed, pagode, viola] + chart)
    XCTAssertEqual(start.first, seed)
    XCTAssertEqual(Set(start.map(\.artist)).count, 9)
    XCTAssertTrue(start.allSatisfy { $0.radioGenre == "rnb" })
    var queue = start
    for n in 0..<40 {
      var hits = [pagode, viola, univ, funk, queue.last!, Track(title: "Teste", artist: "???")]
      for i in 0..<18 {
        hits.append(Track(videoId: "record\(n)-\(i)", title: "Canção \(n)-\(i)", artist: names[i % names.count]))
      }
      let next = SmartRadio.stationPage("rnb", anchor: seed, hits: hits + hits, queue: queue, index: queue.count-1, recent: [])
      XCTAssertGreaterThanOrEqual(next.count, 8)
      XCTAssertTrue(next.allSatisfy { MusicStyle.genre($0) == "rnb" })
      XCTAssertEqual(Set(next.compactMap(\.videoId)).count, next.count)
      XCTAssertFalse(zip([queue.last!] + next,next).contains { $0.artist == $1.artist })
      queue = Array((queue + next).suffix(100))
    }
    let fallback = SmartRadio.stationPage("rnb", anchor: seed, hits: [pagode], queue: queue, index: queue.count-2, recent: [])
    XCTAssertFalse(fallback.isEmpty)
    XCTAssertFalse(fallback.contains { queue.suffix(2).contains($0) })
  }

  func testUnlimitedSpotifyAndYTMImportParsers() {
    // 1. Pathfinder Spotify pagination parser (suporta >100 / milhares de faixas sem carimbar capa da playlist)
    let page: [String: Any] = [
      "data": [
        "playlistV2": [
          "name": "Mega Playlist 5000",
          "images": ["items": [["sources": [["url": "https://mosaic.scdn.co/640/abc"]]]]],
          "content": [
            "totalCount": 5295,
            "items": [
              [
                "itemV2": [
                  "data": [
                    "__typename": "Track",
                    "uri": "spotify:track:7dS5EaCoMnN7DzlpT6aRn2",
                    "name": "Take Me To Church",
                    "trackDuration": ["totalMilliseconds": 241688],
                    "contentRating": ["label": "EXPLICIT"],
                    "albumOfTrack": ["name": "Hozier (Deluxe)"],
                    "artists": ["items": [["profile": ["name": "Hozier"]]]]
                  ]
                ]
              ],
              [
                "itemV2": [
                  "data": [
                    "__typename": "LocalTrack",
                    "name": ""
                  ]
                ]
              ]
            ]
          ]
        ]
      ]
    ]
    let parsed = ImportService.parseSpotifyPathfinderPlaylistPage(page)
    XCTAssertEqual(parsed.name, "Mega Playlist 5000")
    XCTAssertEqual(parsed.totalCount, 5295)
    XCTAssertEqual(parsed.rawCount, 2)
    XCTAssertEqual(parsed.tracks.count, 1)
    XCTAssertEqual(parsed.tracks[0].id, "sp_7dS5EaCoMnN7DzlpT6aRn2")
    XCTAssertEqual(parsed.tracks[0].title, "Take Me To Church")
    XCTAssertEqual(parsed.tracks[0].artist, "Hozier")
    XCTAssertEqual(parsed.tracks[0].album, "Hozier (Deluxe)")
    XCTAssertEqual(parsed.tracks[0].artworkURL, "")
    XCTAssertTrue(parsed.tracks[0].isExplicit)

    // 2. YouTube Music continuation token extractor (escopado à playlist)
    let ytmJson: [String: Any] = [
      "contents": [
        "twoColumnBrowseResultsRenderer": [
          "secondaryContents": [
            "sectionListRenderer": [
              "contents": [
                [
                  "musicPlaylistShelfRenderer": [
                    "contents": [
                      [
                        "continuationItemRenderer": [
                          "continuationEndpoint": [
                            "continuationCommand": ["token": "CONT_TOKEN_PAGE_2"]
                          ]
                        ]
                      ]
                    ]
                  ]
                ]
              ]
            ]
          ]
        ]
      ]
    ]
    XCTAssertEqual(MusicEngine.extractPlaylistContinuation(from: ytmJson), "CONT_TOKEN_PAGE_2")

    // 3. Multi-link extractor (HTTP + spotify: URI)
    let links = ImportService.extractLinks(in: "https://open.spotify.com/playlist/4rnleEAOdmFAbRcNCgZMpY\nspotify:playlist:37i9dQZF1DXcBWIGoYBM5M")
    XCTAssertEqual(links.count, 2)
    XCTAssertEqual(links[1], "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M")
  }
}

extension LumeMusicTests {
  func testPlayerStageSync() throws {
    for mode in [0,1,3,13,15,16,17,18,19,20] {
      let a = PlayerStage(mode:mode, at:40)
      XCTAssertEqual(try JSONDecoder().decode(PlayerStage.self,from:JSONEncoder().encode(a)),a)
      XCTAssertTrue(a.wins(over:PlayerStage(mode:20, at:39)))
      XCTAssertFalse(PlayerStage(mode:4,at:41).wins(over:a))
      XCTAssertFalse(a.wins(over:a))
    }
  }
}
