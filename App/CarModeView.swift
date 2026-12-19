import SwiftUI
import UIKit

// MARK: - 6.0 · Modo Carro (Cockpit automotivo completo e responsivo)

/// Modo Carro projetado para direção segura em qualquer tamanho de tela (compacto, Pro, Max e Tablet):
/// • Tela sempre acesa + suporte automático a Retrato e Paisagem (suporte veicular);
/// • Botões extragrandes proporcionais à tela (nunca cortam nem sobrepõem), com Modo Noite OLED;
/// • Gestos cegos na tela inteira: deslize ←/→ troca faixa, toque duplo pausa/toca, deslize ↑ abre fila, mixes e rádios;
/// • Relógio digital grande, indicador de saída Bluetooth/Carro, letra ao vivo, troca rápida de EQ, Karaokê e Rádio.
struct CarModeView: View {
  @ObservedObject private var app = AppModel.shared
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var route = AudioRouteManager.shared
  @ObservedObject private var clock = PlaybackClock.shared
  @ObservedObject private var radioFavs = RadioFavoritesStore.shared
  @Environment(\.dismiss) private var dismiss

  @AppStorage("car.stage.v1") private var carSelection = 0
  @State private var carFallback = false
  private var carStage: Int { carFallback ? 0 : store.stage?.mode ?? carSelection }
  private let stages = [(0,"Capa"),(13,"Álbum"),(1,"Vinil"),(3,"Cassete"),(15,"CD Prisma"),(16,"CD Carpas"),(17,"Espiral"),(18,"Água-viva"),(19,"Betta"),(20,"Íris")]
  @State private var nightSafe = false
  @State private var showQuickDrawer = false
  @State private var drawerTab: DrawerTab = .queue
  @State private var showGestureHint = true
  @State private var hudIcon: String?
  @State private var hudLabel: String?
  @State private var hudTask: Task<Void, Never>?
  @State private var scrubFraction: Double?
  @State private var quickRadios: [RadioStation] = []

  enum DrawerTab: String, CaseIterable, Identifiable {
    case queue = "Fila"
    case mixes = "Mixes"
    case radios = "Rádios"
    case favorites = "Curtidas"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .queue: return L("Fila")
      case .mixes: return L("Mixes")
      case .radios: return L("Rádios")
      case .favorites: return L("Curtidas")
      }
    }
  }

  var body: some View {
    GeometryReader { geo in
      let w = geo.size.width
      let h = geo.size.height
      let isLandscape = w > h
      let isTablet = min(w, h) >= 600
      let isCompactW = w < 390
      let isCompactH = h < 720

      ZStack {
        VStack(spacing: 0) {
          statusBar(isLandscape: isLandscape, isTablet: isTablet, isCompactW: isCompactW)
            .padding(.horizontal, isLandscape ? 24 : (isCompactW ? 16 : 20))
            .padding(.top, isLandscape ? 8 : (isCompactH ? 6 : 10))
            .padding(.bottom, isLandscape ? 4 : 6)

          if isLandscape {
            landscapeCockpit(w: w, h: h, isTablet: isTablet)
          } else {
            portraitCockpit(w: w, h: h, isTablet: isTablet, isCompactW: isCompactW, isCompactH: isCompactH)
          }
        }
        .frame(width: w, height: h)

        // HUD tátil central para feedback instantâneo de gestos cegos e controles rápidos
        if let icon = hudIcon, let label = hudLabel {
          VStack(spacing: 12) {
            Image(systemName: icon)
              .font(.system(size: 44, weight: .bold))
              .foregroundStyle(.white)
            Text(label)
              .font(Theme.font(18, .bold))
              .foregroundStyle(.white)
          }
          .padding(.horizontal, 32)
          .padding(.vertical, 24)
          .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
          .overlay(RoundedRectangle(cornerRadius: 28, style: .continuous).stroke(.white.opacity(0.28), lineWidth: 1))
          .shadow(color: .black.opacity(0.55), radius: 28, y: 12)
          .transition(.scale(scale: 0.85).combined(with: .opacity))
          .allowsHitTesting(false)
          .zIndex(50)
        }
      }
      .frame(width: w, height: h)
      .clipped()
      .background(carBackdrop)
      .animation(.spring(response: 0.28, dampingFraction: 0.84), value: hudLabel)
    }
    .preferredColorScheme(.dark)
    .statusBarHidden(true)
    .sheet(isPresented: $showQuickDrawer) {
      carQuickDrawer
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(.ultraThinMaterial)
    }
    .onAppear {
      UIApplication.shared.isIdleTimerDisabled = true
      OrientationLock.shared.allowAllOrientations()
      if ProcessInfo.processInfo.arguments.contains("-LMDebugCarModeLandscape") {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
          OrientationLock.shared.forceLandscape(.landscapeRight)
        }
      }
      route.refreshRoute(applyProfile: false)
      DispatchQueue.main.asyncAfter(deadline: .now() + 6.5) {
        if !ProcessInfo.processInfo.arguments.contains("-LMDebugCarMode") {
          withAnimation(.easeOut(duration: 0.6)) { showGestureHint = false }
        }
      }
    }
    .onDisappear {
      UIApplication.shared.isIdleTimerDisabled = false
      OrientationLock.shared.lockPortrait()
    }
  }

  // MARK: - Fundo automotivo de alto contraste (isolado em .background para nunca expandir o layout)

  private var carBackdrop: some View {
    ZStack {
      Color(red: 0.03, green: 0.032, blue: 0.055)
      if !nightSafe {
        LinearGradient(
          colors: [
            player.palette.vibrant.opacity(0.46),
            player.palette.vibrant2.opacity(0.26),
            Color(red: 0.02, green: 0.02, blue: 0.045)
          ],
          startPoint: .topLeading,
          endPoint: .bottomTrailing
        )
        .animation(.easeInOut(duration: 0.7), value: player.currentTrack?.id)
      }
      LinearGradient(
        colors: [.black.opacity(nightSafe ? 0.78 : 0.22), .black.opacity(nightSafe ? 0.92 : 0.74)],
        startPoint: .top,
        endPoint: .bottom
      )
    }
    .ignoresSafeArea()
  }

  // MARK: - Barra superior automotiva (Relógio + Saída de Áudio + Modo Noite + Fechar)

  private func statusBar(isLandscape: Bool, isTablet: Bool, isCompactW: Bool) -> some View {
    let btnSize: CGFloat = isTablet ? 52 : (isCompactW ? 40 : 44)
    return HStack(spacing: isCompactW ? 8 : 10) {
      TimelineView(.periodic(from: .now, by: 15)) { ctx in
        Text(Self.clockFormatter.string(from: ctx.date))
          .font(.system(size: isTablet ? 32 : (isCompactW ? 22 : 25), weight: .bold, design: .rounded))
          .monospacedDigit()
          .foregroundStyle(.white)
          .fixedSize(horizontal: true, vertical: false)
      }

      HStack(spacing: 6) {
        Image(systemName: route.currentDeviceIcon)
          .font(.system(size: isCompactW ? 12 : 13.5, weight: .bold))
          .foregroundStyle(Theme.lavender)
        Text(route.currentDeviceName)
          .font(Theme.font(isCompactW ? 12 : 13.5, .semibold))
          .foregroundStyle(.white.opacity(0.92))
          .lineLimit(1)
          .truncationMode(.tail)
      }
      .padding(.horizontal, isCompactW ? 10 : 12)
      .frame(height: isTablet ? 40 : 34)
      .background(.white.opacity(0.10), in: Capsule())
      .overlay(Capsule().stroke(.white.opacity(0.16), lineWidth: 1))
      .layoutPriority(-1)

      Spacer(minLength: 4)

      Menu {
        ForEach(stages, id: \.0) { item in
          Button { carFallback = false; carSelection = item.0; store.selectStage(item.0) } label: {
            if carStage == item.0 { Label(L(item.1), systemImage: "checkmark") }
            else { Text(L(item.1)) }
          }
        }
      } label: {
        Image(systemName: "square.stack.3d.up.fill")
          .foregroundStyle(.white).frame(width: btnSize, height: btnSize)
          .background(.white.opacity(0.12), in: Circle())
      }.accessibilityLabel(L("Palco"))
      Button {
        Haptics.selection()
        withAnimation(.easeInOut(duration: 0.25)) { nightSafe.toggle() }
        flashHUD(icon: nightSafe ? "moon.fill" : "sun.max.fill", label: nightSafe ? L("Brilho reduzido") : L("Brilho padrão"))
      } label: {
        Image(systemName: nightSafe ? "moon.fill" : "moon")
          .font(.system(size: isCompactW ? 16 : 18, weight: .bold))
          .foregroundStyle(nightSafe ? Theme.lavender : .white)
          .frame(width: btnSize, height: btnSize)
          .background(nightSafe ? Theme.lavender.opacity(0.24) : .white.opacity(0.10), in: Circle())
          .overlay(Circle().stroke(.white.opacity(0.18), lineWidth: 1))
      }
      .buttonStyle(.plain)
      .accessibilityLabel(L("Alternar brilho noturno"))

      Button {
        Haptics.light()
        app.showCarMode = false
        dismiss()
      } label: {
        Image(systemName: "xmark")
          .font(.system(size: isCompactW ? 16 : 18, weight: .bold))
          .foregroundStyle(.white)
          .frame(width: btnSize, height: btnSize)
          .background(.white.opacity(0.14), in: Circle())
          .overlay(Circle().stroke(.white.opacity(0.20), lineWidth: 1))
      }
      .buttonStyle(.plain)
      .accessibilityLabel(L("Sair do Modo Carro"))
    }
    .frame(maxWidth: .infinity)
  }

  // MARK: - Layout Retrato (responsivo de iPhone SE 375pt até iPad 13")

  private func portraitCockpit(w: CGFloat, h: CGFloat, isTablet: Bool, isCompactW: Bool, isCompactH: Bool) -> some View {
    let hPad: CGFloat = isCompactW ? 16 : 20
    let colMaxW: CGFloat = isTablet ? min(600, w - 64) : (w - hPad * 2)
    let artSide: CGFloat = {
      if isTablet { return min(colMaxW * 0.64, h * 0.36, 360) }
      if isCompactH { return min(colMaxW * 0.56, max(138, h * 0.245)) }
      return min(colMaxW * 0.68, max(180, h * 0.295))
    }()
    let vGap: CGFloat = isTablet ? 20 : (isCompactH ? 9 : 14)

    return VStack(spacing: vGap) {
      Spacer(minLength: isCompactH ? 2 : 6)

      gestureStage(artSide: artSide, isLandscape: false, isCompactW: isCompactW, maxW: colMaxW)

      trackMeta(centered: true, isTablet: isTablet, isCompactH: isCompactH)

      if let line = currentLyricLine {
        liveLyricTicker(line, isTablet: isTablet, compact: isCompactH)
      }

      carProgressBar(compact: isCompactH)

      Spacer(minLength: isCompactH ? 2 : 6)

      mainTransport(availableW: colMaxW, isTablet: isTablet, compact: isCompactW || isCompactH)

      quickCockpitStrip(compact: isCompactW || isCompactH, isTablet: isTablet)
        .padding(.bottom, isCompactH ? 8 : 12)
    }
    .frame(width: colMaxW)
    .frame(maxWidth: .infinity, maxHeight: .infinity)
  }

  // MARK: - Layout Paisagem (painel horizontal estilo CarPlay / Tablet)

  private func landscapeCockpit(w: CGFloat, h: CGFloat, isTablet: Bool) -> some View {
    let bodyH = max(200, h - 66)
    let leftW = w * (isTablet ? 0.42 : 0.36)
    let rightW = w - leftW - (isTablet ? 80 : 60)
    let artSide = min(bodyH * (isTablet ? 0.68 : 0.64), leftW - 12, isTablet ? 360 : 215)
    let compactRight = bodyH < 340

    return HStack(spacing: isTablet ? 32 : 20) {
      VStack(spacing: 8) {
        gestureStage(artSide: artSide, isLandscape: true, isCompactW: true, maxW: leftW)
        if showGestureHint {
          Text(L("Deslize ←/→ · 2× pausa · ↑ Fila"))
            .font(Theme.font(isTablet ? 13 : 11, .medium))
            .foregroundStyle(.white.opacity(0.62))
            .lineLimit(1)
            .minimumScaleFactor(0.75)
        }
      }
      .frame(width: leftW)

      VStack(alignment: .leading, spacing: isTablet ? 18 : (compactRight ? 8 : 11)) {
        Spacer(minLength: 0)
        trackMeta(centered: false, isTablet: isTablet, isCompactH: compactRight)

        if let line = currentLyricLine {
          liveLyricTicker(line, isTablet: isTablet, compact: compactRight)
        }

        carProgressBar(compact: compactRight)

        mainTransport(availableW: rightW, isTablet: isTablet, compact: compactRight)

        quickCockpitStrip(compact: compactRight, isTablet: isTablet)
        Spacer(minLength: 0)
      }
      .frame(width: rightW)
    }
    .padding(.horizontal, isTablet ? 28 : 20)
    .padding(.bottom, 6)
    .frame(maxWidth: .infinity, maxHeight: .infinity)
  }

  // MARK: - Palco com Gestos Cegos (Swipe ←/→, 2x toque, Swipe ↑)

  private func gestureStage(artSide: CGFloat, isLandscape: Bool, isCompactW: Bool, maxW: CGFloat) -> some View {
    VStack(spacing: 8) {
      ZStack {
        if let tr = player.currentTrack {
          if carStage != 0 && stages.contains(where: { $0.0 == carStage }) {
            StudioView(close: {}, classic: { carFallback = true }, carStage: carStage)
              .id(carStage).frame(width: artSide,height: artSide)
              .clipShape(RoundedRectangle(cornerRadius: 24,style: .continuous))
              .allowsHitTesting(false).accessibilityHidden(true)
          } else {
          let artURL = player.currentArtwork.isEmpty ? tr.artworkURL : player.currentArtwork
          Group {
            if let img = player.nowPlayingArtImage {
              Image(uiImage: img)
                .resizable()
                .scaledToFill()
                .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
            } else if !artURL.isEmpty {
              ArtworkImage(url: artURL, cornerRadius: 24, maxPixel: 800)
            } else {
              Image(uiImage: DefaultCoverArt.image(title: tr.title, artist: tr.artist))
                .resizable()
                .scaledToFill()
                .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
            }
          }
          .frame(width: artSide, height: artSide)
          .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
          .overlay(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
              .stroke(.white.opacity(0.24), lineWidth: 1.2)
          )
          .shadow(color: .black.opacity(0.60), radius: 22, y: 10)
          .scaleEffect(player.isPlaying ? 1.0 : 0.94)
          .animation(.spring(response: 0.42, dampingFraction: 0.78), value: player.isPlaying)
          }
        } else {
          RoundedRectangle(cornerRadius: 24, style: .continuous)
            .fill(.white.opacity(0.08))
            .frame(width: artSide, height: artSide)
            .overlay {
              VStack(spacing: 10) {
                Image(systemName: "car.fill")
                  .font(.system(size: 42, weight: .semibold))
                  .foregroundStyle(Theme.prism)
                Text(L("Escolha um Mix abaixo"))
                  .font(Theme.font(14, .semibold))
                  .foregroundStyle(.white.opacity(0.8))
              }
            }
        }
      }
      .contentShape(Rectangle())
      .onTapGesture(count: 2) {
        Haptics.rigid()
        player.togglePlayPause()
        flashHUD(icon: player.isPlaying ? "play.fill" : "pause.fill", label: player.isPlaying ? L("Tocando") : L("Pausado"))
      }
      .highPriorityGesture(
        DragGesture(minimumDistance: 36)
          .onEnded { v in
            let dx = v.translation.width
            let dy = v.translation.height
            if abs(dx) > abs(dy) && abs(dx) > 48 {
              Haptics.rigid()
              if dx < 0 {
                player.nextTrack()
                flashHUD(icon: "forward.end.fill", label: L("Próxima"))
              } else {
                player.previousTrack()
                flashHUD(icon: "backward.end.fill", label: L("Anterior"))
              }
            } else if dy < -56 && abs(dy) > abs(dx) {
              Haptics.medium()
              showQuickDrawer = true
            }
          }
      )

      if !isLandscape && showGestureHint {
        Text(isCompactW ? L("Deslize capa · 2× pausa · ↑ Fila") : L("Deslize na capa para trocar · 2× toques pausa · ↑ Fila"))
          .font(Theme.font(12, .medium))
          .foregroundStyle(.white.opacity(0.64))
          .lineLimit(1)
          .minimumScaleFactor(0.75)
          .frame(maxWidth: maxW)
          .transition(.opacity)
      }
    }
  }

  // MARK: - Título, Artista e Letra ao vivo

  private func trackMeta(centered: Bool, isTablet: Bool, isCompactH: Bool) -> some View {
    VStack(alignment: centered ? .center : .leading, spacing: 3) {
      Text(player.currentTrack?.title ?? L("Modo Carro Lume"))
        .font(.system(size: isTablet ? 34 : (isCompactH ? 22 : 26), weight: .bold, design: .rounded))
        .foregroundStyle(.white)
        .lineLimit(1)
        .minimumScaleFactor(0.75)

      let isRadio = player.currentTrack?.sourceService == "Radio"
      let liveSub = isRadio ? player.liveRadioNowPlaying : nil
      if let liveSub, !liveSub.isEmpty {
        HStack(spacing: 6) {
          Circle().fill(Theme.rose).frame(width: 8, height: 8)
          Text(L("Tocando agora: {0}", liveSub))
            .font(Theme.font(isTablet ? 20 : (isCompactH ? 14.5 : 17), .semibold))
            .foregroundStyle(Theme.rose)
            .lineLimit(1)
            .truncationMode(.tail)
        }
      } else {
        Text(player.currentTrack?.artist ?? L("Pronto para dirigir"))
          .font(Theme.font(isTablet ? 21 : (isCompactH ? 15.5 : 18), .semibold))
          .foregroundStyle(.white.opacity(0.76))
          .lineLimit(1)
          .truncationMode(.tail)
      }
    }
    .frame(maxWidth: .infinity, alignment: centered ? .center : .leading)
  }

  private var currentLyricLine: String? {
    guard let lyr = player.lyrics, lyr.synced, !lyr.lines.isEmpty else { return nil }
    let offset = store.lyricsOffset(for: player.currentTrack?.id ?? "")
    let t = clock.currentTime + 0.3 + offset
    var best = -1
    for (i, l) in lyr.lines.enumerated() {
      if l.time <= t { best = i } else { break }
    }
    guard best >= 0, best < lyr.lines.count else { return nil }
    let text = lyr.lines[best].text.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty, text != "♪" else { return nil }
    return text
  }

  private func liveLyricTicker(_ text: String, isTablet: Bool, compact: Bool) -> some View {
    HStack(spacing: 8) {
      Image(systemName: player.karaokeEnabled ? "mic.slash.fill" : "quote.opening")
        .font(.system(size: compact ? 11 : 13, weight: .bold))
        .foregroundStyle(Theme.lavender)
      Text(text)
        .font(Theme.font(isTablet ? 17 : (compact ? 13 : 14.5), .semibold))
        .foregroundStyle(.white.opacity(0.92))
        .lineLimit(1)
        .truncationMode(.tail)
    }
    .padding(.horizontal, 14)
    .padding(.vertical, compact ? 6 : 8)
    .frame(maxWidth: .infinity)
    .background(.white.opacity(0.09), in: Capsule())
    .overlay(Capsule().stroke(.white.opacity(0.15), lineWidth: 1))
  }

  // MARK: - Barra de progresso espessa (fácil de tocar)

  private func carProgressBar(compact: Bool) -> some View {
    let isLive = player.currentTrack?.sourceService == "Radio"
    let dur = max(1, player.duration)
    let frac = isLive ? 1.0 : (scrubFraction ?? min(1, max(0, clock.currentTime / dur)))
    return VStack(spacing: 4) {
      GeometryReader { g in
        let w = max(1, g.size.width)
        ZStack(alignment: .leading) {
          Capsule().fill(.white.opacity(0.18)).frame(height: compact ? 8 : 10)
          Capsule()
            .fill(Theme.prismDiagonal)
            .frame(width: max(10, w * frac), height: compact ? 8 : 10)
        }
        .frame(height: compact ? 24 : 28)
        .contentShape(Rectangle())
        .gesture(
          DragGesture(minimumDistance: 0)
            .onChanged { v in
              guard !isLive else { return }
              scrubFraction = min(1, max(0, v.location.x / w))
            }
            .onEnded { v in
              guard !isLive else { return }
              let target = min(1, max(0, v.location.x / w))
              scrubFraction = nil
              Haptics.light()
              player.seek(to: target * dur)
            }
        )
      }
      .frame(height: compact ? 24 : 28)

      HStack {
        if isLive {
          HStack(spacing: 5) {
            Circle().fill(Theme.rose).frame(width: 7, height: 7)
            Text(L("RÁDIO AO VIVO"))
          }
          .foregroundStyle(Theme.rose)
          Spacer()
          Text(player.currentBitrateLabel)
        } else {
          Text(Self.fmtTime(frac * dur))
          Spacer()
          Text("-\(Self.fmtTime(max(0, dur - frac * dur)))")
        }
      }
      .font(Theme.font(compact ? 12 : 13, .semibold))
      .monospacedDigit()
      .foregroundStyle(.white.opacity(0.72))
    }
    .frame(maxWidth: .infinity)
  }

  // MARK: - Controles Responsivos (calculados a partir de availableW — nunca transbordam)

  private func mainTransport(availableW: CGFloat, isTablet: Bool, compact: Bool) -> some View {
    let playSize: CGFloat = isTablet ? 96 : (availableW < 355 ? 72 : (compact ? 74 : 84))
    let skipSize: CGFloat = isTablet ? 74 : (availableW < 355 ? 54 : (compact ? 56 : 64))
    let sideSize: CGFloat = isTablet ? 58 : (availableW < 355 ? 42 : (compact ? 44 : 50))
    let isFav = player.currentTrack.map { store.isFavorite($0.id) } ?? false

    return HStack(spacing: 0) {
      Button {
        guard let tr = player.currentTrack else { return }
        Haptics.medium()
        let added = !isFav
        store.toggleFavorite(tr)
        flashHUD(icon: added ? "heart.fill" : "heart.slash", label: added ? L("Curtida") : L("Removida"))
      } label: {
        Image(systemName: isFav ? "heart.fill" : "heart")
          .font(.system(size: isTablet ? 25 : 20, weight: .bold))
          .foregroundStyle(isFav ? Theme.rose : .white)
          .frame(width: sideSize, height: sideSize)
          .background(isFav ? Theme.rose.opacity(0.22) : .white.opacity(0.10), in: Circle())
      }
      .buttonStyle(PressableStyle(scale: 0.92))

      Spacer(minLength: 6)

      Button {
        Haptics.rigid()
        player.previousTrack()
        flashHUD(icon: "backward.end.fill", label: L("Anterior"))
      } label: {
        Image(systemName: "backward.end.fill")
          .font(.system(size: isTablet ? 30 : (compact ? 22 : 26), weight: .bold))
          .foregroundStyle(.white)
          .frame(width: skipSize, height: skipSize)
          .background(.white.opacity(0.12), in: Circle())
          .overlay(Circle().stroke(.white.opacity(0.18), lineWidth: 1))
      }
      .buttonStyle(PressableStyle(scale: 0.92))

      Spacer(minLength: 8)

      Button {
        Haptics.rigid()
        if player.currentTrack == nil {
          MomentMixLauncher.launch(MomentMixKind.current, openPlayer: false)
        } else {
          player.togglePlayPause()
        }
      } label: {
        ZStack {
          Circle()
            .fill(Theme.prismDiagonal)
            .shadow(color: Theme.lavender.opacity(0.50), radius: 18, y: 6)
          if player.isLoading {
            ProgressView().tint(.white).scaleEffect(1.25)
          } else {
            Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
              .font(.system(size: isTablet ? 40 : (compact ? 30 : 36), weight: .bold))
              .foregroundStyle(Theme.onPrism)
              .offset(x: player.isPlaying ? 0 : 2)
          }
        }
        .frame(width: playSize, height: playSize)
      }
      .buttonStyle(PressableStyle(scale: 0.93))

      Spacer(minLength: 8)

      Button {
        Haptics.rigid()
        player.nextTrack()
        flashHUD(icon: "forward.end.fill", label: L("Próxima"))
      } label: {
        Image(systemName: "forward.end.fill")
          .font(.system(size: isTablet ? 30 : (compact ? 22 : 26), weight: .bold))
          .foregroundStyle(.white)
          .frame(width: skipSize, height: skipSize)
          .background(.white.opacity(0.12), in: Circle())
          .overlay(Circle().stroke(.white.opacity(0.18), lineWidth: 1))
      }
      .buttonStyle(PressableStyle(scale: 0.92))

      Spacer(minLength: 6)

      Button {
        Haptics.selection()
        player.shuffleEnabled.toggle()
        flashHUD(icon: "shuffle", label: player.shuffleEnabled ? L("Aleatório ligado") : L("Aleatório desligado"))
      } label: {
        Image(systemName: "shuffle")
          .font(.system(size: isTablet ? 24 : 19, weight: .bold))
          .foregroundStyle(player.shuffleEnabled ? Theme.lavender : .white)
          .frame(width: sideSize, height: sideSize)
          .background(player.shuffleEnabled ? Theme.lavender.opacity(0.24) : .white.opacity(0.10), in: Circle())
      }
      .buttonStyle(PressableStyle(scale: 0.92))
    }
    .frame(maxWidth: .infinity)
  }

  // MARK: - Barra de Ações Rápidas do Cockpit (4 botões iguais flexíveis)

  private func quickCockpitStrip(compact: Bool, isTablet: Bool) -> some View {
    let h: CGFloat = isTablet ? 70 : (compact ? 52 : 58)
    return HStack(spacing: compact ? 7 : 10) {
      cockpitPill(icon: "list.bullet", title: L("Fila & Rádio"), active: false, height: h, isTablet: isTablet) {
        Haptics.light()
        showQuickDrawer = true
      }

      cockpitPill(icon: "slider.horizontal.3", title: shortProfileLabel, active: store.soundProfile != .natural, height: h, isTablet: isTablet) {
        let presets: [SoundProfile] = [.natural, .bass, .vocal, .cinema, .night]
        let idx = presets.firstIndex(of: store.soundProfile) ?? 0
        let next = presets[(idx + 1) % presets.count]
        player.applySoundProfile(next)
        flashHUD(icon: "slider.horizontal.3", label: next.label)
      }

      cockpitPill(icon: "mic.slash.fill", title: L("Karaokê"), active: player.karaokeEnabled, height: h, isTablet: isTablet) {
        player.toggleKaraoke()
        flashHUD(icon: "mic.slash.fill", label: player.karaokeEnabled ? L("Karaokê ligado") : L("Karaokê desligado"))
      }

      cockpitPill(icon: "infinity", title: L("Rádio Auto"), active: player.autoplayRadio, height: h, isTablet: isTablet) {
        Haptics.selection()
        player.autoplayRadio.toggle()
        flashHUD(icon: "infinity", label: player.autoplayRadio ? L("Rádio ligada") : L("Rádio desligada"))
      }
    }
    .frame(maxWidth: .infinity)
  }

  private var shortProfileLabel: String {
    switch store.soundProfile {
    case .natural: return L("EQ")
    case .bass: return L("Grave+")
    case .vocal: return L("Voz")
    case .cinema: return L("3D")
    case .night: return L("Noite")
    case .custom: return L("Custom")
    }
  }

  private func cockpitPill(icon: String, title: String, active: Bool, height: CGFloat, isTablet: Bool, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      VStack(spacing: 4) {
        Image(systemName: icon)
          .font(.system(size: isTablet ? 21 : 17, weight: .bold))
        Text(title)
          .font(Theme.font(isTablet ? 13.5 : 11, .bold))
          .lineLimit(1)
          .minimumScaleFactor(0.72)
      }
      .foregroundStyle(active ? Theme.onPrism : .white)
      .padding(.horizontal, 4)
      .frame(maxWidth: .infinity)
      .frame(height: height)
      .background {
        if active {
          RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Theme.prismDiagonal)
        } else {
          RoundedRectangle(cornerRadius: 16, style: .continuous).fill(.white.opacity(0.11))
        }
      }
      .overlay(
        RoundedRectangle(cornerRadius: 16, style: .continuous)
          .stroke(.white.opacity(active ? 0.35 : 0.16), lineWidth: 1)
      )
    }
    .buttonStyle(PressableStyle(scale: 0.95))
  }

  // MARK: - Gaveta Rápida Automotiva (Fila · Mixes · Rádios Ao Vivo · Curtidas)

  private var carQuickDrawer: some View {
    NavigationStack {
      VStack(spacing: 12) {
        Picker("", selection: $drawerTab) {
          ForEach(DrawerTab.allCases) { Text($0.label).tag($0) }
        }
        .pickerStyle(.segmented)
        .padding(.horizontal, 16)
        .padding(.top, 8)

        ScrollView {
          LazyVStack(spacing: 10) {
            switch drawerTab {
            case .queue:
              let start = min(player.queue.count, player.currentIndex + 1)
              let upNext = start < player.queue.count ? Array(player.queue[start...]) : []
              if upNext.isEmpty {
                drawerEmpty(L("Nenhuma música na fila a seguir"))
              } else {
                ForEach(Array(upNext.enumerated()), id: \.offset) { offset, tr in
                  carTrackRow(tr) {
                    player.jumpToQueueIndex(start + offset)
                    showQuickDrawer = false
                  }
                }
              }

            case .mixes:
              ForEach(MomentMixKind.orderedForNow) { kind in
                Button {
                  showQuickDrawer = false
                  MomentMixLauncher.launch(kind, openPlayer: false)
                } label: {
                  HStack(spacing: 16) {
                    Image(systemName: kind.icon)
                      .font(.system(size: 24, weight: .bold))
                      .foregroundStyle(.white)
                      .frame(width: 52, height: 52)
                      .background(LinearGradient(colors: kind.gradient, startPoint: .topLeading, endPoint: .bottomTrailing), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                      Text(kind.title).font(Theme.font(18, .bold)).foregroundStyle(.white)
                      Text(kind.subtitle).font(Theme.font(13.5)).foregroundStyle(.white.opacity(0.72))
                    }
                    Spacer()
                    Image(systemName: "play.circle.fill")
                      .font(.system(size: 28))
                      .foregroundStyle(Theme.lavender)
                  }
                  .padding(14)
                  .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                }
                .buttonStyle(.plain)
              }

            case .radios:
              let list = radioFavs.favorites.isEmpty ? quickRadios : radioFavs.favorites
              if list.isEmpty {
                ProgressView().tint(.white).padding(.vertical, 36)
              } else {
                ForEach(list) { st in
                  Button {
                    Haptics.medium()
                    Task { await RadioBrowserService.shared.registerClick(uuid: st.id) }
                    player.play(st.asTrack, in: list.map(\.asTrack), context: "Rádio · \(st.country)")
                    showQuickDrawer = false
                  } label: {
                    HStack(spacing: 14) {
                      Image(systemName: "dot.radiowaves.left.and.right")
                        .font(.system(size: 22, weight: .bold))
                        .foregroundStyle(Theme.onPrism)
                        .frame(width: 50, height: 50)
                        .background(Theme.prismDiagonal, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                      VStack(alignment: .leading, spacing: 2) {
                        Text(st.name).font(Theme.font(17, .bold)).foregroundStyle(.white).lineLimit(1)
                        Text(st.displaySubtitle).font(Theme.font(13.5)).foregroundStyle(.white.opacity(0.72)).lineLimit(1)
                      }
                      Spacer()
                      Text(L("AO VIVO"))
                        .font(Theme.font(10, .heavy))
                        .foregroundStyle(Theme.rose)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Theme.rose.opacity(0.2), in: Capsule())
                    }
                    .padding(.horizontal, 14)
                    .frame(minHeight: 68)
                    .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                  }
                  .buttonStyle(.plain)
                }
              }

            case .favorites:
              let favs = Array(store.favoriteTracks.prefix(30))
              if favs.isEmpty {
                drawerEmpty(L("Você ainda não curtiu músicas"))
              } else {
                ForEach(favs) { tr in
                  carTrackRow(tr) {
                    player.play(tr, in: favs, context: L("Curtidas"))
                    showQuickDrawer = false
                  }
                }
              }
            }
          }
          .padding(.horizontal, 16)
          .padding(.bottom, 24)
        }
      }
      .background(Color(red: 0.05, green: 0.05, blue: 0.08).ignoresSafeArea())
      .navigationTitle(L("Acesso Rápido"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button(L("Fechar")) { showQuickDrawer = false }
            .fontWeight(.bold)
        }
      }
      .task(id: drawerTab) {
        if drawerTab == .radios && quickRadios.isEmpty && radioFavs.favorites.isEmpty {
          quickRadios = await RadioBrowserService.shared.stations(countryCode: "BR", tag: "", query: "", limit: 15)
        }
      }
    }
    .preferredColorScheme(.dark)
  }

  private func carTrackRow(_ tr: Track, action: @escaping () -> Void) -> some View {
    Button {
      Haptics.medium()
      action()
    } label: {
      HStack(spacing: 14) {
        TrackArtwork(track: tr, cornerRadius: 12, maxPixel: 180)
          .frame(width: 52, height: 52)
        VStack(alignment: .leading, spacing: 2) {
          Text(tr.title)
            .font(Theme.font(17, .bold))
            .foregroundStyle(.white)
            .lineLimit(1)
          Text(tr.artist)
            .font(Theme.font(14, .medium))
            .foregroundStyle(.white.opacity(0.72))
            .lineLimit(1)
        }
        Spacer()
        Image(systemName: "play.fill")
          .font(.system(size: 16, weight: .bold))
          .foregroundStyle(Theme.lavender)
      }
      .padding(.horizontal, 14)
      .frame(minHeight: 68)
      .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
    .buttonStyle(.plain).trackSwipe(tr)
  }

  private func drawerEmpty(_ text: String) -> some View {
    Text(text)
      .font(Theme.font(16, .medium))
      .foregroundStyle(.white.opacity(0.6))
      .padding(.vertical, 48)
  }

  private func flashHUD(icon: String, label: String) {
    hudTask?.cancel()
    hudIcon = icon
    hudLabel = label
    hudTask = Task {
      try? await Task.sleep(for: .milliseconds(950))
      guard !Task.isCancelled else { return }
      await MainActor.run {
        hudIcon = nil
        hudLabel = nil
      }
    }
  }

  private static let clockFormatter: DateFormatter = {
    let df = DateFormatter()
    df.dateFormat = "HH:mm"
    return df
  }()

  private static func fmtTime(_ sec: Double) -> String {
    guard sec.isFinite, sec >= 0 else { return "0:00" }
    let s = Int(sec)
    return String(format: "%d:%02d", s / 60, s % 60)
  }
}
