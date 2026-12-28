import AVFoundation
import Combine
import MediaPlayer
import SwiftUI
import UIKit

/// Relógio isolado de reprodução: evita re-renderizar telas estáticas 7x/s quando o tempo avança.
@MainActor
final class PlaybackClock: ObservableObject {
  static let shared = PlaybackClock()
  @Published var currentTime: Double = 0
  @Published var duration: Double = 0
  private init() {}
}

/// Main playback controller: native AVPlayer (live HTTP .m4a + offline .m4a),
/// Lock Screen / AirPods controls, dynamic album color extraction, Apple Music animated artwork,
/// synced karaoke lyrics + 1-click PT-BR translation, autoplay radio, sleep timer, and visualizer telemetry.
@MainActor
final class AudioPlayer: ObservableObject {
  static let shared = AudioPlayer()

  @Published var currentTrack: Track? {
    didSet { ActiveTrackState.shared.sync(trackId: currentTrack?.id, isPlaying: isPlaying) }
  }
  @Published var queue: [Track] = []
  @Published var currentIndex: Int = 0
  @Published var isPlaying: Bool = false {
    didSet { ActiveTrackState.shared.sync(trackId: currentTrack?.id, isPlaying: isPlaying) }
  }
  @Published var isLoading: Bool = false
  var currentTime: Double {
    get { PlaybackClock.shared.currentTime }
    set { PlaybackClock.shared.currentTime = newValue }
  }
  var duration: Double {
    get { PlaybackClock.shared.duration }
    set { PlaybackClock.shared.duration = newValue }
  }
  /// 5.4.0: ligar/desligar reordena a FILA de verdade (ver `shuffleDidChange`): nada de sortear a fila inteira a cada "próxima".
  @Published var shuffleEnabled: Bool = false {
    didSet {
      if oldValue != shuffleEnabled && !suppressShuffleHook { shuffleDidChange() }
    }
  }
  @Published var repeatMode: RepeatMode = .off
  @Published var autoplayRadio: Bool = true
  @Published var playbackRate: Float = 1.0
  @Published var errorToast: String?

  // Rich visuals & lyrics state
  @Published var accentPrimary: Color = Theme.rose
  @Published var accentSecondary: Color = Theme.lavender
  @Published var currentAnimatedArtURL: String?
  @Published var lyrics: LyricsBundle?
  @Published var isLoadingLyrics: Bool = false
  @Published var isTranslatingLyrics: Bool = false
  @Published var showTranslation: Bool = false
  @Published var currentBitrateLabel: String = "AAC"
  @Published var liveRadioNowPlaying: String? = nil
  @Published var palette: ArtworkPalette = .fallback
  @Published var currentArtwork: String = ""
  /// Guardado em português (chave); para mostrar use `contextDisplay`.
  @Published var contextTitle: String = ""
  var contextDisplay: String {
    if contextTitle.hasPrefix("Rádio · ") { return L("Rádio · {0}", String(contextTitle.dropFirst("Rádio · ".count))) }
    if contextTitle.hasPrefix("Parecidas com ") { return L("Parecidas com {0}", String(contextTitle.dropFirst("Parecidas com ".count))) }
    return L(contextTitle)
  }
  private(set) var varispeed: Float = 1.0

  // Sleep timer
  @Published var sleepTimerOption: SleepTimerOption = .off
  @Published var sleepRemainingSeconds: Int = 0
  @Published var sessionHistory: [Track] = []

  var studioBuffer: Double {
    guard let item = player?.currentItem else { return 0 }
    let t = item.currentTime()
    for entry in item.loadedTimeRanges {
      let range = entry.timeRangeValue
      if CMTimeRangeContainsTime(range, time:t) {
        let end = CMTimeRangeGetEnd(range).seconds
        if end.isFinite { return end }
      }
    }
    return 0
  }
  func studioTravel(_ enabled: Bool) {
    UserDefaults.standard.set(enabled,forKey:"studioTravel")
    if currentTrack?.sourceService != "Radio" && currentTrack?.sourceService != "Podcast" {
      player?.currentItem?.preferredForwardBufferDuration = enabled ? 3600 : min(3600,max(600,duration+30))
    }
  }
  private var player: AVPlayer?
  private var fadingOutPlayer: AVPlayer?
  private var fadeOutTask: Task<Void, Never>?
  private var fadeInTask: Task<Void, Never>?
  /// Lume Seamless Mix (6.5): pré-aquecimento da próxima faixa para sobreposição instantânea sem lacuna.
  private var standbyTrackId: String?
  private var standbyAsset: AVURLAsset?
  private var standbyFallbackURL: URL?
  private var standbyBitrateLabel: String?
  private var standbyLoudnessDb: Double?
  private var standbyPrepTask: Task<Void, Never>?
  private var crossfadeDurationActive: Double = 0
  /// 7.0.7: duração REAL da faixa atual (YouTube) quando o AVPlayer informa uma maior (MP4 fragmentado = dobro).
  private var currentRealDuration: Double?
  private var timeObserver: Any?
  private var endObserver: NSObjectProtocol?
  private var failObserver: NSObjectProtocol?
  private var statusObs: NSKeyValueObservation?
  private var sleepTimer: Timer?
  private var loadTask: Task<Void, Never>?
  private var startupCheck: Task<Void, Never>?
  private var lyricsTask: Task<Void, Never>?
  private var artTask: Task<Void, Never>?
  private var prefetchTask: Task<Void, Never>?
  private var radioMetadataTask: Task<Void, Never>?
  private var radioMetadataProxy: RadioTimedMetadataProxy?
  private var retriedTrackIds: Set<String> = []
  @Published private(set) var nowPlayingArtImage: UIImage?
  private var nowPlayingArtwork: MPMediaItemArtwork?
  /// Capa simples da faixa atual (base da arte composta da tela de bloqueio).
  private var lockCoverImage: UIImage?
  /// A capa mostrada à tela de bloqueio é uma imagem real (não a arte padrão do Lume).
  private var coverIsReal = false
  private var lockArtTask: Task<Void, Never>?
  /// MP4 progressivo (itag 18) guardado como reserva quando tocamos o áudio puro.
  private var pendingFallbackURL: URL?
  /// App em segundo plano / tela bloqueada: não publica o relógio (ninguém está vendo).
  private var inBackground = false
  private var wasPlayingBeforeInterruption = false
  private var lifecycleObservers: [NSObjectProtocol] = []
  /// Busca de rádio em andamento (uma de cada vez; quem precisa da fila espera por ela).
  private var radioInFlight: Task<Void, Never>?
  /// 5.4.0 rodada 2: a música que a pessoa ESCOLHEU para começar (toque numa música de lista mista) ou a última de uma lista.
  /// A rádio é sempre semeada pela faixa atual + esta âncora, para não derivar de estilo.
  private var radioAnchor: Track?
  /// A rádio está buscando músicas parecidas (a Fila mostra "Buscando músicas parecidas…").
  @Published private(set) var radioLoading = false
  private var crossfadeTriggered = false
  private var shouldFadeInNext = false
  /// Geração de reprodução: sobe a cada troca de faixa. Resultados assíncronos (resolução de stream, rádio, retentativa)
  /// de uma geração antiga são descartados — assim A nunca toca por cima de B nem pula a faixa errada.
  private var playGen = 0 {
    didSet {
      // Apenas pedidos da MESMA reprodução podem compartilhar uma busca.
      radioInFlight?.cancel()
      radioInFlight = nil
      if radioLoading { radioLoading = false }
    }
  }

  // 5.4.0 — histórico real, aleatório, sessão e gravação em "recentes"
  /// Pilha (máx. 100) de faixas que REALMENTE começaram a tocar, na ordem. Alimenta o botão "voltar".
  private(set) var playHistory: [Track] = []
  /// Ordem original da fila enquanto o aleatório está ligado.
  private var originalQueue: [Track] = []
  private var suppressShuffleHook = false
  /// A próxima troca veio do "voltar": não empilha a faixa atual no histórico.
  private var cameFromBack = false
  /// A próxima faixa foi escolhida com toque (play explícito): grava em recentes já no começo.
  private var explicitStart = false
  /// A faixa atual chegou a tocar de verdade (só então entra no histórico quando outra começa).
  private var currentTrackDidStart = false
  private var recordedCurrent = false
  /// Segundos REAIS ouvidos da faixa atual (soma dos avanços do relógio de mídia enquanto toca).
  private var realPlayedSeconds: Double = 0
  private var lastTickMedia: Double?
  /// Sessão restaurada (pausada, sem player): ao dar play a faixa começa desta posição.
  private var pendingResumePosition: Double?
  private var earlyEndRetries: [String: Int] = [:]
  private var pausedAt: Date?
  private var lastSessionSaveWall: CFTimeInterval = 0
  private var resumeTask: Task<Void, Never>?

  @Published var karaokeEnabled: Bool = false

  // Áudio 5.2: volume igual entre as músicas + pular silêncio
  /// Sonoridade da faixa atual (loudnessDb do YouTube; nil = sem dado → 0 dB).
  private var currentLoudnessDb: Double?
  /// ID resolvido em `LibraryStore` quando a faixa atual está tocando de arquivo local offline.
  private var playingLocalTrackId: String?
  private var reserveQueue = false
  private var localOnly: Bool {
    LibraryStore.shared.offlineMode || OfflineReserve.shared.disconnected
  }

  private func availableLocally(_ track: Track) -> Bool {
    track.deviceAudio || LibraryStore.shared.isDownloaded(track) || OfflineReserve.shared.url(for: track) != nil
  }

  private func recoverReserve(_ track: Track, item: AVPlayerItem) -> Bool {
    guard let url = (item.asset as? AVURLAsset)?.url, url.isFileURL,
          playingLocalTrackId == nil, !track.deviceAudio else { return false }
    OfflineReserve.shared.discard(url)
    if !localOnly, retriedTrackIds.insert(track.id).inserted {
      startCurrentTrack(resumeAt: livePosition())
    } else { failPlayback() }
    return true
  }
  private var skipSilenceOn = AudioPrefs.skipSilenceEnabled
  private var skipEndFired = false
  private var introSilenceDone = false
  private var introSkipping = false
  private var lastSilenceSeekWall: CFTimeInterval = 0

  private init() {
    configureAudioSession()
    configureRemoteCommands()
    AudioSpectrum.shared.setEQGains(LibraryStore.shared.effectiveEQGains)
    refreshAudioDSP(immediate: true)
    let nc = NotificationCenter.default
    lifecycleObservers.append(nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
      MainActor.assumeIsolated {
        self?.inBackground = true
        self?.saveLastSession()
      }
    })
    lifecycleObservers.append(nc.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
      MainActor.assumeIsolated {
        guard let self else { return }
        self.inBackground = false
        // Sincroniza o relógio de uma vez ao voltar (no fundo ele não é publicado).
        if let p = self.player {
          let sec = p.currentTime().seconds
          if sec.isFinite && sec >= 0 { self.currentTime = sec }
          if let d = self.effectiveDuration(p.currentItem) { self.duration = d }
        }
      }
    })
    lifecycleObservers.append(nc.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
      guard let info = note.userInfo,
            let typeRaw = info[AVAudioSessionInterruptionTypeKey] as? UInt,
            let type = AVAudioSession.InterruptionType(rawValue: typeRaw) else { return }
      let optRaw = info[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
      let options = AVAudioSession.InterruptionOptions(rawValue: optRaw)
      MainActor.assumeIsolated { self?.handleAudioInterruption(type: type, options: options) }
    })
    lifecycleObservers.append(nc.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] note in
      guard let info = note.userInfo,
            let reasonRaw = info[AVAudioSessionRouteChangeReasonKey] as? UInt,
            let reason = AVAudioSession.RouteChangeReason(rawValue: reasonRaw),
            reason == .oldDeviceUnavailable else { return }
      MainActor.assumeIsolated { self?.handleRouteOldDeviceUnavailable() }
    })
    restoreLastSession()
  }

  private func handleAudioInterruption(type: AVAudioSession.InterruptionType, options: AVAudioSession.InterruptionOptions) {
    switch type {
    case .began:
      wasPlayingBeforeInterruption = isPlaying || (player?.timeControlStatus == .playing)
      cancelFadeOut()
      player?.pause()
      isPlaying = false
      markPaused()
      updateNowPlaying()
    case .ended:
      let resume = wasPlayingBeforeInterruption && options.contains(.shouldResume)
      wasPlayingBeforeInterruption = false
      if resume, let p = player {
        configureAudioSession()
        p.playImmediately(atRate: playbackRate)
        isPlaying = true
        updateNowPlaying()
      }
    @unknown default:
      break
    }
  }

  func leaveLibraryProfile() {
    playGen &+= 1
    loadTask?.cancel(); startupCheck?.cancel(); resumeTask?.cancel()
    lyricsTask?.cancel(); artTask?.cancel(); lockArtTask?.cancel(); prefetchTask?.cancel()
    cancelFadeOut();clearStandby();cleanupPlayerObservers()
    wasPlayingBeforeInterruption=false
    player=nil;isPlaying=false;isLoading=false;currentTrack=nil
    currentIndex=0;queue=[];originalQueue=[];sessionHistory=[];radioAnchor=nil
    LastSessionStore.shared.clear()
    updateNowPlaying()
  }

  private func handleRouteOldDeviceUnavailable() {
    wasPlayingBeforeInterruption = false
    cancelFadeOut()
    player?.pause()
    isPlaying = false
    markPaused()
    updateNowPlaying()
  }

  private func cancelFadeOut() {
    if fadeInTask != nil || fadingOutPlayer != nil {
      player?.volume = LibraryStore.shared.soundProfile == .night ? 0.72 : 1
    }
    fadeOutTask?.cancel()
    fadeOutTask = nil
    fadeInTask?.cancel()
    fadeInTask = nil
    fadingOutPlayer?.pause()
    fadingOutPlayer = nil
    crossfadeDurationActive = 0
  }

  private func clearStandby() {
    standbyPrepTask?.cancel()
    standbyPrepTask = nil
    standbyTrackId = nil
    standbyAsset = nil
    standbyFallbackURL = nil
    standbyBitrateLabel = nil
    standbyLoudnessDb = nil
  }

  /// Próxima faixa elegível para pré-aquecimento do Lume Seamless Mix.
  private func nextTrackCandidate() -> Track? {
    if currentIndex + 1 < queue.count { return queue[currentIndex + 1] }
    if repeatMode == .all, !queue.isEmpty { return queue[0] }
    return nil
  }

  /// Pré-resolve e pré-carrega o `AVURLAsset` da próxima faixa ~10 s antes da janela de crossfade.
  private func prepareStandbyNextIfNeeded() {
    guard let next = nextTrackCandidate(),
          next.sourceService != "Radio",
          next.sourceService != "Podcast",
          standbyTrackId != next.id,
          standbyPrepTask == nil else { return }
    let targetId = next.id
    let store = LibraryStore.shared
    standbyPrepTask = Task { [weak self] in
      defer { self?.standbyPrepTask = nil }
      if next.deviceAudio {
        guard let asset = DeviceAudio.asset(for: next), (try? await asset.load(.isPlayable)) == true,
              !Task.isCancelled, let self, self.nextTrackCandidate()?.id == targetId else { return }
        self.standbyTrackId = targetId
        self.standbyAsset = asset
        self.standbyBitrateLabel = L("Arquivo do aparelho")
        return
      }
      if let resolvedId = store.resolvedDownloadedId(for: next) {
        let localURL = store.localAudioURL(for: resolvedId)
        let size = (try? FileManager.default.attributesOfItem(atPath: localURL.path)[.size] as? Int64) ?? 0
        if FileManager.default.fileExists(atPath: localURL.path), size > 4096 {
          let asset = AVURLAsset(url: localURL)
          guard (try? await asset.load(.isPlayable)) == true else { return }
          guard !Task.isCancelled, let self, self.nextTrackCandidate()?.id == targetId else { return }
          self.standbyTrackId = targetId
          self.standbyAsset = asset
          self.standbyFallbackURL = nil
          self.standbyBitrateLabel = L("Offline · AAC")
          self.standbyLoudnessDb = LoudnessStore.shared.db(for: next.videoId, targetId)
          return
        }
      }
      if let local = OfflineReserve.shared.url(for: next) {
        let asset = AVURLAsset(url: local)
        guard (try? await asset.load(.isPlayable)) == true, !Task.isCancelled,
              let self, self.nextTrackCandidate()?.id == targetId else { return }
        self.standbyTrackId = targetId
        self.standbyAsset = asset
        self.standbyFallbackURL = nil
        self.standbyBitrateLabel = L("Reserva offline")
        self.standbyLoudnessDb = LoudnessStore.shared.db(for: next.videoId, targetId)
        return
      }
      guard !store.offlineMode, !OfflineReserve.shared.disconnected else { return }
      guard let vid = await MusicEngine.shared.resolveVideoId(for: next), !Task.isCancelled else { return }
      await MainActor.run { LibraryStore.shared.updateVideoId(vid, for: targetId) }
      guard let resolved = await MusicEngine.shared.resolveStream(videoId: vid), !Task.isCancelled else { return }
      let asset = resolved.headers.isEmpty
        ? AVURLAsset(url: resolved.url)
        : AVURLAsset(url: resolved.url, options: ["AVURLAssetHTTPHeaderFieldsKey": resolved.headers])
      guard (try? await asset.load(.isPlayable)) == true else { return }
      guard !Task.isCancelled, let self, self.nextTrackCandidate()?.id == targetId else { return }
      self.standbyTrackId = targetId
      self.standbyAsset = asset
      self.standbyFallbackURL = resolved.audioOnly ? resolved.fallbackURL : nil
      self.standbyBitrateLabel = resolved.audioOnly ? L("AAC · {0} kbps", max(96, resolved.bitrate / 1000)) : L("AAC · Estéreo")
      self.standbyLoudnessDb = resolved.loudnessDb ?? LoudnessStore.shared.db(for: vid, targetId)
    }
  }

  /// Lume Seamless Mix: mistura real em dois decks com curva de potência constante (sin/cos) a 30 Hz.
  /// Garante sobreposição verdadeira sem queda de volume no meio e sem silêncio entre as faixas.
  private func startEqualPowerCrossfade(incoming: AVPlayer, outgoing: AVPlayer?, duration mixDur: Double, baseVol: Float) {
    fadeOutTask?.cancel()
    fadeInTask?.cancel()
    let clampedDur = max(1.2, min(12.0, mixDur))
    let startOutVol = outgoing?.volume ?? baseVol

    fadeInTask = Task { @MainActor [weak self, weak incoming, weak outgoing] in
      // Aguarda até o deck B começar a entregar áudio (máx 1,6 s) enquanto o deck A continua tocando normalmente!
      let waitStart = CACurrentMediaTime()
      while !Task.isCancelled, let incoming, self?.player === incoming {
        if incoming.timeControlStatus == .playing && incoming.currentTime().seconds > 0 { break }
        if CACurrentMediaTime() - waitStart > 1.6 { break }
        try? await Task.sleep(for: .milliseconds(30))
      }
      guard !Task.isCancelled, let self, let incoming, self.player === incoming else {
        outgoing?.pause()
        return
      }

      guard incoming.timeControlStatus == .playing else {
        incoming.volume = baseVol
        self.cancelFadeOut()
        return
      }
      let remaining = (outgoing?.currentItem?.duration.seconds ?? 0) - (outgoing?.currentTime().seconds ?? 0)
      let duration = remaining.isFinite && outgoing != nil ? max(0.15, min(remaining, clampedDur)) : clampedDur
      let steps = max(5, Int((duration * 30.0).rounded()))
      let stepMs = max(16, Int(((duration * 1000.0) / Double(steps)).rounded()))
      for step in 1...steps {
        try? await Task.sleep(for: .milliseconds(stepMs))
        guard !Task.isCancelled, self.player === incoming else { return }
        let p = Double(step) / Double(steps)
        let angle = p * (.pi / 2.0)
        // Curva equal-power (cos² + sin² = 1): sensação sonora constante durante toda a mistura!
        incoming.volume = baseVol * Float(sin(angle))
        if let outgoing {
          outgoing.volume = max(0, startOutVol * Float(cos(angle)))
        }
      }
      guard !Task.isCancelled else { return }
      incoming.volume = baseVol
      outgoing?.pause()
      if let outgoing, self.fadingOutPlayer === outgoing {
        self.fadingOutPlayer = nil
      }
      self.fadeInTask = nil
      self.fadeOutTask = nil
      self.crossfadeDurationActive = 0
    }
  }

  /// Redesenha a arte da tela de bloqueio (ex.: o estilo mudou nos Ajustes).
  func refreshLockScreenArtwork() {
    guard let track = currentTrack else { return }
    scheduleLockArtwork(for: track)
  }

  // MARK: - Áudio 5.2 (volume igual, limitador, pular silêncio)

  /// Chamado pelos Ajustes quando "Volume igual" ou "Pular silêncio" mudam: rampa de ~300 ms, sem estalo.
  func audioPrefsChanged() {
    refreshAudioDSP(immediate: false)
  }

  /// Calcula o ganho (volume igual) e liga/desliga a medição de silêncio. `immediate` = faixa nova (sem rampa).
  private func refreshAudioDSP(immediate: Bool) {
    let db = AudioPrefs.normalizeEnabled ? LoudnessMath.gainDb(forLoudnessDb: currentLoudnessDb) : 0
    AudioSpectrum.shared.setOutputGain(db: db, immediate: immediate)
    AudioSpectrum.shared.setEQGains(LibraryStore.shared.effectiveEQGains)
    skipSilenceOn = AudioPrefs.skipSilenceEnabled
    let smartXf = LibraryStore.shared.crossfadeSeconds < 0
    AudioSpectrum.shared.setSilenceMeasuring(skipSilenceOn || smartXf)
  }

  func toggleKaraoke() {
    karaokeEnabled.toggle()
    AudioSpectrum.shared.setKaraoke(karaokeEnabled)
    Haptics.selection()
  }

  /// Ganchos de depuração para o simulador: `-LMDebugPlay <videoId>` toca direto e
  /// `-LMDebugOpenPlayer` abre o player. Sem argumentos, não faz nada.
  func runDebugHooksIfNeeded() {
    let args = ProcessInfo.processInfo.arguments
    if args.contains("-LMDebugCarMode") {
      let demo = Track(
        id: "demo_car_mode",
        title: "Blinding Lights",
        artist: "The Weeknd",
        album: "After Hours",
        duration: 200,
        artworkURL: "",
        sourceService: "Lume"
      )
      queue = [demo]
      currentIndex = 0
      currentTrack = demo
      duration = 200
      PlaybackClock.shared.currentTime = 78
      isPlaying = true
      nowPlayingArtImage = DefaultCoverArt.image(title: demo.title, artist: demo.artist)
      palette = ArtworkPalette(
        quadrants: [Color(hex: 0xFF4F8B), Color(hex: 0x7C4DFF), Color(hex: 0x1E1538), Color(hex: 0x0B0B14)],
        vibrant: Color(hex: 0xFF4F8B),
        vibrant2: Color(hex: 0x7C4DFF)
      )
      lyrics = LyricsBundle(
        trackKey: "demo_car_mode",
        synced: true,
        lines: [
          LyricLine(id: 0, time: 70, text: "I said, ooh, I'm blinded by the lights", translated: nil),
          LyricLine(id: 1, time: 85, text: "No, I can't sleep until I feel your touch", translated: nil)
        ],
        source: "Demo",
        translatedToPT: false
      )
      Task {
        if let realCover = await ArtworkResolver.shared.albumCover(title: demo.title, artist: demo.artist, album: demo.album) {
          var updated = demo
          updated.artworkURL = realCover
          self.currentTrack = updated
          self.currentArtwork = realCover
          self.beginArtworkPipeline(for: updated)
        }
      }
      AppModel.shared.showCarMode = true
      return
    }
    guard let i = args.firstIndex(of: "-LMDebugPlay"), i + 1 < args.count else { return }
    let vid = args[i + 1]
    let t = Track(id: vid, videoId: vid, title: "Teste de stream", artist: "Lume", artworkURL: "https://i.ytimg.com/vi/\(vid)/hqdefault.jpg", sourceService: "Debug")
    play(t)
    if args.contains("-LMDebugOpenPlayer") { AppModel.shared.openPlayer() }
  }

  private func configureAudioSession() {
    do {
      let s = AVAudioSession.sharedInstance()
      try s.setCategory(.playback, mode: .default, options: [])
      try s.setActive(true)
    } catch {}
  }

  // MARK: - Playback Commands

  func displayArtwork(for t: Track) -> String {
    ArtworkStore.shared.url(for: t)
  }

  func play(_ track: Track, in list: [Track]? = nil, context: String? = nil, reserve: Bool = false) {
    if MusicStyle.hidden(track) { errorToast = L("Artista bloqueado"); return }
    cancelFadeOut()
    shouldFadeInNext = false
    reserveQueue = reserve
    if let context { contextTitle = context } else if list == nil || list?.count == 1 { contextTitle = "" }
    let store = LibraryStore.shared
    store.register(track)
    if let list, !list.isEmpty {
      for t in list { store.register(t) }
      // Sem repetidas na fila (por id e por título|artista); a faixa escolhida sempre fica.
      let chart = !reserve && !localOnly && track.radioGenre != nil
      let clean = Self.dedupe(list, keeping: track).filter {
        !MusicStyle.hidden($0) && (!chart || $0.radioGenre == track.radioGenre)
      }
      originalQueue = clean
      if shuffleEnabled && clean.count > 1 {
        // Aleatório ligado: a faixa escolhida primeiro, o resto embaralhado (a ordem original fica guardada).
        queue = [track] + clean.filter { $0.id != track.id }.shuffled()
        currentIndex = 0
      } else {
        queue = clean
        currentIndex = clean.firstIndex(where: { $0.id == track.id }) ?? 0
      }
    } else if let idx = queue.firstIndex(where: { $0.id == track.id }) {
      currentIndex = idx
    } else {
      queue = [track]
      originalQueue = [track]
      currentIndex = 0
    }
    // Genre charts stay pinned to the selection. Ordinary playlists still finish in order.
    radioAnchor = track.radioGenre == nil ? nil : track
    explicitStart = true
    startCurrentTrack()
  }

  /// Toque numa música de uma lista MISTURADA (paradas, busca, histórico, curtidas…): a fila é só ela e a rádio parecida
  /// com ELA é pedida na hora (em paralelo ao início do áudio), assim "próxima" já tem o que tocar.
  /// Sem internet (modo offline) não há rádio: cai no comportamento de lista com `fallbackList`.
  func playSingle(_ track: Track, fallbackList: [Track]? = nil, context: String? = nil) {
    if MusicStyle.hidden(track) { errorToast = L("Artista bloqueado"); return }
    reserveQueue = false
    if track.deviceAudio || localOnly {
      let localList = OfflineReserve.shared.enabled && localOnly ? fallbackList?.filter(availableLocally) : fallbackList
      play(track, in: localList, context: context)
      return
    }
    cancelFadeOut()
    shouldFadeInNext = false
    var seed = track
    seed.radioGenre = nil
    contextTitle = context ?? "Parecidas com \(seed.title)"
    LibraryStore.shared.register(seed)
    queue = [seed]
    originalQueue = [seed]
    currentIndex = 0
    radioAnchor = seed
    explicitStart = true
    startCurrentTrack(resumeAt: LibraryStore.shared.consumeLinkPosition(seed))
  }

  /// Toque numa linha/cartão de uma lista. `continuesList`: só telas COERENTES (álbum, artista, playlist, gênero, mix) seguem a
  /// ordem da lista; nas demais (paradas, busca, histórico, curtidas…) a fila é só a música tocada + rádio parecida com ela.
  func playFromList(_ track: Track, queue list: [Track]?, continuesList: Bool, context: String? = nil) {
    guard let list else { play(track); return }
    if track.radioGenre != nil, autoplayRadio, repeatMode == .off, !localOnly, !track.deviceAudio {
      play(track, in: SmartRadio.opening(track, chart: list), context: context)
    } else if continuesList {
      play(track, in: list, context: context)
    } else {
      playSingle(track, fallbackList: list, context: context)
    }
  }

  func playNextInQueue(_ track: Track, remote: Bool = false) {
    guard track.acceptsSwipe else { return }
    if remote && currentTrack?.acceptsSwipe == false { return }
    if MusicStyle.hidden(track) { errorToast = L("Artista bloqueado"); return }
    LibraryStore.shared.register(track)
    if currentTrack?.id == track.id { return }
    if !remote {
      LumeLinkSender.shared.record(track)
      AppModel.shared.showToast(L("Toca a seguir: {0}",track.title))
    }
    if queue.isEmpty {
      if remote {
        queue=[track]; originalQueue=queue; currentIndex=0; currentTrack=track
        saveLastSession()
        return
      }
      play(track)
      return
    }
    let currentId = currentTrack?.id
    clearStandby()
    queue = queue.enumerated().compactMap { idx, item in
      (item.id == track.id && idx != currentIndex) ? nil : item
    }
    if let currentId, let updatedIdx = queue.firstIndex(where: { $0.id == currentId }) {
      currentIndex = updatedIdx
    } else {
      currentIndex = min(currentIndex, max(0, queue.count - 1))
    }
    let safeIdx = min(queue.count, currentIndex + 1)
    queue.insert(track, at: safeIdx)
    if !originalQueue.contains(where: { $0.id == track.id }) { originalQueue.append(track) }
    scheduleNextTrackPrefetch()
    saveLastSession()
    if !remote { Haptics.light() }
  }

  func addToQueue(_ track: Track) {
    if MusicStyle.hidden(track) { errorToast = L("Artista bloqueado"); return }
    LibraryStore.shared.register(track)
    if queue.isEmpty {
      play(track)
      return
    }
    if !Self.queueContains(queue, track) {
      queue.append(track)
      if !originalQueue.contains(where: { $0.id == track.id }) { originalQueue.append(track) }
    }
    Haptics.light()
  }

  func refreshArtistBlock() {
    clearStandby()
    let index = queue.prefix(max(0,currentIndex)).filter { !MusicStyle.hidden($0) }.count
    queue.removeAll(where: MusicStyle.hidden)
    originalQueue.removeAll(where: MusicStyle.hidden)
    currentIndex = max(0,min(index,queue.count - 1))
    if let track = currentTrack, MusicStyle.hidden(track) {
      let resume = isPlaying || isLoading
      playGen &+= 1
      loadTask?.cancel()
      startupCheck?.cancel()
      resumeTask?.cancel()
      cancelFadeOut()
      player?.pause()
      cleanupPlayerObservers()
      player = nil
      isPlaying = false
      isLoading = false
      currentTrack = nil
      if resume && index < queue.count { startCurrentTrack() } else { updateNowPlaying() }
    }
  }

  func togglePlayPause() {
    if isLoading {
      playGen &+= 1
      loadTask?.cancel()
      resumeTask?.cancel()
      startupCheck?.cancel()
      cancelFadeOut()
      shouldFadeInNext = false
      pendingResumePosition = livePosition()
      cleanupPlayerObservers()
      player = nil
      isLoading = false
      isPlaying = false
      markPaused()
      updateNowPlaying()
      return
    }
    guard let player else {
      cancelFadeOut()
      shouldFadeInNext = false
      if currentTrack != nil, !queue.isEmpty, currentIndex < queue.count {
        // Sessão restaurada (pausada): continua da posição salva, sem mexer na fila.
        let pos = pendingResumePosition ?? 0
        startCurrentTrack(resumeAt: pos)
      } else if let tr = currentTrack {
        play(tr, in: queue)
      }
      return
    }
    Haptics.light()
    cancelFadeOut()
    shouldFadeInNext = false
    if isPlaying {
      player.pause()
      isPlaying = false
      markPaused()
    } else {
      configureAudioSession()
      // Pausado há mais de 5 minutos (ou o item falhou): o endereço do stream pode ter expirado — resolve de novo
      // e continua da MESMA posição (nunca começa outra música).
      let long = pausedAt.map { Date().timeIntervalSince($0) > 300 } ?? false
      let failed = player.currentItem?.status == .failed
      if let tr = currentTrack {
        if (failed || long) && availableLocally(tr) {
          startCurrentTrack(resumeAt: livePosition())
          return
        }
        if (long || failed), !LibraryStore.shared.isDownloaded(tr) {
          refreshStreamAndResume()
          return
        }
      }
      pausedAt = nil
      player.playImmediately(atRate: playbackRate)
      isPlaying = true
    }
    updateNowPlaying()
  }

  func seek(to seconds: Double) {
    cancelFadeOut()
    crossfadeTriggered = false
    guard let player else {
      // Sessão restaurada: só guarda a posição inicial.
      if pendingResumePosition != nil {
        let clamped = max(0, min(duration > 0 ? duration : seconds, seconds))
        pendingResumePosition = clamped
        currentTime = clamped
        saveLastSession()
      }
      return
    }
    let clamped = max(0, min(duration > 0 ? duration : seconds, seconds))
    currentTime = clamped
    lastTickMedia = nil      // o salto não conta como tempo ouvido
    let cm = CMTime(seconds: clamped, preferredTimescale: 600)
    player.seek(to: cm, toleranceBefore: .zero, toleranceAfter: .zero)
    updateNowPlaying()
  }

  func nextTrack(fromCrossfade: Bool = false) {
    if !fromCrossfade {
      cancelFadeOut()
      shouldFadeInNext = false
    }
    guard !queue.isEmpty else {
      cancelFadeOut()
      shouldFadeInNext = false
      return
    }
    if !fromCrossfade { Haptics.light() }
    // 5.4.0: com o aleatório ligado a fila JÁ está embaralhada; "próxima" é sempre o índice seguinte.
    if currentIndex + 1 < queue.count {
      currentIndex += 1
      startCurrentTrack()
    } else if repeatMode == .all {
      if shuffleEnabled && queue.count > 1, currentIndex < queue.count {
        // Repetir tudo + aleatório: re-embaralha tudo menos a atual (que fica em 0) e segue para a 2ª.
        let cur = queue[currentIndex]
        queue = [cur] + queue.enumerated().filter { $0.offset != currentIndex }.map(\.element).shuffled()
        currentIndex = 1
      } else {
        currentIndex = 0
      }
      startCurrentTrack()
    } else if autoplayRadio, !localOnly, !reserveQueue, let cur = currentTrack, !cur.deviceAudio, cur.sourceService != "Podcast", cur.sourceService != "Radio" {
      let gen = playGen
      Task {
        await appendRadio(for: cur, expectedGen: gen)
        // Se o usuário já tocou outra coisa enquanto o rádio carregava, não sequestra a reprodução.
        guard gen == self.playGen else { return }
        if self.currentIndex + 1 < self.queue.count {
          self.currentIndex += 1
          self.startCurrentTrack()
        } else {
          self.shouldFadeInNext = false
          self.cancelFadeOut()
        }
      }
    } else {
      cancelFadeOut()
      shouldFadeInNext = false
      player?.pause()
      isPlaying = false
      markPaused()
      updateNowPlaying()
    }
  }

  func previousTrack() {
    cancelFadeOut()
    shouldFadeInNext = false
    Haptics.light()
    if currentTime > 3.5 {
      seek(to: 0)
      return
    }
    // 5.4.0: volta para a música que REALMENTE tocou antes (histórico), não para o índice anterior da fila.
    let curId = currentTrack?.id
    var prev: Track?
    while let last = playHistory.popLast() {
      if last.id != curId { prev = last; break }
    }
    if let prev {
      if let idx = queue[..<min(currentIndex, queue.count)].lastIndex(where: { $0.id == prev.id })
          ?? queue.firstIndex(where: { $0.id == prev.id }) {
        currentIndex = idx
      } else {
        // Não está mais na fila: entra na posição da atual (a atual vai para a frente).
        let at = min(max(0, currentIndex), queue.count)
        queue.insert(prev, at: at)
        currentIndex = at
        if !originalQueue.contains(where: { $0.id == prev.id }) { originalQueue.append(prev) }
      }
      cameFromBack = true
      startCurrentTrack()
      return
    }
    // Pilha vazia: comportamento antigo (índice-1, repetir tudo, ou volta ao começo).
    guard !queue.isEmpty else { return }
    if currentIndex > 0 {
      currentIndex -= 1
      cameFromBack = true
      startCurrentTrack()
    } else if repeatMode == .all {
      currentIndex = queue.count - 1
      cameFromBack = true
      startCurrentTrack()
    } else {
      seek(to: 0)
    }
  }

  /// Endless radio seeded by a track (YouTube Music "radio" mix).
  func startRadio(from track: Track) {
    if MusicStyle.hidden(track) { errorToast = L("Artista bloqueado"); return }
    autoplayRadio = true
    playSingle(track, context: "Rádio · \(LibraryStore.mainArtist(track.artist))")
    AppModel.shared.showToast(L("Rádio de {0} ligada", track.title))
  }

  func moveQueue(from source: IndexSet, to destination: Int) {
    guard !queue.isEmpty else { return }
    let currentId = currentTrack?.id
    queue.move(fromOffsets: source, toOffset: destination)
    // When only upcoming songs move, repeated track IDs must not rewind the current index.
    if destination > currentIndex && source.allSatisfy({ $0 > currentIndex }) { return }
    if let currentId, let idx = queue.firstIndex(where: { $0.id == currentId }) { currentIndex = idx }
  }

  func removeFromQueue(at offsets: IndexSet) {
    let currentId = currentTrack?.id
    let safe = IndexSet(offsets.filter { $0 != currentIndex && $0 < queue.count })
    let removedIds = Set(safe.map { queue[$0].id })
    queue.remove(atOffsets: safe)
    if !removedIds.isEmpty { originalQueue.removeAll { removedIds.contains($0.id) } }
    if safe.allSatisfy({ $0 > currentIndex }) { return }
    if let currentId, let idx = queue.firstIndex(where: { $0.id == currentId }) { currentIndex = idx }
  }

  /// Turntable pitch fader: real varispeed (tempo + pitch change together, like vinyl).
  func setVarispeed(_ rate: Float) {
    varispeed = rate
    player?.currentItem?.audioTimePitchAlgorithm = abs(rate - 1) < 0.001 ? .timeDomain : .varispeed
    playbackRate = rate
    if isPlaying { player?.rate = rate }
    updateNowPlaying()
  }

  func reloadLyrics() {
    guard let track = currentTrack else { return }
    lyricsTask?.cancel()
    lyricsTask = Task {
      self.isLoadingLyrics = true
      await LyricsService.shared.forgetMiss(for: track)
      let fetched = await LyricsService.shared.fetchLyrics(for: track)
      guard !Task.isCancelled, self.currentTrack?.id == track.id else { return }
      self.lyrics = fetched
      self.isLoadingLyrics = false
    }
  }

  func jumpToQueueIndex(_ idx: Int) {
    guard idx >= 0 && idx < queue.count else { return }
    cancelFadeOut()
    shouldFadeInNext = false
    currentIndex = idx
    explicitStart = true
    startCurrentTrack()
  }

  func setRate(_ rate: Float) {
    varispeed = 1.0
    player?.currentItem?.audioTimePitchAlgorithm = .timeDomain
    playbackRate = rate
    if isPlaying { player?.rate = rate }
    updateNowPlaying()
  }

  func applySoundProfile(_ profile: SoundProfile, fromAutoRoute: Bool = false) {
    LibraryStore.shared.soundProfile = profile
    AudioSpectrum.shared.setEQGains(LibraryStore.shared.effectiveEQGains)
    if let player {
      player.volume = profile == .night ? 0.72 : 1.0
    }
    if !fromAutoRoute {
      AudioRouteManager.shared.recordProfile(profile)
      Haptics.selection()
    }
  }

  func applyCustomEQ(_ gains: [Float]) {
    LibraryStore.shared.customEQGains = gains
    LibraryStore.shared.soundProfile = .custom
    AudioSpectrum.shared.setEQGains(gains)
    if let player, fadeInTask == nil, sleepRemainingSeconds == 0 {
      player.volume = 1.0
    }
  }

  // MARK: - Sleep Timer

  func setSleepTimer(_ option: SleepTimerOption) {
    sleepTimer?.invalidate()
    sleepTimer = nil
    sleepTimerOption = option
    switch option {
    case .off:
      sleepRemainingSeconds = 0
    case .endOfTrack:
      sleepRemainingSeconds = max(1, Int(max(0, duration - currentTime)))
    default:
      sleepRemainingSeconds = option.rawValue * 60
      sleepTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
        Task { @MainActor [weak self] in
          guard let self else { return }
          if self.sleepRemainingSeconds <= 1 {
            self.sleepTimer?.invalidate()
            self.sleepTimer = nil
            self.sleepTimerOption = .off
            self.sleepRemainingSeconds = 0
            self.cancelFadeOut()
            self.shouldFadeInNext = false
            self.player?.pause()
            self.isPlaying = false
            self.markPaused()
            self.player?.volume = LibraryStore.shared.soundProfile == .night ? 0.72 : 1.0
            self.updateNowPlaying()
          } else {
            self.sleepRemainingSeconds -= 1
            if self.sleepRemainingSeconds <= 5 {
              let baseVol: Float = LibraryStore.shared.soundProfile == .night ? 0.72 : 1.0
              self.player?.volume = baseVol * (Float(self.sleepRemainingSeconds) / 5.0)
            }
          }
        }
      }
    }
    Haptics.selection()
  }

  // MARK: - Core Track Startup Pipeline

  private func startCurrentTrack(resumeAt: Double = 0) {
    guard currentIndex >= 0 && currentIndex < queue.count else { return }
    let track = queue[currentIndex]
    if MusicStyle.hidden(track) { refreshArtistBlock(); return }
    // Histórico do "voltar": a faixa que estava tocando entra na pilha (a menos que esta troca seja o próprio "voltar").
    let fromBack = cameFromBack
    cameFromBack = false
    let explicit = explicitStart
    explicitStart = false
    if let prev = currentTrack, prev.id != track.id, currentTrackDidStart, !fromBack { pushPlayHistory(prev) }
    currentTrackDidStart = false
    pendingResumePosition = nil
    pausedAt = nil
    resumeTask?.cancel()
    realPlayedSeconds = 0
    lastTickMedia = nil
    earlyEndRetries[track.id] = nil
    currentTrack = track
    liveRadioNowPlaying = nil
    radioMetadataTask?.cancel()
    radioMetadataTask = nil
    isLoading = true
    isPlaying = false
    currentTime = resumeAt
    duration = track.duration
    errorToast = nil
    lyrics = nil
    showTranslation = LibraryStore.shared.autoTranslateLyrics
    currentAnimatedArtURL = track.animatedArtworkURL
    crossfadeTriggered = false
    skipEndFired = false
    introSilenceDone = false
    introSkipping = false
    currentLoudnessDb = nil
    // Só vira "ouvida" depois de ouvir de verdade (30 s ou metade da faixa) — ou quando a pessoa escolheu a faixa com toque.
    recordedCurrent = explicit
    if explicit { LibraryStore.shared.recordPlay(track) }
    sessionHistory.removeAll { $0.id == track.id }
    sessionHistory.insert(track, at: 0)
    if sessionHistory.count > 40 { sessionHistory = Array(sessionHistory.prefix(40)) }

    playGen &+= 1
    let gen = playGen
    loadTask?.cancel()
    lyricsTask?.cancel()
    artTask?.cancel()
    prefetchTask?.cancel()
    retriedTrackIds.remove(track.id)
    // Lume Seamless Mix (6.5): no crossfade real, o deck antigo CONTINUA tocando em `fadingOutPlayer`
    // enquanto o novo deck entra; a curva equal-power (sin/cos) faz a mistura sobreposta de verdade.
    if shouldFadeInNext, let old = player {
      fadeOutTask?.cancel()
      fadeInTask?.cancel()
      fadingOutPlayer?.pause()
      detachItemObservers()
      if let obs = timeObserver {
        old.removeTimeObserver(obs)
        timeObserver = nil
      }
      self.player = nil
      fadingOutPlayer = old
      let safetySec = max(4.0, crossfadeDurationActive + 3.0)
      fadeOutTask = Task { @MainActor [weak self, weak old] in
        try? await Task.sleep(for: .seconds(safetySec))
        guard !Task.isCancelled, let self, let old, self.fadingOutPlayer === old else { return }
        old.pause()
        self.fadingOutPlayer = nil
        self.fadeOutTask = nil
      }
    } else {
      cancelFadeOut()
      cleanupPlayerObservers()
      player = nil
    }

    currentArtwork = ArtworkStore.shared.url(for: track)
    pendingFallbackURL = nil
    saveLastSession(position: resumeAt)

    // 1. Real album cover (upgrade YouTube thumbnails) + ambient palette + lock-screen art + animated cover
    beginArtworkPipeline(for: track)

      // 2. Synced Karaoke Lyrics (LRCLIB) + optional auto-translation (pula em rádios ao vivo)
    if track.sourceService != "Radio" {
    lyricsTask = Task {
      self.isLoadingLyrics = true
      var fetched = await LyricsService.shared.fetchLyrics(for: track)
      // Second chance: YouTube Music lyrics need the videoId, which resolves in parallel.
      if fetched == nil, track.videoId == nil, !track.deviceAudio {
        for _ in 0..<16 {
          guard !Task.isCancelled, self.currentTrack?.id == track.id else { return }
          if let vid = self.currentTrack?.videoId {
            var withVid = track
            withVid.videoId = vid
            await LyricsService.shared.forgetMiss(for: withVid)
            fetched = await LyricsService.shared.fetchLyrics(for: withVid)
            break
          }
          try? await Task.sleep(for: .milliseconds(500))
        }
      }
      guard !Task.isCancelled, self.currentTrack?.id == track.id else { return }
      self.lyrics = fetched
      self.isLoadingLyrics = false
      if LibraryStore.shared.autoTranslateLyrics, let fetched, !LyricsLanguage.matchesCurrentLanguage(fetched) {
        await self.translateCurrentLyrics(bundle: fetched)
      }
    }
    }

    // 3. Resolve playable audio (standby pre-warmed deck -> offline local .m4a -> live radio -> live AAC stream)
    self.playingLocalTrackId = nil
    if standbyTrackId == track.id, let warmAsset = standbyAsset, resumeAt == 0,
       track.deviceAudio || (warmAsset.url.isFileURL ? FileManager.default.fileExists(atPath: warmAsset.url.path) : !localOnly) {
      let warmFallback = standbyFallbackURL
      let warmBitrate = standbyBitrateLabel ?? "AAC"
      let warmLoudness = standbyLoudnessDb
      clearStandby()
      if warmAsset.url.isFileURL && !track.deviceAudio { playingLocalTrackId = LibraryStore.shared.resolvedDownloadedId(for: track) }
      self.currentBitrateLabel = warmBitrate
      self.pendingFallbackURL = warmFallback
      self.currentLoudnessDb = warmLoudness
      self.beginAVPlayback(asset: warmAsset, track: track, resumeAt: 0)
      let store = LibraryStore.shared
      if !track.deviceAudio && !store.offlineMode && track.sourceService != "Podcast" {
        if self.autoplayRadio && self.repeatMode == .off && self.queue.count - self.currentIndex - 1 <= 8 {
          Task { await self.appendRadio(for: track, expectedGen: gen) }
        }
        self.scheduleNextTrackPrefetch()
      }
      return
    }
    clearStandby()

    loadTask = Task {
      let store = LibraryStore.shared
      @MainActor func stale() -> Bool { if Task.isCancelled { return true }; return gen != self.playGen }
      if stale() { return }
      self.playingLocalTrackId = nil
      if track.deviceAudio {
        guard let asset = DeviceAudio.asset(for: track) else {
          self.failPlayback()
          self.errorToast = L("Arquivo indisponível. Selecione novamente a pasta ou a música na biblioteca.")
          return
        }
        self.currentBitrateLabel = L("Arquivo do aparelho")
        self.beginAVPlayback(asset: asset, track: track, resumeAt: resumeAt)
        return
      }
      if let resolvedId = store.resolvedDownloadedId(for: track) {
        let localURL = store.localAudioURL(for: resolvedId)
        let size = (try? FileManager.default.attributesOfItem(atPath: localURL.path)[.size] as? Int64) ?? 0
        if FileManager.default.fileExists(atPath: localURL.path), size > 4096 {
          let asset = AVURLAsset(url: localURL)
          self.playingLocalTrackId = resolvedId
          self.currentBitrateLabel = track.sourceService == "Podcast" ? L("Offline · Podcast") : L("Offline · AAC")
          self.currentLoudnessDb = LoudnessStore.shared.db(for: track.videoId, resolvedId)
          let effectiveResume = (resumeAt == 0 && track.sourceService == "Podcast")
            ? PodcastStore.shared.savedPosition(for: track.id)
            : resumeAt
          self.beginAVPlayback(asset: asset, track: track, resumeAt: effectiveResume)
          if !track.deviceAudio && !store.offlineMode && track.sourceService != "Podcast" {
            if self.autoplayRadio && self.repeatMode == .off && self.queue.count - self.currentIndex - 1 <= 8 {
              Task { await self.appendRadio(for: track, expectedGen: gen) }
            }
            self.scheduleNextTrackPrefetch()
          }
          return
        } else {
          store.removeDownload(resolvedId)
        }
      }

      if let url = OfflineReserve.shared.url(for: track) {
        self.currentBitrateLabel = L("Reserva offline")
        self.currentLoudnessDb = LoudnessStore.shared.db(for: track.videoId, track.id)
        self.beginAVPlayback(asset: AVURLAsset(url: url), track: track, resumeAt: resumeAt)
        if !self.localOnly && !self.reserveQueue {
          if self.autoplayRadio && self.repeatMode == .off && self.queue.count - self.currentIndex - 1 <= 8 {
            Task { await self.appendRadio(for: track, expectedGen: gen) }
          }
          self.scheduleNextTrackPrefetch()
        }
        return
      }

      if self.localOnly {
        self.shouldFadeInNext = false
        self.cancelFadeOut()
        self.cleanupPlayerObservers()
        self.player = nil
        self.isLoading = false
        self.isPlaying = false
        self.errorToast = OfflineReserve.shared.enabled ? L("Esta faixa está fora da reserva e dos downloads.") : L("Modo offline ativo. Baixe “{0}” para ouvir sem internet.", track.title)
        return
      }

      // 6.2: Emissora de Rádio Ao Vivo (stream direto HTTP/HTTPS ou TuneIn + metadados ICY/ID3)
      if track.sourceService == "Radio", let raw = track.videoId, raw.hasPrefix("radio:") {
        let rawTarget = String(raw.dropFirst(6))
        let resolvedURL: URL?
        if rawTarget.hasPrefix("tunein:") {
          resolvedURL = await RadioBrowserService.shared.resolveTuneIn(id: rawTarget)
        } else {
          resolvedURL = URL(string: rawTarget)
        }
        guard !stale() else { return }
        guard let streamURL = resolvedURL else {
          self.isLoading = false
          self.errorToast = L("Não foi possível conectar a esta emissora agora.")
          return
        }
        let asset = AVURLAsset(url: streamURL, options: [
          "AVURLAssetHTTPHeaderFieldsKey": [
            "Icy-MetaData": "1",
            "User-Agent": "LumeMusic/6.2 (iOS)"
          ]
        ])
        self.currentBitrateLabel = track.album.isEmpty ? L("Ao vivo · Rádio") : track.album
        self.currentLoudnessDb = nil
        self.beginAVPlayback(asset: asset, track: track, resumeAt: 0)
        self.startRadioMetadataPolling(url: streamURL, stationName: track.title, gen: gen)
        return
      }

      // 6.1: Episódio de Podcast (áudio direto HTTPS do feed RSS aberto, com retomada automática)
      if track.sourceService == "Podcast", let raw = track.videoId, raw.hasPrefix("podcast:"),
         let streamURL = URL(string: String(raw.dropFirst(8))) {
        let asset = AVURLAsset(url: streamURL)
        self.currentBitrateLabel = L("Podcast · RSS")
        self.currentLoudnessDb = nil
        let saved = resumeAt > 0 ? resumeAt : PodcastStore.shared.savedPosition(for: track.id)
        self.beginAVPlayback(asset: asset, track: track, resumeAt: saved)
        return
      }

      var working = track
      guard let vid = await MusicEngine.shared.resolveVideoId(for: working) else {
        guard !stale() else { return }
        self.shouldFadeInNext = false
        self.cancelFadeOut()
        self.isLoading = false
        self.errorToast = L("Áudio não encontrado para {0}.", track.title)
        return
      }
      guard !stale() else { return }
      working.videoId = vid
      store.updateVideoId(vid, for: track.id)
      if self.currentIndex < self.queue.count && self.queue[self.currentIndex].id == track.id {
        self.queue[self.currentIndex].videoId = vid
      }
      if self.currentTrack?.id == track.id { self.currentTrack?.videoId = vid }
      // Paradas da Início não trazem videoId. Use a mesma semente da busca assim
      // que o áudio for identificado, enquanto o stream ainda está conectando.
      if self.autoplayRadio && self.repeatMode == .off && self.queue.count - self.currentIndex - 1 <= 8 {
        Task { await self.appendRadio(for: working, expectedGen: gen) }
      }

      guard let resolved = await MusicEngine.shared.resolveStream(videoId: vid) else {
        guard !stale() else { return }
        self.shouldFadeInNext = false
        self.cancelFadeOut()
        self.isLoading = false
        self.errorToast = L("Não foi possível conectar ao stream de áudio.")
        return
      }
      guard !stale() else { return }
      self.currentBitrateLabel = resolved.audioOnly ? L("AAC · {0} kbps", max(96, resolved.bitrate / 1000)) : L("AAC · Estéreo")
      self.pendingFallbackURL = resolved.audioOnly ? resolved.fallbackURL : nil
      self.currentLoudnessDb = resolved.loudnessDb ?? LoudnessStore.shared.db(for: vid, track.id)
      let asset = resolved.headers.isEmpty
        ? AVURLAsset(url: resolved.url)
        : AVURLAsset(url: resolved.url, options: ["AVURLAssetHTTPHeaderFieldsKey": resolved.headers])
      self.beginAVPlayback(asset: asset, track: working, resumeAt: resumeAt)
      self.retryCoverFromThumbnail(track: working)
      self.scheduleNextTrackPrefetch()
    }
  }

  private func scheduleNextTrackPrefetch() {
    prefetchTask?.cancel()
    let nextIdx = currentIndex + 1
    guard nextIdx < queue.count, !localOnly, !reserveQueue else { return }
    let nextTrack = queue[nextIdx]
    guard !nextTrack.deviceAudio, !["Radio","Podcast"].contains(nextTrack.sourceService) else { return }
    prefetchTask = Task {
      try? await Task.sleep(for: .milliseconds(3500))
      guard !Task.isCancelled, self.isPlaying, !self.isLoading else { return }
      await ArtworkStore.shared.ensure(nextTrack)
      let art = await MainActor.run { ArtworkStore.shared.url(for: nextTrack) }
      if !art.isEmpty { _ = await ImagePipeline.shared.image(art, maxPixel: 700) }
      if !self.availableLocally(nextTrack) && !self.localOnly {
        if let vid = await MusicEngine.shared.resolveVideoId(for: nextTrack) {
          await MainActor.run { LibraryStore.shared.updateVideoId(vid, for: nextTrack.id) }
          _ = await MusicEngine.shared.resolveStream(videoId: vid)
        }
      }
      // Letras apenas da faixa ativa.
    }
  }

  /// `resumeAt`: continua da posição (sessão restaurada, retentativa de stream, fim antecipado).
  private func beginAVPlayback(asset: AVURLAsset, track: Track, resumeAt: Double? = nil) {
    cleanupPlayerObservers()
    configureAudioSession()
    let gen = playGen

    let isMusic = track.sourceService != "Podcast" && track.sourceService != "Radio"
    let knownDuration = isMusic ? StreamDurationStore.shared.seconds(for: track.videoId) : nil
    currentRealDuration = knownDuration
    let item = AVPlayerItem(asset: asset)
    // AVFoundation keeps the remaining progressive song in its transient buffer.
    // No duplicate URL request or entry in the download library.
    if isMusic && !track.deviceAudio && !asset.url.isFileURL {
      item.preferredForwardBufferDuration = UserDefaults.standard.bool(forKey:"studioTravel") ? 3600 : min(3600, max(600, max(knownDuration ?? 0, track.duration) + 30))
    } else { item.preferredForwardBufferDuration = 12 }
    item.audioTimePitchAlgorithm = abs(varispeed - 1) < 0.001 ? .timeDomain : .varispeed
    if track.sourceService == "Radio" {
      let proxy = RadioTimedMetadataProxy(stationName: track.title) { [weak self] liveTitle in
        Task { @MainActor in
          guard let self, self.playGen == gen, self.currentTrack?.id == track.id else { return }
          if self.liveRadioNowPlaying != liveTitle {
            self.liveRadioNowPlaying = liveTitle
            self.updateNowPlaying()
          }
        }
      }
      let output = AVPlayerItemMetadataOutput(identifiers: nil)
      output.setDelegate(proxy, queue: .main)
      item.add(output)
      self.radioMetadataProxy = proxy
    } else {
      self.radioMetadataProxy = nil
    }
    refreshAudioDSP(immediate: true)   // ganho da faixa já pronto quando o tap nascer
    AudioSpectrum.shared.attach(to: item)
    let p = AVPlayer(playerItem: item)
    p.automaticallyWaitsToMinimizeStalling = true
    let targetVol: Float = LibraryStore.shared.soundProfile == .night ? 0.72 : 1.0
    let doMix = shouldFadeInNext
    let mixDur = crossfadeDurationActive > 0 ? crossfadeDurationActive : max(2.5, abs(LibraryStore.shared.crossfadeSeconds))
    p.volume = doMix ? 0.001 : targetVol
    self.player = p
    if doMix {
      shouldFadeInNext = false
      startEqualPowerCrossfade(incoming: p, outgoing: fadingOutPlayer, duration: mixDur, baseVol: targetVol)
    }

    statusObs = item.observe(\.status, options: [.new]) { [weak self] it, _ in
      if it.status == .readyToPlay {
        // O stream progressivo (MP4 itag 18) traz vídeo 360p: desligamos a faixa de vídeo na MainActor
        // para o iPhone não decodificar imagem que ninguém vê (menos CPU/GPU, menos calor e bateria).
        Task { @MainActor [weak self] in
          for t in it.tracks where t.assetTrack?.mediaType == .video && t.isEnabled { t.isEnabled = false }
          if isMusic { self?.applyRealDurationGuard(item: it, track: track, known: knownDuration, gen: gen) }
        }
      }
      if it.status == .failed {
        let msg = it.error?.localizedDescription ?? L("Falha ao reproduzir esta faixa.")
        Task { @MainActor [weak self] in
          guard let self else { return }
          // Item velho (já trocado por outra faixa/stream): ignora, senão a retentativa tocaria por cima.
          guard self.playGen == gen, self.player?.currentItem === it else { return }
          if self.recoverReserve(track, item: it) { return }
          if self.tryProgressiveFallback(track: track) { return }
          // Auto-cura offline: se um arquivo local corrompido falhou no AVPlayer, remove o download quebrado
          // e cai automaticamente para o stream online (quando não está em modo offline).
          if let badLocalId = self.playingLocalTrackId, self.currentTrack?.id == track.id {
            self.playingLocalTrackId = nil
            LibraryStore.shared.removeDownload(badLocalId)
            if !LibraryStore.shared.offlineMode, !self.retriedTrackIds.contains(track.id) {
              self.retriedTrackIds.insert(track.id)
              let pos = self.livePosition()
              self.startCurrentTrack(resumeAt: pos)
              return
            }
            self.shouldFadeInNext = false
            self.cancelFadeOut()
            self.isLoading = false
            self.isPlaying = false
            self.markPaused()
            self.errorToast = L("Arquivo offline corrompido. Baixe novamente quando estiver online.")
            return
          }
          if let vid = track.videoId,
             !LibraryStore.shared.isDownloaded(track),
             !self.retriedTrackIds.contains(track.id),
             self.currentTrack?.id == track.id {
            self.retriedTrackIds.insert(track.id)
            // A retentativa continua da POSIÇÃO em que o erro aconteceu (antes recomeçava do zero).
            let pos = self.livePosition()
            await MusicEngine.shared.reportStreamFailed(videoId: vid)
            if let fresh = await MusicEngine.shared.resolveStream(videoId: vid),
               self.playGen == gen, self.currentTrack?.id == track.id {
              let asset = fresh.headers.isEmpty
                ? AVURLAsset(url: fresh.url)
                : AVURLAsset(url: fresh.url, options: ["AVURLAssetHTTPHeaderFieldsKey": fresh.headers])
              self.beginAVPlayback(asset: asset, track: track, resumeAt: pos)
              return
            }
          }
          guard self.playGen == gen else { return }
          self.shouldFadeInNext = false
          self.cancelFadeOut()
          self.isLoading = false
          self.isPlaying = false
          self.markPaused()
          // Nunca avança sozinho por causa de um erro. O detalhe técnico só vai para o log.
          print("[AudioPlayer] erro de reprodução: \(msg)")
          self.errorToast = L("Não foi possível tocar esta música agora.")
        }
      }
    }

    failObserver = NotificationCenter.default.addObserver(
      forName: .AVPlayerItemFailedToPlayToEndTime, object: item, queue: .main
    ) { [weak self] _ in
      Task { @MainActor [weak self] in
        guard let self, self.playGen == gen, self.player?.currentItem === item else { return }
        if self.recoverReserve(track, item: item) { return }
        if self.tryProgressiveFallback(track: track) { return }
        if let badLocalId = self.playingLocalTrackId, self.currentTrack?.id == track.id {
          self.playingLocalTrackId = nil
          LibraryStore.shared.removeDownload(badLocalId)
          if !LibraryStore.shared.offlineMode, !self.retriedTrackIds.contains(track.id) {
            self.retriedTrackIds.insert(track.id)
            self.startCurrentTrack(resumeAt: self.livePosition())
            return
          }
          self.failPlayback()
          return
        }
        if !LibraryStore.shared.isDownloaded(track), !self.retriedTrackIds.contains(track.id) {
          self.retriedTrackIds.insert(track.id)
          let ok = await self.reconnectStream(track: track, at: self.livePosition(), gen: gen)
          if !ok, self.playGen == gen { self.failPlayback() }
        } else { self.failPlayback() }
      }
    }

    endObserver = NotificationCenter.default.addObserver(
      forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main
    ) { [weak self] _ in
      Task { @MainActor [weak self] in
        guard let self, self.playGen == gen, self.player?.currentItem === item else { return }
        // "Fim" antes da hora (stream cortado/expirado): não avança — resolve de novo e continua da posição.
        if self.handleEarlyEnd(item: item, track: track, gen: gen) { return }
        self.handleTrackEnded(skipped: false)
      }
    }

    // Antes: a cada 0,15 s este bloco reatribuía isPlaying/isLoading/duration mesmo sem mudança —
    // e todo @Published dispara objectWillChange, re-renderizando ~7x/s TODAS as telas que observam o
    // player (as 4 abas ficam vivas no RootView). Agora só publica quando o valor muda de verdade,
    // não cria Task por tick e, em segundo plano/tela bloqueada, não publica o relógio.
    timeObserver = p.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.15, preferredTimescale: 600), queue: .main) { [weak self] cm in
      MainActor.assumeIsolated { self?.handleTick(cm) }
    }

    if let r = resumeAt, r > 0.5 {
      currentTime = r
      p.seek(to: CMTime(seconds: r, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
    }
    pausedAt = nil
    currentTrackDidStart = true
    p.playImmediately(atRate: playbackRate)
    startupCheck?.cancel()
    if isMusic && !track.deviceAudio && !asset.url.isFileURL {
      startupCheck = Task { @MainActor [weak self, weak p] in
        var last = resumeAt ?? 0
        var waiting = 0
        while !Task.isCancelled {
          do { try await Task.sleep(for: .seconds(1)) } catch { return }
          guard let self, let p, self.playGen == gen, self.player === p, p.currentItem === item else { return }
          let current = p.currentTime().seconds
          let position = current.isFinite && current >= 0 ? current : last
          if p.timeControlStatus != .waitingToPlayAtSpecifiedRate || abs(position - last) > 0.05 {
            last = position
            waiting = 0
            continue
          }
          waiting += 1
          if waiting < 10 { continue }
          p.pause()
          if self.retriedTrackIds.insert(track.id).inserted {
            let ok = await self.reconnectStream(track: track, at: position, gen: gen)
            if ok || self.playGen != gen || Task.isCancelled { return }
          }
          self.failPlayback()
          return
        }
      }
    }
    isPlaying = true
    isLoading = false
    updateNowPlaying()
  }

  /// Duração que vale para a tela, a tela de bloqueio, o crossfade e o fim da faixa: respeita o fim real
  /// (`forwardPlaybackEndTime`) quando o AVPlayer informa uma duração maior que a da música.
  private func effectiveDuration(_ item: AVPlayerItem?) -> Double? {
    guard let item else { return nil }
    let end = item.forwardPlaybackEndTime
    if end.isNumeric, end.seconds.isFinite, end.seconds > 1 { return end.seconds }
    let d = item.duration.seconds
    guard d.isFinite, d > 1 else { return nil }
    if item === player?.currentItem, let real = currentRealDuration, real > 5, d > real + 3 { return real }
    return d
  }

  /// 7.0.7 — "música toca e depois fica o mesmo tempo em silêncio": o áudio puro do YouTube (itag 140, MP4
  /// fragmentado) é lido pelo AVFoundation com a duração em DOBRO. O som termina na hora certa, mas o item só
  /// "acaba" no dobro. Aqui o item passa a terminar na duração real (o fim natural dispara normalmente: próxima
  /// faixa, repetir, timer). Sem duração do YouTube (download antigo), só corrige quando é claramente o dobro.
  private func applyRealDurationGuard(item: AVPlayerItem, track: Track, known: Double?, gen: Int) {
    guard playGen == gen, player?.currentItem === item else { return }
    let d = item.duration.seconds
    guard d.isFinite, d > 10 else { return }
    var real: Double?
    if let k = known, k > 5, d > k + 3 {
      real = k
    } else if known == nil, track.duration > 20 {
      let ratio = d / track.duration
      if ratio > 1.85 && ratio < 2.15 { real = d / 2 }
    }
    guard let real else { return }
    currentRealDuration = real
    item.forwardPlaybackEndTime = CMTime(seconds: real, preferredTimescale: 600)
    print("[AudioPlayer] duração corrigida: AVPlayer \(Int(d)) s → real \(Int(real)) s")
    duration = real
    updateNowPlaying()
  }

  /// Fim da faixa — usado pelo fim natural e pelo "pular silêncio" (mesmo caminho: sleep timer, repetir uma, fila/rádio).
  private func handleTrackEnded(skipped: Bool) {
    if let tr = currentTrack, tr.sourceService == "Podcast" {
      PodcastStore.shared.markPlayed(tr.id, played: true)
    }
    if sleepTimerOption == .endOfTrack {
      sleepTimerOption = .off
      sleepRemainingSeconds = 0
      isPlaying = false
      if skipped { player?.pause() }   // no fim natural o áudio já parou sozinho
      return
    }
    if repeatMode == .one {
      seek(to: 0)
      player?.playImmediately(atRate: playbackRate)
      isPlaying = true
    } else {
      nextTrack()
    }
  }

  /// Pular silêncio (só começo e fim da faixa). A thread de áudio apenas mede; a decisão é aqui, a cada tick de 0,15 s.
  private func skipSilenceTick(now: Double, dur: Double) {
    guard skipSilenceOn, isPlaying, !isLoading, let pl = player, pl.timeControlStatus == .playing,
          let s = AudioSpectrum.shared.silenceSnapshot(), s.age < 0.6 else { return }
    let wall = CACurrentMediaTime()

    // Começo: primeiros 15 s. Só pula silêncio que vem desde o início da faixa (nunca uma pausa no meio).
    if !introSilenceDone {
      if now >= 15 || s.run == 0 {
        introSilenceDone = true        // passou da janela, ou o som já começou
      } else if wall - lastSilenceSeekWall > 0.25, s.since.isFinite, s.end.isFinite,
                introSkipping || s.since <= 0.6,
                s.since <= now + 0.1, s.end >= now, s.end <= now + 8 {
        // Só salta sobre silêncio JÁ medido (tap vê o áudio um pouco à frente do ponto de reprodução) e para
        // um instante antes do 1º bloco com som: o ataque da primeira nota fica inteiro.
        let target = min(s.end - 0.08, 15.5)
        if target - now >= 0.15 {
          introSkipping = true
          lastSilenceSeekWall = wall
          seek(to: target)
          return
        }
      }
    }

    // Fim: nos últimos 20 s, 1,5 s seguidos de silêncio → próxima faixa (mesmo caminho do fim natural).
    if !skipEndFired, !crossfadeTriggered, dur > 30, now >= dur - 20, s.run >= 1.5,
       !s.since.isFinite || s.since <= now {
      skipEndFired = true
      crossfadeTriggered = true        // o crossfade não dispara de novo por cima
      PlaybackClock.shared.currentTime = now
      handleTrackEnded(skipped: true)
    }
  }

  private func handleTick(_ cm: CMTime) {
    guard let pl = player else { return }
    let clock = PlaybackClock.shared
    let sec = cm.seconds
    var now = clock.currentTime
    var dur = clock.duration
    if sec.isFinite && sec >= 0 { now = sec }
    if let d = effectiveDuration(pl.currentItem) { dur = d }
    if !inBackground {
      if clock.currentTime != now { clock.currentTime = now }
      if clock.duration != dur { clock.duration = dur }
    }
    switch pl.timeControlStatus {
    case .playing:
      if isLoading { isLoading = false }
      if !isPlaying { isPlaying = true }
    case .waitingToPlayAtSpecifiedRate:
      if !isLoading { isLoading = true }
    default:
      break
    }
    // Tempo REAL ouvido (só avanços pequenos do relógio de mídia enquanto toca; saltos de seek não contam).
    if pl.timeControlStatus == .playing, sec.isFinite, sec >= 0 {
      if let tr = currentTrack, tr.sourceService == "Podcast", dur > 15 {
        PodcastStore.shared.recordProgress(episodeId: tr.id, position: now, duration: dur)
      }
      if let last = lastTickMedia, sec > last, sec - last < 1.0 { realPlayedSeconds += sec - last }
      lastTickMedia = sec
      if !recordedCurrent, let tr = currentTrack {
        let need = dur > 0 ? min(30, dur / 2) : 30
        if realPlayedSeconds >= need {
          recordedCurrent = true
          LibraryStore.shared.recordPlay(tr)
        }
      }
      let wall = CACurrentMediaTime()
      if isPlaying, wall - lastSessionSaveWall >= 15 { saveLastSession() }
    } else {
      lastTickMedia = nil
    }
    if sleepTimerOption == .endOfTrack {
      let rem = max(0, Int(dur - now))
      if sleepRemainingSeconds != rem { sleepRemainingSeconds = rem }
    }
    let rawXf = LibraryStore.shared.crossfadeSeconds
    let smartXf = rawXf < 0
    let xf = smartXf ? 4.5 : rawXf
    if xf > 0, pl.timeControlStatus == .playing, currentTrack?.sourceService != "Podcast", currentTrack?.sourceService != "Radio", repeatMode != .one, sleepTimerOption != .endOfTrack, dur > xf + 2, isPlaying {
      let rem = dur - now
      let baseVol: Float = LibraryStore.shared.soundProfile == .night ? 0.72 : 1.0
      let canAdvance = nextTrackCandidate() != nil
      // Lume Seamless Mix: pré-aquece a próxima faixa ~12 s antes de abrir a janela de crossfade.
      if rem <= xf + 12, !crossfadeTriggered, canAdvance {
        prepareStandbyNextIfNeeded()
      }
      // Crossfade Inteligente: se detectar silêncio/fade-out natural nos últimos 16 s, antecipa a sobreposição.
      let prepared = standbyAsset != nil && standbyTrackId == nextTrackCandidate()?.id
      if prepared, smartXf, rem <= 16, rem > xf, !crossfadeTriggered, canAdvance,
         let s = AudioSpectrum.shared.silenceSnapshot(), s.age < 0.8, max(s.quietRun, s.run) >= 0.75, s.levelDb < -42 {
        crossfadeTriggered = true
        shouldFadeInNext = true
        crossfadeDurationActive = min(4.5, max(1.8, rem))
        clock.currentTime = now
        nextTrack(fromCrossfade: true)
      } else if prepared && rem <= xf && rem > 0.25 && !crossfadeTriggered && canAdvance {
        // Dispara o deck B IMEDIATAMENTE no início da janela `xf` (ex: 3s, 6s ou 9s restantes) para mistura real sobreposta!
        crossfadeTriggered = true
        shouldFadeInNext = true
        crossfadeDurationActive = min(xf, max(1.5, rem))
        clock.currentTime = now
        nextTrack(fromCrossfade: true)
      } else if !crossfadeTriggered && fadeInTask == nil && sleepRemainingSeconds == 0 && pl.volume != baseVol {
        pl.volume = baseVol
      }
    }
    if skipSilenceOn { skipSilenceTick(now: now, dur: dur) }
  }

  /// Se o áudio puro (itag 140) falhar, troca para o MP4 progressivo já resolvido, do mesmo ponto.
  private func tryProgressiveFallback(track: Track) -> Bool {
    guard let fb = pendingFallbackURL, currentTrack?.id == track.id else { return false }
    pendingFallbackURL = nil
    let resumeAt = livePosition()
    currentBitrateLabel = L("AAC · Estéreo")
    beginAVPlayback(asset: AVURLAsset(url: fb), track: track, resumeAt: resumeAt)
    return true
  }

  private func setNowPlayingImage(_ img: UIImage) {
    nowPlayingArtImage = img
    nowPlayingArtwork = NowPlayingArt.artwork(img)
    updateNowPlaying()
  }

  // MARK: - Capa da tela de bloqueio (5.4.0: nunca vazia)

  /// Imagem já em cache (sem rede) para a lista de endereços, na ordem.
  private static func cachedCover(urls: [String]) -> (UIImage, String)? {
    for u in urls where !u.isEmpty {
      if let img = ImagePipeline.shared.cached(u, maxPixel: 1024) ?? ImagePipeline.shared.cached(u, maxPixel: 800) {
        return (Self.cropIfThumbnail(img, url: u), u)
      }
    }
    return nil
  }

  private static func isVideoThumbnail(_ url: String) -> Bool {
    let l = url.lowercased()
    return l.contains("ytimg.com") || l.contains("img.youtube.com")
  }

  private static func cropIfThumbnail(_ img: UIImage, url: String) -> UIImage {
    isVideoThumbnail(url) ? NowPlayingArt.squareCrop(img, maxSide: 1024) : img
  }

  /// Capa → paleta → arte da tela de bloqueio → capa animada. Ordem da imagem para o sistema:
  /// arte resolvida (ArtworkStore) → `artworkURL` da faixa → miniatura do vídeo (recortada quadrada) → arte padrão do Lume.
  /// Na troca de faixa a capa nova que já estiver em cache (ou a padrão) entra NA HORA; a real substitui quando chegar.
  func reserveArtworkChanged(for changed: Track) {
    guard let track = currentTrack, ReservePolicy.same(track, changed) else { return }
    let art = ArtworkStore.shared.url(for: track)
    guard art != currentArtwork else { return }
    currentArtwork = art
    beginArtworkPipeline(for: track)
  }

  private func beginArtworkPipeline(for track: Track) {
    artTask?.cancel()
    lockArtTask?.cancel()
    nowPlayingArtImage = nil
    nowPlayingArtwork = nil
    lockCoverImage = nil
    coverIsReal = false

    let art0 = ArtworkStore.shared.url(for: track)
    var shownURL: String?
    if let (img, url) = Self.cachedCover(urls: [art0, track.artworkURL]) {
      shownURL = url
      coverIsReal = true
      lockCoverImage = img
      setNowPlayingImage(img)
      scheduleLockArtwork(for: track)
    } else {
      setNowPlayingImage(DefaultCoverArt.image(title: track.title, artist: track.artist))
    }

    artTask = Task {
      await ArtworkStore.shared.ensure(track)
      guard !Task.isCancelled, self.currentTrack?.id == track.id else { return }
      let art = ArtworkStore.shared.url(for: track)
      if art != self.currentArtwork { self.currentArtwork = art }
      if !art.isEmpty {
        let pal = await ArtworkColorExtractor.shared.palette(for: art)
        guard !Task.isCancelled, self.currentTrack?.id == track.id else { return }
        withAnimation(.easeInOut(duration: 0.8)) {
          self.palette = pal
          self.accentPrimary = pal.vibrant
          self.accentSecondary = pal.vibrant2
        }
      }
      if shownURL == nil || shownURL != art {
        var candidates: [String] = []
        let thumbUrls = NowPlayingArt.thumbnailCandidates(videoId: track.videoId ?? self.currentTrack?.videoId)
        for u in ([art, track.artworkURL] + thumbUrls)
        where !u.isEmpty && !candidates.contains(u) { candidates.append(u) }
        var chosen: UIImage?
        for u in candidates {
          if let img = await ImagePipeline.shared.image(u, maxPixel: 1024) {
            // Rejeita placeholder minúsculo 120×90 do YouTube quando maxresdefault não existe.
            if Self.isVideoThumbnail(u), let cg = img.cgImage, cg.width <= 160 { continue }
            chosen = Self.cropIfThumbnail(img, url: u)
            break
          }
          guard !Task.isCancelled, self.currentTrack?.id == track.id else { return }
        }
        guard !Task.isCancelled, self.currentTrack?.id == track.id else { return }
        if let img = chosen {
          // 1º a capa simples (instantâneo); depois a arte composta (vinil/K7) desenhada em segundo plano.
          self.coverIsReal = true
          self.lockCoverImage = img
          self.setNowPlayingImage(img)
          self.scheduleLockArtwork(for: track)
        } else if !self.coverIsReal {
          // Nenhuma capa disponível: arte padrão do Lume (também vira o selo do vinil / a etiqueta do K7).
          let d = DefaultCoverArt.image(title: track.title, artist: track.artist)
          self.lockCoverImage = d
          self.setNowPlayingImage(d)
          self.scheduleLockArtwork(for: track)
        }
      }
      if LibraryStore.shared.animatedArtEnabled && track.animatedArtworkURL == nil {
        if let anim = await MusicEngine.shared.fetchAnimatedArtwork(title: track.title, artist: track.artist, album: track.album) {
          guard !Task.isCancelled else { return }
          LibraryStore.shared.updateAnimatedArt(anim, for: track.id)
          if self.currentTrack?.id == track.id {
            self.currentAnimatedArtURL = anim
          }
        }
      }
    }
  }

  /// O vídeo só é resolvido depois do início: se a faixa ainda está com a arte padrão, tenta a melhor miniatura HD do vídeo.
  private func retryCoverFromThumbnail(track: Track) {
    guard !coverIsReal, currentTrack?.id == track.id else { return }
    let urls = NowPlayingArt.thumbnailCandidates(videoId: track.videoId)
    guard !urls.isEmpty else { return }
    let gen = playGen
    Task {
      for url in urls {
        guard let img = await ImagePipeline.shared.image(url, maxPixel: 1024) else { continue }
        if let cg = img.cgImage, cg.width <= 160 { continue }
        guard self.playGen == gen, self.currentTrack?.id == track.id, !self.coverIsReal else { return }
        let sq = NowPlayingArt.squareCrop(img, maxSide: 1024)
        self.coverIsReal = true
        self.lockCoverImage = sq
        self.setNowPlayingImage(sq)
        self.scheduleLockArtwork(for: track)
        return
      }
    }
  }

  /// Arte composta (vinil / fita K7) da tela de bloqueio: desenhada uma vez por faixa+estilo, fora da main.
  private func scheduleLockArtwork(for track: Track) {
    lockArtTask?.cancel()
    guard let cover = lockCoverImage else { return }
    let style = LibraryStore.shared.resolvedLockArtStyle
    guard style != .cover else {
      setNowPlayingImage(cover)
      return
    }
    let palette = self.palette
    lockArtTask = Task { [weak self] in
      let img = await LockScreenArtwork.shared.image(for: track, cover: cover, style: style, palette: palette)
      guard let self, !Task.isCancelled, self.currentTrack?.id == track.id, let img else { return }
      self.setNowPlayingImage(img)
      // Depuração: `-LMDebugLockArt` salva as duas artes compostas em tmp/ para inspeção.
      if ProcessInfo.processInfo.arguments.contains("-LMDebugLockArt") {
        for st in [LockArtStyle.vinyl, .cassette] {
          if let out = await LockScreenArtwork.shared.image(for: track, cover: cover, style: st, palette: palette) {
            try? out.pngData()?.write(to: FileManager.default.temporaryDirectory.appendingPathComponent("lockart-\(st.rawValue).png"))
          }
        }
      }
    }
  }

  /// Solta só os observadores do item (status/fim/falha); o áudio e o relógio continuam (usado no crossfade).
  private func detachItemObservers() {
    statusObs?.invalidate()
    statusObs = nil
    if let eo = endObserver {
      NotificationCenter.default.removeObserver(eo)
    }
    endObserver = nil
    if let fo = failObserver {
      NotificationCenter.default.removeObserver(fo)
    }
    failObserver = nil
  }

  private func cleanupPlayerObservers() {
    startupCheck?.cancel()
    detachItemObservers()
    radioMetadataTask?.cancel()
    radioMetadataTask = nil
    radioMetadataProxy = nil
    if let obs = timeObserver, let p = player {
      p.removeTimeObserver(obs)
    }
    timeObserver = nil
    player?.pause()
  }

  private func startRadioMetadataPolling(url: URL, stationName: String, gen: Int) {
    radioMetadataTask?.cancel()
    radioMetadataTask = Task { [weak self] in
      try? await Task.sleep(for: .milliseconds(1200))
      while !Task.isCancelled {
        guard let self else { return }
        let ok = await MainActor.run { self.playGen == gen && self.currentTrack?.sourceService == "Radio" }
        if !ok { return }
        let active = await MainActor.run { self.isPlaying || self.isLoading }
        if active, let found = await IcyMetadataReader.fetchStreamTitle(from: url, stationName: stationName) {
          await MainActor.run {
            guard self.playGen == gen, self.currentTrack?.sourceService == "Radio" else { return }
            if self.liveRadioNowPlaying != found {
              self.liveRadioNowPlaying = found
              self.updateNowPlaying()
            }
          }
        }
        try? await Task.sleep(for: .seconds(15))
      }
    }
  }

  // MARK: - Lyrics Translation (1-click, idioma atual)

  func toggleTranslation() {
    Haptics.selection()
    if showTranslation {
      showTranslation = false
      return
    }
    showTranslation = true
    guard let cur = lyrics else { return }
    if cur.effectiveTranslatedLang == LyricsService.targetTranslateCode() { return }
    Task { await translateCurrentLyrics(bundle: cur) }
  }

  private func translateCurrentLyrics(bundle: LyricsBundle) async {
    guard !isTranslatingLyrics else { return }
    isTranslatingLyrics = true
    let translated = await LyricsService.shared.translateToUserLanguage(bundle)
    if self.lyrics?.trackKey == translated.trackKey {
      self.lyrics = translated
    }
    isTranslatingLyrics = false
  }

  // MARK: - Autoplay Radio

  /// Pede (e espera) o próximo lote da rádio. Uma busca de cada vez: se já há uma em andamento, só espera por ela.
  private func appendRadio(for track: Track, expectedGen: Int) async {
    guard expectedGen == playGen, autoplayRadio, !localOnly, !reserveQueue,
          !track.deviceAudio, !["Radio", "Podcast"].contains(track.sourceService) else { return }
    if let running = radioInFlight {
      await running.value
      return
    }
    if radioAnchor == nil { radioAnchor = queue.last ?? track }
    let task = Task { await self.fetchRadioBatch(for: track, expectedGen: expectedGen) }
    radioInFlight = task
    radioLoading = true
    await task.value
    guard expectedGen == playGen else { return }
    radioInFlight = nil
    radioLoading = false
  }

  private func fetchRadioBatch(for track: Track, expectedGen: Int) async {
    guard playGen == expectedGen, !Task.isCancelled else { return }
    let store = LibraryStore.shared
    let anchor = radioAnchor ?? track
    // Só usa estação ampla (stationBatch) quando a fila veio explicitamente de uma estação/parada de gênero.
    // Toques em uma música específica usam SEMPRE rádio coerente pela faixa/artista!
    let station = anchor.radioGenre.flatMap { MusicStyle.station(anchor) == $0 ? $0 : nil }
    let more: [Track]
    if let station {
      more = await SmartRadio.shared.stationBatch(station, anchor: anchor, queue: queue, index: currentIndex,
                                                 recent: Array(store.recentTracks.prefix(60)))
    } else {
      more = await SmartRadio.shared.recommendations(
        seed: track, anchor: anchor, queue: Array(queue.suffix(110)), history: playHistory,
        recent: sessionHistory + store.recentTracks.prefix(60), localArtists: (AppModel.shared.feed?.topArtists ?? []).map(\.name))
    }
    guard playGen == expectedGen, !Task.isCancelled, autoplayRadio, repeatMode == .off, !localOnly, !reserveQueue else { return }
    // Recheck edits and blocks made while loading. Retire played entries before reusing an ID.
    let remaining = Array(queue.dropFirst(max(0,currentIndex)))
    let fresh = SmartRadio.fresh(more, excluding: remaining)
    if !fresh.isEmpty {
      let ids = Set(fresh.map(\.id))
      let played = queue.prefix(max(0,currentIndex))
      let trim = max(currentIndex - 96, (played.lastIndex { ids.contains($0.id) } ?? -1) + 1)
      if trim > 0 {
        let retired = Set(queue.prefix(trim).map(\.id))
        queue.removeFirst(trim)
        currentIndex -= trim
        originalQueue.removeAll { retired.contains($0.id) }
      }
    }
    for t in fresh { LibraryStore.shared.register(t) }
    if !fresh.isEmpty {
      // Rádio entra no fim, em ordem coerente (nunca embaralhada), mesmo com o aleatório ligado.
      queue.append(contentsOf: fresh)
      originalQueue.append(contentsOf: fresh)
      saveLastSession()
      if isPlaying { scheduleNextTrackPrefetch() }
    }
  }

  // MARK: - Lock Screen & Control Center

  private func configureRemoteCommands() {
    let cc = MPRemoteCommandCenter.shared()
    cc.playCommand.addTarget { [weak self] _ in
      Task { @MainActor in
        guard let self else { return }
        if !self.isPlaying { self.togglePlayPause() }
      }
      return .success
    }
    cc.pauseCommand.addTarget { [weak self] _ in
      Task { @MainActor in
        guard let self else { return }
        if self.isPlaying { self.togglePlayPause() }
      }
      return .success
    }
    cc.togglePlayPauseCommand.addTarget { [weak self] _ in
      Task { @MainActor in self?.togglePlayPause() }
      return .success
    }
    cc.nextTrackCommand.addTarget { [weak self] _ in
      Task { @MainActor in self?.nextTrack() }
      return .success
    }
    cc.previousTrackCommand.addTarget { [weak self] _ in
      Task { @MainActor in self?.previousTrack() }
      return .success
    }
    cc.changePlaybackPositionCommand.addTarget { [weak self] ev in
      if let e = ev as? MPChangePlaybackPositionCommandEvent {
        Task { @MainActor in self?.seek(to: e.positionTime) }
      }
      return .success
    }
  }

  private func updateNowPlaying() {
    guard let tr = currentTrack else { return }
    let isRadio = tr.sourceService == "Radio"
    let artistLine: String = {
      if isRadio, let live = liveRadioNowPlaying, !live.isEmpty {
        return live
      }
      return tr.artist
    }()
    var info: [String: Any] = [
      MPMediaItemPropertyTitle: tr.title,
      MPMediaItemPropertyArtist: artistLine,
      MPMediaItemPropertyAlbumTitle: tr.album,
      MPNowPlayingInfoPropertyElapsedPlaybackTime: currentTime,
      MPMediaItemPropertyPlaybackDuration: isRadio ? 0 : (duration > 0 ? duration : tr.duration),
      MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? playbackRate : 0.0,
      MPNowPlayingInfoPropertyIsLiveStream: isRadio,
    ]
    // Nunca sem capa: se ainda não há imagem, vai a arte padrão do Lume.
    info[MPMediaItemPropertyArtwork] = nowPlayingArtwork
      ?? NowPlayingArt.artwork(DefaultCoverArt.image(title: tr.title, artist: tr.artist))
    MPNowPlayingInfoCenter.default().nowPlayingInfo = info
  }
}

private final class RadioTimedMetadataProxy: NSObject, AVPlayerItemMetadataOutputPushDelegate {
  let stationName: String
  let onTitle: (String) -> Void

  init(stationName: String, onTitle: @escaping (String) -> Void) {
    self.stationName = stationName
    self.onTitle = onTitle
  }

  func metadataOutput(_ output: AVPlayerItemMetadataOutput, didOutputTimedMetadataGroups groups: [AVTimedMetadataGroup], from track: AVPlayerItemTrack?) {
    for group in groups {
      for item in group.items {
        Task {
          let raw = (try? await item.load(.stringValue)) ?? item.stringValue
          if let clean = IcyMetadataReader.sanitize(raw, stationName: stationName) {
            onTitle(clean)
          }
        }
      }
    }
  }
}

// MARK: - 5.4.0 · Fila, histórico e aleatório

extension AudioPlayer {
  /// Chave de repetição: título normalizado | artista principal normalizado.
  nonisolated static func dedupeKey(_ t: Track) -> String { t.deviceAudio || t.id.hasPrefix("sp_") ? t.id : SmartRadio.key(for: t) }

  /// Sem repetidas (por id E por título|artista). `chosen` nunca é descartada (e vence as que têm a mesma chave).
  nonisolated static func dedupe(_ list: [Track], keeping chosen: Track? = nil) -> [Track] {
    var ids = Set<String>()
    var keys = Set<String>()
    var chosenAdded = false
    if let c = chosen {
      ids.insert(c.id)
      let k = dedupeKey(c)
      if !k.isEmpty { keys.insert(k) }
    }
    var out: [Track] = []
    out.reserveCapacity(list.count)
    for t in list {
      if let c = chosen, t.id == c.id {
        if !chosenAdded { out.append(t); chosenAdded = true }
        continue
      }
      let k = dedupeKey(t)
      guard !ids.contains(t.id), k.isEmpty || !keys.contains(k) else { continue }
      ids.insert(t.id)
      if !k.isEmpty { keys.insert(k) }
      out.append(t)
    }
    // A escolhida que não estava na lista entra na frente (assim a fila nunca toca outra no lugar dela).
    if let c = chosen, !chosenAdded { out.insert(c, at: 0) }
    return out
  }

  nonisolated static func queueContains(_ queue: [Track], _ t: Track) -> Bool {
    if queue.contains(where: { $0.id == t.id }) { return true }
    let k = dedupeKey(t)
    return !k.isEmpty && queue.contains(where: { dedupeKey($0) == k })
  }

  /// Empilha no histórico do "voltar" (máx. 100, sem repetir a mesma em sequência).
  fileprivate func pushPlayHistory(_ t: Track) {
    if playHistory.last?.id == t.id { return }
    playHistory.append(t)
    if playHistory.count > 100 { playHistory.removeFirst(playHistory.count - 100) }
  }

  /// Liga/desliga o aleatório reordenando a fila de verdade.
  fileprivate func shuffleDidChange() {
    guard !queue.isEmpty else { originalQueue = []; return }
    let curId = currentTrack?.id
    if shuffleEnabled {
      // [já tocadas até a atual, inclusive] + embaralhado(o resto). A ordem original fica guardada.
      originalQueue = queue
      guard queue.count > 1 else { return }
      let upto = min(max(currentIndex, 0), queue.count - 1)
      let played = Array(queue[0...upto])
      let rest = Array(queue[(upto + 1)...]).shuffled()
      queue = played + rest
      if let curId, let idx = queue.firstIndex(where: { $0.id == curId }) { currentIndex = idx }
    } else {
      // Restaura a ordem original; as faixas que entraram depois (rádio, "tocar a seguir") vão para o fim, sem duplicar.
      var restored = originalQueue
      var seen = Set(restored.map(\.id))
      for t in queue where seen.insert(t.id).inserted { restored.append(t) }
      originalQueue = []
      guard !restored.isEmpty else { return }
      queue = restored
      if let curId, let idx = restored.firstIndex(where: { $0.id == curId }) {
        currentIndex = idx
      } else {
        currentIndex = min(currentIndex, restored.count - 1)
      }
    }
  }
}

// MARK: - 5.4.0 · Sessão salva, pausa e retomada

extension AudioPlayer {
  /// Posição atual real (o relógio publicado não anda em segundo plano).
  fileprivate func livePosition() -> Double {
    if let p = player {
      let sec = p.currentTime().seconds
      if sec.isFinite && sec >= 0 { return sec }
    } else if let pending = pendingResumePosition {
      return pending
    }
    return max(0, currentTime)
  }

  /// Pausa (ou parada): lembra a hora e grava a sessão.
  fileprivate func markPaused() {
    pausedAt = Date()
    saveLastSession()
  }

  fileprivate func saveLastSession(position: Double? = nil) {
    guard let tr = currentTrack, !queue.isEmpty, currentIndex >= 0, currentIndex < queue.count else { return }
    lastSessionSaveWall = CACurrentMediaTime()
    let win = LastSessionStore.window(queue, index: currentIndex)
    var current = tr
    if let vid = queue[currentIndex].videoId { current.videoId = vid }
    LastSessionStore.shared.save(LastSession(
      track: current,
      queue: win.queue,
      index: win.index,
      position: position ?? livePosition(),
      context: contextTitle,
      shuffle: shuffleEnabled,
      originalQueue: shuffleEnabled ? Array(originalQueue.prefix(LastSession.maxQueue)) : [],
      repeatMode: repeatMode,
      savedAt: Date(), radioAnchor: radioAnchor))
  }

  /// Abertura do app: volta a faixa/fila/posição da última sessão, PAUSADA (nada toca sozinho).
  fileprivate func restoreLastSession() {
    guard currentTrack == nil, let s = LastSessionStore.load(), !s.queue.isEmpty else { return }
    guard !MusicStyle.hidden(s.track) else { return }
    var q = s.queue.filter { !MusicStyle.hidden($0) }
    var idx = s.index
    if !(q.indices.contains(idx) && q[idx].id == s.track.id) {
      if let i = q.firstIndex(where: { $0.id == s.track.id }) { idx = i } else { q.insert(s.track, at: 0); idx = 0 }
    }
    suppressShuffleHook = true
    shuffleEnabled = s.shuffle
    suppressShuffleHook = false
    repeatMode = s.repeatMode ?? .off
    queue = q
    originalQueue = s.shuffle ? s.originalQueue.filter { !MusicStyle.hidden($0) } : []
    currentIndex = idx
    radioAnchor = s.radioAnchor ?? (q[idx].radioGenre == nil ? nil : q[idx])
    contextTitle = s.context
    let track = q[idx]
    LibraryStore.shared.register(track)
    let pos = max(0, s.position)
    pendingResumePosition = pos
    currentTrack = track
    isPlaying = false
    isLoading = false
    currentTime = pos
    duration = track.duration
    currentArtwork = ArtworkStore.shared.url(for: track)
    // Capa, paleta e arte da tela de bloqueio já prontas quando a pessoa tocar em play.
    Task { @MainActor [weak self] in self?.beginArtworkPipeline(for: track) }
  }

  /// "Continuar ouvindo" da Início: continua a última sessão da posição em que parou.
  func continueLastSession() {
    if currentTrack == nil {
      if let s = LastSessionStore.load() { play(s.track, in: s.queue.isEmpty ? [s.track] : s.queue) }
      return
    }
    // A sessão restaurada (ou pausada) continua da posição; se já está tocando, abre o Tocando agora.
    if player != nil, currentIndex + 1 == queue.count, let track = currentTrack {
      let gen = playGen
      Task { await appendRadio(for: track, expectedGen: gen) }
    }
    if isPlaying { AppModel.shared.openPlayer() } else { togglePlayPause() }
  }

  /// Pausado há muito tempo (ou o item falhou): resolve o stream de novo e continua da MESMA posição.
  fileprivate func refreshStreamAndResume() {
    guard let track = currentTrack else { return }
    let pos = livePosition()
    let gen = playGen
    isLoading = true
    resumeTask?.cancel()
    resumeTask = Task { [weak self] in
      guard let self else { return }
      let ok = await self.reconnectStream(track: track, at: pos, gen: gen)
      if !ok, !Task.isCancelled, self.playGen == gen {
        self.failPlayback()
      }
    }
  }

  /// Invalida o stream, resolve de novo e recomeça de `position`. false = não deu (o chamador mostra o erro).
  @discardableResult
  fileprivate func reconnectStream(track: Track, at position: Double, gen: Int) async -> Bool {
    if let local = OfflineReserve.shared.url(for: track), playGen == gen {
      pendingFallbackURL = nil
      currentBitrateLabel = L("Reserva offline")
      beginAVPlayback(asset: AVURLAsset(url: local), track: track, resumeAt: position)
      return true
    }
    guard !localOnly, let vid = track.videoId ?? currentTrack?.videoId, vid.count == 11 else { return false }
    await MusicEngine.shared.reportStreamFailed(videoId: vid)
    guard let fresh = await MusicEngine.shared.resolveStream(videoId: vid) else { return false }
    guard !Task.isCancelled, playGen == gen, currentTrack?.id == track.id else { return true }
    currentBitrateLabel = fresh.audioOnly ? L("AAC · {0} kbps", max(96, fresh.bitrate / 1000)) : L("AAC · Estéreo")
    pendingFallbackURL = fresh.audioOnly ? fresh.fallbackURL : nil
    let asset = fresh.headers.isEmpty
      ? AVURLAsset(url: fresh.url)
      : AVURLAsset(url: fresh.url, options: ["AVURLAssetHTTPHeaderFieldsKey": fresh.headers])
    beginAVPlayback(asset: asset, track: track, resumeAt: position)
    return true
  }

  fileprivate func failPlayback() {
    shouldFadeInNext = false
    cancelFadeOut()
    isLoading = false
    isPlaying = false
    markPaused()
    errorToast = L("Não foi possível tocar esta música agora.")
    updateNowPlaying()
  }

  /// "Fim da faixa" antes da hora (posição < duração − 8 s, duração > 30 s): NÃO avança. Resolve o stream de novo e continua
  /// da posição (no máximo 2 tentativas por faixa); se falhar, pausa e mostra o erro. true = tratado aqui.
  fileprivate func handleEarlyEnd(item: AVPlayerItem, track: Track, gen: Int) -> Bool {
    // Podcasts (MP3 VBR / inserção dinâmica de anúncios) frequentemente têm duração estimada diferente da real:
    // nunca tratar o fim natural de um episódio como erro de stream do YouTube.
    guard track.sourceService != "Podcast", track.sourceService != "Radio" else { return false }
    guard !LibraryStore.shared.isDownloaded(track), (item.asset as? AVURLAsset)?.url.isFileURL != true else { return false }
    let pos = livePosition()
    var d = effectiveDuration(item) ?? 0
    if !(d.isFinite && d > 30) { d = track.duration }
    guard d > 30, pos.isFinite, pos < d - 8 else { return false }
    let tries = earlyEndRetries[track.id, default: 0]
    guard tries < 2 else {
      failPlayback()
      return true
    }
    earlyEndRetries[track.id] = tries + 1
    isLoading = true
    resumeTask?.cancel()
    resumeTask = Task { [weak self] in
      guard let self else { return }
      let ok = await self.reconnectStream(track: track, at: pos, gen: gen)
      if !ok, !Task.isCancelled, self.playGen == gen { self.failPlayback() }
    }
    return true
  }
}
