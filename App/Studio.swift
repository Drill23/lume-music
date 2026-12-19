import Combine
import SwiftUI
import WebKit

/// Only packaged markup can reach the local player. Playback stays in AVPlayer.
struct StudioView: UIViewRepresentable {
  let close: () -> Void
  let classic: () -> Void
  var carStage: Int? = nil
  var pick: (Track) -> Void = { AppModel.shared.playlistPickerTrack = $0 }
  @Environment(\.colorScheme) private var scheme
  @AppStorage("lume.appearance") private var appearance = "system"
  private var useLight: Bool {
    switch appearance {
    case "light": return true
    case "dark": return false
    default: return scheme == .light
    }
  }
  func makeCoordinator() -> Bridge { Bridge(self) }
  func makeUIView(context: Context) -> WKWebView {
    let config = WKWebViewConfiguration()
    config.websiteDataStore = .nonPersistent()
    let bridge = context.coordinator
    bridge.useLight = useLight
    config.userContentController.add(bridge, name: "lume")
    // A real starting size and no automatic insets: the page reaches every edge and places
    // its own controls with env(safe-area-inset-*), so nothing sits under the island or the home bar.
    // The insets also travel as CSS variables from the first frame: during the full-screen
    // presentation WebKit still reports zero, which made the header jump under the clock.
    config.userContentController.addUserScript(WKUserScript(
      source: StudioWebView.insetScript(StudioWebView.windowInsets()), injectionTime: .atDocumentStart, forMainFrameOnly: true))
    let web = StudioWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: config)
    web.isOpaque = false
    web.backgroundColor = useLight ? .white : .black
    web.scrollView.isScrollEnabled = false
    web.scrollView.bounces = false
    web.scrollView.contentInsetAdjustmentBehavior = .never
    web.navigationDelegate = bridge
    bridge.web = web
    web.showLoading()
    if let url = Bundle.main.url(forResource: "studio", withExtension: "html"),
       let html = try? String(contentsOf: url, encoding: .utf8) {
      web.loadHTMLString(html, baseURL: nil)
    }
    DispatchQueue.main.asyncAfter(deadline: .now()+5) { [weak bridge] in
      if let b = bridge, b.web != nil, !b.presented { b.fallback() }
    }
    return web
  }
  func updateUIView(_ web: WKWebView, context: Context) {
    context.coordinator.owner = self
    context.coordinator.useLight = useLight
    web.backgroundColor = useLight ? .white : .black
  }
  static func dismantleUIView(_ web: WKWebView, coordinator: Bridge) {
    coordinator.timer?.invalidate()
    coordinator.web = nil
    web.configuration.userContentController.removeScriptMessageHandler(forName: "lume")
    web.stopLoading()
  }

  /// Keeps the page's --st/--sr/--sb/--sl in step with the real safe area (rotation included).
  final class StudioWebView: WKWebView {
    private let launchIndicator = UIActivityIndicatorView(style: .large)
    func showLoading() {
      launchIndicator.frame = bounds
      launchIndicator.autoresizingMask = [.flexibleWidth, .flexibleHeight]
      launchIndicator.backgroundColor = backgroundColor
      launchIndicator.color = backgroundColor == .white ? .darkGray : .white
      launchIndicator.startAnimating()
      addSubview(launchIndicator)
    }
    func showPlayer() { launchIndicator.stopAnimating(); launchIndicator.removeFromSuperview() }
    private var sent = UIEdgeInsets(top: -1, left: -1, bottom: -1, right: -1)
    static func windowInsets() -> UIEdgeInsets {
      let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
      let window = scenes.flatMap(\.windows).first { $0.isKeyWindow } ?? scenes.first?.windows.first
      return window?.safeAreaInsets ?? .zero
    }
    static func insetScript(_ i: UIEdgeInsets) -> String {
      "document.documentElement.style.cssText='--st:\(Int(i.top.rounded()))px;--sr:\(Int(i.right.rounded()))px;--sb:\(Int(i.bottom.rounded()))px;--sl:\(Int(i.left.rounded()))px'"
    }
    func refreshInsets() { sent = UIEdgeInsets(top: -1, left: -1, bottom: -1, right: -1); pushInsets() }
    override func safeAreaInsetsDidChange() { super.safeAreaInsetsDidChange(); pushInsets() }
    override func layoutSubviews() { super.layoutSubviews(); pushInsets() }
    private func pushInsets() {
      let own = safeAreaInsets
      let i = own == .zero ? (window?.safeAreaInsets ?? Self.windowInsets()) : own
      guard i != sent, i != .zero || window != nil else { return }
      sent = i
      evaluateJavaScript(Self.insetScript(i) + ";window.dispatchEvent(new Event('resize'))", completionHandler: nil)
    }
  }

  @MainActor final class Bridge: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
    var owner: StudioView
    var useLight = false
    weak var web: WKWebView?
    var timer: Timer?
    private(set) var presented = false
    private var failed = false
    func fallback() {
      guard web != nil, !failed else { return }
      failed = true
      timer?.invalidate()
      owner.classic()
    }
    private var key = "", oldQueue = ""
    private var queueRev = 0
    private var visibleCovers: [String?] = []
    private var queueDirty = true, lyricsDirty = true
    private var subscriptions = Set<AnyCancellable>()
    private let p = AudioPlayer.shared, store = LibraryStore.shared
    private var pending = false
    init(_ owner: StudioView) {
      self.owner = owner
      super.init()
      // Envie a fila e a letra no próximo quadro, sem recalcular as duas a cada 600 ms.
      p.$queue.combineLatest(p.$currentIndex)
        .sink { [weak self] _ in self?.queueDirty = true }
        .store(in: &subscriptions)
      OfflineReserve.shared.$coverRevision.dropFirst().sink { [weak self] _ in
        self?.queueDirty = true
      }.store(in: &subscriptions)
      p.$lyrics.sink { [weak self] _ in self?.lyricsDirty = true }.store(in: &subscriptions)
    }
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { fallback() }
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) { fallback() }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) { fallback() }
    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
      decisionHandler(action.request.url?.absoluteString == "about:blank" ? .allow : .cancel)
    }
    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
      guard !failed, message.frameInfo.isMainFrame, let m = message.body as? [String:String], let a = m["arg"], web != nil else { return }
      let i = Int(a) ?? -2
      if ["love","prefs","play","next","prev"].contains(m["name"] ?? "") { Haptics.selection() }
      switch m["name"] {
      case "ready":
        (web as? StudioWebView)?.refreshInsets()
        timer?.invalidate()
        key = ""
        oldQueue = ""
        refresh()
        let t = Timer(timeInterval: ProcessInfo.processInfo.isLowPowerModeEnabled ? 0.24 : 0.12, repeats: true) { [weak self] _ in
          Task { @MainActor in self?.refresh() }
        }
        timer = t
        RunLoop.main.add(t, forMode: .common)
      case "palco":
        // This isolated WKWebView has no filesystem or network access to the textures.
        // Deliver only the selected, bundled material. Never accept a path from script.
        let files = [15:"prisma.jpg",16:"koi.jpg",18:"medusa.png",19:"betta.jpg",20:"iris.jpg"]
        guard let file = files[i],
              let url = Bundle.main.url(forResource: file, withExtension: nil, subdirectory: "palcos") else { return }
        let mime = file.hasSuffix(".png") ? "image/png" : "image/jpeg"
        Task { [weak self] in
          let payload = await Task.detached(priority: .userInitiated) {
            (try? Data(contentsOf: url, options: .mappedIfSafe))?.base64EncodedString()
          }.value
          guard let payload, let web = self?.web else { return }
          web.evaluateJavaScript("window.lumeTexture(\(i),'data:\(mime);base64,\(payload)')", completionHandler: nil)
        }
      case "close": owner.close()
      case "classic": owner.classic()
      case "prefs": if a.count < 1024 { UserDefaults.standard.set(a, forKey: "studio8") }
      case "prev": p.previousTrack()
      case "next": p.nextTrack()
      case "play": p.togglePlayPause()
      case "love": if let t = p.currentTrack { store.toggleFavorite(t) }
      case "random": p.shuffleEnabled.toggle()
      case "repeat": p.repeatMode = p.repeatMode.next
      case "seek": if let s = Double(a), s.isFinite { p.seek(to: max(0,min(s,p.duration))) }
      case "jump":
        // Um toque só vale para a linha que ainda corresponde à fila exibida.
        guard i > p.currentIndex, i <= p.currentIndex + 40, p.queue.indices.contains(i),
              queueSignature == oldQueue else { queueDirty = true; return }
        p.jumpToQueueIndex(i)
      case "remove", "move", "queueNext", "queueList":
        let args = a.split(separator: ",", omittingEmptySubsequences: false)
        guard args.count == 3, let from = Int(args[0]), let to = Int(args[1]), let rev = Int(args[2]) else { return }
        let valid = rev == queueRev && queueSignature == oldQueue
        oldQueue = ""
        queueDirty = true
        guard valid, from > p.currentIndex, to > p.currentIndex,
              p.queue.indices.contains(from), p.queue.indices.contains(to),
              from <= p.currentIndex + 40, to <= p.currentIndex + 40 else { return }
        if m["name"] == "queueNext" || m["name"] == "queueList" {
          let track = p.queue[from]
          guard track.acceptsSwipe else { return }
          if m["name"] == "queueNext" { p.playNextInQueue(track) } else { owner.pick(track) }
        } else if m["name"] == "remove" {
          p.removeFromQueue(at: IndexSet(integer: from))
        } else if from != to {
          p.moveQueue(from: IndexSet(integer: from), to: to > from ? to + 1 : to)
        }
        Haptics.selection()
      case "eq":
        let g = a.split(separator:",").compactMap { Float($0) }.filter { abs($0) <= 12 }
        if g.count == 5 { p.applyCustomEQ(g) }
      case "fade": if [-1,0,3,6,9].contains(i) { store.crossfadeSeconds = Double(i); p.audioPrefsChanged() }
      case "timer": if let t = SleepTimerOption(rawValue: i) { p.setSleepTimer(t) }
      case "travel": p.studioTravel(i == 1)
      case "share":
        guard let t = p.currentTrack, var vc = web?.window?.rootViewController else { return }
        while let current = vc.presentedViewController { vc = current }
        let share = UIActivityViewController(activityItems: [t.title+" • "+t.artist+" — Lume Music"], applicationActivities: nil)
        share.popoverPresentationController?.sourceView = web
        vc.present(share, animated:true)
      default: return
      }
    }
    private var queueSignature: String {
      let visible = p.queue.dropFirst(max(0,p.currentIndex+1)).prefix(40)
      return String(p.currentIndex) + ":" + visible.map { $0.id }.joined(separator: "|")
    }
    func refresh() {
      guard let web, !pending, UIApplication.shared.applicationState == .active, let t = p.currentTrack else { return }
      let spectrum = AudioSpectrum.shared
      var data: [String:Any] = ["time":p.currentTime.isFinite ? p.currentTime : 0,"duration":p.duration.isFinite ? p.duration : 0,"lang":LumeI18n.currentCode,
        "appearance":useLight ? "light" : "dark",
        "reduced":UIAccessibility.isReduceMotionEnabled,
        "opaque":UIAccessibility.isReduceTransparencyEnabled || UIAccessibility.isDarkerSystemColorsEnabled,
        "lowPower":ProcessInfo.processInfo.isLowPowerModeEnabled || ProcessInfo.processInfo.thermalState.rawValue >= 2,"buffer":p.studioBuffer,
        "queueLoading":p.radioLoading || (p.isLoading && p.autoplayRadio && !store.offlineMode && !t.deviceAudio && !["Podcast","Radio"].contains(t.sourceService)),
        "playing":p.isPlaying,"loading":p.isLoading,"liked":store.isFavorite(t.id),"shuffle":p.shuffleEnabled,
        "repeat":p.repeatMode != .off,"eq":store.effectiveEQGains,"xf":store.crossfadeSeconds,
        "sleep":p.sleepTimerOption.rawValue,"quality":p.currentBitrateLabel]
      if p.isPlaying && spectrum.isLive { data["bands"] = spectrum.bands; data["level"] = spectrum.level }
      if let mode = owner.carStage { data["carStage"] = mode }
      else if let stage = store.stage { data["stage"] = ["mode":Int64(stage.mode),"at":stage.at] }
      let next = t.id+"|"+p.currentArtwork
      if key != next {
        if key.isEmpty { data["prefs"] = UserDefaults.standard.string(forKey:"studio8") ?? "" }
        key = next
        queueDirty = true
        lyricsDirty = true
        data["id"] = t.id
        data["title"] = t.title
        data["artist"] = t.artist
        data["album"] = t.album
        data["art"] = OfflineReserve.shared.cover(for: t)?.web ?? (p.currentArtwork.isEmpty ? t.artworkURL : p.currentArtwork)
        data["source"] = t.sourceService
        data["local"] = store.isDownloaded(t) || t.id.hasPrefix("device_")
        data["live"] = t.sourceService == "Radio"
      }
      if queueDirty {
        queueDirty = false
        let signature = queueSignature
        let q = p.queue.enumerated().dropFirst(max(0,p.currentIndex+1)).prefix(40)
        let covers = q.map { OfflineReserve.shared.cover(for: $0.element)?.thumbnail }
        if signature != oldQueue || covers != visibleCovers {
          visibleCovers = covers
          oldQueue = signature
          queueRev += 1
          data["queueRev"] = queueRev
          data["queue"] = zip(q, covers).map { row, cover -> [Any] in [row.offset,row.element.title,row.element.artist,cover ?? row.element.artworkURL] }
        }
      }
      if lyricsDirty {
        lyricsDirty = false
        let l = p.lyrics
        let delta = store.lyricsOffset(for:t.id)
        data["lines"] = (l?.lines ?? []).map { x -> [Any] in [x.time-delta,x.text,x.translated ?? ""] }
        data["synced"] = l?.synced ?? false
      }
      guard let d = try? JSONSerialization.data(withJSONObject:data), let json = String(data:d,encoding:.utf8) else { return }
      pending = true
      web.evaluateJavaScript("window.lume("+json+")") { [weak self] result,error in
        guard let self, !self.failed, let view = self.web as? StudioWebView else { return }
        self.pending = false
        guard error == nil else { self.fallback(); return }
        if !self.presented, result as? Bool == true {
          self.presented = true
          view.showPlayer()
        }
      }
    }
  }
}
