import AVFoundation
import NaturalLanguage
import SwiftUI
import UIKit

// MARK: - Stage: Ondas 3D (real audio-reactive)

struct WavesStage: View {
  let track: Track
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared

  private var style: VisualizerStyle { store.visualizerStyle.resolved }

  var body: some View {
    ZStack(alignment: .topTrailing) {
      SpectrumVisualizer(style: style, palette: player.palette, artworkURL: player.currentArtwork, isPlaying: player.isPlaying)
        .padding(.horizontal, 8)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        .onTapGesture {
          Haptics.selection()
          let order = VisualizerStyle.activeStyles
          let i = order.firstIndex(of: style) ?? 0
          withAnimation(.easeInOut(duration: 0.32)) { store.visualizerStyle = order[(i + 1) % order.count] }
        }

      StageStyleOrb(icon: "waveform", accessibilityLabel: L("Estilo das ondas")) { dismiss in
        VStack(alignment: .leading, spacing: 5) {
          Text(L("VISUALIZADOR"))
            .font(Theme.font(10, .heavy))
            .tracking(0.8)
            .foregroundStyle(Theme.secondary)
            .padding(.horizontal, 6)
            .padding(.bottom, 2)

          ForEach(VisualizerStyle.activeStyles) { st in
            let active = style == st
            Button {
              Haptics.selection()
              withAnimation(.easeInOut(duration: 0.3)) { store.visualizerStyle = st }
              dismiss()
            } label: {
              HStack(spacing: 8) {
                Image(systemName: st.icon)
                  .font(.system(size: 11.5, weight: .semibold))
                  .frame(width: 16)
                Text(st.title)
                  .font(Theme.font(12, active ? .bold : .semibold))
                Spacer(minLength: 4)
                if active {
                  Image(systemName: "checkmark")
                    .font(.system(size: 10.5, weight: .bold))
                }
              }
              .foregroundStyle(active ? Theme.onPrism : Theme.text)
              .padding(.horizontal, 10)
              .frame(height: 44)
              .contentShape(Rectangle())
              .background {
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                  .fill(active ? AnyShapeStyle(Theme.prismDiagonal) : AnyShapeStyle(Color.white.opacity(0.06)))
              }
            }
            .buttonStyle(.plain)
          }
        }
      }
    }
    .usesDeviceTilt()
  }
}

/// Peak-hold caps com gravidade para o visualizador Espectro.
final class PeakHoldState {
  var peaks: [Double] = Array(repeating: 0, count: 40)
  var lastT: Double = 0

  func update(_ vals: [Double], at t: Double) -> [Double] {
    let dt = lastT == 0 ? 0.016 : min(0.08, max(0.004, t - lastT))
    lastT = t
    if peaks.count != vals.count { peaks = Array(repeating: 0, count: vals.count) }
    for i in 0..<vals.count {
      if vals[i] >= peaks[i] {
        peaks[i] = vals[i]
      } else {
        peaks[i] = max(0, peaks[i] - dt * 0.45)
      }
    }
    return peaks
  }
}

/// Ondulações disparadas por cada batida (anéis que se expandem e somem em ~1,1 s).
final class BeatRippleState {
  struct Ripple { var t0: Double; var strength: Double }
  private(set) var ripples: [Ripple] = []
  private var lastBeat = Int.min

  func update(beat: Int, kick: Double, at t: Double) {
    if beat != lastBeat {
      if lastBeat != Int.min && kick > 0.25 {
        ripples.append(Ripple(t0: t, strength: min(1, kick)))
        if ripples.count > 4 { ripples.removeFirst(ripples.count - 4) }
      }
      lastBeat = beat
    }
    ripples.removeAll { t - $0.t0 > 1.1 }
  }
}

/// Visualizadores reativos à música (5.0 · lapidados na 6.4).
///
/// • O espectro é LIDO por quadro (`AudioSpectrum.frame()`), sem @Published em alta frequência.
/// • Cada estilo recebe `kick` (pulso da batida, attack instantâneo / release ~170 ms), graves e nível;
///   o brilho (bloom) usa `fx.glow`, o mesmo pulso com descida mais macia.
/// • 6.4: profundidade com paralaxe pela inclinação do celular (camadas de trás andam menos),
///   transição cruzada entre estilos, repouso lento com a música pausada, Pulso e Horizonte (WavesKit.swift).
/// • Sem filtros de blur por quadro: o "brilho" é feito com traços largos translúcidos e gradientes radiais.
/// • ≤ 60 fps (30 no modo economia / aparelho quente / Pouca Energia e no repouso); pausa com o app
///   inativo/tela bloqueada e depois de 3 min parado.
struct SpectrumVisualizer: View {
  let style: VisualizerStyle
  let palette: ArtworkPalette
  var artworkURL: String = ""
  let isPlaying: Bool

  @ObservedObject private var spectrum = AudioSpectrum.shared   // só `isLive` publica
  @ObservedObject private var gov = PerfGovernor.shared
  @State private var peakHold = PeakHoldState()
  @State private var pulsePeaks = PeakHoldState()
  @State private var ripples = BeatRippleState()
  @State private var shocks = BeatShockState()
  @State private var terrain = HorizonTerrain()
  @State private var motion = WavesMotion()
  @State private var restAsleep = false
  @Environment(\.colorScheme) private var scheme

  var body: some View {
    let resting = !isPlaying && !spectrum.isLive
    let interval = resting ? max(gov.frameInterval, 1.0 / 30.0) : gov.frameInterval
    TimelineView(.animation(minimumInterval: interval, paused: !gov.isActive || restAsleep)) { tl in
      let now = tl.date.timeIntervalSinceReferenceDate
      let tick = motion.update(now: now, playing: isPlaying, style: style.resolved,
                               frame: spectrum.frame(isPlaying: isPlaying),
                               tilt: DeviceTilt.shared.sample(at: now))
      let _ = advance(tick)
      let orbW = tick.weight(.orb)
      let pulseW = tick.weight(.pulse)
      ZStack {
        if orbW > 0.001 {
          orbArtwork(fx: tick.fx).opacity(orbW)
        }
        Canvas { ctx, size in
          if let prev = tick.previous {
            var out = ctx
            out.opacity = 1 - tick.mix
            out.drawLayer { l in draw(prev, &l, size: size, tick: tick) }
            var inn = ctx
            inn.opacity = tick.mix
            inn.drawLayer { l in draw(tick.style, &l, size: size, tick: tick) }
          } else {
            draw(tick.style, &ctx, size: size, tick: tick)
          }
        }
        if pulseW > 0.001 {
          PulseCoverDisc(artworkURL: artworkURL, fx: tick.fx, bass: Double(tick.frame.bass))
            .opacity(pulseW)
        }
      }
    }
    // Repouso: com a música parada a cena respira devagar por 3 min e depois congela (economia).
    .task(id: "\(isPlaying)|\(style.rawValue)") {
      restAsleep = false
      guard !isPlaying else { return }
      try? await Task.sleep(nanoseconds: 180_000_000_000)
      if !Task.isCancelled { restAsleep = true }
    }
  }

  private var dark: Bool { scheme == .dark }
  private var rich: Bool { !gov.reduced }

  /// Atualiza os estados por batida uma vez por quadro (só dos estilos visíveis).
  private func advance(_ tick: WavesTick) {
    let f = tick.frame
    if tick.weight(.ares) > 0 || tick.weight(.orb) > 0 {
      ripples.update(beat: f.beat, kick: Double(f.kick), at: tick.t)
    }
    if tick.weight(.pulse) > 0 {
      shocks.update(beat: f.beat, kick: Double(f.kick), idle: tick.fx.idle, at: tick.t)
    }
    if tick.weight(.horizon) > 0 {
      terrain.update(t: tick.t, f: f, rows: rich ? 16 : 11, cols: rich ? 21 : 15, idle: tick.fx.idle)
    }
  }

  private func draw(_ s: VisualizerStyle, _ ctx: inout GraphicsContext, size: CGSize, tick: WavesTick) {
    let f = tick.frame, t = tick.t, fx = tick.fx
    switch s.resolved {
    case .aurora: drawBars(&ctx, size: size, f: f, t: t, fx: fx)
    case .orb, .solarRing: drawOrb(&ctx, size: size, f: f, t: t, fx: fx)
    case .oscilloscope: drawOscilloscope(&ctx, size: size, f: f, t: t, fx: fx)
    case .nebula: drawNebula(&ctx, size: size, f: f, t: t, fx: fx)
    case .pulse:
      PulsePainter.draw(&ctx, size: size, f: f, t: t, fx: fx, shocks: shocks, peaks: pulsePeaks,
                        palette: palette, dark: dark, rich: rich)
    case .horizon:
      HorizonPainter.draw(&ctx, size: size, f: f, t: t, fx: fx, terrain: terrain,
                          palette: palette, dark: dark, rich: rich)
    case .ares, .off: drawLiquid(&ctx, size: size, f: f, t: t, fx: fx)
    }
  }

  /// Interpola as 24 bandas em `count` amostras suaves.
  private func resample(_ b: [Float], count: Int, mirror: Bool = false) -> [Double] {
    WavesMath.resample(b, count: count, mirror: mirror)
  }

  /// Contexto deslocado para uma camada de profundidade `depth` (0 fundo … 1 frente).
  private func layer(_ ctx: GraphicsContext, _ fx: WavesFX, _ depth: Double) -> GraphicsContext {
    var c = ctx
    let s = fx.shift(depth)
    c.translateBy(x: s.dx, y: s.dy)
    return c
  }

  // MARK: Ondas Líquidas (vidro iridescente)

  private func drawLiquid(_ ctx: inout GraphicsContext, size: CGSize, f: SpectrumFrame, t: Double, fx: WavesFX) {
    // Fitas de vidro iridescentes simétricas em torno do centro (estilo "Siri"), que se misturam em cor
    // sem estourar para branco e nunca encostam nas bordas do palco. 6.4: cada fita numa profundidade.
    let w = size.width, h = size.height
    let kick = Double(f.kick), level = Double(f.level), bass = Double(f.bass), glow = fx.glow
    let mid = h * 0.5
    let samples = rich ? 84 : 48
    let vals = resample(f.bands, count: samples, mirror: true)
    let maxAmp = h * 0.36

    // Clarão da batida atrás das fitas (bloom que respira mesmo sem batida forte)
    do {
      var bc = layer(ctx, fx, 0.25)
      let r = w * (0.42 + 0.20 * glow)
      let glowRect = CGRect(x: w / 2 - r, y: mid - r * 0.55, width: 2 * r, height: r * 1.1)
      let a = (dark ? 0.26 : 0.18) * (0.22 + 0.78 * glow)
      bc.fill(Path(ellipseIn: glowRect), with: .radialGradient(
        Gradient(colors: [palette.vibrant.opacity(a), palette.vibrant2.opacity(a * 0.35), .clear]),
        center: CGPoint(x: w / 2, y: mid), startRadius: 0, endRadius: r))
    }

    // Ondulações de cada batida (anéis finos que se abrem a partir do centro), bem ao fundo
    do {
      let rc = layer(ctx, fx, 0.35)
      for rp in ripples.ripples {
        let age = (t - rp.t0) / 1.1
        guard age >= 0 && age < 1 else { continue }
        let rr = w * (0.10 + 0.55 * age)
        let ring = CGRect(x: w / 2 - rr, y: mid - rr * 0.34, width: 2 * rr, height: rr * 0.68)
        rc.stroke(Path(ellipseIn: ring), with: .color((dark ? Color.white : palette.vibrant).opacity(0.26 * rp.strength * (1 - age))),
                  lineWidth: 1.2 + 1.8 * (1 - age))
      }
    }

    // Cores saturadas (as pastel do tema somadas viravam branco puro no miolo)
    let ribbonColors: [Color] = [
      palette.vibrant,
      Color(hue: 0.92, saturation: 0.72, brightness: 1.0),   // rosa
      Color(hue: 0.74, saturation: 0.66, brightness: 1.0),   // violeta
      Color(hue: 0.55, saturation: 0.70, brightness: 1.0),   // céu
      Color(hue: 0.07, saturation: 0.66, brightness: 1.0),   // pêssego
    ]
    let layers = rich ? 5 : 3
    for li in 0..<layers {
      let l = Double(li)
      let depth = layers > 1 ? l / Double(layers - 1) : 1     // 0 = fundo, 1 = frente
      var lctx = layer(ctx, fx, 0.2 + 0.8 * depth)
      lctx.blendMode = dark ? .screen : .normal
      let speed = 0.30 + 0.14 * l
      let k1 = 1.0 + 0.30 * l, k2 = 2.1 + 0.45 * l
      let phase = l * 1.9
      let amp = maxAmp * (0.30 + 0.30 * level + 0.40 * kick) * (1.0 - 0.12 * l)
      var top = [CGPoint](), bottom = [CGPoint]()
      top.reserveCapacity(samples); bottom.reserveCapacity(samples)
      for i in 0..<samples {
        let u = Double(i) / Double(samples - 1)
        let x = w * CGFloat(u)
        let env = pow(sin(u * .pi), 2.2)             // pontas finas, barriga no meio
        let carrier = 0.6 * sin(2 * .pi * (u * k1 + t * speed * 0.5) + phase)
          + 0.4 * sin(2 * .pi * (u * k2 - t * speed * 0.35) + phase * 0.7)
        let energy = min(1.25, 0.25 + 0.9 * vals[i] + 0.3 * bass)
        let a = amp * env * energy
        let center = CGFloat(a * 0.35 * carrier)       // a fita "serpenteia" em torno do centro
        top.append(CGPoint(x: x, y: mid + center - CGFloat(a)))
        bottom.append(CGPoint(x: x, y: mid + center + CGFloat(a * 0.55)))
      }
      var ribbon = Path()
      ribbon.addLines(top)
      ribbon.addLines(bottom.reversed())
      ribbon.closeSubpath()
      var edge = Path()
      edge.addLines(top)

      let col = ribbonColors[li % ribbonColors.count]
      let col2 = ribbonColors[(li + 2) % ribbonColors.count]
      let near = 0.78 + 0.22 * depth                   // fitas de trás um pouco mais apagadas
      var fc = lctx
      fc.opacity = (dark ? 0.24 + 0.12 * glow : 0.28 + 0.12 * glow) * near
      fc.fill(ribbon, with: .linearGradient(
        Gradient(colors: [col.opacity(0), col, col2, col.opacity(0)]),
        startPoint: CGPoint(x: 0, y: mid), endPoint: CGPoint(x: w, y: mid)))
      let edgeShade = GraphicsContext.Shading.linearGradient(
        Gradient(colors: [.clear, (dark ? Color.white : col2).opacity(0.9), .clear]),
        startPoint: CGPoint(x: 0, y: mid), endPoint: CGPoint(x: w, y: mid))
      // bloom na crista da fita da frente
      if rich && li == layers - 1 {
        var bc = lctx
        bc.opacity = 0.08 + 0.22 * glow
        bc.stroke(edge, with: .linearGradient(
          Gradient(colors: [.clear, col2, col, .clear]),
          startPoint: CGPoint(x: 0, y: mid), endPoint: CGPoint(x: w, y: mid)),
          style: StrokeStyle(lineWidth: 7, lineCap: .round, lineJoin: .round))
      }
      // fio de luz na crista (vidro)
      var ec = lctx
      ec.opacity = (dark ? 0.50 + 0.30 * glow : 0.42 + 0.26 * glow) * near
      ec.stroke(edge, with: edgeShade,
                style: StrokeStyle(lineWidth: li == layers - 1 ? 1.6 : 1.0, lineCap: .round, lineJoin: .round))
    }
  }

  // MARK: Espectro (barras com peak-hold)

  private func drawBars(_ ctx: inout GraphicsContext, size: CGSize, f: SpectrumFrame, t: Double, fx: WavesFX) {
    let count = 36
    let kick = Double(f.kick), glow = fx.glow
    let vals = resample(f.bands, count: count, mirror: true)
    let peaks = peakHold.update(vals, at: t)
    let gap: CGFloat = 4
    let bw = max(2, (size.width - gap * CGFloat(count - 1)) / CGFloat(count))
    let mid = size.height * 0.60
    let maxH = size.height * 0.44 * (1 + 0.08 * kick)
    let topCol = palette.vibrant.mix(with: .white, by: 0.45)   // topo claro, sem estourar em branco puro
    let grad = Gradient(colors: [topCol, palette.vibrant, palette.vibrant2])

    // Brilho do "chão" que pulsa com a batida
    do {
      var gc = layer(ctx, fx, 0.5)
      let rx = size.width * 0.58, ry = size.height * 0.16
      let a = (dark ? 0.30 : 0.20) * (0.30 + 0.70 * glow)
      gc.scaleBy(x: 1, y: ry / rx)
      let c = CGPoint(x: size.width / 2, y: mid * rx / ry)
      gc.fill(Path(ellipseIn: CGRect(x: c.x - rx, y: c.y - rx, width: 2 * rx, height: 2 * rx)), with: .radialGradient(
        Gradient(colors: [palette.vibrant.opacity(a), palette.vibrant2.opacity(a * 0.3), .clear]),
        center: c, startRadius: 0, endRadius: rx))
    }

    // Fileira de trás (eco mais estreito e apagado): profundidade
    if rich {
      var bc = layer(ctx, fx, 0.3)
      bc.opacity = 0.20
      let shrink: CGFloat = 0.84
      let backMid = mid - size.height * 0.05
      let total = size.width * shrink
      let x0 = (size.width - total) / 2
      let bbw = bw * shrink
      var back = Path()
      for i in 0..<count {
        let hh = max(2, CGFloat(vals[i]) * maxH * 0.72)
        let x = x0 + CGFloat(i) * (bbw + gap * shrink)
        back.addRoundedRect(in: CGRect(x: x, y: backMid - hh, width: bbw, height: hh),
                            cornerSize: CGSize(width: bbw / 2, height: bbw / 2))
      }
      bc.fill(back, with: .linearGradient(Gradient(colors: [palette.vibrant2, palette.vibrant2.opacity(0.2)]),
                                          startPoint: CGPoint(x: 0, y: backMid - maxH), endPoint: CGPoint(x: 0, y: backMid)))
    }

    // Fileira da frente
    let fc = layer(ctx, fx, 1.0)
    var capsPath = Path()
    for i in 0..<count {
      let hh = max(3, CGFloat(vals[i]) * maxH)
      let x = CGFloat(i) * (bw + gap)
      let r = CGRect(x: x, y: mid - hh, width: bw, height: hh)
      let shade = GraphicsContext.Shading.linearGradient(grad, startPoint: CGPoint(x: x, y: mid - maxH), endPoint: CGPoint(x: x, y: mid))
      if rich {
        var halo = fc
        halo.opacity = 0.12 + 0.26 * glow
        halo.fill(Path(roundedRect: r.insetBy(dx: -3, dy: -3), cornerRadius: bw / 2 + 3), with: shade)
      }
      fc.fill(Path(roundedRect: r, cornerRadius: bw / 2), with: shade)
      let ph = max(3, CGFloat(peaks[i]) * maxH)
      capsPath.addRoundedRect(in: CGRect(x: x, y: mid - ph - 5, width: bw, height: 2.5), cornerSize: CGSize(width: 1.25, height: 1.25))
      // reflexo que some para baixo
      let rh = hh * 0.42
      fc.fill(Path(roundedRect: CGRect(x: x, y: mid + 6, width: bw, height: rh), cornerRadius: bw / 2), with: .linearGradient(
        Gradient(colors: [palette.vibrant2.opacity(0.30), palette.vibrant2.opacity(0)]),
        startPoint: CGPoint(x: x, y: mid + 6), endPoint: CGPoint(x: x, y: mid + 6 + rh)))
    }
    if rich {
      var cg = fc
      cg.opacity = 0.18 + 0.30 * glow
      cg.stroke(capsPath, with: .color(topCol), lineWidth: 3)
    }
    fc.fill(capsPath, with: .color(.white.opacity(0.88)))
  }

  // MARK: Orbe

  private func drawOrb(_ ctx: inout GraphicsContext, size: CGSize, f: SpectrumFrame, t: Double, fx: WavesFX) {
    let kick = Double(f.kick), glow = fx.glow
    let base = min(size.width, size.height) * 0.27 * (1 + 0.05 * kick)
    let count = rich ? 96 : 64
    let vals = resample(f.bands, count: count / 2)
    let soft = palette.vibrant.mix(with: .white, by: 0.4)
    let grad = Gradient(colors: [palette.vibrant, soft, palette.vibrant2, palette.vibrant])
    func center(_ depth: Double) -> CGPoint {
      let s = fx.shift(depth)
      return CGPoint(x: size.width / 2 + s.dx, y: size.height / 2 + s.dy)
    }

    // Bloom em volta da capa (começa na borda dela, então não vela a arte)
    do {
      let c = center(0.6)
      let er = base * 2.3
      let a = (dark ? 0.32 : 0.20) * (0.30 + 0.70 * glow)
      ctx.fill(Path(ellipseIn: CGRect(x: c.x - er, y: c.y - er, width: 2 * er, height: 2 * er)), with: .radialGradient(
        Gradient(stops: [
          .init(color: .clear, location: 0.38),
          .init(color: palette.vibrant.opacity(a), location: 0.47),
          .init(color: palette.vibrant2.opacity(a * 0.35), location: 0.7),
          .init(color: .clear, location: 1),
        ]), center: c, startRadius: 0, endRadius: er))
    }

    let cr = center(0.3)
    for rp in ripples.ripples {
      let age = (t - rp.t0) / 1.1
      guard age >= 0 && age < 1 else { continue }
      let rr = base * (1.1 + 0.9 * age)
      ctx.stroke(Path(ellipseIn: CGRect(x: cr.x - rr, y: cr.y - rr, width: 2 * rr, height: 2 * rr)),
                 with: .color(soft.opacity(0.4 * rp.strength * (1 - age))), lineWidth: 1.5 + 2.5 * (1 - age))
    }

    // Anel de trás
    let cb = center(0.45)
    var ring = Path()
    for i in 0...72 {
      let u = Double(i) / 72.0
      let a = u * 2 * .pi - t * 0.22
      let v = vals[i % vals.count]
      let rr = base * (1.28 + 0.12 * v + 0.10 * kick + 0.04 * sin(a * 6 + t * 2))
      let pt = CGPoint(x: cb.x + rr * cos(a), y: cb.y + rr * sin(a))
      if i == 0 { ring.move(to: pt) } else { ring.addLine(to: pt) }
    }
    ring.closeSubpath()
    ctx.stroke(ring, with: .color(.white.opacity(0.28 + 0.32 * glow)), lineWidth: 1.4)

    // Raios na frente
    let c = center(0.8)
    let shade = GraphicsContext.Shading.conicGradient(grad, center: c)
    var rays = Path()
    for i in 0..<count {
      let k = i < count / 2 ? i : count - 1 - i
      let v = vals[k]
      let a = Double(i) / Double(count) * 2 * .pi - .pi / 2 + t * 0.12
      let r0 = base * 1.06
      let r1 = r0 + base * (0.08 + 0.75 * v)
      rays.move(to: CGPoint(x: c.x + r0 * cos(a), y: c.y + r0 * sin(a)))
      rays.addLine(to: CGPoint(x: c.x + r1 * cos(a), y: c.y + r1 * sin(a)))
    }
    if rich {
      var halo = ctx
      halo.opacity = 0.18 + 0.28 * glow
      halo.stroke(rays, with: shade, style: StrokeStyle(lineWidth: 6, lineCap: .round))
    }
    ctx.stroke(rays, with: shade, style: StrokeStyle(lineWidth: 2.6, lineCap: .round))
  }

  // MARK: Osciloscópio

  private func drawOscilloscope(_ ctx: inout GraphicsContext, size: CGSize, f: SpectrumFrame, t: Double, fx: WavesFX) {
    let w = size.width, h = size.height
    let mid = h * 0.5
    let kick = Double(f.kick), glow = fx.glow

    // Grade ao fundo (quase parada)
    do {
      let gc = layer(ctx, fx, 0.2)
      var grid = Path()
      for gx in 0...6 {
        let x = w * CGFloat(gx) / 6.0
        grid.move(to: CGPoint(x: x, y: h * 0.14)); grid.addLine(to: CGPoint(x: x, y: h * 0.86))
      }
      for gy in [0.30, 0.70] {
        grid.move(to: CGPoint(x: 0, y: h * gy)); grid.addLine(to: CGPoint(x: w, y: h * gy))
      }
      gc.stroke(grid, with: .color(Theme.text.opacity(0.06)), lineWidth: 0.8)
      var midLine = Path(); midLine.move(to: CGPoint(x: 0, y: mid)); midLine.addLine(to: CGPoint(x: w, y: mid))
      gc.stroke(midLine, with: .color(Theme.text.opacity(0.10)), lineWidth: 1)
    }

    // Fósforo: brilho no meio da tela que acende com a batida
    do {
      var bc = layer(ctx, fx, 0.5)
      let rx = w * 0.55, ry = h * 0.32
      let a = (dark ? 0.22 : 0.14) * (0.25 + 0.75 * glow)
      bc.scaleBy(x: 1, y: ry / rx)
      let c = CGPoint(x: w / 2, y: mid * rx / ry)
      bc.fill(Path(ellipseIn: CGRect(x: c.x - rx, y: c.y - rx, width: 2 * rx, height: 2 * rx)), with: .radialGradient(
        Gradient(colors: [palette.vibrant.opacity(a), palette.vibrant2.opacity(a * 0.3), .clear]),
        center: c, startRadius: 0, endRadius: rx))
    }

    let vals = resample(f.bands, count: rich ? 96 : 64, mirror: true)
    let grad = Gradient(colors: [Theme.sky, Theme.lavender, .white, Theme.rose, Theme.peach])
    let shade = GraphicsContext.Shading.linearGradient(grad, startPoint: .zero, endPoint: CGPoint(x: w, y: 0))
    // de trás para a frente: rastro fantasma, onda secundária, onda principal
    let traces: [(phase: Double, amp: Double, freq: Double, depth: Double, width: CGFloat, alpha: Double)] = [
      (-t * 3.2 + 1.4, 0.22, 12.0, 0.5, 1.4, 1.0),
      (t * 4.5, 0.36, 8.0, 1.0, 2.4, 1.0),
    ]
    if rich {
      // eco do traço principal um instante atrás, mais ao fundo
      var gctx = layer(ctx, fx, 0.35)
      gctx.opacity = 0.22
      gctx.stroke(wavePath(vals, w: w, mid: mid, h: h, phase: t * 4.5 - 0.5, ampScale: 0.36 * (1 + 0.5 * kick) * 0.9, freq: 8.0),
                  with: shade, style: StrokeStyle(lineWidth: 1.2, lineCap: .round))
    }
    for (idx, tr) in traces.enumerated() {
      let lc = layer(ctx, fx, tr.depth)
      let wave = wavePath(vals, w: w, mid: mid, h: h, phase: tr.phase, ampScale: tr.amp * (1 + 0.5 * kick), freq: tr.freq)
      if idx == traces.count - 1 && rich {
        var halo = lc
        halo.opacity = 0.16 + 0.28 * glow
        halo.stroke(wave, with: shade, style: StrokeStyle(lineWidth: 8, lineCap: .round))
      }
      lc.stroke(wave, with: shade, style: StrokeStyle(lineWidth: tr.width, lineCap: .round))
    }
  }

  private func wavePath(_ vals: [Double], w: CGFloat, mid: CGFloat, h: CGFloat, phase: Double, ampScale: Double, freq: Double) -> Path {
    var wave = Path()
    for i in 0..<vals.count {
      let u = Double(i) / Double(vals.count - 1)
      let x = w * CGFloat(u)
      let env = sin(u * .pi)
      let carrier = sin(u * .pi * freq + phase)
      let y = mid + CGFloat(carrier * vals[i] * env * Double(h) * ampScale)
      if i == 0 { wave.move(to: CGPoint(x: x, y: y)) } else { wave.addLine(to: CGPoint(x: x, y: y)) }
    }
    return wave
  }

  // MARK: Nebulosa

  private func drawNebula(_ ctx: inout GraphicsContext, size: CGSize, f: SpectrumFrame, t: Double, fx: WavesFX) {
    let w = size.width, h = size.height
    let vals = resample(f.bands, count: rich ? 64 : 40)
    let bass = Double(f.bass), kick = Double(f.kick), glow = fx.glow
    let colors = [palette.vibrant, palette.vibrant2, Theme.sky, Theme.rose]

    // Nuvem de fundo
    do {
      var nc = layer(ctx, fx, 0.12)
      let r = max(w, h) * 0.6
      let c = CGPoint(x: w * 0.5, y: h * 0.45)
      let a = (dark ? 0.16 : 0.10) * (0.4 + 0.6 * glow)
      nc.scaleBy(x: 1, y: 0.7)
      let cc = CGPoint(x: c.x, y: c.y / 0.7)
      nc.fill(Path(ellipseIn: CGRect(x: cc.x - r, y: cc.y - r, width: 2 * r, height: 2 * r)), with: .radialGradient(
        Gradient(colors: [palette.vibrant2.opacity(a), palette.vibrant.opacity(a * 0.4), .clear]),
        center: cc, startRadius: 0, endRadius: r))
    }

    // Estrelas distantes (andam pouco) e próximas (andam mais), acendem na batida
    for (depth, range) in [(0.12, 0..<16), (0.45, 16..<28)] {
      let sc = layer(ctx, fx, depth)
      var stars = Path()
      for s in range {
        let sx = w * CGFloat((Double((s * 37) % 100) / 100.0))
        let sy = h * CGFloat((Double((s * 73 + 19) % 100) / 100.0))
        let twinkle = 0.5 + 0.5 * sin(t * 1.3 + Double(s) * 2.4)
        let near = depth > 0.3
        let pulse = (near ? 1.6 : 1.1) + (near ? 2.0 : 1.2) * twinkle + 3.5 * glow * Double((s % 3) + 1) / 3
        stars.addEllipse(in: CGRect(x: sx - pulse / 2, y: sy - pulse / 2, width: pulse, height: pulse))
      }
      sc.fill(stars, with: .color(.white.opacity((depth > 0.3 ? 0.55 : 0.38) + 0.3 * glow)))
    }

    for ribbon in 0..<4 {
      let depth = Double(ribbon) / 3.0                       // 0 = fundo, 1 = frente
      var lc = layer(ctx, fx, 0.25 + 0.75 * depth)
      if dark { lc.blendMode = .plusLighter }
      var path = Path()
      let baseY = h * (0.28 + 0.14 * Double(ribbon))
      for i in 0..<vals.count {
        let u = Double(i) / Double(vals.count - 1)
        let x = w * CGFloat(u)
        let lift = vals[i] * h * 0.22 * sin(u * .pi) * (1 + 0.4 * kick)
        let wave = sin(u * 6.0 + t * (1.2 + Double(ribbon) * 0.35) + Double(ribbon)) * (14 + 28 * bass)
        let y = baseY - lift + wave
        if i == 0 { path.move(to: CGPoint(x: x, y: y)) } else { path.addLine(to: CGPoint(x: x, y: y)) }
      }
      let col = colors[ribbon % colors.count]
      let scale = CGFloat(0.72 + 0.28 * depth)
      if rich {
        lc.stroke(path, with: .color(col.opacity(0.07 + 0.10 * glow)), style: StrokeStyle(lineWidth: 26 * scale, lineCap: .round))
      }
      lc.stroke(path, with: .color(col.opacity(0.22 + 0.10 * depth + 0.20 * glow)), style: StrokeStyle(lineWidth: 9 * scale, lineCap: .round))
      lc.stroke(path, with: .color(.white.opacity(0.35 + 0.25 * depth)), style: StrokeStyle(lineWidth: 1.5, lineCap: .round))
    }
  }

  private func orbArtwork(fx: WavesFX) -> some View {
    GeometryReader { g in
      let d = min(g.size.width, g.size.height) * 0.5
      let s = fx.shift(1.0)
      ZStack {
        ArtworkImage(url: artworkURL, cornerRadius: d / 2, maxPixel: 500)
          .frame(width: d, height: d)
          .clipShape(Circle())
        TiltSheen(tilt: fx.tilt, intensity: 0.32 + 0.12 * fx.glow, width: 0.30)
          .frame(width: d, height: d)
          .clipShape(Circle())
        Circle().strokeBorder(.white.opacity(0.28 + 0.36 * fx.glow), lineWidth: 1)
      }
      .frame(width: d, height: d)
      .background {
        // brilho barato (gradiente estático) em vez de .shadow recalculada a cada quadro
        Circle().fill(RadialGradient(colors: [palette.vibrant.opacity(0.5), .clear], center: .center, startRadius: d * 0.4, endRadius: d * 0.75))
          .frame(width: d * 1.5, height: d * 1.5)
      }
      .scaleEffect(1 + CGFloat(fx.glow) * 0.05)
      .position(x: g.size.width / 2 + s.dx, y: g.size.height / 2 + s.dy)
    }
    .allowsHitTesting(false)
  }
}

// MARK: - Stage: Lyrics (Apple Music style)

struct LyricsStage: View {
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var clock = PlaybackClock.shared
  @State private var lastUserScroll = Date.distantPast
  @State private var shareSnippet: String?

  private var trackId: String { player.currentTrack?.id ?? "" }
  private var syncOffset: Double { store.lyricsOffset(for: trackId) }

  var body: some View {
    VStack(spacing: 6) {
      HStack(spacing: 8) {
        // Botão 1 toque: Modo Karaokê (atenuador vocal em tempo real)
        Button {
          player.toggleKaraoke()
          AppModel.shared.showToast(player.karaokeEnabled ? L("Karaokê ligado · voz atenuada") : L("Karaokê desligado"))
        } label: {
          HStack(spacing: 5) {
            Image(systemName: player.karaokeEnabled ? "mic.slash.fill" : "mic.slash")
              .font(.system(size: 11.5, weight: .bold))
            Text(L("Karaokê"))
              .font(Theme.font(12, .semibold))
          }
          .foregroundStyle(player.karaokeEnabled ? Theme.onPrism : Theme.text)
          .padding(.horizontal, 10)
          .frame(height: 30)
          .background { if player.karaokeEnabled { Capsule().fill(Theme.prismDiagonal) } }
          .modifier(ConditionalGlassCapsule(enabled: !player.karaokeEnabled))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(L("Alternar Modo Karaokê"))

        Spacer()
        if let lyr = player.lyrics, !lyr.lines.isEmpty {
          Button {
            Haptics.light()
            let idx = activeIndex(lyr)
            let picked = lyr.lines.indices.contains(idx) ? lyr.lines[idx].text : lyr.lines.first?.text ?? ""
            let next = lyr.lines.indices.contains(idx + 1) ? lyr.lines[idx + 1].text : ""
            shareSnippet = [picked, next].filter { !$0.isEmpty && $0 != "♪" }.joined(separator: "\n")
          } label: {
            HStack(spacing: 4) {
              Image(systemName: "square.and.arrow.up").font(.system(size: 11.5, weight: .semibold))
              Text(L("Cartão")).font(Theme.font(12, .semibold))
            }
            .foregroundStyle(Theme.text)
            .padding(.horizontal, 10)
            .frame(height: 30)
            .glassCapsule(interactive: true)
            .padding(.vertical, 7)
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityLabel(L("Criar cartão com a letra"))
        }
        if let lyr = player.lyrics, !LyricsLanguage.matchesCurrentLanguage(lyr) {
          Button { player.toggleTranslation() } label: {
            HStack(spacing: 5) {
              if player.isTranslatingLyrics {
                ProgressView().controlSize(.mini)
              } else {
                Image(systemName: "translate").font(.system(size: 12, weight: .semibold))
              }
              Text(player.showTranslation ? L("Tradução") : L("Traduzir")).font(Theme.font(12.5, .semibold))
            }
            .foregroundStyle(player.showTranslation ? Theme.onPrism : Theme.text)
            .padding(.horizontal, 12)
            .frame(height: 30)
            .background { if player.showTranslation { Capsule().fill(Theme.prismDiagonal) } }
            .modifier(ConditionalGlassCapsule(enabled: !player.showTranslation))
          }
          .buttonStyle(.plain)
        }
      }
      .padding(.horizontal, 26)

      // Ajuste fino de sincronia da letra (-0.5s / +0.5s, salvo por faixa)
      if let lyr = player.lyrics, lyr.synced, !lyr.lines.isEmpty {
        HStack(spacing: 8) {
          Text(L("Sincronia"))
            .font(Theme.font(11.5, .medium))
            .foregroundStyle(Theme.tertiary)
          Spacer()
          HStack(spacing: 2) {
            Button {
              Haptics.selection()
              store.setLyricsOffset(syncOffset - 0.5, for: trackId)
            } label: {
              Text("-0.5s")
                .font(Theme.font(11.5, .semibold))
                .monospacedDigit()
                .foregroundStyle(Theme.text)
                .padding(.horizontal, 9)
                .frame(height: 26)
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)

            Button {
              guard abs(syncOffset) >= 0.05 else { return }
              Haptics.light()
              store.setLyricsOffset(0, for: trackId)
            } label: {
              Text(syncOffset == 0 ? "0.0s" : String(format: "%+.1fs", syncOffset))
                .font(Theme.font(11.5, .bold))
                .monospacedDigit()
                .foregroundStyle(abs(syncOffset) >= 0.05 ? Theme.accent : Theme.secondary)
                .padding(.horizontal, 6)
                .frame(height: 26)
            }
            .buttonStyle(.plain)

            Button {
              Haptics.selection()
              store.setLyricsOffset(syncOffset + 0.5, for: trackId)
            } label: {
              Text("+0.5s")
                .font(Theme.font(11.5, .semibold))
                .monospacedDigit()
                .foregroundStyle(Theme.text)
                .padding(.horizontal, 9)
                .frame(height: 26)
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)
          }
          .glassCapsule(interactive: true)
        }
        .padding(.horizontal, 26)
      }

      if player.isLoadingLyrics {
        VStack(alignment: .leading, spacing: 18) {
          ForEach(0..<6, id: \.self) { i in
            SkeletonBlock(width: [260, 200, 290, 170, 240, 210][i], height: 26, radius: 8)
          }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .padding(.horizontal, 26)
        .padding(.top, 20)
      } else if let bundle = player.lyrics, !bundle.lines.isEmpty {
        lyricsScroll(bundle)
      } else {
        VStack(spacing: 14) {
          Spacer()
          EmptyStateView(icon: "quote.bubble", title: L("Letra indisponível"), message: L("Procuramos em várias bases públicas de letras e ainda não encontramos esta."))
          Button { player.reloadLyrics() } label: {
            Label(L("Tentar de novo"), systemImage: "arrow.clockwise")
              .font(Theme.font(14, .semibold))
              .foregroundStyle(Theme.text)
              .padding(.horizontal, 18)
              .frame(height: 40)
              .glassCapsule(interactive: true)
          }
          .buttonStyle(.plain)
          Spacer()
        }
      }
    }
    .sheet(item: Binding(
      get: { shareSnippet.map { LyricCardPayload(text: $0) } },
      set: { shareSnippet = $0?.text }
    )) { payload in
      if let tr = player.currentTrack {
        LyricShareSheet(track: tr, artworkURL: player.currentArtwork, snippet: payload.text)
          .presentationDetents([.medium, .large])
          .presentationDragIndicator(.visible)
      }
    }
  }

  private func lyricsScroll(_ bundle: LyricsBundle) -> some View {
    let active = activeIndex(bundle)
    return ScrollViewReader { proxy in
      ScrollView(showsIndicators: false) {
        LazyVStack(alignment: .leading, spacing: bundle.synced ? 10 : 16) {
          Color.clear.frame(height: 40)
          ForEach(Array(bundle.lines.enumerated()), id: \.element.id) { idx, line in
            LyricLineView(
              line: line,
              synced: bundle.synced,
              state: !bundle.synced ? .plain : (idx == active ? .current : (idx < active ? .past : .future)),
              showTranslation: player.showTranslation,
              nextTime: idx + 1 < bundle.lines.count ? bundle.lines[idx + 1].time : line.time + 6
            )
            .id(line.id)
            .onTapGesture {
              guard bundle.synced else { return }
              Haptics.light()
              player.seek(to: max(0, line.time - syncOffset))
              lastUserScroll = .distantPast
            }
          }
          Color.clear.frame(height: 220)
        }
        .padding(.horizontal, 26)
      }
      .onScrollPhaseChange { _, phase in
        if phase == .interacting || phase == .decelerating { lastUserScroll = Date() }
      }
      .mask(
        LinearGradient(stops: [
          .init(color: .clear, location: 0), .init(color: .black, location: 0.08),
          .init(color: .black, location: 0.82), .init(color: .clear, location: 1),
        ], startPoint: .top, endPoint: .bottom)
      )
      .onChange(of: active) { _, idx in
        guard bundle.synced, idx >= 0, idx < bundle.lines.count, Date().timeIntervalSince(lastUserScroll) > 3 else { return }
        withAnimation(.spring(response: 0.6, dampingFraction: 0.9)) {
          proxy.scrollTo(bundle.lines[idx].id, anchor: UnitPoint(x: 0.5, y: 0.3))
        }
      }
      .onAppear {
        if bundle.synced, active >= 0, active < bundle.lines.count {
          proxy.scrollTo(bundle.lines[active].id, anchor: UnitPoint(x: 0.5, y: 0.3))
        }
      }
    }
  }

  private func activeIndex(_ bundle: LyricsBundle) -> Int {
    guard bundle.synced else { return -1 }
    let t = clock.currentTime + 0.3 + syncOffset
    var best = -1
    for (i, l) in bundle.lines.enumerated() {
      if l.time <= t { best = i } else { break }
    }
    return best
  }
}

private struct LyricLineView: View {
  enum LineState { case current, past, future, plain }
  let line: LyricLine
  let synced: Bool
  let state: LineState
  let showTranslation: Bool
  let nextTime: Double

  var body: some View {
    let isBreak = line.text == "♪" || line.text.trimmingCharacters(in: .whitespaces).isEmpty
    VStack(alignment: .leading, spacing: 6) {
      if isBreak {
        BreathingDots(active: state == .current)
          .frame(height: 30)
      } else {
        Text(line.text)
          .font(.system(size: synced ? 30 : 22, weight: .bold))
          .foregroundStyle(state == .current ? Theme.accent : Theme.text.opacity(opacity))
          .fixedSize(horizontal: false, vertical: true)
        if showTranslation, let tr = line.translated, !tr.isEmpty {
          Text(tr)
            .font(.system(size: synced ? 18 : 16, weight: .semibold))
            .foregroundStyle(Theme.text.opacity(opacity * 0.7))
            .fixedSize(horizontal: false, vertical: true)
        }
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .padding(.horizontal, synced ? 15 : 0)
    .padding(.vertical, synced ? 8 : 0)
    .background(RoundedRectangle(cornerRadius: 13).fill(Theme.accent.opacity(state == .current ? 0.13 : 0)))
    .overlay(alignment: .leading) {
      if state == .current { Capsule().fill(Theme.accent).frame(width: 4).padding(.vertical, 8).padding(.leading, 4) }
    }
    .accessibilityAddTraits(state == .current ? .isSelected : [])
    .contentShape(Rectangle())
    .animation(.easeOut(duration: 0.16), value: state == .current)
  }

  private var opacity: Double {
    switch state {
    case .current: return 1
    case .past, .future: return 0.66
    case .plain: return 0.88
    }
  }
}

private struct BreathingDots: View {
  let active: Bool
  var body: some View {
    TimelineView(.animation(paused: !active)) { tl in
      let t = tl.date.timeIntervalSinceReferenceDate
      HStack(spacing: 10) {
        ForEach(0..<3, id: \.self) { i in
          Circle()
            .fill(Theme.text.opacity(active ? 0.9 : 0.3))
            .frame(width: 11, height: 11)
            .scaleEffect(active ? 0.75 + 0.35 * CGFloat(abs(sin(t * 2.2 + Double(i) * 0.6))) : 0.8)
        }
      }
    }
  }
}

// MARK: - Animated artwork (Apple Music motion covers + gentle live motion)

struct AnimatedArtworkView: View {
  let staticURL: String
  let animatedURL: String?
  let isPlaying: Bool
  var cornerRadius: CGFloat = 16
  var enableLiveMotion: Bool = true

  @State private var videoReady = false

  var body: some View {
    GeometryReader { geo in
      ZStack {
        ArtworkImage(url: staticURL, cornerRadius: 0, maxPixel: 1200)
          .frame(width: geo.size.width, height: geo.size.height)
        if enableLiveMotion, let anim = animatedURL, let url = URL(string: anim), !anim.isEmpty {
          LoopingVideoLayer(url: url, isPlaying: isPlaying, onReady: { videoReady = true })
            .frame(width: geo.size.width, height: geo.size.height)
            .opacity(videoReady ? 1 : 0)
            .animation(.easeInOut(duration: 0.5), value: videoReady)
        }
        LinearGradient(colors: [.white.opacity(0.10), .clear, .clear], startPoint: .topLeading, endPoint: .bottomTrailing)
          .allowsHitTesting(false)
      }
      .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
      .overlay(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous).stroke(.white.opacity(0.14), lineWidth: 0.6))
      .onChange(of: animatedURL) { _, _ in videoReady = false }
    }
  }
}

/// Zero-chrome muted seamless HLS looper for Apple Music animated covers.
struct LoopingVideoLayer: UIViewRepresentable {
  let url: URL
  let isPlaying: Bool
  let onReady: () -> Void

  func makeCoordinator() -> Coordinator { Coordinator() }

  func makeUIView(context: Context) -> PlayerHostView {
    let view = PlayerHostView()
    context.coordinator.load(url: url, into: view, isPlaying: isPlaying, onReady: onReady)
    return view
  }

  func updateUIView(_ uiView: PlayerHostView, context: Context) {
    if context.coordinator.currentURL != url {
      context.coordinator.load(url: url, into: uiView, isPlaying: isPlaying, onReady: onReady)
    } else {
      context.coordinator.setPlaying(isPlaying)
    }
  }

  static func dismantleUIView(_ uiView: PlayerHostView, coordinator: Coordinator) {
    coordinator.stop()
  }

  final class PlayerHostView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
  }

  final class Coordinator {
    var currentURL: URL?
    private var queuePlayer: AVQueuePlayer?
    private var looper: AVPlayerLooper?
    private var statusObs: NSKeyValueObservation?

    func load(url: URL, into view: PlayerHostView, isPlaying: Bool, onReady: @escaping () -> Void) {
      stop()
      currentURL = url
      let item = AVPlayerItem(url: url)
      let qp = AVQueuePlayer(playerItem: item)
      qp.isMuted = true
      qp.actionAtItemEnd = .none
      qp.preventsDisplaySleepDuringVideoPlayback = false
      let lp = AVPlayerLooper(player: qp, templateItem: item)
      view.playerLayer.player = qp
      view.playerLayer.videoGravity = .resizeAspectFill
      queuePlayer = qp
      looper = lp
      statusObs = item.observe(\.status, options: [.new]) { it, _ in
        if it.status == .readyToPlay { DispatchQueue.main.async { onReady() } }
      }
      if isPlaying { qp.play() }
    }

    func setPlaying(_ playing: Bool) {
      if playing { queuePlayer?.play() } else { queuePlayer?.pause() }
    }

    func stop() {
      statusObs?.invalidate()
      statusObs = nil
      looper?.disableLooping()
      looper = nil
      queuePlayer?.pause()
      queuePlayer?.removeAllItems()
      queuePlayer = nil
    }
  }
}

/// Detects the dominant language of lyrics so the translate button is hidden only when already in the user's language.
enum LyricsLanguage {
  private static var cache: [String: NLLanguage] = [:]
  private static var unknown: Set<String> = []

  static func dominantLanguage(_ b: LyricsBundle) -> NLLanguage? {
    if let hit = cache[b.trackKey] { return hit }
    if unknown.contains(b.trackKey) { return nil }
    let sample = b.lines.prefix(40).map(\.text).joined(separator: " ")
    let r = NLLanguageRecognizer()
    r.processString(sample)
    if let lang = r.dominantLanguage {
      cache[b.trackKey] = lang
      return lang
    }
    unknown.insert(b.trackKey)
    return nil
  }

  static func isPortuguese(_ b: LyricsBundle) -> Bool {
    dominantLanguage(b) == .portuguese
  }

  static func matchesCurrentLanguage(_ b: LyricsBundle) -> Bool {
    guard let detected = dominantLanguage(b) else { return false }
    let target = LyricsService.targetTranslateCode().lowercased()
    let det = detected.rawValue.lowercased()
    if target == "zh-cn" || target == "zh-tw" {
      return det == target || det.hasPrefix("zh")
    }
    let baseTarget = target.split(separator: "-").first.map(String.init) ?? target
    let baseDet = det.split(separator: "-").first.map(String.init) ?? det
    return baseTarget == baseDet
  }
}

private struct LyricCardPayload: Identifiable {
  let text: String
  var id: String { text }
}

private struct LyricShareSheet: View {
  let track: Track
  let artworkURL: String
  let snippet: String
  @Environment(\.dismiss) private var dismiss
  @State private var coverImage: UIImage?
  @State private var rendered: UIImage?

  var body: some View {
    NavigationStack {
      ScrollView {
      VStack(spacing: 20) {
        cardView
          .shadow(color: .black.opacity(0.35), radius: 22, y: 12)
        if let rendered {
          ShareLink(item: Image(uiImage: rendered), preview: SharePreview("\(track.title) — \(track.artist)", image: Image(uiImage: rendered))) {
            Label(L("Compartilhar imagem"), systemImage: "square.and.arrow.up")
              .font(Theme.font(16, .bold))
              .foregroundStyle(Theme.onPrism)
              .frame(maxWidth: .infinity)
              .frame(height: 50)
              .background(Capsule().fill(Theme.prismDiagonal))
          }
          .padding(.horizontal, 24)
        } else {
          ShareLink(item: L("“{0}”\n— {1}, {2} · Lume Music", snippet, track.title, track.artist)) {
            Label(L("Compartilhar trecho"), systemImage: "square.and.arrow.up")
              .font(Theme.font(16, .bold))
              .foregroundStyle(Theme.onPrism)
              .frame(maxWidth: .infinity)
              .frame(height: 50)
              .background(Capsule().fill(Theme.prismDiagonal))
          }
          .padding(.horizontal, 24)
        }
      }
      .padding()
      .frame(maxWidth: .infinity)
      }
      .lumeSheetScroll()
      .frame(maxWidth: .infinity, maxHeight: .infinity)
      .background(Theme.canvas.ignoresSafeArea())
      .navigationTitle(L("Cartão de letra"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("Fechar")) { dismiss() } } }
      .task {
        if !artworkURL.isEmpty {
          coverImage = await ImagePipeline.shared.image(artworkURL, maxPixel: 300)
        }
        let renderer = ImageRenderer(content: cardView.padding(16))
        renderer.scale = 3.0
        rendered = renderer.uiImage
      }
    }
  }

  private var cardView: some View {
    VStack(alignment: .leading, spacing: 18) {
      HStack(spacing: 12) {
        Group {
          if let coverImage {
            Image(uiImage: coverImage)
              .resizable()
              .scaledToFill()
              .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
          } else {
            ArtworkImage(url: artworkURL, cornerRadius: 10, maxPixel: 300)
          }
        }
        .frame(width: 52, height: 52)
        VStack(alignment: .leading, spacing: 2) {
          Text(track.title)
            .font(Theme.font(16, .bold))
            .foregroundStyle(.white)
            .lineLimit(1)
          Text(track.artist)
            .font(Theme.font(13.5))
            .foregroundStyle(.white.opacity(0.8))
            .lineLimit(1)
        }
        Spacer()
      }
      Text("“\(snippet)”")
        .font(.system(size: 22, weight: .bold))
        .foregroundStyle(.white)
        .fixedSize(horizontal: false, vertical: true)
      HStack {
        Text(L("Lume Music"))
          .font(Theme.font(11.5, .bold))
          .foregroundStyle(.white.opacity(0.78))
        Spacer()
        Image(systemName: "waveform")
          .font(.system(size: 13, weight: .bold))
          .foregroundStyle(.white.opacity(0.8))
      }
    }
    .padding(22)
    .frame(width: 320)
    .background(
      RoundedRectangle(cornerRadius: 26, style: .continuous)
        .fill(LinearGradient(colors: [Theme.rose, Theme.lavender, Theme.sky], startPoint: .topLeading, endPoint: .bottomTrailing))
    )
    .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(.white.opacity(0.35), lineWidth: 1))
  }
}
