import SwiftUI

/// Balística física de agulha para VU meters analógicos (ataque rápido, decaimento suave sem jitter).
final class VUBallistics {
  private var l: Double = 0
  private var r: Double = 0
  private var last: Double = 0

  func step(now: Double, targetL: Double, targetR: Double) -> (Double, Double) {
    let dt = last == 0 ? 0.016 : min(0.08, max(0.004, now - last))
    last = now
    let tauL = targetL > l ? 0.045 : 0.24
    let tauR = targetR > r ? 0.045 : 0.24
    l += (targetL - l) * (1 - exp(-dt / tauL))
    r += (targetR - r) * (1 - exp(-dt / tauR))
    return (l, r)
  }
}

/// Posição "ao vivo" da fita: extrapola o relógio entre as atualizações do player.
struct CassetteLive {
  var playing: Bool
  var anchorTime: Double
  var anchorDate: Date
  var duration: Double

  func progress(at date: Date) -> Double {
    guard duration > 1 else { return 0 }
    let t = playing ? anchorTime + date.timeIntervalSince(anchorDate) : anchorTime
    return min(1, max(0, t / duration))
  }
}

// MARK: - Palco "K7"

struct CassetteStage: View {
  let track: Track
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var clock = PlaybackClock.shared
  @ObservedObject private var art = ArtworkStore.shared
  @ObservedObject private var store = LibraryStore.shared
  @Environment(\.displayScale) private var displayScale

  @State private var sideB = false
  @State private var anchorTime: Double = 0
  @State private var anchorDate = Date()

  var body: some View {
    GeometryReader { g in
      if g.size.width <= 1 || g.size.height <= 1 {
        Color.clear
      } else {
        let dockH: CGFloat = 44
        let availH = max(150, g.size.height - dockH - 40)
        let W = max(1, min(g.size.width - 28, availH * TapeGeo.aspect, 420))
        ZStack {
          VStack(spacing: 18) {
            Spacer(minLength: 0)
            freeCassette(W)
            dock
              .padding(.trailing, 52)
              .padding(.horizontal, 14)
              .frame(height: dockH)
          }
          .padding(.bottom, 8)
          .frame(width: g.size.width, height: g.size.height)

          StageStyleOrb(icon: "recordingtape", accessibilityLabel: L("Estilo da fita K7"), title: nil, placement: .bottomTrailing) { _ in
            VStack(alignment: .leading, spacing: 8) {
              StageSectionHeader(title: L("FITA"), trailing: store.cassetteStyle.label)
              ForEach(CassetteStyle.allCases) { st in
                StageOptionRow(title: st.label, subtitle: subtitle(for: st), selected: store.cassetteStyle == st) {
                  Circle().fill(swatch(for: st)).overlay(Circle().stroke(Color.white.opacity(0.45), lineWidth: 0.8))
                } action: {
                  withAnimation(.easeInOut(duration: 0.3)) { store.cassetteStyle = st }
                }
              }
            }
            .padding(.bottom, 4)
          }
        }
      }
    }
    .usesDeviceTilt()
    .onAppear { anchor() }
    .onChange(of: clock.currentTime) { _, _ in anchor() }
    .onChange(of: player.isPlaying) { _, _ in anchor() }
    .onChange(of: track.id) { _, _ in sideB = false }
    .task(id: store.cassetteStyle) {
      // aquece o outro lado para o flip não piscar
      let px = Int(380 * displayScale)
      _ = await LumeTextures.shared.cassette(style: store.cassetteStyle, sideB: true, px: px)
      _ = await CassetteGlossCache.shared.depth(style: store.cassetteStyle, px: px)
    }
  }

  private func anchor() {
    anchorTime = clock.currentTime
    anchorDate = Date()
  }

  private func subtitle(for style: CassetteStyle) -> String {
    switch style {
    case .smokedStudio: return L("Plástico fumê, engrenagens à vista")
    case .crystalClear: return L("Transparente, mecanismo visível")
    case .metallicChrome: return L("Cromo Tipo II, acabamento espelhado")
    case .vintageCream: return L("Creme dos anos 80")
    }
  }

  private func swatch(for style: CassetteStyle) -> LinearGradient {
    switch style {
    case .smokedStudio: return LinearGradient(colors: [Color(white: 0.34), Color(white: 0.08)], startPoint: .top, endPoint: .bottom)
    case .crystalClear: return LinearGradient(colors: [Color(red: 0.85, green: 0.93, blue: 0.97), Color(red: 0.55, green: 0.68, blue: 0.78)], startPoint: .top, endPoint: .bottom)
    case .metallicChrome: return LinearGradient(colors: [Color(white: 0.95), Color(white: 0.45)], startPoint: .top, endPoint: .bottom)
    case .vintageCream: return LinearGradient(colors: [Color(red: 0.96, green: 0.92, blue: 0.80), Color(red: 0.80, green: 0.72, blue: 0.56)], startPoint: .top, endPoint: .bottom)
    }
  }

  // MARK: fita em primeiro plano

  private func freeCassette(_ W: CGFloat) -> some View {
    let live = CassetteLive(playing: player.isPlaying, anchorTime: anchorTime, anchorDate: anchorDate, duration: max(1, clock.duration))
    let seconds = max(1, clock.duration)
    return CassetteFlipWrapper(angle: sideB ? 180 : 0) {
      CassetteTape(width: W, title: track.title, artist: track.artist, artworkURL: player.currentArtwork,
                   sideB: false, progress: 0, seconds: seconds, style: store.cassetteStyle, live: live)
    } back: {
      CassetteTape(width: W, title: track.title, artist: track.artist, artworkURL: art.photo(for: track.artist) ?? player.currentArtwork,
                   sideB: true, progress: 0, seconds: seconds, style: store.cassetteStyle, live: live)
    }
    .frame(width: W, height: W / TapeGeo.aspect)
    .contentShape(Rectangle())
    .onTapGesture { Haptics.medium(); player.togglePlayPause() }
    .accessibilityElement()
    .accessibilityLabel(L("Fita K7"))
    .accessibilityHint(L("Toque para tocar ou pausar"))
    .accessibilityAddTraits(.isButton)
  }

  // MARK: doca

  private var dock: some View {
    HStack(spacing: 8) {
      Button {
        Haptics.medium()
        Task { await ArtworkStore.shared.ensurePhoto(track.artist) }
        withAnimation(.spring(response: 0.7, dampingFraction: 0.82)) { sideB.toggle() }
      } label: {
        HStack(spacing: 6) {
          Image(systemName: "arrow.triangle.2.circlepath").font(.system(size: 16, weight: .semibold))
          Text(sideB ? L("Lado A") : L("Lado B")).font(Theme.font(13.5, .semibold))
        }
        .foregroundStyle(Theme.text)
        .padding(.horizontal, 14)
        .frame(minWidth: 108, minHeight: 44)
        .contentShape(Capsule())
        .glassCapsule(interactive: true)
      }
      .buttonStyle(PressableStyle(scale: 0.94))
      .accessibilityLabel(sideB ? L("Virar para o lado A") : L("Virar para o lado B"))

      VUDock()
        .frame(minWidth: 100)
    }
    .glassGroup(spacing: 8)
  }
}

/// Dois VUs analógicos discretos. Observa o espectro só aqui (e só com a música tocando), sem refazer o palco inteiro.
private struct VUDock: View {
  @ObservedObject private var activeTrack = ActiveTrackState.shared
  @ObservedObject private var gov = PerfGovernor.shared
  @ObservedObject private var tiltSensor = DeviceTilt.shared
  @State private var phys = VUBallistics()
  @Environment(\.displayScale) private var displayScale

  var body: some View {
    GeometryReader { g in
      if g.size.width <= 1 || g.size.height <= 1 {
        Color.clear
      } else {
        let w = max(1, min(64, (g.size.width - 30) / 2))
        let face = LumeTextures.shared.vuFace(px: max(2, Int(w * displayScale)))
        let tiltNeedsClock = !gov.reduced && (tiltSensor.isMoving || !tiltSensor.isLive)
        TimelineView(.animation(minimumInterval: gov.glossInterval, paused: !gov.isActive || (!activeTrack.isPlaying && !tiltNeedsClock))) { tl in
          let now = tl.date.timeIntervalSinceReferenceDate
          let raw = levels(at: tl.date)
          let s = phys.step(now: now, targetL: raw.0, targetR: raw.1)
          let tilt = DeviceTilt.shared.sample(at: now)
          HStack(spacing: 10) {
            dial(face, w: w, level: s.0, tilt: tilt)
            dial(face, w: w, level: s.1, tilt: tilt)
          }
          .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
      }
    }
    .environment(\.layoutDirection, .leftToRight)
    .frame(height: 44)
    .glassCapsule()
    .accessibilityHidden(true)
  }

  private func dial(_ face: UIImage, w: CGFloat, level: Double, tilt: DeviceTilt.Tilt) -> some View {
    let h = w * 0.62
    let lv = min(1, max(0, level))
    let fancy = !gov.reduced
    let shape = RoundedRectangle(cornerRadius: h * 0.16, style: .continuous)
    return ZStack {
      Image(uiImage: face).resizable().frame(width: w, height: h)
      // luz de fundo quente: respira com o nível
      RadialGradient(colors: [Color(red: 1.0, green: 0.70, blue: 0.28).opacity(0.07 + 0.36 * lv),
                              Color(red: 1.0, green: 0.62, blue: 0.20).opacity(0)],
                     center: UnitPoint(x: 0.5, y: 1.0), startRadius: 0, endRadius: w * 0.62)
        .frame(width: w, height: h)
        .blendMode(.screen)
      // sombra da agulha sobre o mostrador (oposta à luz)
      Capsule()
        .fill(Color.black.opacity(0.22))
        .frame(width: 1.3, height: h * 0.80)
        .rotationEffect(.degrees(-48 + 96 * lv), anchor: .bottom)
        .position(x: w / 2, y: h - h * 0.40)
        .offset(x: 1.0 - tilt.x * 1.6, y: 0.9)
      Capsule()
        .fill(Color.black.opacity(0.85))
        .frame(width: 1.3, height: h * 0.80)
        .rotationEffect(.degrees(-48 + 96 * lv), anchor: .bottom)
        .position(x: w / 2, y: h - h * 0.40)
      Circle().fill(Color.black.opacity(0.85)).frame(width: h * 0.10).position(x: w / 2, y: h * 0.99)
      Circle()
        .fill(level > 0.84 ? Color.red : Color.red.opacity(0.2))
        .frame(width: h * 0.09)
        .position(x: w * 0.88, y: h * 0.84)
      // vidro: reflexo que corre com a inclinação + borda de relevo
      TiltSheen(tilt: tilt, intensity: 0.55, width: 0.30, angle: -24)
        .frame(width: w, height: h)
      if fancy {
        TiltSheen(tilt: DeviceTilt.Tilt(x: tilt.x + 0.5, y: tilt.y), intensity: 0.35, width: 0.05, angle: -24)
          .frame(width: w, height: h)
      }
      shape
        .strokeBorder(LinearGradient(colors: [Color.white.opacity(0.45), Color.white.opacity(0.0), Color.black.opacity(0.35)],
                                     startPoint: .top, endPoint: .bottom), lineWidth: 0.8)
        .frame(width: w, height: h)
    }
    .frame(width: w, height: h)
    .clipShape(shape)
  }

  private func levels(at date: Date) -> (Double, Double) {
    let sp = AudioSpectrum.shared
    if sp.isLive {
      let b = sp.bands
      let half = max(1, b.count / 2)
      let low = b.prefix(half).reduce(0, +) / Float(half)
      let high = b.suffix(half).reduce(0, +) / Float(half)
      let l = 0.06 + Double(sp.level) * 0.58 + Double(low) * 0.22
      let r = 0.06 + Double(sp.level) * 0.58 + Double(high) * 0.26
      return (min(1, l), min(1, r))
    }
    guard activeTrack.isPlaying else { return (0, 0) }
    let t = date.timeIntervalSinceReferenceDate
    let base = 0.55 + 0.20 * sin(t * 2.3) * cos(t * 0.7)
    let l = base + 0.16 * sin(t * 9.1) + 0.08 * sin(t * 17.3)
    let r = base + 0.16 * sin(t * 8.3 + 1) + 0.08 * cos(t * 15.1)
    return (min(1, max(0, l)), min(1, max(0, r)))
  }
}

/// Flip 3D verdadeiro em 180° sem espelhar o texto do verso.
private struct CassetteFlipWrapper<Front: View, Back: View>: View, Animatable {
  var angle: Double
  @ViewBuilder var front: () -> Front
  @ViewBuilder var back: () -> Back

  var animatableData: Double {
    get { angle }
    set { angle = newValue }
  }

  var body: some View {
    ZStack {
      if angle < 90 {
        front()
      } else {
        back().rotation3DEffect(.degrees(180), axis: (0, 1, 0))
      }
    }
    .rotation3DEffect(.degrees(angle), axis: (0, 1, 0), perspective: 0.45)
  }
}

/// Estado dos carretéis (ângulos acumulados), mutável sem refazer a view.
final class ReelState {
  var aL: Double = 0
  var aR: Double = 0
  private var last: Double = 0
  func step(now: Double, rL: CGFloat, rR: CGFloat, animate: Bool) -> (Double, Double) {
    let dt = last == 0 ? 0 : min(0.1, max(0, now - last))
    last = now
    if animate {
      // física: a fita passa na mesma velocidade linear v pelos dois rolos, então ω = v / raio
      // (rolo menor gira mais rápido). v e raio em larguras da fita; ω em rad/s -> graus.
      let v = 0.34
      aL -= v / Double(max(0.03, rL)) * 180 / .pi * dt
      aR -= v / Double(max(0.03, rR)) * 180 / .pi * dt
    }
    return (aL, aR)
  }
}

// MARK: - Fita K7

struct CassetteTape: View {
  let width: CGFloat
  let title: String
  let artist: String
  let artworkURL: String
  let sideB: Bool
  let progress: Double
  let seconds: Double
  var style: CassetteStyle = .smokedStudio
  var live: CassetteLive? = nil

  @Environment(\.displayScale) private var displayScale
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @ObservedObject private var gov = PerfGovernor.shared
  @ObservedObject private var tiltSensor = DeviceTilt.shared
  @State private var layers: CassetteLayers?
  @State private var depth: UIImage?
  @State private var reels = ReelState()

  private var safeWidth: CGFloat { max(1, width) }
  private var px: Int { max(2, Int((safeWidth * displayScale).rounded())) }

  var body: some View {
    let w = safeWidth
    let h = max(1, w / TapeGeo.aspect)
    let L = layers ?? LumeTextures.shared.cachedCassette(style: style, sideB: sideB, px: px)
    let parts = LumeTextures.shared.tapeParts()
    ZStack {
      if let L {
        tapeStage(L: L, w: w, h: h, parts: parts)
        labelText(w: w)
      } else {
        RoundedRectangle(cornerRadius: w * 0.034, style: .continuous).fill(Color.white.opacity(0.08)).frame(width: w, height: h)
      }
    }
    .environment(\.layoutDirection, .leftToRight)
    .frame(width: w, height: h)
    .task(id: "\(style.rawValue)|\(sideB)|\(px)") {
      if let hit = LumeTextures.shared.cachedCassette(style: style, sideB: sideB, px: px) {
        layers = hit
      } else {
        layers = await LumeTextures.shared.cassette(style: style, sideB: sideB, px: px)
      }
      depth = await CassetteGlossCache.shared.depth(style: style, px: px)
    }
  }

  // MARK: palco da fita (reflexos + carretéis, num único relógio)

  @ViewBuilder
  private func tapeStage(L: CassetteLayers, w: CGFloat, h: CGFloat, parts: (hub: UIImage, pack: UIImage)) -> some View {
    if let live {
      // 6.5: Carretéis da fita SEMPRE giram ao tocar (mesmo com Reduzir Movimento ativo!).
      // Quando pausada, entra em Smart Gyro Sleep se o celular estiver parado na mesa (0% GPU).
      let tiltNeedsClock = !reduceMotion && !gov.reduced && (tiltSensor.isMoving || !tiltSensor.isLive)
      let paused = !gov.isActive || (!live.playing && !tiltNeedsClock)
      let interval = live.playing ? gov.frameInterval : gov.glossInterval
      TimelineView(.animation(minimumInterval: interval, paused: paused)) { tl in
        let now = tl.date.timeIntervalSinceReferenceDate
        stageLayers(L: L, w: w, h: h, parts: parts, p: live.progress(at: tl.date), now: now,
                    tilt: DeviceTilt.shared.sample(at: now), animate: live.playing)
      }
    } else {
      stageLayers(L: L, w: w, h: h, parts: parts, p: progress, now: 0, tilt: .rest, animate: false)
    }
  }

  private func stageLayers(L: CassetteLayers, w: CGFloat, h: CGFloat, parts: (hub: UIImage, pack: UIImage),
                           p: Double, now: Double, tilt: DeviceTilt.Tilt, animate: Bool) -> some View {
    let fancy = !gov.reduced
    let win = CGRect(x: TapeGeo.windowRect.minX * w, y: TapeGeo.windowRect.minY * w,
                     width: TapeGeo.windowRect.width * w, height: TapeGeo.windowRect.height * w)
    // a sombra cai para o lado oposto à luz
    let shX = fancy ? -tilt.x * w * 0.030 : 0
    let shY = fancy ? -tilt.y * w * 0.012 : 0
    let windowDepth = depth ?? CassetteGlossCache.shared.cachedDepth(style: style, px: px)
    return ZStack {
      Image(uiImage: L.shadow)
        .resizable()
        .frame(width: w * (1 + 2 * TapeGeo.shadowMarginX), height: h + w * (TapeGeo.shadowMarginTop + TapeGeo.shadowMarginBottom))
        .offset(x: shX, y: w * (TapeGeo.shadowMarginBottom - TapeGeo.shadowMarginTop) / 2 + shY)
        .allowsHitTesting(false)
      Image(uiImage: L.back).resizable().frame(width: w, height: h)
      reelsView(p: p, now: now, w: w, h: h, parts: parts, animate: animate, tilt: tilt, fancy: fancy)
      if let windowDepth {
        // os rolos ficam "atrás do plástico": levemente mais escuros, com sombra interna da janela
        Image(uiImage: windowDepth).resizable()
          .frame(width: win.width, height: win.height)
          .position(x: win.midX, y: win.midY)
          .allowsHitTesting(false)
      }
      Image(uiImage: L.front).resizable().frame(width: w, height: h)
      CassetteGloss(style: style, tilt: tilt, w: w, h: h, fancy: fancy)
    }
    .frame(width: w, height: h)
  }

  // MARK: carretéis (única parte que gira)

  private func reelsView(p: Double, now: Double, w: CGFloat, h: CGFloat, parts: (hub: UIImage, pack: UIImage),
                         animate: Bool, tilt: DeviceTilt.Tilt, fancy: Bool) -> some View {
    // quantidade de fita: o rolo esquerdo diminui e o direito aumenta com o progresso da música
    let a = TapeGeo.rFull * TapeGeo.rFull - TapeGeo.rEmpty * TapeGeo.rEmpty
    let q = CGFloat(min(1, max(0, p)))
    let rL = sqrt(TapeGeo.rFull * TapeGeo.rFull - q * a)
    let rR = sqrt(TapeGeo.rEmpty * TapeGeo.rEmpty + q * a)
    let ang = animate ? reels.step(now: now, rL: rL, rR: rR, animate: true) : (reels.aL, reels.aR)
    let cL = CGPoint(x: TapeGeo.reelL.x * w, y: TapeGeo.reelL.y * w)
    let cR = CGPoint(x: TapeGeo.reelR.x * w, y: TapeGeo.reelR.y * w)
    let path = tapePath(w: w, rL: rL, rR: rR)
    let lw = max(1, w * 0.0055)
    // paralaxe: o conteúdo mais fundo na janela desliza um pouco contra o plástico
    let par = fancy ? CGSize(width: -tilt.x * w * 0.0035, height: tilt.y * w * 0.0025) : .zero
    // luz sobre a fita: brilho acetinado cresce com a inclinação
    let satin = 0.30 + 0.35 * tilt.magnitude
    let ink = Color(red: 0.30, green: 0.18, blue: 0.10)
    return ZStack {
      packShadow(c: cL, r: rL * w, tilt: tilt, w: w)
      packShadow(c: cR, r: rR * w, tilt: tilt, w: w)
      path.stroke(ink, style: StrokeStyle(lineWidth: lw, lineCap: .round))
      path.stroke(Color(red: 0.80, green: 0.56, blue: 0.36).opacity(satin), style: StrokeStyle(lineWidth: lw * 0.38, lineCap: .round))
        .offset(x: -lw * 0.18, y: -lw * 0.26)
      Image(uiImage: parts.pack).resizable()
        .frame(width: TapeGeo.rFull * 2 * w, height: TapeGeo.rFull * 2 * w)
        .scaleEffect(rL / TapeGeo.rFull)
        .position(cL)
      Image(uiImage: parts.pack).resizable()
        .frame(width: TapeGeo.rFull * 2 * w, height: TapeGeo.rFull * 2 * w)
        .scaleEffect(rR / TapeGeo.rFull)
        .position(cR)
      if fancy {
        packSheen(c: cL, r: rL * w, tilt: tilt)
        packSheen(c: cR, r: rR * w, tilt: tilt)
      }
      Image(uiImage: parts.hub).resizable()
        .frame(width: TapeGeo.hubR * 2 * w, height: TapeGeo.hubR * 2 * w)
        .rotationEffect(.degrees(ang.0))
        .position(cL)
      Image(uiImage: parts.hub).resizable()
        .frame(width: TapeGeo.hubR * 2 * w, height: TapeGeo.hubR * 2 * w)
        .rotationEffect(.degrees(ang.1))
        .position(cR)
      hubGlint(c: cL, r: TapeGeo.hubR * w, tilt: tilt)
      hubGlint(c: cR, r: TapeGeo.hubR * w, tilt: tilt)
    }
    .frame(width: w, height: h)
    .offset(par)
    .allowsHitTesting(false)
  }

  /// Sombra de contato do rolo de fita no fundo da janela (oposta à luz).
  private func packShadow(c: CGPoint, r: CGFloat, tilt: DeviceTilt.Tilt, w: CGFloat) -> some View {
    let end = r * 1.22
    return Circle()
      .fill(RadialGradient(stops: [
        .init(color: .black.opacity(0), location: 0.78),
        .init(color: .black.opacity(0.40), location: 0.86),
        .init(color: .black.opacity(0), location: 1),
      ], center: .center, startRadius: 0, endRadius: end))
      .frame(width: end * 2, height: end * 2)
      .position(x: c.x - tilt.x * w * 0.0035 + w * 0.0015, y: c.y + w * 0.0045)
  }

  /// Brilho cônico do óxido na fita enrolada: não gira com o carretel, só acompanha a luz.
  private func packSheen(c: CGPoint, r: CGFloat, tilt: DeviceTilt.Tilt) -> some View {
    let a = 0.15 + 0.18 * tilt.magnitude
    return Circle()
      .fill(AngularGradient(stops: [
        .init(color: .white.opacity(0), location: 0.00),
        .init(color: Color(red: 1.0, green: 0.86, blue: 0.70).opacity(a), location: 0.05),
        .init(color: .white.opacity(0), location: 0.12),
        .init(color: .white.opacity(0), location: 0.50),
        .init(color: Color(red: 1.0, green: 0.86, blue: 0.70).opacity(a * 0.7), location: 0.55),
        .init(color: .white.opacity(0), location: 0.62),
        .init(color: .white.opacity(0), location: 1.00),
      ], center: .center, angle: .radians(tilt.angle - 0.2)))
      .frame(width: r * 2, height: r * 2)
      .position(c)
  }

  /// Brilho pontual no plástico do carretel (fixo: o carretel gira por baixo dele).
  private func hubGlint(c: CGPoint, r: CGFloat, tilt: DeviceTilt.Tilt) -> some View {
    let d = CassetteGloss.lightDir(tilt)
    return Circle()
      .fill(RadialGradient(colors: [.white.opacity(0.38), .white.opacity(0.0)],
                           center: UnitPoint(x: 0.5 + d.x * 0.30, y: 0.5 + d.y * 0.30), startRadius: 0, endRadius: r * 0.9))
      .frame(width: r * 2, height: r * 2)
      .position(c)
  }

  /// Fita saindo de cada rolo (tangente) até os roletes guia e esticada na borda inferior.
  private func tapePath(w: CGFloat, rL: CGFloat, rR: CGFloat) -> Path {
    func tangent(from p: CGPoint, center c: CGPoint, r: CGFloat, outerSign: CGFloat) -> CGPoint {
      let dx = p.x - c.x, dy = p.y - c.y
      let d = max(r + 0.001, hypot(dx, dy))
      let beta = atan2(dy, dx)
      let alpha = acos(min(1, r / d))
      let t = beta + outerSign * alpha
      return CGPoint(x: c.x + r * cos(t), y: c.y + r * sin(t))
    }
    let rolL = TapeGeo.rollerL, rolR = TapeGeo.rollerR
    let tL = tangent(from: CGPoint(x: rolL.x - 0.016, y: rolL.y), center: TapeGeo.reelL, r: rL, outerSign: 1)
    let tR = tangent(from: CGPoint(x: rolR.x + 0.016, y: rolR.y), center: TapeGeo.reelR, r: rR, outerSign: -1)
    var p = Path()
    p.move(to: CGPoint(x: tL.x * w, y: tL.y * w))
    p.addLine(to: CGPoint(x: (rolL.x - 0.016) * w, y: rolL.y * w))
    p.move(to: CGPoint(x: tR.x * w, y: tR.y * w))
    p.addLine(to: CGPoint(x: (rolR.x + 0.016) * w, y: rolR.y * w))
    return p
  }

  // MARK: escrita à mão na etiqueta

  private func handFont(_ size: CGFloat) -> Font {
    UIFont(name: "BradleyHandITCTT-Bold", size: size) != nil ? .custom("BradleyHandITCTT-Bold", size: size) : .custom("Noteworthy-Bold", size: size)
  }

  private func labelText(w: CGFloat) -> some View {
    let main = sideB ? artist : title
    let sub = sideB ? title : artist
    return ZStack {
      Text(main)
        .font(handFont(w * 0.054))
        .foregroundStyle(Color(red: 0.10, green: 0.14, blue: 0.46))
        .lineLimit(1)
        .minimumScaleFactor(0.5)
        .frame(width: w * 0.69, alignment: .leading)
        .rotationEffect(.degrees(-0.7))
        .position(x: w * (0.085 + 0.345), y: w * 0.133)
      Text(sub)
        .font(handFont(w * 0.040))
        .foregroundStyle(Color(red: 0.16, green: 0.18, blue: 0.40).opacity(0.85))
        .lineLimit(1)
        .minimumScaleFactor(0.5)
        .frame(width: w * 0.69, alignment: .leading)
        .rotationEffect(.degrees(-0.5))
        .position(x: w * (0.085 + 0.345), y: w * 0.172)
      ArtworkImage(url: artworkURL, cornerRadius: w * 0.004, maxPixel: 220, placeholderIcon: sideB ? "person.fill" : "music.note")
        .frame(width: w * 0.078, height: w * 0.078)
        .position(x: w * 0.873, y: w * 0.147)
    }
    // Mesmo quadro dos carretéis: sem ele as posições ficavam relativas ao quadro maior da sombra
    // e o título/capa escapavam para fora da etiqueta (canto superior esquerdo).
    .frame(width: w, height: w / TapeGeo.aspect)
    .allowsHitTesting(false)
  }
}
