import CryptoKit
import Foundation

@main
struct LumeMusicTests {
  static func main() async {
    var passed = 0
    func expect(_ cond: Bool, _ msg: String) {
      if !cond { fputs("FAIL: \(msg)\n", stderr); exit(1) }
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

    // 11. VisualizerStyle preserves old rawValues & has 6 active styles
    expect(VisualizerStyle.ares.rawValue == "Ondas Ares", "VisualizerStyle.ares rawValue preserved")
    expect(VisualizerStyle.aurora.rawValue == "Espectro", "VisualizerStyle.aurora rawValue preserved")
    expect(VisualizerStyle.orb.rawValue == "Orbe", "VisualizerStyle.orb rawValue preserved")
    expect(VisualizerStyle.off.rawValue == "Desligado", "VisualizerStyle.off rawValue preserved")
    expect(VisualizerStyle.activeStyles.count == 6, "6 active visualizers")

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

    print("ALL \(passed) LUME MUSIC UNIT TESTS PASSED!")
  }
}
