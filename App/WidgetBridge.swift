import Combine
import SwiftUI
import UIKit
import WidgetKit

/// Executa no app os comandos dos botões do widget (ver Shared/LumeWidgetShared.swift).
@MainActor
enum LumeRemoteControl {
  enum Command { case toggle, next, previous }

  static func run(_ command: Command) {
    let player = AudioPlayer.shared
    switch command {
    case .toggle:
      if player.currentTrack == nil { playLast() } else { player.togglePlayPause() }
    case .next:
      if player.currentTrack == nil { playLast() } else { player.nextTrack() }
    case .previous:
      if player.currentTrack == nil { playLast() } else { player.previousTrack() }
    }
  }

  /// App recém-aberto pelo widget, sem faixa na fila: toca a última que o widget mostra.
  private static func playLast() {
    if let t = LibraryStore.shared.recentTracks.first {
      AudioPlayer.shared.play(t)
    } else if let d = WidgetStore.read(), let vid = d.videoId, !vid.isEmpty {
      AudioPlayer.shared.play(Track(id: d.trackId ?? vid, videoId: vid, title: d.title, artist: d.artist, artworkURL: d.artworkURL ?? ""))
    }
  }
}

/// Publica a música atual para o widget (JSON + capa reduzida no App Group) e pede a atualização da linha do tempo.
/// Sem App Group (LiveContainer) não faz nada.
@MainActor
final class WidgetBridge {
  static let shared = WidgetBridge()

  private var cancellables = Set<AnyCancellable>()
  private var pushTask: Task<Void, Never>?
  private var lastCoverKey: String?
  private var lastWritten: WidgetNowPlaying?
  private var started = false

  func start() {
    guard !started, LumeGroup.containerURL != nil else { return }
    started = true
    lastWritten = WidgetStore.read()
    lastCoverKey = lastWritten?.coverKey
    syncStrings(reload: false)
    LanguageManager.shared.$resolvedCode
      .dropFirst()
      .removeDuplicates()
      .sink { [weak self] _ in
        MainActor.assumeIsolated { self?.syncStrings(reload: true) }
      }
      .store(in: &cancellables)
    let p = AudioPlayer.shared
    Publishers.CombineLatest3(p.$currentTrack, p.$isPlaying, p.$currentArtwork)
      .debounce(for: .milliseconds(600), scheduler: RunLoop.main)
      .sink { [weak self] track, playing, art in
        MainActor.assumeIsolated { self?.push(track: track, playing: playing, artwork: art) }
      }
      .store(in: &cancellables)
    refreshInstalledKinds()
    NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
      MainActor.assumeIsolated { self?.refreshInstalledKinds() }
    }
    // Primeira vez (nada gravado ainda): mostra a última música ouvida, pausada.
    if lastWritten == nil, p.currentTrack == nil, let t = LibraryStore.shared.recentTracks.first {
      push(track: t, playing: false, artwork: "")
    }
  }

  func syncStrings(reload: Bool = true) {
    WidgetStore.writeStrings(WidgetStrings(
      nothingPlaying: L("Nada tocando"),
      openHint: L("Abra o Lume Music e escolha uma música."),
      openShort: L("Abra o Lume Music"),
      nowPlayingTitle: L("Tocando agora"),
      placeholderTitle: L("Nome da música"),
      placeholderArtist: L("Artista"),
      toggleLabel: L("Tocar ou pausar"),
      nextLabel: L("Próxima música"),
      previousLabel: L("Música anterior")
    ))
    if reload { WidgetCenter.shared.reloadAllTimelines() }
  }

  private func push(track: Track?, playing: Bool, artwork: String) {
    // Sem faixa: mantém a última que foi gravada ("ou a última tocada").
    guard let t = track else { return }
    let art = artwork.isEmpty ? ArtworkStore.shared.url(for: t) : artwork
    let key = t.id + "|" + art
    pushTask?.cancel()
    pushTask = Task { [weak self] in
      guard let self else { return }
      var colorA = self.lastWritten?.colorA
      var colorB = self.lastWritten?.colorB
      var vinylKey = self.lastWritten?.vinylKey
      var tapeKey = self.lastWritten?.tapeKey
      var tapeAspect = self.lastWritten?.tapeAspect
      let needsArt = key != self.lastCoverKey
        || (vinylKey != key && self.wantsVinyl) || (tapeKey != key && self.wantsTape)
      if needsArt {
        // Capa quadrada (a real, ou a arte padrão do Lume quando não há nenhuma).
        var cover: UIImage?
        if !art.isEmpty, let img = await ImagePipeline.shared.image(art, maxPixel: 800) {
          let l = art.lowercased()
          cover = (l.contains("ytimg.com") || l.contains("img.youtube.com")) ? NowPlayingArt.squareCrop(img, maxSide: 800) : img
        }
        if Task.isCancelled { return }
        let base = cover ?? DefaultCoverArt.image(title: t.title, artist: t.artist)
        if key != self.lastCoverKey {
          let jpeg = await Self.coverData(base)
          if Task.isCancelled { return }
          WidgetStore.writeCover(jpeg)
          self.lastCoverKey = key
          vinylKey = nil
          tapeKey = nil
          if !art.isEmpty {
            let pal = await ArtworkColorExtractor.shared.palette(for: art)
            colorA = Self.hex(pal.vibrant)
            colorB = Self.hex(pal.vibrant2)
          } else {
            colorA = Self.hex(Theme.rose)
            colorB = Self.hex(Theme.lavender)
          }
        }
        let wantV = self.wantsVinyl, wantT = self.wantsTape
        if (wantV && vinylKey != key) || (wantT && tapeKey != key) {
          let edition = LibraryStore.shared.vinylEdition
          let style = LibraryStore.shared.cassetteStyle
          let title = t.title, artist = t.artist
          let made = await Task.detached(priority: .utility) { () -> (Data?, Data?, Double?) in
            var v: Data?
            var tp: Data?
            var asp: Double?
            if wantV { v = LockScreenArtwork.renderVinylWidget(cover: base, edition: edition, side: 600).pngData() }
            if wantT {
              let img = LockScreenArtwork.renderTapeWidget(cover: base, title: title, artist: artist, style: style, side: 600)
              tp = img.pngData()
              asp = Double(img.size.width / max(1, img.size.height))
            }
            return (v, tp, asp)
          }.value
          if Task.isCancelled { return }
          if wantV, let d = made.0 { WidgetStore.writeVinyl(d); vinylKey = key }
          if wantT, let d = made.1 { WidgetStore.writeTape(d); tapeKey = key; tapeAspect = made.2 }
        }
      }
      let value = WidgetNowPlaying(title: t.title, artist: t.artist, isPlaying: playing,
                                   videoId: t.videoId, trackId: t.id, artworkURL: art.isEmpty ? nil : art, coverKey: key,
                                   colorA: colorA, colorB: colorB, vinylKey: vinylKey, tapeKey: tapeKey, tapeAspect: tapeAspect)
      self.syncStrings(reload: false)
      guard value != self.lastWritten else { return }
      WidgetStore.write(value)
      self.lastWritten = value
      WidgetCenter.shared.reloadAllTimelines()
    }
  }

  /// Quais widgets de imagem estão na tela do aparelho (só desenhamos o disco/fita se alguém usa). Atualizado a cada push.
  private var wantsVinyl = true
  private var wantsTape = true

  func refreshInstalledKinds() {
    WidgetCenter.shared.getCurrentConfigurations { [weak self] result in
      guard case .success(let infos) = result else { return }
      let kinds = Set(infos.map(\.kind))
      Task { @MainActor [weak self] in
        guard let self else { return }
        let v = kinds.contains(WidgetStore.kindVinyl)
        let t = kinds.contains(WidgetStore.kindTape)
        // Recém-instalado e sem imagem para a faixa atual: redesenha agora.
        let changed = (v && !self.wantsVinyl) || (t && !self.wantsTape)
        self.wantsVinyl = v
        self.wantsTape = t
        if changed || (v && WidgetStore.vinylPath() == nil) || (t && WidgetStore.tapePath() == nil) {
          let p = AudioPlayer.shared
          if let tr = p.currentTrack { self.push(track: tr, playing: p.isPlaying, artwork: p.currentArtwork) }
        }
      }
    }
  }

  private static func hex(_ c: Color) -> String {
    var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
    UIColor(c).getRed(&r, green: &g, blue: &b, alpha: &a)
    func h(_ v: CGFloat) -> Int { max(0, min(255, Int((v * 255).rounded()))) }
    return String(format: "%02X%02X%02X", h(r), h(g), h(b))
  }

  /// Capa em 600 px, JPEG.
  private static func coverData(_ img: UIImage) async -> Data? {
    await Task.detached(priority: .utility) {
      let side: CGFloat = 600
      let longest = max(img.size.width, img.size.height)
      guard longest > side else { return img.jpegData(compressionQuality: 0.85) }
      let k = side / longest
      let size = CGSize(width: img.size.width * k, height: img.size.height * k)
      let fmt = UIGraphicsImageRendererFormat.default()
      fmt.scale = 1
      let out = UIGraphicsImageRenderer(size: size, format: fmt).image { _ in img.draw(in: CGRect(origin: .zero, size: size)) }
      return out.jpegData(compressionQuality: 0.85)
    }.value
  }
}

/// Liga as extras 5.2 (backup da biblioteca, ListenBrainz, widget) a partir de um único ponto no LumeMusicApp.
@MainActor
enum LumeExtras {
  static func start() {
    LibraryBackupService.shared.start()
    ListenBrainzService.shared.start()
    WidgetBridge.shared.start()
  }

  /// Depois que o painel foi consultado e o teste/acesso foi resolvido na abertura.
  static func accessReady() {
    LibraryBackupService.shared.accessReady()
  }
}

/// Textos da galeria de widgets / atalhos (usados em LumeWidget/Localizable.xcstrings, gerado por
/// scripts/gen_widget_xcstrings.py). Marcados aqui só para o extrator manter as traduções no i18n/.
enum WidgetGalleryText {
  static let keys = [
    N("Tocando agora"), N("A música atual do Lume Music, com os controles."),
    N("Vinil"), N("A capa no selo de um disco de vinil, com os controles."),
    N("Fita K7"), N("Uma fita K7 com a música atual e os controles."),
    N("Tocar ou pausar"), N("Toca ou pausa a música do Lume Music."),
    N("Próxima música"), N("Pula para a próxima música do Lume Music."),
    N("Música anterior"), N("Volta para a música anterior do Lume Music."),
  ]
}
