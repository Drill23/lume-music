import SwiftUI
import UIKit

// MARK: - 6.0 · Modo Carro (Cockpit automotivo completo)

/// Modo Carro projetado para direção segura:
/// • Tela sempre acesa + suporte automático a Retrato e Paisagem (suporte veicular);
/// • Botões extragrandes (≥ 72–90 pt) e alto contraste, com opção Modo Noite (baixo brilho);
/// • Gestos cegos na tela inteira: deslize ←/→ troca faixa, toque duplo pausa/toca, deslize ↑ abre fila e mixes;
/// • Relógio digital grande, indicador de saída Bluetooth/Carro, linha da letra ao vivo, troca rápida de EQ, Karaokê e Rádio.
struct CarModeView: View {
  @ObservedObject private var app = AppModel.shared
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var route = AudioRouteManager.shared
  @ObservedObject private var clock = PlaybackClock.shared
  @Environment(\.dismiss) private var dismiss

  @State private var nightSafe = false
  @State private var showQuickDrawer = false
  @State private var drawerTab: DrawerTab = .queue
  @State private var showGestureHint = true
  @State private var hudIcon: String?
  @State private var hudLabel: String?
  @State private var hudTask: Task<Void, Never>?
  @State private var scrubFraction: Double?

  enum DrawerTab: String, CaseIterable, Identifiable {
    case queue = "Fila"
    case mixes = "Mixes"
    case favorites = "Curtidas"
    case recent = "Recentes"
    var id: String { rawValue }
    var label: String { L(rawValue) }
  }

  var body: some View {
    GeometryReader { geo in
      let isLandscape = geo.size.width > geo.size.height
      ZStack {
        carBackdrop

        VStack(spacing: 0) {
          statusBar(isLandscape: isLandscape)
            .padding(.horizontal, isLandscape ? 28 : 20)
            .padding(.top, isLandscape ? 10 : 8)

          if isLandscape {
            landscapeCockpit(size: geo.size)
          } else {
            portraitCockpit(size: geo.size)
          }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)

        // HUD tátil central para feedback instantâneo de gestos cegos e controles rápidos
        if let icon = hudIcon, let label = hudLabel {
          VStack(spacing: 12) {
            Image(systemName: icon)
              .font(.system(size: 46, weight: .bold))
              .foregroundStyle(.white)
            Text(label)
              .font(Theme.font(18, .bold))
              .foregroundStyle(.white)
          }
          .padding(.horizontal, 34)
          .padding(.vertical, 26)
          .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 30, style: .continuous))
          .overlay(RoundedRectangle(cornerRadius: 30, style: .continuous).stroke(.white.opacity(0.28), lineWidth: 1))
          .shadow(color: .black.opacity(0.55), radius: 28, y: 12)
          .transition(.scale(scale: 0.85).combined(with: .opacity))
          .allowsHitTesting(false)
          .zIndex(50)
        }
      }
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
      route.refreshRoute(applyProfile: false)
      DispatchQueue.main.asyncAfter(deadline: .now() + 5.5) {
        withAnimation(.easeOut(duration: 0.6)) { showGestureHint = false }
      }
    }
    .onDisappear {
      UIApplication.shared.isIdleTimerDisabled = false
      OrientationLock.shared.lockPortrait()
    }
  }

  // MARK: - Fundo automotivo de alto contraste

  private var carBackdrop: some View {
    ZStack {
      Color(red: 0.03, green: 0.032, blue: 0.055).ignoresSafeArea()
      if !nightSafe {
        LinearGradient(
          colors: [
            player.palette.vibrant.opacity(0.42),
            player.palette.vibrant2.opacity(0.24),
            Color(red: 0.02, green: 0.02, blue: 0.04)
          ],
          startPoint: .topLeading,
          endPoint: .bottomTrailing
        )
        .ignoresSafeArea()
        .animation(.easeInOut(duration: 0.7), value: player.currentTrack?.id)
      }
      // Vinheta escura para leitura nítida sem ofuscar o motorista
      LinearGradient(
        colors: [.black.opacity(nightSafe ? 0.78 : 0.25), .black.opacity(nightSafe ? 0.92 : 0.72)],
        startPoint: .top,
        endPoint: .bottom
      )
      .ignoresSafeArea()
    }
  }

  // MARK: - Barra superior automotiva (Relógio + Saída de Áudio + Modo Noite + Fechar)

  private func statusBar(isLandscape: Bool) -> some View {
    HStack(spacing: 12) {
      TimelineView(.periodic(from: .now, by: 15)) { ctx in
        Text(Self.clockFormatter.string(from: ctx.date))
          .font(.system(size: isLandscape ? 28 : 26, weight: .bold, design: .rounded))
          .monospacedDigit()
          .foregroundStyle(.white)
      }

      HStack(spacing: 7) {
        Image(systemName: route.currentDeviceIcon)
          .font(.system(size: 14, weight: .bold))
          .foregroundStyle(Theme.lavender)
        Text(route.currentDeviceName)
          .font(Theme.font(13.5, .semibold))
          .foregroundStyle(.white.opacity(0.92))
          .lineLimit(1)
      }
      .padding(.horizontal, 12)
      .frame(height: 36)
      .background(.white.opacity(0.10), in: Capsule())
      .overlay(Capsule().stroke(.white.opacity(0.16), lineWidth: 1))

      Spacer()

      // Toggle Modo Noite (OLED ultra-escuro sem reflexo no para-brisa)
      Button {
        Haptics.selection()
        withAnimation(.easeInOut(duration: 0.25)) { nightSafe.toggle() }
        flashHUD(icon: nightSafe ? "moon.fill" : "sun.max.fill", label: nightSafe ? L("Brilho reduzido") : L("Brilho padrão"))
      } label: {
        Image(systemName: nightSafe ? "moon.fill" : "moon")
          .font(.system(size: 19, weight: .bold))
          .foregroundStyle(nightSafe ? Theme.lavender : .white)
          .frame(width: 48, height: 48)
          .background(nightSafe ? Theme.lavender.opacity(0.24) : .white.opacity(0.10), in: Circle())
          .overlay(Circle().stroke(.white.opacity(0.18), lineWidth: 1))
      }
      .buttonStyle(.plain)
      .accessibilityLabel(L("Alternar brilho noturno"))

      // Botão grande para sair do Modo Carro
      Button {
        Haptics.light()
        app.showCarMode = false
        dismiss()
      } label: {
        Image(systemName: "xmark")
          .font(.system(size: 19, weight: .bold))
          .foregroundStyle(.white)
          .frame(width: 48, height: 48)
          .background(.white.opacity(0.14), in: Circle())
          .overlay(Circle().stroke(.white.opacity(0.20), lineWidth: 1))
      }
      .buttonStyle(.plain)
      .accessibilityLabel(L("Sair do Modo Carro"))
    }
  }

  // MARK: - Layout Retrato (suporte vertical no painel)

  private func portraitCockpit(size: CGSize) -> some View {
    let artSide = min(size.width - 68, max(190, size.height * 0.32))
    return VStack(spacing: 16) {
      Spacer(minLength: 4)

      gestureStage(artSide: artSide, isLandscape: false)

      trackMeta(centered: true, isLandscape: false)
        .padding(.horizontal, 24)

      if let line = currentLyricLine {
        liveLyricTicker(line)
          .padding(.horizontal, 24)
      }

      carProgressBar
        .padding(.horizontal, 24)

      Spacer(minLength: 4)

      mainTransport(large: true)
        .padding(.horizontal, 20)

      quickCockpitStrip
        .padding(.horizontal, 18)
        .padding(.bottom, 12)
    }
  }

  // MARK: - Layout Paisagem (painel horizontal estilo CarPlay)

  private func landscapeCockpit(size: CGSize) -> some View {
    let artSide = min(size.height * 0.62, size.width * 0.34, 245)
    return HStack(spacing: 26) {
      VStack(spacing: 14) {
        gestureStage(artSide: artSide, isLandscape: true)
        if showGestureHint {
          Text(L("Deslize ←/→ · 2× toques pausa · ↑ Fila"))
            .font(Theme.font(12, .medium))
            .foregroundStyle(.white.opacity(0.55))
        }
      }
      .frame(maxWidth: size.width * 0.40)

      VStack(alignment: .leading, spacing: 14) {
        Spacer(minLength: 0)
        trackMeta(centered: false, isLandscape: true)

        if let line = currentLyricLine {
          liveLyricTicker(line)
        }

        carProgressBar

        mainTransport(large: false)

        quickCockpitStrip
        Spacer(minLength: 0)
      }
      .frame(maxWidth: .infinity)
    }
    .padding(.horizontal, 28)
    .padding(.vertical, 8)
  }

  // MARK: - Palco com Gestos Cegos (Swipe ←/→, 2x toque, Swipe ↑)

  private func gestureStage(artSide: CGFloat, isLandscape: Bool) -> some View {
    VStack(spacing: 10) {
      ZStack {
        if let tr = player.currentTrack {
          TrackArtwork(track: tr, cornerRadius: 28, maxPixel: 800)
            .frame(width: artSide, height: artSide)
            .overlay(
              RoundedRectangle(cornerRadius: 28, style: .continuous)
                .stroke(.white.opacity(0.24), lineWidth: 1.2)
            )
            .shadow(color: .black.opacity(0.65), radius: 26, y: 12)
            .scaleEffect(player.isPlaying ? 1.0 : 0.94)
            .animation(.spring(response: 0.42, dampingFraction: 0.78), value: player.isPlaying)
        } else {
          RoundedRectangle(cornerRadius: 28, style: .continuous)
            .fill(.white.opacity(0.08))
            .frame(width: artSide, height: artSide)
            .overlay {
              VStack(spacing: 10) {
                Image(systemName: "car.fill")
                  .font(.system(size: 46, weight: .semibold))
                  .foregroundStyle(Theme.prism)
                Text(L("Escolha um Mix abaixo"))
                  .font(Theme.font(15, .semibold))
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
        Text(L("Deslize na capa para trocar · 2× toques pausa · ↑ Fila"))
          .font(Theme.font(12, .medium))
          .foregroundStyle(.white.opacity(0.55))
          .transition(.opacity)
      }
    }
  }

  // MARK: - Título, Artista e Letra ao vivo

  private func trackMeta(centered: Bool, isLandscape: Bool) -> some View {
    VStack(alignment: centered ? .center : .leading, spacing: 4) {
      Text(player.currentTrack?.title ?? L("Modo Carro Lume"))
        .font(.system(size: isLandscape ? 28 : 26, weight: .bold, design: .rounded))
        .foregroundStyle(.white)
        .lineLimit(1)
        .minimumScaleFactor(0.75)

      Text(player.currentTrack?.artist ?? L("Pronto para dirigir"))
        .font(Theme.font(isLandscape ? 19 : 18, .semibold))
        .foregroundStyle(.white.opacity(0.74))
        .lineLimit(1)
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

  private func liveLyricTicker(_ text: String) -> some View {
    HStack(spacing: 8) {
      Image(systemName: player.karaokeEnabled ? "mic.slash.fill" : "quote.opening")
        .font(.system(size: 12, weight: .bold))
        .foregroundStyle(Theme.lavender)
      Text(text)
        .font(Theme.font(14.5, .semibold))
        .foregroundStyle(.white.opacity(0.92))
        .lineLimit(1)
    }
    .padding(.horizontal, 14)
    .padding(.vertical, 8)
    .frame(maxWidth: .infinity)
    .background(.white.opacity(0.08), in: Capsule())
    .overlay(Capsule().stroke(.white.opacity(0.14), lineWidth: 1))
  }

  // MARK: - Barra de progresso espessa (fácil de tocar)

  private var carProgressBar: some View {
    let dur = max(1, player.duration)
    let frac = scrubFraction ?? min(1, max(0, clock.currentTime / dur))
    return VStack(spacing: 6) {
      GeometryReader { g in
        let w = max(1, g.size.width)
        ZStack(alignment: .leading) {
          Capsule().fill(.white.opacity(0.18)).frame(height: 10)
          Capsule()
            .fill(Theme.prismDiagonal)
            .frame(width: max(10, w * frac), height: 10)
        }
        .frame(height: 32)
        .contentShape(Rectangle())
        .gesture(
          DragGesture(minimumDistance: 0)
            .onChanged { v in
              scrubFraction = min(1, max(0, v.location.x / w))
            }
            .onEnded { v in
              let target = min(1, max(0, v.location.x / w))
              scrubFraction = nil
              Haptics.light()
              player.seek(to: target * dur)
            }
        )
      }
      .frame(height: 32)

      HStack {
        Text(Self.fmtTime(frac * dur))
        Spacer()
        Text("-\(Self.fmtTime(max(0, dur - frac * dur)))")
      }
      .font(Theme.font(13, .semibold))
      .monospacedDigit()
      .foregroundStyle(.white.opacity(0.7))
    }
  }

  // MARK: - Controles Gigantes (≥ 72–90 pt)

  private func mainTransport(large: Bool) -> some View {
    let playSize: CGFloat = large ? 92 : 78
    let skipSize: CGFloat = large ? 74 : 64
    let sideSize: CGFloat = large ? 56 : 50
    let isFav = player.currentTrack.map { store.isFavorite($0.id) } ?? false

    return HStack(spacing: large ? 16 : 14) {
      // Curtir
      Button {
        guard let tr = player.currentTrack else { return }
        Haptics.medium()
        let added = !isFav
        store.toggleFavorite(tr)
        flashHUD(icon: added ? "heart.fill" : "heart.slash", label: added ? L("Curtida") : L("Removida"))
      } label: {
        Image(systemName: isFav ? "heart.fill" : "heart")
          .font(.system(size: 24, weight: .bold))
          .foregroundStyle(isFav ? Theme.rose : .white)
          .frame(width: sideSize, height: sideSize)
          .background(isFav ? Theme.rose.opacity(0.22) : .white.opacity(0.10), in: Circle())
      }
      .buttonStyle(PressableStyle(scale: 0.92))

      Spacer(minLength: 0)

      // Anterior
      Button {
        Haptics.rigid()
        player.previousTrack()
        flashHUD(icon: "backward.end.fill", label: L("Anterior"))
      } label: {
        Image(systemName: "backward.end.fill")
          .font(.system(size: large ? 30 : 26, weight: .bold))
          .foregroundStyle(.white)
          .frame(width: skipSize, height: skipSize)
          .background(.white.opacity(0.12), in: Circle())
          .overlay(Circle().stroke(.white.opacity(0.18), lineWidth: 1))
      }
      .buttonStyle(PressableStyle(scale: 0.92))

      // Play / Pause GIGANTE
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
            .shadow(color: Theme.lavender.opacity(0.55), radius: 22, y: 8)
          if player.isLoading {
            ProgressView().tint(.white).scaleEffect(1.3)
          } else {
            Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
              .font(.system(size: large ? 40 : 34, weight: .bold))
              .foregroundStyle(Theme.onPrism)
              .offset(x: player.isPlaying ? 0 : 3)
          }
        }
        .frame(width: playSize, height: playSize)
      }
      .buttonStyle(PressableStyle(scale: 0.93))

      // Próxima
      Button {
        Haptics.rigid()
        player.nextTrack()
        flashHUD(icon: "forward.end.fill", label: L("Próxima"))
      } label: {
        Image(systemName: "forward.end.fill")
          .font(.system(size: large ? 30 : 26, weight: .bold))
          .foregroundStyle(.white)
          .frame(width: skipSize, height: skipSize)
          .background(.white.opacity(0.12), in: Circle())
          .overlay(Circle().stroke(.white.opacity(0.18), lineWidth: 1))
      }
      .buttonStyle(PressableStyle(scale: 0.92))

      Spacer(minLength: 0)

      // Aleatório
      Button {
        Haptics.selection()
        player.shuffleEnabled.toggle()
        flashHUD(icon: "shuffle", label: player.shuffleEnabled ? L("Aleatório ligado") : L("Aleatório desligado"))
      } label: {
        Image(systemName: "shuffle")
          .font(.system(size: 22, weight: .bold))
          .foregroundStyle(player.shuffleEnabled ? Theme.lavender : .white)
          .frame(width: sideSize, height: sideSize)
          .background(player.shuffleEnabled ? Theme.lavender.opacity(0.24) : .white.opacity(0.10), in: Circle())
      }
      .buttonStyle(PressableStyle(scale: 0.92))
    }
  }

  // MARK: - Barra de Ações Rápidas do Cockpit (Fila/Mixes · EQ · Karaokê · Rádio)

  private var quickCockpitStrip: some View {
    HStack(spacing: 10) {
      cockpitPill(icon: "list.bullet", title: L("Fila & Mixes"), active: false) {
        Haptics.light()
        showQuickDrawer = true
      }

      cockpitPill(icon: "slider.horizontal.3", title: shortProfileLabel, active: store.soundProfile != .natural) {
        let presets: [SoundProfile] = [.natural, .bass, .vocal, .cinema, .night]
        let idx = presets.firstIndex(of: store.soundProfile) ?? 0
        let next = presets[(idx + 1) % presets.count]
        player.applySoundProfile(next)
        flashHUD(icon: "slider.horizontal.3", label: next.label)
      }

      cockpitPill(icon: "mic.slash.fill", title: L("Karaokê"), active: player.karaokeEnabled) {
        player.toggleKaraoke()
        flashHUD(icon: "mic.slash.fill", label: player.karaokeEnabled ? L("Karaokê ligado") : L("Karaokê desligado"))
      }

      cockpitPill(icon: "infinity", title: L("Rádio"), active: player.autoplayRadio) {
        Haptics.selection()
        player.autoplayRadio.toggle()
        flashHUD(icon: "infinity", label: player.autoplayRadio ? L("Rádio ligada") : L("Rádio desligada"))
      }
    }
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

  private func cockpitPill(icon: String, title: String, active: Bool, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      VStack(spacing: 5) {
        Image(systemName: icon)
          .font(.system(size: 18, weight: .bold))
        Text(title)
          .font(Theme.font(11.5, .bold))
          .lineLimit(1)
          .minimumScaleFactor(0.8)
      }
      .foregroundStyle(active ? Theme.onPrism : .white)
      .frame(maxWidth: .infinity)
      .frame(height: 58)
      .background {
        if active {
          RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Theme.prismDiagonal)
        } else {
          RoundedRectangle(cornerRadius: 18, style: .continuous).fill(.white.opacity(0.11))
        }
      }
      .overlay(
        RoundedRectangle(cornerRadius: 18, style: .continuous)
          .stroke(.white.opacity(active ? 0.35 : 0.16), lineWidth: 1)
      )
    }
    .buttonStyle(PressableStyle(scale: 0.95))
  }

  // MARK: - Gaveta Rápida Automotiva (linhas grandes de 68 pt para toque fácil)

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

            case .recent:
              let rec = Array(store.recentTracks.prefix(30))
              if rec.isEmpty {
                drawerEmpty(L("Nenhuma música recente"))
              } else {
                ForEach(rec) { tr in
                  carTrackRow(tr) {
                    player.play(tr, in: rec, context: L("Recentes"))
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
    .buttonStyle(.plain)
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
