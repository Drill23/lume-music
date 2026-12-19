import AVKit
import MediaPlayer
import SwiftUI

/// Full-screen Now Playing — ambient mesh from the artwork, a capa como estrela e quatro palcos
/// (Capa, Vinil, K7 e Ondas 3D, trocados pela linha dos pontinhos) mais o modo Letra (botão do rodapé).
struct NowPlayingView: View {
  @ObservedObject private var app = AppModel.shared
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared

  @State private var showQueue = false
  @State private var showOptions = false
  @State private var showSuggestions = false
  @State private var suggestions: TrackSuggestions?
  @State private var dragY: CGFloat = 0
  /// Quantas vezes o player abriu com a dica "deslize para trocar" (some depois das primeiras vezes ou do 1º deslize).
  @AppStorage("lume.playerSwipeHintCount") private var swipeHintCount = 0
  @State private var showSwipeHint = false

  private var mode: PlayerSurfaceTab { app.playerTab }

  /// Palcos que o deslize alterna (o Letra tem botão próprio no rodapé).
  private static let swipeStyles: [PlayerSurfaceTab] = [.artwork, .vinyl, .cassette]

  @State private var studioPick: Track?
  @State private var classic = false
  var body: some View {
    if !classic && mode != .lyrics && player.currentTrack != nil && !app.debugOpenQueue {
      StudioView(close: { app.showPlayer = false }, classic: { classic = true }, pick: { studioPick = $0 })
        .sheet(item:$studioPick) { AddToPlaylistSheet(track:$0) }
        .ignoresSafeArea()
        .background(Color.black.ignoresSafeArea())
    } else {
      legacy.onChange(of: player.currentTrack?.id) { _, _ in
        if LibraryStore.shared.stage != nil { classic = false }
      }
    }
  }
  private var legacy: some View {
    ZStack {
      AmbientMeshBackground(
        palette: player.palette,
        artworkURL: player.currentArtwork,
        animate: player.isPlaying && app.showPlayer && dragY == 0
      )
      .clipShape(RoundedRectangle(cornerRadius: dragY > 2 ? 38 : 0, style: .continuous))
      .ignoresSafeArea()

      GeometryReader { geo in
        // iPhone SE / mini em modo compacto: espaços e botões menores, o rodapé nunca é cortado.
        let tight = geo.size.height < 690
        VStack(spacing: 0) {
          topBar
            .padding(.horizontal, 20)
            .padding(.top, 6)
            .contentShape(Rectangle())
            .gesture(dismissDrag)

          StageSwipeHost(
            styles: Self.swipeStyles,
            current: app.playerStyle,
            enabled: mode != .lyrics && player.currentTrack != nil,
            caption: styleCaption,
            onSelect: { selectStyle($0) },
            onDismissChanged: { dismissChanged($0) },
            onDismissEnded: { h, predicted in dismissEnded(h, predicted: predicted) }
          ) {
            stage
          }
          .padding(.top, 6)

          controls(tight: tight)
            .padding(.horizontal, 24)
            .padding(.top, 6)
            .padding(.bottom, 8)
            .zIndex(10)
        }
        .frame(width: geo.size.width, height: geo.size.height)
      }
    }
    .offset(y: dragY)
    .scaleEffect(1 - min(dragY, 300) / 3000, anchor: .top)
    .background(Color.black.opacity(dragY > 0 ? max(0.0, 0.55 - Double(dragY) / 500.0) : 0).ignoresSafeArea())
    .animation(.spring(response: 0.36, dampingFraction: 0.88), value: mode)
    .sheet(isPresented: $showQueue) {
      QueueSheet()
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(.ultraThinMaterial)
    }
    .sheet(isPresented: $showOptions) {
      PlayerOptionsSheet()
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(.ultraThinMaterial)
    }
    .sheet(isPresented: $showSuggestions) {
      Group {
        if let suggestions {
          SuggestionsSheet(suggestions: suggestions, currentTitle: player.currentTrack?.title ?? "")
        } else {
          ProgressView()
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
      }
      .presentationDetents([.medium, .large])
      .presentationDragIndicator(.visible)
      .presentationBackground(.ultraThinMaterial)
    }
    // Sugestões: só recarrega quando a faixa muda (debounce de 600 ms para não disparar a cada "próxima" rápido).
    .task(id: player.currentTrack?.id) {
      suggestions = nil
      guard let track = player.currentTrack else { return }
      try? await Task.sleep(for: .milliseconds(600))
      guard !Task.isCancelled else { return }
      let found = await SuggestionsService.shared.suggestions(for: track)
      guard !Task.isCancelled, player.currentTrack?.id == track.id else { return }
      withAnimation(.easeOut(duration: 0.2)) { suggestions = found }
      if found == nil { showSuggestions = false }
    }
    .statusBarHidden(false)
    .onAppear {
      if app.debugOpenQueue { app.debugOpenQueue = false; showQueue = true }
      // Dica "toque para trocar": só nas primeiras aberturas (decidida ao abrir, para não sumir no meio da tela).
      showSwipeHint = swipeHintCount < 4
      swipeHintCount += 1
    }
  }

  // MARK: Fechar arrastando

  private func dismissChanged(_ height: CGFloat) {
    if height > 0 { dragY = height }
  }

  private func dismissEnded(_ height: CGFloat, predicted: CGFloat) {
    if height > 120 || predicted > 320 {
      Haptics.light()
      app.showPlayer = false
    } else {
      withAnimation(.spring(response: 0.32, dampingFraction: 0.82)) { dragY = 0 }
    }
  }

  private var dismissDrag: some Gesture {
    DragGesture(minimumDistance: 12)
      .onChanged { v in dismissChanged(v.translation.height) }
      .onEnded { v in dismissEnded(v.translation.height, predicted: v.predictedEndTranslation.height) }
  }

  // MARK: Top bar

  private static func norm(_ s: String) -> String {
    s.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil)
      .trimmingCharacters(in: .whitespacesAndNewlines)
  }

  /// De onde a música está tocando: legenda pequena + nome da origem. O contexto do player é só um texto
  /// (título da lista), então o tipo é deduzido por ele: prefixo conhecido, playlist da biblioteca, álbum ou artista da faixa.
  private var origin: (kicker: String, name: String) {
    guard let track = player.currentTrack else { return (L("TOCANDO AGORA"), "") }
    let raw = player.contextTitle.trimmingCharacters(in: .whitespacesAndNewlines)
    if !raw.isEmpty {
      let n = Self.norm(raw)
      if raw.hasPrefix("Rádio · ") {
        return (L("TOCANDO DA RÁDIO"), String(raw.dropFirst("Rádio · ".count)))
      }
      if raw.hasPrefix("Parecidas com ") {
        return (L("TOCANDO DA RÁDIO"), player.contextDisplay)
      }
      if raw.hasPrefix("Mix · ") {
        return (L("TOCANDO DO MIX"), L(String(raw.dropFirst("Mix · ".count))))
      }
      if n == Self.norm("Curtidas") || n == Self.norm(L("Curtidas")) {
        return (L("TOCANDO DOS SEUS FAVORITOS"), player.contextDisplay)
      }
      if n == Self.norm("Baixadas") || n == Self.norm(L("Baixadas")) {
        return (L("TOCANDO DAS BAIXADAS"), player.contextDisplay)
      }
      if store.playlists.contains(where: { Self.norm($0.name) == n }) {
        return (L("TOCANDO DA PLAYLIST"), raw)
      }
      if !track.album.isEmpty, Self.norm(track.album) == n {
        return (L("TOCANDO DO ÁLBUM"), raw)
      }
      if n == Self.norm(LibraryStore.mainArtist(track.artist)) || n == Self.norm(track.artist) {
        return (L("TOCANDO DO ARTISTA"), raw)
      }
      if track.sourceService == "Podcast" {
        return (L("TOCANDO DO PODCAST"), player.contextDisplay)
      }
      if raw.hasPrefix("Top ") || raw.hasPrefix("Em alta") {
        return (L("TOCANDO DAS PARADAS"), player.contextDisplay)
      }
      // Contexto desconhecido: mostra o nome dele, mas nunca repetindo o título da música.
      if n != Self.norm(track.title) { return (L("TOCANDO AGORA"), player.contextDisplay) }
    }
    // Sem contexto: o álbum só se for diferente do título da música; senão o artista.
    if !track.album.isEmpty, Self.norm(track.album) != Self.norm(track.title) {
      return (L("TOCANDO AGORA"), track.album)
    }
    return (L("TOCANDO AGORA"), track.artist)
  }

  private var topBar: some View {
    let o = origin
    return VStack(spacing: 10) {
      Capsule().fill(Theme.text.opacity(0.28)).frame(width: 40, height: 5)
      ZStack {
        VStack(spacing: 1) {
          Text(o.kicker)
            .font(Theme.font(10.5, .semibold))
            .tracking(1.2)
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
            .minimumScaleFactor(0.75)
          if !o.name.isEmpty {
            Text(o.name)
              .font(Theme.font(14, .semibold))
              .foregroundStyle(Theme.text)
              .lineLimit(1)
              .minimumScaleFactor(0.85)
          }
        }
        .padding(.horizontal, 58)
        .frame(maxWidth: .infinity)

        HStack {
          GlassIconButton(systemName: "chevron.down", size: 42) {
            app.showPlayer = false
          }
          .accessibilityLabel(L("Fechar player"))
          Spacer()
          GlassIconButton(systemName: "ellipsis", size: 42) { showOptions = true }
            .accessibilityLabel(L("Opções"))
        }
      }
    }
  }

  // MARK: Stage

  private var styleCaption: String {
    let label = app.playerStyle.label
    return showSwipeHint ? L("{0} · toque para trocar", label) : label
  }

  private func selectStyle(_ s: PlayerSurfaceTab) {
    guard s != app.playerStyle else { return }
    Haptics.selection()
    showSwipeHint = false
    swipeHintCount = 99
    withAnimation(.spring(response: 0.42, dampingFraction: 0.84)) {
      app.playerStyle = s   // o didSet já leva o playerTab junto (e grava a mesma preferência de sempre)
    }
  }

  @ViewBuilder
  private var stage: some View {
    ZStack {
      if let track = player.currentTrack {
        switch mode {
        case .artwork: ArtworkStage(track: track).transition(StageTransition())
        case .vinyl: TurntableStage(track: track).transition(StageTransition())
        case .cassette: CassetteStage(track: track).transition(StageTransition())
        case .waves: WavesStage(track: track).transition(StageTransition())
        case .lyrics: LyricsStage().transition(StageTransition())
        }
      } else {
        EmptyStateView(icon: "music.note", title: L("Nada tocando"), message: L("Escolha uma música para começar."))
      }
    }
  }

  // MARK: Controls

  private func controls(tight: Bool) -> some View {
    VStack(spacing: tight ? 8 : (mode == .lyrics ? 14 : 18)) {
      if let track = player.currentTrack { metadata(track) }
      ProgressScrubber()
      transport(tight: tight)
      if mode != .lyrics {
        VolumeRow()
      }
      bottomRow
    }
  }

  private func metadata(_ track: Track) -> some View {
    HStack(alignment: .center, spacing: 12) {
      if mode == .lyrics {
        TrackArtwork(track: track, cornerRadius: 8, maxPixel: 160)
          .frame(width: 48, height: 48)
      }
      VStack(alignment: .leading, spacing: 3) {
        Text(track.title)
          .font(Theme.font(mode == .lyrics ? 17 : 25, .bold))
          .foregroundStyle(Theme.text)
          .lineLimit(1)
          .minimumScaleFactor(0.8)
        if track.sourceService == "Radio", let liveTitle = player.liveRadioNowPlaying, !liveTitle.isEmpty {
          HStack(spacing: 6) {
            Circle().fill(Theme.rose).frame(width: 7, height: 7)
            RadioMarqueeText(
              text: L("Tocando agora: {0}", liveTitle),
              font: Theme.font(mode == .lyrics ? 13.5 : 15, .semibold),
              color: Theme.rose
            )
          }
          .padding(.vertical, 2)
        } else if track.sourceService == "Radio" {
          // Rádio ao vivo: o artista não tem página, então sem chevron nem toque.
          Text(track.artist)
            .font(Theme.font(mode == .lyrics ? 14 : 19))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
        } else {
          Button {
            app.navigateFromPlayer(.artist(LibraryStore.mainArtist(track.artist), nil))
          } label: {
            HStack(spacing: 4) {
              Text(track.artist)
                .font(Theme.font(mode == .lyrics ? 14 : 19))
                .foregroundStyle(Theme.secondary)
                .lineLimit(1)
              Image(systemName: "chevron.right")
                .font(.system(size: mode == .lyrics ? 10 : 12, weight: .bold))
                .foregroundStyle(Theme.secondary.opacity(0.8))
            }
          }
          .buttonStyle(.plain)
        }
      }
      Spacer(minLength: 8)
      let fav = store.isFavorite(track.id)
      Button {
        store.toggleFavorite(track)
      } label: {
        Image(systemName: fav ? "heart.fill" : "heart")
          .font(.system(size: 25, weight: .regular))
          .foregroundStyle(fav ? Theme.rose : Theme.text)
          .symbolEffect(.bounce, value: fav)
          .frame(width: 44, height: 44)
          .contentShape(Rectangle())
      }
      .buttonStyle(PressableStyle(scale: 0.86))
      .accessibilityLabel(L("Curtir"))
    }
  }

  private func transport(tight: Bool) -> some View {
    let playSize: CGFloat = tight ? 66 : (mode == .lyrics ? 70 : 78)
    let isPodcast = player.currentTrack?.sourceService == "Podcast"
    return HStack {
      Button { player.shuffleEnabled.toggle(); Haptics.selection() } label: {
        Image(systemName: "shuffle")
          .font(.system(size: 15, weight: .semibold))
          .foregroundStyle(player.shuffleEnabled ? Theme.accent : Theme.tertiary)
          .frame(width: 40, height: 44)
      }
      Spacer()
      Button {
        if isPodcast {
          Haptics.light()
          player.seek(to: max(0, PlaybackClock.shared.currentTime - 15))
        } else {
          player.previousTrack()
        }
      } label: {
        Image(systemName: isPodcast ? "gobackward.15" : "backward.fill")
          .font(.system(size: isPodcast ? 30 : 34, weight: .semibold))
          .foregroundStyle(Theme.text)
          .frame(width: 60, height: 56)
      }
      .buttonStyle(PressableStyle(scale: 0.82))
      Spacer()
      Button { player.togglePlayPause() } label: {
        ZStack {
          Circle().fill(Color.white)
          if player.isLoading {
            ProgressView().controlSize(.large).tint(Theme.onPrism)
          } else {
            Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
              .font(.system(size: playSize * 0.42, weight: .bold))
              .foregroundStyle(Theme.onPrism)
              .contentTransition(.symbolEffect(.replace.downUp))
              .offset(x: player.isPlaying ? 0 : 2)
          }
        }
        .frame(width: playSize, height: playSize)
        .shadow(color: .black.opacity(0.28), radius: 14, y: 6)
      }
      .buttonStyle(PressableStyle(scale: 0.92))
      Spacer()
      Button {
        if isPodcast {
          Haptics.light()
          let target = PlaybackClock.shared.currentTime + 30
          player.seek(to: PlaybackClock.shared.duration > 0 ? min(PlaybackClock.shared.duration, target) : target)
        } else {
          player.nextTrack()
        }
      } label: {
        Image(systemName: isPodcast ? "goforward.30" : "forward.fill")
          .font(.system(size: isPodcast ? 30 : 34, weight: .semibold))
          .foregroundStyle(Theme.text)
          .frame(width: 60, height: 56)
      }
      .buttonStyle(PressableStyle(scale: 0.82))
      Spacer()
      Button { player.repeatMode = player.repeatMode.next; Haptics.selection() } label: {
        Image(systemName: player.repeatMode.icon)
          .font(.system(size: 15, weight: .semibold))
          .foregroundStyle(player.repeatMode == .off ? Theme.tertiary : Theme.accent)
          .frame(width: 40, height: 44)
      }
    }
    .environment(\.layoutDirection, .leftToRight)
  }

  // MARK: Rodapé (Letra · Saída · Sugestões · Fila), cada coisa num lugar só

  private func footerLabel(icon: String, title: String, active: Bool = false) -> some View {
    VStack(spacing: 3) {
      Image(systemName: icon)
        .font(.system(size: 20, weight: .semibold))
        .frame(height: 26)
      Text(title)
        .font(Theme.font(11, .medium))
        .lineLimit(1)
        .minimumScaleFactor(0.8)
    }
    .foregroundStyle(active ? Theme.accent : Theme.secondary)
    .frame(maxWidth: .infinity)
    .frame(height: 46)
    .contentShape(Rectangle())
  }

  private var bottomRow: some View {
    HStack(spacing: 0) {
      Button {
        Haptics.selection()
        app.playerTab = mode == .lyrics ? app.playerStyle : .lyrics
      } label: {
        footerLabel(icon: mode == .lyrics ? "quote.bubble.fill" : "quote.bubble", title: L("Letra"), active: mode == .lyrics)
      }
      .buttonStyle(PressableStyle(scale: 0.92))

      VStack(spacing: 3) {
        AirPlayButton()
          .frame(maxWidth: .infinity)
          .frame(height: 26)
        Text(L("Saída"))
          .font(Theme.font(11, .medium))
          .lineLimit(1)
          .minimumScaleFactor(0.8)
          .foregroundStyle(Theme.secondary)
          .contentShape(Rectangle())
          .onTapGesture { AirPlayRouter.present() }
      }
      .frame(maxWidth: .infinity)
      .frame(height: 46)

      if player.sleepRemainingSeconds > 0 {
        Button { showOptions = true; Haptics.light() } label: {
          VStack(spacing: 3) {
            Image(systemName: "moon.zzz.fill")
              .font(.system(size: 20, weight: .semibold))
              .frame(height: 26)
            Text(Theme.formatTime(Double(player.sleepRemainingSeconds)))
              .font(Theme.font(11, .semibold))
              .monospacedDigit()
              .lineLimit(1)
          }
          .foregroundStyle(Theme.accent)
          .frame(maxWidth: .infinity)
          .frame(height: 46)
          .contentShape(Rectangle())
        }
        .buttonStyle(PressableStyle(scale: 0.92))
      }

      Button { showSuggestions = true; Haptics.light() } label: {
        footerLabel(icon: "sparkles", title: L("Sugestões"))
      }
      .buttonStyle(PressableStyle(scale: 0.92))
      .disabled(suggestions == nil)
      .opacity(suggestions == nil ? 0.4 : 1)
      .accessibilityLabel(L("Sugestões de músicas"))

      Button { showQueue = true; Haptics.light() } label: {
        footerLabel(icon: "list.bullet", title: L("Fila"))
      }
      .buttonStyle(PressableStyle(scale: 0.92))
    }
    .environment(\.layoutDirection, .leftToRight)
  }
}

// MARK: - Palco + linha dos pontinhos (troca Capa · Vinil · K7)

/// Envolve o palco atual. O deslize horizontal sobre o palco continua sendo dos palcos (na Capa: próxima/anterior faixa).
/// O estilo troca pela linha dos pontinhos: toque num pontinho, toque no nome (avança) ou deslizar na própria linha.
/// Arrastar para baixo (palco ou linha) fecha a tela, como na barra do topo.
private struct StageSwipeHost<Content: View>: View {
  let styles: [PlayerSurfaceTab]
  let current: PlayerSurfaceTab
  let enabled: Bool
  let caption: String
  let onSelect: (PlayerSurfaceTab) -> Void
  let onDismissChanged: (CGFloat) -> Void
  let onDismissEnded: (CGFloat, CGFloat) -> Void
  @ViewBuilder let content: () -> Content

  @State private var axis: Axis?

  private var index: Int { styles.firstIndex(of: current) ?? 0 }

  var body: some View {
    VStack(spacing: 0) {
      content()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        // Só o vertical (fechar). Gestos dos palcos (faixa, vinil, pitch) são dos filhos e têm prioridade.
        .gesture(verticalDismiss, including: enabled ? .all : .none)
      if enabled { pager }
    }
  }

  private var verticalDismiss: some Gesture {
    DragGesture(minimumDistance: 14)
      .onChanged { v in
        let t = v.translation
        if axis == nil { axis = abs(t.width) > abs(t.height) ? .horizontal : .vertical }
        if axis == .vertical { onDismissChanged(t.height) }
      }
      .onEnded { v in
        let ax = axis
        axis = nil
        if ax == .vertical { onDismissEnded(v.translation.height, v.predictedEndTranslation.height) }
      }
  }

  /// Deslizar na linha: horizontal troca o estilo, vertical para baixo fecha.
  private var rowSwipe: some Gesture {
    DragGesture(minimumDistance: 14)
      .onChanged { v in
        let t = v.translation
        if axis == nil { axis = abs(t.width) > abs(t.height) ? .horizontal : .vertical }
        if axis == .vertical { onDismissChanged(t.height) }
      }
      .onEnded { v in
        let ax = axis
        axis = nil
        if ax == .horizontal {
          let w = v.translation.width
          let pw = v.predictedEndTranslation.width
          if (w < -40 || (w < -20 && pw < -140)), index < styles.count - 1 {
            onSelect(styles[index + 1])
          } else if (w > 40 || (w > 20 && pw > 140)), index > 0 {
            onSelect(styles[index - 1])
          }
        } else {
          onDismissEnded(v.translation.height, v.predictedEndTranslation.height)
        }
      }
  }

  private var pager: some View {
    HStack(spacing: 6) {
      HStack(spacing: 0) {
        ForEach(styles) { s in
          let on = s == current
          Button { onSelect(s) } label: {
            Group {
              if on {
                Capsule().fill(Theme.prism).frame(width: 18, height: 5)
              } else {
                Circle().fill(Theme.text.opacity(0.3)).frame(width: 5, height: 5)
              }
            }
            .padding(.horizontal, 6)
            .frame(minWidth: 28, minHeight: 40)
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
        }
      }
      .animation(.spring(response: 0.35, dampingFraction: 0.8), value: current)
      // Toque no nome do estilo: avança para o próximo (volta ao primeiro depois do último).
      Button { onSelect(styles[(index + 1) % styles.count]) } label: {
        Text(caption)
          .font(Theme.font(12.5, .medium))
          .foregroundStyle(Theme.secondary)
          .lineLimit(1)
          .contentTransition(.opacity)
          .animation(.easeInOut(duration: 0.2), value: caption)
          .frame(maxWidth: .infinity, minHeight: 40, alignment: .leading)
          .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
    }
    .padding(.horizontal, 20)
    .frame(maxWidth: .infinity, minHeight: 40)
    .contentShape(Rectangle())
    .gesture(rowSwipe)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(L("Estilo do Tocando agora"))
    .accessibilityValue(current.label)
    .accessibilityAdjustableAction { dir in
      let i = index + (dir == .increment ? 1 : -1)
      if styles.indices.contains(i) { onSelect(styles[i]) }
    }
  }
}

// MARK: - Progress scrubber (bolinha que cresce ao arrastar)

struct ProgressScrubber: View {
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var clock = PlaybackClock.shared
  @State private var scrubbing = false
  @State private var value: Double = 0

  var body: some View {
    let total = max(1, clock.duration)
    let cur = scrubbing ? value : clock.currentTime
    let frac = min(1, max(0, cur / total))
    VStack(spacing: 2) {
      GeometryReader { g in
        if g.size.width <= 1 || g.size.height <= 1 {
          Color.clear
        } else {
          let w = max(1, g.size.width)
          let h: CGFloat = scrubbing ? 9 : 5
          let knob: CGFloat = scrubbing ? 20 : 13
          let knobX = min(max(w * frac, knob / 2), w - knob / 2)
          ZStack(alignment: .leading) {
            Capsule().fill(Theme.text.opacity(0.2))
              .frame(height: h)
            Capsule().fill(Theme.text.opacity(scrubbing ? 1 : 0.88))
              .frame(width: max(h, w * frac), height: h)
            Circle().fill(Color.white)
              .frame(width: knob, height: knob)
              .shadow(color: .black.opacity(0.3), radius: 3, y: 1)
              .offset(x: knobX - knob / 2)
          }
          .frame(width: w, height: g.size.height, alignment: .leading)
          .contentShape(Rectangle())
          .gesture(
            DragGesture(minimumDistance: 0)
              .onChanged { v in
                if !scrubbing { Haptics.soft(); scrubbing = true }
                value = min(1, max(0, v.location.x / max(1, g.size.width))) * total
              }
              .onEnded { v in
                let target = min(1, max(0, v.location.x / max(1, g.size.width))) * total
                player.seek(to: target)
                value = target
                scrubbing = false
              }
          )
          .animation(.spring(response: 0.25, dampingFraction: 0.8), value: scrubbing)
        }
      }
      .frame(height: 28)

      ZStack {
        HStack {
          Text(Theme.formatTime(cur))
            .monospacedDigit()
            .frame(minWidth: 48, alignment: .leading)
          Spacer(minLength: 0)
          Text("-" + Theme.formatTime(max(0, total - cur)))
            .monospacedDigit()
            .frame(minWidth: 48, alignment: .trailing)
        }
        Text(player.currentBitrateLabel)
          .font(Theme.font(10, .bold))
          .lineLimit(1)
          .minimumScaleFactor(0.7)
          .padding(.horizontal, 6)
          .padding(.vertical, 1.5)
          .overlay(Capsule().stroke(Theme.secondary.opacity(0.55), lineWidth: 0.8))
          .frame(maxWidth: 160)
      }
      .font(Theme.font(12, .medium))
      .foregroundStyle(Theme.secondary)
    }
    .environment(\.layoutDirection, .leftToRight)
  }
}


// MARK: - System volume (MPVolumeView nativo transparente sobre a barra Liquid Glass)

struct VolumeRow: View {
  @StateObject private var volume = SystemVolume()
  @State private var dragging = false

  var body: some View {
    HStack(spacing: 10) {
      Button {
        Haptics.soft()
        volume.step(by: -0.10)
      } label: {
        Image(systemName: "speaker.fill")
          .font(.system(size: 11, weight: .semibold))
          .frame(width: 28, height: 28)
          .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(L("Diminuir volume"))

      GeometryReader { g in
        if g.size.width <= 1 || g.size.height <= 1 {
          Color.clear
        } else {
          let barH: CGFloat = dragging ? 8 : 4
          ZStack(alignment: .leading) {
            Capsule().fill(Theme.text.opacity(0.2))
              .frame(height: barH)
            Capsule().fill(Theme.text.opacity(dragging ? 0.98 : 0.78))
              .frame(width: max(barH, max(1, g.size.width) * CGFloat(volume.level)), height: barH)
              .animation(.easeOut(duration: 0.08), value: volume.level)
            // MPVolumeView real com largura total: recebe o toque/arraste real do usuário no iOS 18–26.
            VolumeViewHost(volume: volume, dragging: $dragging)
              .frame(width: max(1, g.size.width), height: 28)
          }
          .frame(maxWidth: .infinity, maxHeight: .infinity)
          .animation(.spring(response: 0.25, dampingFraction: 0.8), value: dragging)
        }
      }
      .frame(height: 28)

      Button {
        Haptics.soft()
        volume.step(by: 0.10)
      } label: {
        Image(systemName: "speaker.wave.3.fill")
          .font(.system(size: 11, weight: .semibold))
          .frame(width: 28, height: 28)
          .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(L("Aumentar volume"))
    }
    .environment(\.layoutDirection, .leftToRight)
    .foregroundStyle(Theme.secondary)
  }
}

@MainActor
final class SystemVolume: ObservableObject {
  @Published var level: Float = AVAudioSession.sharedInstance().outputVolume
  weak var slider: UISlider?
  private var obs: NSKeyValueObservation?

  init() {
    let session = AVAudioSession.sharedInstance()
    level = session.outputVolume
    obs = session.observe(\.outputVolume, options: [.new]) { [weak self] s, _ in
      let v = s.outputVolume
      Task { @MainActor in self?.level = v }
    }
  }

  func syncFromSlider(_ v: Float) {
    level = min(1, max(0, v))
  }

  func step(by delta: Float) {
    let next = min(1, max(0, level + delta))
    level = next
    if let s = slider {
      s.setValue(next, animated: false)
      s.sendActions(for: .valueChanged)
    }
  }
}

/// MPVolumeView invisível em tamanho real que hospeda o MPVolumeSlider nativo do sistema.
private final class LumeVolumeView: MPVolumeView {
  weak var coordinator: VolumeViewHost.Coordinator?
  private weak var configuredSlider: UISlider?

  private static let clearTrack: UIImage = {
    UIGraphicsImageRenderer(size: CGSize(width: 2, height: 2)).image { _ in }
  }()

  private static let clearThumb: UIImage = {
    // Thumb transparente de 28×28 para manter o arraste 100% sensível sem desenhar bolinha padrão.
    UIGraphicsImageRenderer(size: CGSize(width: 28, height: 28)).image { _ in }
  }()

  override func didMoveToWindow() {
    super.didMoveToWindow()
    attachSliderIfNeeded()
  }

  override func layoutSubviews() {
    super.layoutSubviews()
    attachSliderIfNeeded()
    if let s = configuredSlider {
      s.frame = bounds
    }
  }

  private func attachSliderIfNeeded() {
    guard let s = findSlider(in: self) else { return }
    if configuredSlider !== s {
      configuredSlider = s
      s.setMinimumTrackImage(Self.clearTrack, for: .normal)
      s.setMaximumTrackImage(Self.clearTrack, for: .normal)
      s.setThumbImage(Self.clearThumb, for: .normal)
      s.setThumbImage(Self.clearThumb, for: .highlighted)
      s.tintColor = .clear
      s.minimumTrackTintColor = .clear
      s.maximumTrackTintColor = .clear
      s.isContinuous = true
      if let c = coordinator {
        s.addTarget(c, action: #selector(VolumeViewHost.Coordinator.touchDown(_:)), for: .touchDown)
        s.addTarget(c, action: #selector(VolumeViewHost.Coordinator.valueChanged(_:)), for: .valueChanged)
        s.addTarget(c, action: #selector(VolumeViewHost.Coordinator.touchUp(_:)), for: [.touchUpInside, .touchUpOutside, .touchCancel])
        let tap = UITapGestureRecognizer(target: c, action: #selector(VolumeViewHost.Coordinator.handleTap(_:)))
        tap.cancelsTouchesInView = false
        s.addGestureRecognizer(tap)
      }
      MainActor.assumeIsolated {
        coordinator?.volume.slider = s
      }
    }
  }

  private func findSlider(in view: UIView) -> UISlider? {
    for sub in view.subviews {
      if let s = sub as? UISlider { return s }
      if let nested = findSlider(in: sub) { return nested }
    }
    return nil
  }
}

private struct VolumeViewHost: UIViewRepresentable {
  let volume: SystemVolume
  @Binding var dragging: Bool

  func makeCoordinator() -> Coordinator { Coordinator(volume: volume, dragging: $dragging) }

  func makeUIView(context: Context) -> LumeVolumeView {
    let v = LumeVolumeView(frame: CGRect(x: 0, y: 0, width: 220, height: 28))
    v.showsVolumeSlider = true
    v.showsRouteButton = false
    v.backgroundColor = .clear
    v.coordinator = context.coordinator
    return v
  }

  func updateUIView(_ uiView: LumeVolumeView, context: Context) {
    uiView.coordinator = context.coordinator
  }

  final class Coordinator: NSObject {
    let volume: SystemVolume
    @Binding var dragging: Bool

    init(volume: SystemVolume, dragging: Binding<Bool>) {
      self.volume = volume
      _dragging = dragging
    }

    @objc func touchDown(_ s: UISlider) {
      Task { @MainActor in dragging = true; volume.syncFromSlider(s.value) }
    }

    @objc func valueChanged(_ s: UISlider) {
      Task { @MainActor in volume.syncFromSlider(s.value) }
    }

    @objc func touchUp(_ s: UISlider) {
      Task { @MainActor in dragging = false; volume.syncFromSlider(s.value) }
    }

    @objc func handleTap(_ g: UITapGestureRecognizer) {
      guard let s = g.view as? UISlider, s.bounds.width > 1 else { return }
      let frac = Float(min(1, max(0, g.location(in: s).x / s.bounds.width)))
      s.setValue(frac, animated: false)
      s.sendActions(for: .valueChanged)
      Task { @MainActor in volume.syncFromSlider(frac) }
    }
  }
}

/// Guarda o seletor de rota para o rótulo "Saída" também abrir o menu (o ícone nativo continua sendo o botão real).
@MainActor
enum AirPlayRouter {
  static weak var picker: AVRoutePickerView?

  static func present() {
    guard let picker else { return }
    func firstControl(in view: UIView) -> UIControl? {
      for sub in view.subviews {
        if let c = sub as? UIControl { return c }
        if let nested = firstControl(in: sub) { return nested }
      }
      return nil
    }
    Haptics.selection()
    firstControl(in: picker)?.sendActions(for: .touchUpInside)
  }
}

struct AirPlayButton: UIViewRepresentable {
  func makeUIView(context: Context) -> AVRoutePickerView {
    let v = AVRoutePickerView()
    v.prioritizesVideoDevices = false
    v.tintColor = UIColor.label.withAlphaComponent(0.62)
    v.activeTintColor = UIColor(Theme.accent)
    AirPlayRouter.picker = v
    return v
  }
  func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

// MARK: - Stage: Artwork

struct ArtworkStage: View {
  let track: Track
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared
  @State private var swipe: CGFloat = 0

  /// A capa é a estrela: largura da tela menos 30 pt de cada lado, cantos 16, sombra forte.
  /// Deslize horizontal = próxima/anterior faixa (gesto de sempre); toque duplo = curtir.
  var body: some View {
    GeometryReader { g in
      if g.size.width <= 1 || g.size.height <= 1 {
        Color.clear
      } else {
        let side = max(1, min(g.size.width - 60, g.size.height - 8, 560))
        AnimatedArtworkView(
          staticURL: player.currentArtwork,
          animatedURL: player.currentAnimatedArtURL,
          isPlaying: player.isPlaying,
          cornerRadius: 16,
          enableLiveMotion: store.animatedArtEnabled
        )
        .frame(width: side, height: side)
        .scaleEffect(player.isPlaying ? 1 : 0.9)
        .shadow(color: .black.opacity(player.isPlaying ? 0.5 : 0.3), radius: player.isPlaying ? 34 : 18, y: player.isPlaying ? 22 : 10)
        .offset(x: swipe)
        .rotation3DEffect(.degrees(Double(swipe) / 12), axis: (0, 1, 0), perspective: 0.6)
        .animation(.spring(response: 0.5, dampingFraction: 0.72), value: player.isPlaying)
        .position(x: g.size.width / 2, y: g.size.height / 2)
        .gesture(
          DragGesture(minimumDistance: 20)
            .onChanged { v in if abs(v.translation.width) > abs(v.translation.height) { swipe = v.translation.width * 0.6 } }
            .onEnded { v in
              if v.translation.width < -80 { player.nextTrack() } else if v.translation.width > 80 { player.previousTrack() }
              withAnimation(.spring(response: 0.36, dampingFraction: 0.8)) { swipe = 0 }
            }
        )
        .onTapGesture(count: 2) { store.toggleFavorite(track) }
      }
    }
  }
}

// MARK: - Sugestões (mais do artista + parecidas)

struct SuggestionsSheet: View {
  let suggestions: TrackSuggestions
  let currentTitle: String

  var body: some View {
    ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: 26) {
        if !suggestions.moreFromArtist.isEmpty {
          row(title: L("Mais de {0}", suggestions.artistName), tracks: suggestions.moreFromArtist)
        }
        if !suggestions.similar.isEmpty {
          row(title: L("Parecidas com {0}", currentTitle), tracks: suggestions.similar)
        }
      }
      .padding(.top, 28)
      .padding(.bottom, 24)
    }
    .environment(\.lumeFlatGlass, true)   // cartões dentro de uma folha de vidro: sem vidro sobre vidro
  }

  private func row(title: String, tracks: [Track]) -> some View {
    VStack(alignment: .leading, spacing: 10) {
      SectionHeader(title: title)
        .padding(.horizontal, 20)
      ScrollView(.horizontal, showsIndicators: false) {
        LazyHStack(alignment: .top, spacing: 14) {
          ForEach(tracks.uniqueById()) { tr in PlayCard(track: tr, queue: tracks, size: 128, continuesList: true) }
        }
        .padding(.horizontal, 20)
      }
    }
  }
}

// MARK: - Queue sheet

struct QueueSheet: View {
  private func removeUpcoming(_ index: Int) -> some View {
    Button(role: .destructive) {
      if index > player.currentIndex, player.queue.indices.contains(index) {
        player.removeFromQueue(at: IndexSet(integer: index))
      }
    } label: { Label(L("Remover da fila"), systemImage: "trash") }
  }

  @ObservedObject private var player = AudioPlayer.shared
  @State private var tab: QueueTab = .upNext
  @State private var showShareQueue = false

  enum QueueTab: String, CaseIterable, Identifiable {
    case upNext = "Fila"
    case history = "Histórico"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .upNext: return L("Fila")
      case .history: return L("Histórico")
      }
    }
  }

  var body: some View {
    NavigationStack {
      List {
        Section {
          Picker(L("Modo"), selection: $tab) {
            ForEach(QueueTab.allCases) { Text($0.label).tag($0) }
          }
          .pickerStyle(.segmented)
          .listRowBackground(Color.clear)
          .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
        }

        if tab == .upNext {
          Section {
            HStack(spacing: 10) {
              QueueToggle(title: L("Aleatório"), icon: "shuffle", on: player.shuffleEnabled) { player.shuffleEnabled.toggle() }
              QueueToggle(title: L("Repetir"), icon: player.repeatMode.icon, on: player.repeatMode != .off) { player.repeatMode = player.repeatMode.next }
              QueueToggle(title: L("Rádio"), icon: "infinity", on: player.autoplayRadio) { player.autoplayRadio.toggle() }
            }
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 8, trailing: 16))
          }
          if let cur = player.currentTrack {
            Section(L("Tocando agora")) {
              QueueRow(track: cur, current: true)
            }
          }
          Section {
            if player.radioLoading && upNextIndices.isEmpty {
              HStack(spacing: 10) {
                ProgressView().controlSize(.small)
                Text(L("Buscando músicas parecidas…"))
                  .font(Theme.font(14))
                  .foregroundStyle(Theme.secondary)
              }
            }
            ForEach(upNextIndices, id: \.self) { idx in
              if player.queue.indices.contains(idx) {
                QueueRow(track: player.queue[idx], current: false)
                  .contentShape(Rectangle())
                  .onTapGesture { player.jumpToQueueIndex(idx) }
                  .contextMenu { removeUpcoming(idx) }
              }
            }
            .onMove { from, to in
              let base = player.currentIndex + 1
              player.moveQueue(from: IndexSet(from.map { $0 + base }), to: to + base)
            }
          } header: {
            HStack {
              Text(L("A seguir"))
              Spacer()
              if player.autoplayRadio { Text(L("rádio automática ligada")).textCase(nil) }
            }
          }
        } else {
          if player.sessionHistory.isEmpty {
            Section {
              Text(L("Nenhuma música tocada ainda nesta sessão."))
                .font(Theme.font(14))
                .foregroundStyle(Theme.secondary)
            }
          } else {
            Section(L("Tocadas nesta sessão")) {
              ForEach(player.sessionHistory.uniqueById()) { tr in
                QueueRow(track: tr, current: tr.id == player.currentTrack?.id)
                  .contentShape(Rectangle())
                  .onTapGesture { player.playSingle(tr, fallbackList: player.sessionHistory) }
              }
            }
          }
        }
      }
      .listStyle(.insetGrouped)
      .scrollContentBackground(.hidden)
      .environment(\.editMode, .constant(tab == .upNext ? .active : .inactive))
      .navigationTitle(tab.label)
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .topBarTrailing) {
          Button {
            Haptics.light()
            showShareQueue = true
          } label: {
            Image(systemName: "qrcode")
              .font(.system(size: 16, weight: .semibold))
          }
          .accessibilityLabel(L("Compartilhar ou ler QR Code da fila"))
        }
      }
      .sheet(isPresented: $showShareQueue) {
        QueueShareSheet(initialTab: player.queue.isEmpty && player.currentTrack == nil ? .scan : .show)
          .presentationDetents([.large])
          .presentationDragIndicator(.visible)
      }
    }
  }

  private var upNextIndices: [Int] {
    let start = player.currentIndex + 1
    guard start < player.queue.count else { return [] }
    return Array(start..<player.queue.count)
  }
}

private struct QueueToggle: View {
  let title: String
  let icon: String
  let on: Bool
  let action: () -> Void
  var body: some View {
    Button {
      Haptics.selection()
      action()
    } label: {
      VStack(spacing: 4) {
        Image(systemName: icon).font(.system(size: 16, weight: .semibold))
        Text(title).font(Theme.font(12, .semibold))
      }
      .foregroundStyle(on ? Theme.onPrism : Theme.text)
      .frame(maxWidth: .infinity)
      .frame(height: 54)
      .background {
        if on { RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Theme.prismDiagonal) }
      }
      .modifier(QueueGlass(enabled: !on))
    }
    .buttonStyle(.plain)
  }
}

private struct QueueGlass: ViewModifier {
  let enabled: Bool
  func body(content: Content) -> some View {
    if enabled { content.glass(16, interactive: true) } else { content }
  }
}

private struct QueueRow: View {
  let track: Track
  let current: Bool
  @ObservedObject private var player = AudioPlayer.shared
  var body: some View {
    HStack(spacing: 12) {
      TrackArtwork(track: track, cornerRadius: 6, maxPixel: 140)
        .frame(width: 44, height: 44)
      VStack(alignment: .leading, spacing: 1) {
        Text(track.title).font(Theme.font(15, current ? .semibold : .regular)).lineLimit(1)
        Text(track.artist).font(Theme.font(13)).foregroundStyle(Theme.secondary).lineLimit(1)
      }
      Spacer()
      if current {
        Image(systemName: "waveform")
          .foregroundStyle(Theme.accent)
          .symbolEffect(.variableColor.iterative, isActive: player.isPlaying)
      } else if !track.formattedDuration.isEmpty {
        Text(track.formattedDuration).font(Theme.font(12.5)).foregroundStyle(Theme.secondary).monospacedDigit()
      }
    }
    .trackSwipe(track)
    .listRowBackground(Color.white.opacity(0.06))
  }
}

// MARK: - Player options

struct PlayerOptionsSheet: View {
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var app = AppModel.shared
  @Environment(\.dismiss) private var dismiss
  @State private var showShareCard = false
  @State private var playlistTrack: Track?

  var body: some View {
    NavigationStack {
      List {
        if let tr = player.currentTrack {
          Section {
            HStack(spacing: 12) {
              TrackArtwork(track: tr, cornerRadius: 8, maxPixel: 160).frame(width: 52, height: 52)
              VStack(alignment: .leading, spacing: 2) {
                Text(tr.title).font(Theme.font(16, .semibold)).lineLimit(1)
                Text(tr.artist).font(Theme.font(14)).foregroundStyle(Theme.secondary).lineLimit(1)
              }
            }
            Button { playlistTrack = tr } label: { Label(L("Adicionar a uma playlist"), systemImage: "text.badge.plus") }
            Button { dismiss(); app.navigateFromPlayer(.artist(LibraryStore.mainArtist(tr.artist), nil)) } label: { Label(L("Ver artista"), systemImage: "music.mic") }
            Button { player.startRadio(from: tr); dismiss() } label: { Label(L("Iniciar rádio desta música"), systemImage: "dot.radiowaves.left.and.right") }
            OptionsDownloadRow(track: tr)
            Button { dismiss(); app.openCarMode() } label: { Label(L("Modo Carro"), systemImage: "car.fill") }
            Button { showShareCard = true } label: {
              Label(L("Compartilhar cartão da música"), systemImage: "photo.on.rectangle.angled")
            }
            ShareLink(item: L("Ouvindo {0} — {1} no Lume Music 🎧", tr.title, tr.artist)) {
              Label(L("Compartilhar link"), systemImage: "square.and.arrow.up")
            }
          }
        }

        Section(L("Estilo do Tocando agora")) {
          HStack(spacing: 8) {
            ForEach(PlayerStyleOption.all) { o in
              let active = app.playerStyle == o.style
              Button {
                Haptics.selection()
                withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) { app.playerStyle = o.style }
              } label: {
                VStack(spacing: 6) {
                  Image(systemName: o.icon).font(.system(size: 19, weight: .semibold))
                  Text(L(o.shortTitle))
                    .font(Theme.font(11.5, .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                }
                .foregroundStyle(active ? Theme.onPrism : Theme.text)
                .frame(maxWidth: .infinity)
                .frame(height: 64)
                .background(
                  RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(active ? AnyShapeStyle(Theme.prismDiagonal) : AnyShapeStyle(Theme.fill))
                )
              }
              .buttonStyle(.plain)
            }
          }
          .listRowInsets(EdgeInsets(top: 10, leading: 12, bottom: 10, trailing: 12))
        }

        Section {
          Picker(L("Tela de bloqueio"), selection: Binding(
            get: { store.lockArtStyle },
            set: { v in
              Haptics.selection()
              store.lockArtStyle = v
              player.refreshLockScreenArtwork()
            }
          )) {
            ForEach(LockArtStyle.allCases) { Text($0.title).tag($0) }
          }
          .pickerStyle(.segmented)
        } header: {
          Text(L("Tela de bloqueio"))
        } footer: {
          Text(L("Escolha entre Capa, Vinil ou Fita K7 na tela bloqueada."))
        }

        Section(L("Temporizador")) {
          Picker(selection: Binding(get: { player.sleepTimerOption }, set: { player.setSleepTimer($0) })) {
            ForEach(SleepTimerOption.allCases) { Text($0.label).tag($0) }
          } label: {
            Label(L("Parar de tocar"), systemImage: "moon.zzz")
          }
        }

        Section(L("Velocidade")) {
          Picker(L("Velocidade"), selection: Binding(get: { player.playbackRate }, set: { player.setRate($0) })) {
            ForEach([Float(0.75), 1.0, 1.25, 1.5, 1.75, 2.0], id: \.self) { rate in
              Text(Self.formatRate(rate)).tag(rate)
            }
          }
          .pickerStyle(.segmented)
        }

        Section(L("Som & Equalizador")) {
          Picker(selection: Binding(get: { store.soundProfile }, set: { player.applySoundProfile($0) })) {
            ForEach(SoundProfile.allCases) { p in
              Text(p.label).tag(p)
            }
          } label: {
            Label(L("Perfil de som"), systemImage: "slider.vertical.3")
          }
          Button {
            dismiss()
            app.navigateFromPlayer(.equalizer)
          } label: {
            Label(L("Abrir Equalizador (5 bandas)"), systemImage: "dial.medium")
          }
          Picker(selection: $store.crossfadeSeconds) {
            Text(L("Desligado")).tag(0.0)
            Text(L("Inteligente")).tag(-1.0)
            Text(L("3 segundos")).tag(3.0)
            Text(L("6 segundos")).tag(6.0)
            Text(L("9 segundos")).tag(9.0)
          } label: {
            Label(L("Crossfade"), systemImage: "waveform.path")
          }
          .onChange(of: store.crossfadeSeconds) { _, _ in
            player.audioPrefsChanged()
          }
        }

        Section(L("Visual")) {
          Toggle(isOn: $store.animatedArtEnabled) { Label(L("Capas animadas"), systemImage: "sparkles.tv") }
          Toggle(isOn: $store.autoTranslateLyrics) { Label(L("Traduzir letras automaticamente"), systemImage: "translate") }
        }
      }
      .scrollContentBackground(.hidden)
      .tint(Theme.accent)
      .navigationTitle(L("Opções"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) { Button(L("OK")) { dismiss() } }
      }
      .sheet(isPresented: $showShareCard) {
        if let tr = player.currentTrack {
          TrackShareCardSheet(track: tr, artworkURL: player.currentArtwork, palette: player.palette)
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
      }
      .sheet(item: $playlistTrack) { tr in
        AddToPlaylistSheet(track: tr)
          .presentationDetents([.medium, .large])
          .presentationDragIndicator(.visible)
      }
    }
  }

  private static func formatRate(_ rate: Float) -> String {
    let nf = NumberFormatter()
    nf.locale = LumeI18n.locale
    nf.numberStyle = .decimal
    nf.minimumFractionDigits = 0
    nf.maximumFractionDigits = 2
    let s = nf.string(from: NSNumber(value: rate)) ?? "\(rate)"
    return "\(s)×"
  }
}

/// "Baixar" / "Baixada" no menu ⋯ (saiu do meio do player). Mesmo comportamento do botão antigo.
private struct OptionsDownloadRow: View {
  let track: Track
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var downloads = DownloadManager.shared

  var body: some View {
    let done = store.isDownloaded(track.id)
    let progress = downloads.progressById[track.id]
    Button {
      if done {
        Haptics.selection()
        AppModel.shared.showToast(L("Esta música já está salva no iPhone"))
      } else if downloads.isDownloading(track.id) {
        downloads.cancel(track.id)
      } else {
        Haptics.light()
        downloads.download(track)
      }
    } label: {
      if done {
        Label(L("Baixada"), systemImage: "arrow.down.circle.fill")
      } else if let progress {
        Label(L("Baixando… {0}%", Int((progress * 100).rounded())), systemImage: "stop.circle")
      } else {
        Label(L("Baixar"), systemImage: "arrow.down.circle")
      }
    }
  }
}

private struct TrackShareCardSheet: View {
  let track: Track
  let artworkURL: String
  let palette: ArtworkPalette
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared
  @Environment(\.dismiss) private var dismiss

  enum ArtStyle: String, CaseIterable, Identifiable {
    case cover = "Capa"
    case vinyl = "Vinil"
    case cassette = "K7"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .cover: return L("Capa")
      case .vinyl: return L("Vinil")
      case .cassette: return L("K7")
      }
    }
  }

  enum CardFormat: String, CaseIterable, Identifiable {
    case story = "Stories 9:16"
    case card = "Cartão"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .story: return L("Stories 9:16")
      case .card: return L("Cartão")
      }
    }
  }

  @State private var style: ArtStyle = .vinyl
  @State private var format: CardFormat = .story
  @State private var includeLyric = true
  @State private var verseOffset = 0
  @State private var coverImage: UIImage?
  @State private var stageImage: UIImage?
  @State private var rendered: UIImage?

  private var cleanLyricLines: [LyricLine] {
    guard let lyr = player.lyrics else { return [] }
    return lyr.lines.filter { line in
      let s = line.text.trimmingCharacters(in: .whitespacesAndNewlines)
      return !s.isEmpty && s != "♪" && !LyricsService.looksLikeCodeOrCSS(s)
    }
  }

  private var lyricVerse: String? {
    guard includeLyric, let lyr = player.lyrics else { return nil }
    let lines = cleanLyricLines
    guard !lines.isEmpty else { return nil }
    let t = PlaybackClock.shared.currentTime + 0.3 + store.lyricsOffset(for: track.id)
    var baseIdx = 0
    if lyr.synced {
      for (i, l) in lines.enumerated() {
        if l.time <= t { baseIdx = i } else { break }
      }
    }
    let idx = (baseIdx + verseOffset) % lines.count
    let l1 = lines[idx].text.trimmingCharacters(in: .whitespacesAndNewlines)
    let l2 = (idx + 1 < lines.count) ? lines[idx + 1].text.trimmingCharacters(in: .whitespacesAndNewlines) : ""
    let joined = [l1, l2].filter { !$0.isEmpty }.joined(separator: "\n")
    return joined.isEmpty ? nil : joined
  }

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(spacing: 16) {
          Picker(L("Formato"), selection: $format) {
            ForEach(CardFormat.allCases) { Text($0.label).tag($0) }
          }
          .pickerStyle(.segmented)
          .padding(.horizontal, 16)

          Picker(L("Arte"), selection: $style) {
            ForEach(ArtStyle.allCases) { Text($0.label).tag($0) }
          }
          .pickerStyle(.segmented)
          .padding(.horizontal, 16)

          if !cleanLyricLines.isEmpty {
            HStack(spacing: 10) {
              Toggle(L("Incluir verso da letra"), isOn: $includeLyric)
                .font(Theme.font(14, .semibold))
              if includeLyric && cleanLyricLines.count > 2 {
                Button {
                  Haptics.selection()
                  verseOffset = (verseOffset + 2) % cleanLyricLines.count
                } label: {
                  Label(L("Outro verso"), systemImage: "arrow.triangle.2.circlepath")
                    .font(Theme.font(12, .semibold))
                    .foregroundStyle(Theme.accent)
                    .padding(.horizontal, 10)
                    .frame(height: 30)
                    .glassCapsule(interactive: true)
                }
                .buttonStyle(.plain)
              }
            }
            .padding(.horizontal, 20)
          }

          let previewScale: CGFloat = format == .story ? 0.68 : 0.94
          let previewW: CGFloat = (format == .story ? 360 : 310) * previewScale
          let previewH: CGFloat = (format == .story ? 640 : 390) * previewScale

          cardView
            .scaleEffect(previewScale)
            .frame(width: previewW, height: previewH)
            .padding(.vertical, 8)
            .shadow(color: .black.opacity(0.42), radius: 22, y: 10)

          if let rendered {
            ShareLink(item: Image(uiImage: rendered), preview: SharePreview("\(track.title) — \(track.artist)", image: Image(uiImage: rendered))) {
              Label(format == .story ? L("Compartilhar nos Stories") : L("Compartilhar imagem"), systemImage: "square.and.arrow.up")
                .font(Theme.font(16, .bold))
                .foregroundStyle(Theme.onPrism)
                .frame(maxWidth: .infinity)
                .frame(height: 50)
                .background(Capsule().fill(Theme.prismDiagonal))
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 12)
          }
        }
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity)
      }
      .lumeSheetScroll()
      .frame(maxWidth: .infinity, maxHeight: .infinity)
      .background(Theme.canvas.ignoresSafeArea())
      .navigationTitle(L("Cartão Stories"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("Fechar")) { dismiss() } } }
      .task(id: "\(style.rawValue)|\(format.rawValue)|\(includeLyric)|\(verseOffset)") {
        await rebuildAsset()
      }
    }
  }

  private func rebuildAsset() async {
    if coverImage == nil {
      if !artworkURL.isEmpty {
        coverImage = await ImagePipeline.shared.image(artworkURL, maxPixel: 800)
      }
      if coverImage == nil {
        coverImage = DefaultCoverArt.image(title: track.title, artist: track.artist)
      }
    }
    guard let base = coverImage else { return }
    let ed = store.vinylEdition
    let cs = store.cassetteStyle
    let title = track.title
    let artist = track.artist
    switch style {
    case .cover:
      stageImage = base
    case .vinyl:
      stageImage = await Task.detached(priority: .userInitiated) {
        LockScreenArtwork.renderVinylWidget(cover: base, edition: ed, side: 760)
      }.value
    case .cassette:
      stageImage = await Task.detached(priority: .userInitiated) {
        LockScreenArtwork.renderTapeWidget(cover: base, title: title, artist: artist, style: cs, side: 760)
      }.value
    }
    let renderer = ImageRenderer(content: cardView)
    renderer.scale = 3.0
    rendered = renderer.uiImage
  }

  private var cardView: some View {
    let isStory = format == .story
    let w: CGFloat = isStory ? 360 : 310
    let h: CGFloat = isStory ? 640 : 390
    let artSize: CGFloat = isStory ? 256 : 206

    return ZStack {
      LinearGradient(
        colors: [palette.vibrant, palette.vibrant2, Color(red: 0.06, green: 0.05, blue: 0.12)],
        startPoint: .topLeading,
        endPoint: .bottomTrailing
      )
      RadialGradient(
        colors: [.white.opacity(0.22), .clear],
        center: .topTrailing,
        startRadius: 10,
        endRadius: 280
      )

      VStack(spacing: isStory ? 22 : 14) {
        if isStory {
          HStack {
            Text("LUME MUSIC")
              .font(Theme.font(11, .heavy))
              .tracking(2.0)
              .foregroundStyle(.white.opacity(0.85))
            Spacer()
            Image(systemName: "waveform")
              .font(.system(size: 14, weight: .bold))
              .foregroundStyle(.white.opacity(0.88))
          }
          Spacer(minLength: 4)
        }

        Group {
          if let img = stageImage ?? coverImage {
            Image(uiImage: img)
              .resizable()
              .scaledToFit()
              .clipShape(RoundedRectangle(cornerRadius: style == .cover ? 22 : 12, style: .continuous))
          } else {
            ArtworkImage(url: artworkURL, cornerRadius: 22, maxPixel: 600)
          }
        }
        .frame(width: artSize, height: artSize)
        .shadow(color: .black.opacity(0.45), radius: 22, y: 12)

        VStack(spacing: 4) {
          Text(track.title)
            .font(.system(size: isStory ? 24 : 20, weight: .bold, design: .rounded))
            .foregroundStyle(.white)
            .multilineTextAlignment(.center)
            .lineLimit(2)
          Text(track.artist)
            .font(Theme.font(isStory ? 16 : 14.5, .semibold))
            .foregroundStyle(.white.opacity(0.82))
            .lineLimit(1)
        }

        if let verse = lyricVerse {
          Text("“\(verse)”")
            .font(Theme.font(isStory ? 15.5 : 13, .semibold))
            .foregroundStyle(.white.opacity(0.94))
            .multilineTextAlignment(.center)
            .lineLimit(3)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity)
            .background(.black.opacity(0.26), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(.white.opacity(0.2), lineWidth: 1))
        }

        if isStory { Spacer(minLength: 6) }

        HStack {
          Label(L("Ouvindo no Lume Music"), systemImage: "music.note")
            .font(Theme.font(12, .bold))
            .foregroundStyle(.white.opacity(0.86))
          Spacer()
          Text("6.0")
            .font(Theme.font(11, .heavy))
            .foregroundStyle(.white.opacity(0.75))
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(.white.opacity(0.18), in: Capsule())
        }
      }
      .padding(isStory ? 26 : 20)
    }
    .frame(width: w, height: h)
    .clipShape(RoundedRectangle(cornerRadius: isStory ? 30 : 26, style: .continuous))
    .overlay(RoundedRectangle(cornerRadius: isStory ? 30 : 26, style: .continuous).stroke(.white.opacity(0.28), lineWidth: 1))
  }
}

// MARK: - Add to playlist

struct AddToPlaylistSheet: View {
  let track: Track
  @ObservedObject private var store = LibraryStore.shared
  @Environment(\.dismiss) private var dismiss
  @State private var newName = ""

  var body: some View {
    NavigationStack {
      List {
        Section {
          HStack(spacing: 10) {
            TextField(L("Nova playlist"), text: $newName)
              .submitLabel(.done)
              .onSubmit(create)
            Button(L("Criar"), action: create)
              .fontWeight(.semibold)
              .disabled(newName.trimmingCharacters(in: .whitespaces).isEmpty)
          }
        }
        if !store.playlists.isEmpty {
          Section(L("Suas playlists")) {
            ForEach(store.playlists) { pl in
              let already = pl.trackIds.contains(track.id)
              Button {
                store.addTrack(track, toPlaylist: pl.id)
                Haptics.success()
                AppModel.shared.showToast(L("Adicionada em {0}", pl.name))
                dismiss()
              } label: {
                HStack(spacing: 12) {
                  ArtworkImage(url: pl.artworkURL, cornerRadius: 6, maxPixel: 140, placeholderIcon: "music.note.list")
                    .frame(width: 44, height: 44)
                  VStack(alignment: .leading) {
                    Text(pl.name).foregroundStyle(Theme.text)
                    Text(L("{0} músicas", pl.trackIds.count)).font(Theme.font(13)).foregroundStyle(Theme.secondary)
                  }
                  Spacer()
                  Image(systemName: already ? "checkmark.circle.fill" : "plus.circle")
                    .foregroundStyle(already ? Theme.ok : Theme.accent)
                }
              }
            }
          }
        }
      }
      .lumeSheetScroll()
      .navigationTitle(L("Adicionar à playlist"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("Cancelar")) { dismiss() } } }
    }
  }

  private func create() {
    let clean = newName.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !clean.isEmpty else { return }
    let pl = store.createPlaylist(name: clean, tracks: [track])
    LumeLinkSender.shared.record(track,playlist:pl)
    Haptics.success()
    AppModel.shared.showToast(L("Playlist “{0}” criada", clean))
    dismiss()
  }
}

/// The selectable Now Playing styles (shown in Settings and in the player menu).
struct PlayerStyleOption: Identifiable {
  let style: PlayerSurfaceTab
  let title: String
  let shortTitle: String
  let subtitle: String
  let icon: String
  var id: String { style.rawValue }

  static let all: [PlayerStyleOption] = [
    PlayerStyleOption(style: .artwork, title: N("Capa clássica"), shortTitle: N("Capa"), subtitle: N("A capa grande, limpa, com capas animadas"), icon: "square.fill"),
    PlayerStyleOption(style: .vinyl, title: N("Vinil"), shortTitle: N("Vinil"), subtitle: N("Toca-discos com a capa no selo do disco"), icon: "record.circle"),
    PlayerStyleOption(style: .cassette, title: N("Fita K7"), shortTitle: N("Fita K7"), subtitle: N("Deck com a capa na fita e VU analógico"), icon: "recordingtape"),
  ]
}
