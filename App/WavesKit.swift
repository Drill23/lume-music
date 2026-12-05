import SwiftUI
import UIKit

// MARK: - Ondas 6.4 · movimento comum, paralaxe, transição e os estilos Pulso / Horizonte
//
// Tudo aqui é desenhado no `Canvas` do `SpectrumVisualizer` (VisualizerViews.swift), dentro do mesmo
// `TimelineView` que já lê `AudioSpectrum.shared.frame(...)`. Nada publica em alta frequência:
// os estados são classes guardadas em @State e atualizadas uma vez por quadro.
// Sem blur por quadro: brilhos são gradientes radiais e traços largos translúcidos.

enum WavesMath {
  /// Interpola as 24 bandas em `count` amostras suaves (smoothstep entre bandas).
  static func resample(_ b: [Float], count: Int, mirror: Bool = false) -> [Double] {
    guard b.count > 1, count > 1 else { return Array(repeating: 0, count: max(1, count)) }
    return (0..<count).map { i in
      var u = Double(i) / Double(count - 1)
      if mirror { u = abs(u - 0.5) * 2 }
      return band(b, at: u)
    }
  }

  /// Valor contínuo das bandas na posição 0…1 (0 = graves).
  static func band(_ b: [Float], at u: Double) -> Double {
    guard b.count > 1 else { return 0 }
    let x = max(0, min(1, u)) * Double(b.count - 1)
    let i0 = Int(x), i1 = min(b.count - 1, i0 + 1)
    let fr = x - Double(i0)
    let s = fr * fr * (3 - 2 * fr)
    return Double(b[i0]) * (1 - s) + Double(b[i1]) * s
  }

  static func smoothstep(_ a: Double, _ b: Double, _ x: Double) -> Double {
    let t = max(0, min(1, (x - a) / (b - a)))
    return t * t * (3 - 2 * t)
  }

  /// Ruído determinístico 0…1.
  static func hash(_ a: Int, _ b: Int) -> Double {
    var x = UInt32(truncatingIfNeeded: (a &* 73_856_093) ^ (b &* 19_349_663))
    x ^= x >> 13
    x = x &* 0x5bd1_e995
    x ^= x >> 15
    return Double(x % 10_000) / 10_000
  }
}

/// Efeitos por quadro comuns a todos os estilos.
struct WavesFX {
  /// Deslocamento de paralaxe (pontos) da camada mais à frente; camadas de trás usam uma fração.
  var par: CGVector
  /// Brilho da batida suavizado (sobe junto com o `kick`, desce em ~0,3 s): bloom sem piscar.
  var glow: Double
  /// 0 tocando … 1 em repouso (música pausada).
  var idle: Double
  var tilt: DeviceTilt.Tilt

  /// Deslocamento para uma camada com profundidade `depth` (0 = fundo parado … 1 = frente).
  func shift(_ depth: Double) -> CGVector { CGVector(dx: par.dx * depth, dy: par.dy * depth) }
}

struct WavesTick {
  /// Relógio da cena (anda mais devagar com a música pausada).
  var t: Double
  var frame: SpectrumFrame
  var fx: WavesFX
  var style: VisualizerStyle
  /// Estilo que está saindo (durante a transição cruzada).
  var previous: VisualizerStyle?
  /// Progresso suavizado da transição 0…1.
  var mix: Double

  func weight(_ s: VisualizerStyle) -> Double {
    if s == style { return previous == nil ? 1 : mix }
    if s == previous { return 1 - mix }
    return 0
  }
}

/// Relógio da cena, repouso, brilho suavizado e transição entre estilos.
final class WavesMotion {
  static let fadeDuration = 0.6
  private var lastNow: Double = 0
  private var sceneT: Double = 0
  private var idle: Double = 0
  private var glow: Double = 0
  private var current: VisualizerStyle?
  private var previous: VisualizerStyle?
  private var changeAt: Double = 0

  func update(now: Double, playing: Bool, style: VisualizerStyle, frame raw: SpectrumFrame, tilt: DeviceTilt.Tilt) -> WavesTick {
    let first = lastNow == 0
    let dt = first ? 1.0 / 60.0 : min(0.1, max(0, now - lastNow))
    lastNow = now
    if first { idle = playing ? 0 : 1 }

    // Repouso: com a música pausada a cena continua respirando, bem devagar.
    idle += ((playing ? 0 : 1) - idle) * (1 - exp(-dt / 0.6))
    sceneT += dt * (1 - 0.7 * idle)

    let k = Double(raw.kick)
    glow += (k - glow) * (1 - exp(-dt / (k > glow ? 0.025 : 0.30)))

    if current != style {
      if current != nil { previous = current; changeAt = now }
      current = style
    }
    var mix = 1.0
    if previous != nil {
      let p = min(1, max(0, (now - changeAt) / Self.fadeDuration))
      mix = p * p * (3 - 2 * p)
      if p >= 1 { previous = nil }
    }

    var f = raw
    if idle > 0.01 {
      let n = f.bands.count
      for i in 0..<n {
        let u = Double(i) / Double(max(1, n - 1))
        let breath = 0.5 + 0.5 * sin(sceneT * 0.55 + u * 5.2)
        let r = idle * (0.06 + 0.07 * breath) * (1 - 0.45 * u)
        f.bands[i] = max(f.bands[i], Float(r))
      }
      f.level = max(f.level, Float(idle * 0.12))
      f.bass = max(f.bass, Float(idle * (0.10 + 0.05 * sin(sceneT * 0.8))))
    }

    let rest = DeviceTilt.Tilt.rest
    let par = CGVector(dx: (tilt.x - rest.x) * 18, dy: (tilt.y - rest.y) * 12)
    let fx = WavesFX(par: par, glow: min(1, max(0, glow)), idle: idle, tilt: tilt)
    return WavesTick(t: sceneT, frame: f, fx: fx, style: style, previous: previous, mix: mix)
  }
}

/// Ondas de choque: uma por batida (`beat` mudou), expandem e somem.
final class BeatShockState {
  struct Shock { var t0: Double; var strength: Double }
  private(set) var shocks: [Shock] = []
  private var lastBeat = Int.min
  let life: Double
  let limit: Int

  init(life: Double = 1.35, limit: Int = 6) {
    self.life = life
    self.limit = limit
  }

  func update(beat: Int, kick: Double, idle: Double, at t: Double) {
    if beat != lastBeat {
      if lastBeat != Int.min && idle < 0.5 {
        shocks.append(Shock(t0: t, strength: min(1, 0.35 + 0.75 * kick)))
        if shocks.count > limit { shocks.removeFirst(shocks.count - limit) }
      }
      lastBeat = beat
    }
    shocks.removeAll { t - $0.t0 > life || t < $0.t0 }
  }
}

// MARK: - Pulso (capa no centro + espectro circular + ondas de choque)

enum PulseLayout {
  static func baseRadius(_ size: CGSize) -> CGFloat { min(size.width, size.height) * 0.21 }
  /// O anel respira com os graves.
  static func scale(bass: Double, glow: Double) -> CGFloat { CGFloat(1 + 0.055 * bass + 0.025 * glow) }
}

enum PulsePainter {
  static func draw(_ ctx: inout GraphicsContext, size: CGSize, f: SpectrumFrame, t: Double, fx: WavesFX,
                   shocks: BeatShockState, peaks: PeakHoldState, palette: ArtworkPalette, dark: Bool, rich: Bool) {
    let w = size.width, h = size.height
    let bass = Double(f.bass), glow = fx.glow
    let R = PulseLayout.baseRadius(size) * PulseLayout.scale(bass: bass, glow: glow)
    func center(_ depth: Double) -> CGPoint {
      let s = fx.shift(depth)
      return CGPoint(x: w / 2 + s.dx, y: h / 2 + s.dy)
    }
    let soft = palette.vibrant.mix(with: .white, by: 0.35)

    // Bloom atrás de tudo (pulsa com a batida)
    do {
      let c = center(0.45)
      let a = (dark ? 0.34 : 0.22) * (0.35 + 0.65 * glow)
      let er = R * 2.5
      ctx.fill(Path(ellipseIn: CGRect(x: c.x - er, y: c.y - er, width: 2 * er, height: 2 * er)), with: .radialGradient(
        Gradient(stops: [
          .init(color: palette.vibrant.opacity(a), location: 0.30),
          .init(color: palette.vibrant2.opacity(a * 0.45), location: 0.55),
          .init(color: .clear, location: 1),
        ]), center: c, startRadius: 0, endRadius: er))
    }

    // Ondas de choque (camada de trás)
    let maxR = min(w, h) * 0.49  // some antes da borda do palco (sem corte reto)
    let cs = center(0.3)
    for s in shocks.shocks {
      let age = (t - s.t0) / shocks.life
      guard age >= 0 && age < 1 else { continue }
      let e = 1 - pow(1 - age, 2.4)
      let rr = R * 1.06 + (maxR - R) * CGFloat(e)
      let fade = s.strength * pow(1 - age, 1.6)
      let ring = Path(ellipseIn: CGRect(x: cs.x - rr, y: cs.y - rr, width: 2 * rr, height: 2 * rr))
      if rich {
        ctx.stroke(ring, with: .color(palette.vibrant.opacity(0.16 * fade)), lineWidth: 12 * CGFloat(1 - age) + 2)
      }
      ctx.stroke(ring, with: .color(soft.opacity(0.75 * fade)), lineWidth: 0.8 + 2.6 * CGFloat(1 - age))
    }

    // Espectro circular espelhado (esquerda = direita), saindo da capa
    let n = rich ? 64 : 48
    let half = n / 2
    let vals = WavesMath.resample(f.bands, count: half + 1)
    let pk = peaks.update(vals, at: t)
    let cb = center(0.8)
    let barW = max(1.5, 2 * .pi * R / CGFloat(n) * 0.52)
    var bars = Path(), echo = Path(), caps = Path()
    for i in 0..<n {
      let k = i <= half ? i : n - i
      let v = vals[k]
      let a = -Double.pi / 2 + Double(i) / Double(n) * 2 * .pi
      let ca = CGFloat(cos(a)), sa = CGFloat(sin(a))
      let r0 = R + 5
      let len = R * CGFloat(0.05 + 0.85 * v)
      bars.move(to: CGPoint(x: cb.x + r0 * ca, y: cb.y + r0 * sa))
      bars.addLine(to: CGPoint(x: cb.x + (r0 + len) * ca, y: cb.y + (r0 + len) * sa))
      if rich {
        // eco mais longo e apagado, mais atrás (profundidade)
        let ce = center(0.45)
        let l2 = len * 1.3 + 6
        echo.move(to: CGPoint(x: ce.x + r0 * ca, y: ce.y + r0 * sa))
        echo.addLine(to: CGPoint(x: ce.x + (r0 + l2) * ca, y: ce.y + (r0 + l2) * sa))
      }
      let pr = r0 + R * CGFloat(0.05 + 0.85 * pk[k]) + 5
      let cp = CGPoint(x: cb.x + pr * ca, y: cb.y + pr * sa)
      caps.addEllipse(in: CGRect(x: cp.x - barW * 0.4, y: cp.y - barW * 0.4, width: barW * 0.8, height: barW * 0.8))
    }
    let shade = GraphicsContext.Shading.conicGradient(
      Gradient(colors: [palette.vibrant, palette.vibrant2, soft, palette.vibrant2, palette.vibrant]),
      center: cb, angle: .degrees(-90))
    if rich {
      var ec = ctx
      ec.opacity = 0.16
      ec.stroke(echo, with: shade, style: StrokeStyle(lineWidth: barW * 0.7, lineCap: .round))
      var bc = ctx
      bc.opacity = 0.14 + 0.30 * glow
      bc.stroke(bars, with: shade, style: StrokeStyle(lineWidth: barW * 2.6, lineCap: .round))
    }
    ctx.stroke(bars, with: shade, style: StrokeStyle(lineWidth: barW, lineCap: .round))
    ctx.fill(caps, with: .color(.white.opacity(dark ? 0.75 : 0.85)))

    // Aro da capa que respira
    let rim = Path(ellipseIn: CGRect(x: cb.x - R - 2, y: cb.y - R - 2, width: 2 * R + 4, height: 2 * R + 4))
    ctx.stroke(rim, with: .color(soft.opacity(0.35 + 0.35 * glow)), lineWidth: 1.2)
  }
}

/// A capa como um disco de vidro no centro do Pulso (fica por cima do Canvas).
struct PulseCoverDisc: View {
  let artworkURL: String
  let fx: WavesFX
  let bass: Double

  var body: some View {
    GeometryReader { g in
      let r0 = PulseLayout.baseRadius(g.size)
      let d = r0 * 2
      let s = fx.shift(1.0)
      let rest = DeviceTilt.Tilt.rest
      let tx = fx.tilt.x - rest.x, ty = fx.tilt.y - rest.y
      let tiltMag = min(1, (tx * tx + ty * ty).squareRoot())
      ZStack {
        ArtworkImage(url: artworkURL, cornerRadius: d / 2, maxPixel: 500)
          .frame(width: d, height: d)
          .clipShape(Circle())
        // sombra interna leve no aro (profundidade de vidro)
        Circle()
          .fill(RadialGradient(colors: [.clear, .clear, .black.opacity(0.22)], center: .center, startRadius: 0, endRadius: d / 2))
        TiltSheen(tilt: fx.tilt, intensity: 0.42 + 0.12 * fx.glow, width: 0.30)
          .frame(width: d, height: d)
          .clipShape(Circle())
        Circle()
          .strokeBorder(LinearGradient(colors: [.white.opacity(0.65), .white.opacity(0.08), .white.opacity(0.30)],
                                       startPoint: .topLeading, endPoint: .bottomTrailing), lineWidth: 1.2)
      }
      .frame(width: d, height: d)
      .compositingGroup()
      // eixo nunca nulo (com o celular em repouso a inclinação relativa é exatamente zero)
      .rotation3DEffect(.degrees(tiltMag * 12),
                        axis: tiltMag > 0.001 ? (x: CGFloat(-ty), y: CGFloat(tx), z: 0) : (x: 0, y: 1, z: 0),
                        perspective: 0.6)
      .scaleEffect(PulseLayout.scale(bass: bass, glow: fx.glow))
      .position(x: g.size.width / 2 + s.dx, y: g.size.height / 2 + s.dy)
    }
    .allowsHitTesting(false)
  }
}

// MARK: - Horizonte (paisagem de linhas em perspectiva)

/// Terreno que rola em direção a quem olha. Cada linha nova nasce no horizonte com a forma das bandas
/// daquele instante: as montanhas são a "memória" dos últimos segundos da música.
final class HorizonTerrain {
  private(set) var rows: [[Double]] = []   // índice 0 = mais perto
  private(set) var frac: Double = 0        // 0…1 entre uma linha e a próxima
  private(set) var cols = 0
  private var lastT: Double = 0
  private var serial = 0
  let pulses = BeatShockState(life: 1.1, limit: 4)

  static let span = 3.0   // X vai de −span a +span

  func update(t: Double, f: SpectrumFrame, rows n: Int, cols m: Int, idle: Double) {
    if rows.count != n || cols != m {
      cols = m
      rows = []
      for _ in 0..<n { rows.append(makeRow(f, previous: rows.last)) }
      lastT = t
    }
    let dt = lastT == 0 ? 1.0 / 60.0 : min(0.1, max(0, t - lastT))
    lastT = t
    let speed = 0.9 + 1.7 * Double(f.level) + 1.1 * Double(f.kick)   // linhas por segundo
    frac += dt * speed
    var guardSteps = 0
    while frac >= 1 && guardSteps < 4 {
      frac -= 1
      guardSteps += 1
      rows.removeFirst()
      rows.append(makeRow(f, previous: rows.last))
    }
    if frac >= 1 { frac = frac.truncatingRemainder(dividingBy: 1) }
    pulses.update(beat: f.beat, kick: Double(f.kick), idle: idle, at: t)
  }

  private func makeRow(_ f: SpectrumFrame, previous: [Double]?) -> [Double] {
    serial &+= 1
    let m = max(2, cols)
    return (0..<m).map { i in
      let X = -Self.span + 2 * Self.span * Double(i) / Double(m - 1)
      let u = abs(X) / Self.span
      let side = WavesMath.smoothstep(0.14, 0.58, u)        // estrada plana no meio
      let v = WavesMath.band(f.bands, at: (1 - u) * 0.85)    // graves nas bordas = montanhas altas
      let noise = 0.62 + 0.38 * WavesMath.hash(i, serial)
      var hgt = side * (0.10 + 1.30 * v) * noise * (0.55 + 0.45 * u)
      if let p = previous, i < p.count { hgt = 0.6 * hgt + 0.4 * p[i] }
      return hgt
    }
  }
}

enum HorizonPainter {
  /// Cor neon derivada da paleta: mantém o matiz (com deslocamento opcional) e força vivacidade,
  /// para capas terrosas não deixarem a paisagem marrom e apagada.
  static func neon(_ c: Color, hueShift: Double = 0) -> Color {
    var hh: CGFloat = 0, s: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
    UIColor(c).getHue(&hh, saturation: &s, brightness: &b, alpha: &a)
    var hue = Double(hh) + hueShift
    hue -= floor(hue)
    return Color(hue: hue, saturation: max(0.72, Double(s)), brightness: max(0.92, Double(b)))
  }

  static func draw(_ ctx: inout GraphicsContext, size: CGSize, f: SpectrumFrame, t: Double, fx: WavesFX,
                   terrain: HorizonTerrain, palette: ArtworkPalette, dark: Bool, rich: Bool) {
    let w = size.width, h = size.height
    guard terrain.rows.count > 2, terrain.cols > 1 else { return }
    let glow = fx.glow
    let rest = DeviceTilt.Tilt.rest
    // A inclinação mexe a câmera: o ponto de fuga corre de lado e o horizonte sobe/desce um pouco.
    let horizon = h * 0.50 + CGFloat(fx.tilt.y - rest.y) * h * 0.05
    let vpX = w / 2 - CGFloat(fx.tilt.x - rest.x) * w * 0.08
    let ground = max(1, h - horizon)
    let xk = w / ground * 0.5

    let main = neon(palette.vibrant)                  // linhas e sol
    let second = neon(palette.vibrant, hueShift: 0.14) // céu e halo (~50° de matiz)
    let hot = main.mix(with: .white, by: 0.35)

    // Céu: cor 2 bem escura no topo → transparente no horizonte (sem corte seco)
    ctx.fill(Path(CGRect(x: 0, y: 0, width: w, height: horizon)), with: .linearGradient(
      Gradient(stops: [
        .init(color: second.mix(with: .black, by: 0.72).opacity(dark ? 0.55 : 0.30), location: 0),
        .init(color: second.mix(with: .black, by: 0.5).opacity(dark ? 0.22 : 0.12), location: 0.6),
        .init(color: second.opacity(0), location: 1),
      ]),
      startPoint: CGPoint(x: 0, y: 0), endPoint: CGPoint(x: 0, y: horizon)))

    // Estrelas (longe: quase não andam com a inclinação)
    if dark || rich {
      let ss = fx.shift(0.15)
      var stars = Path()
      for s in 0..<(rich ? 22 : 12) {
        let sx = w * CGFloat(WavesMath.hash(s, 11)) + ss.dx
        let sy = horizon * CGFloat(0.06 + 0.72 * WavesMath.hash(s, 29)) + ss.dy
        let tw = 0.5 + 0.5 * sin(t * 1.1 + Double(s) * 2.3)
        let r = CGFloat(0.6 + 0.9 * tw)
        stars.addEllipse(in: CGRect(x: sx - r, y: sy - r, width: 2 * r, height: 2 * r))
      }
      ctx.fill(stars, with: .color((dark ? Color.white : second).opacity(dark ? 0.55 : 0.35)))
    }

    // Sol retrô com halo (pulsa com a batida)
    let sunR = min(w, h) * 0.18 * CGFloat(1 + 0.05 * glow)
    let sunC = CGPoint(x: vpX + fx.shift(0.25).dx, y: horizon - sunR * 0.55)
    do {
      let hr = sunR * (2.3 + 0.6 * CGFloat(glow))
      let a = (dark ? 0.42 : 0.30) * (0.45 + 0.55 * glow)
      ctx.fill(Path(ellipseIn: CGRect(x: sunC.x - hr, y: sunC.y - hr, width: 2 * hr, height: 2 * hr)), with: .radialGradient(
        Gradient(stops: [
          .init(color: second.opacity(a), location: 0.30),
          .init(color: main.opacity(a * 0.35), location: 0.62),
          .init(color: .clear, location: 1),
        ]), center: sunC, startRadius: 0, endRadius: hr))

      // 6 cortes transparentes na metade de baixo, mais grossos para baixo
      var sc = ctx
      sc.clip(to: Path(CGRect(x: 0, y: 0, width: w, height: horizon)))
      var cuts = Path(CGRect(x: 0, y: 0, width: w, height: h))
      let lowerTop = sunC.y + sunR * 0.08
      let lowerH = min(horizon, sunC.y + sunR) - lowerTop
      if lowerH > 4 {
        let n = 6
        for k in 0..<n {
          let u = CGFloat(k) / CGFloat(n)
          let thick = sunR * (0.025 + 0.045 * u)
          let y = lowerTop + lowerH * u
          cuts.addRect(CGRect(x: sunC.x - sunR - 2, y: y, width: 2 * sunR + 4, height: thick))
        }
      }
      sc.clip(to: cuts, style: FillStyle(eoFill: true))
      sc.fill(Path(ellipseIn: CGRect(x: sunC.x - sunR, y: sunC.y - sunR, width: 2 * sunR, height: 2 * sunR)),
              with: .linearGradient(Gradient(colors: [second, main.mix(with: second, by: 0.35), main]),
                                    startPoint: CGPoint(x: sunC.x, y: sunC.y - sunR), endPoint: CGPoint(x: sunC.x, y: min(horizon, sunC.y + sunR))))
    }

    // Terreno em perspectiva
    let rows = terrain.rows
    let n = rows.count, m = terrain.cols
    let zNear = 1.0
    let zFar = zNear + Double(n - 1)
    let span = HorizonTerrain.span
    func z(_ j: Int) -> Double { zNear + Double(j) - terrain.frac }
    func project(_ X: Double, _ zz: Double, _ H: Double) -> CGPoint {
      let p = ground / CGFloat(zz)
      return CGPoint(x: vpX + CGFloat(X) * p * xk, y: horizon + p * CGFloat(1 - H))
    }
    func rowPoints(_ j: Int, flat: Bool = false) -> [CGPoint] {
      let zz = z(j)
      return (0..<m).map { i in
        let X = -span + 2 * span * Double(i) / Double(m - 1)
        return project(X, zz, flat ? 0 : rows[j][i])
      }
    }
    // pulso da batida que corre do horizonte até quem olha
    func pulse(at zz: Double) -> Double {
      var s = 0.0
      for p in terrain.pulses.shocks {
        let age = (t - p.t0) / terrain.pulses.life
        guard age >= 0 && age < 1 else { continue }
        let zp = zFar - (zFar - zNear) * pow(age, 0.75)
        let d = (zz - zp) / 1.3
        s += p.strength * (1 - age) * exp(-d * d)
      }
      return min(1, s)
    }

    let visible = (0..<n).filter { z($0) > 0.42 }
    var pts = [Int: [CGPoint]]()
    for j in visible { pts[j] = rowPoints(j) }

    // Linhas verticais (convergem ao ponto de fuga): um caminho só, que some em direção ao horizonte
    do {
      var cols = Path()
      let order = visible.sorted(by: >)   // de longe para perto
      for i in 0..<m {
        // começa no horizonte (ponto de fuga) e desce pela malha
        let X = -span + 2 * span * Double(i) / Double(m - 1)
        cols.move(to: project(X, zFar + 6, 0))
        for j in order { if let p = pts[j] { cols.addLine(to: p[i]) } }
      }
      let colShade = GraphicsContext.Shading.linearGradient(
        Gradient(stops: [
          .init(color: main.opacity(0), location: 0),
          .init(color: main.opacity(0.55), location: 0.35),
          .init(color: main.opacity(0.95), location: 1),
        ]), startPoint: CGPoint(x: 0, y: horizon), endPoint: CGPoint(x: 0, y: h))
      if rich {
        var gc = ctx
        gc.opacity = 0.18 + 0.12 * glow
        gc.stroke(cols, with: colShade, style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
      }
      ctx.stroke(cols, with: colShade, style: StrokeStyle(lineWidth: 1.2, lineCap: .round, lineJoin: .round))
    }

    // Fileiras de trás para a frente: sombra translúcida logo abaixo da crista + crista neon com brilho
    let shadeCol = dark ? Color.black : second.mix(with: .black, by: 0.6)
    for j in visible.sorted(by: >) {
      guard let p = pts[j] else { continue }
      let zz = z(j)
      let depth = (zz - zNear) / (zFar - zNear)               // 0 perto … 1 longe
      let fadeIn = WavesMath.smoothstep(0, 2.2, zFar - zz)     // linha nova surge suave no horizonte
      let pl = pulse(at: zz)
      let near = pow(1 - depth, 1.2)
      let a = fadeIn * (0.12 + 0.88 * near) * (0.9 + 0.15 * glow)
      let col = main.mix(with: second, by: depth * 0.45)

      // sombra das montanhas: faixa translúcida que acompanha a crista (a borda de baixo é a mesma curva
      // deslocada ~26 pt, presa ao chão da fileira) e se dissolve em camadas até alpha 0 — sem borda reta.
      let base = rowPoints(j, flat: true)
      let drop: CGFloat = 26
      let thick = zip(p, base).map { min(drop, max(0, $1.y - $0.y)) }
      if (thick.max() ?? 0) > 1.5 {
        let steps = rich ? 4 : 2
        let sa = fadeIn * (dark ? 0.34 : 0.20) / Double(steps)
        for k in 1...steps {
          let fr = CGFloat(k) / CGFloat(steps)
          var body = Path()
          body.addLines(p)
          body.addLines(zip(p, thick).reversed().map { CGPoint(x: $0.x, y: $0.y + $1 * fr) })
          body.closeSubpath()
          ctx.fill(body, with: .color(shadeCol.opacity(sa)))
        }
      }

      var ridge = Path()
      ridge.addLines(p)
      let lineCol = pl > 0.02 ? col.mix(with: .white, by: 0.4 * pl) : col
      if rich {
        ctx.stroke(ridge, with: .color(col.opacity(min(1, (0.18 + 0.10 * glow) * fadeIn * (0.4 + 0.6 * near) + 0.25 * pl))),
                   style: StrokeStyle(lineWidth: 4 + 3 * CGFloat(pl), lineCap: .round, lineJoin: .round))
      }
      ctx.stroke(ridge, with: .color(lineCol.opacity(min(1, a + 0.4 * pl * fadeIn))),
                 style: StrokeStyle(lineWidth: 1.2 + 0.3 * CGFloat(near) + 0.8 * CGFloat(pl), lineCap: .round, lineJoin: .round))
    }

    // Linha do horizonte com brilho forte
    var hl = Path()
    hl.move(to: CGPoint(x: 0, y: horizon)); hl.addLine(to: CGPoint(x: w, y: horizon))
    func hShade(_ c: Color, _ a: Double) -> GraphicsContext.Shading {
      .linearGradient(Gradient(colors: [c.opacity(0), c.opacity(a), c.opacity(0)]),
                      startPoint: CGPoint(x: 0, y: horizon), endPoint: CGPoint(x: w, y: horizon))
    }
    if rich { ctx.stroke(hl, with: hShade(second, 0.22 + 0.18 * glow), lineWidth: 10) }
    ctx.stroke(hl, with: hShade(main, 0.45 + 0.25 * glow), lineWidth: 3.5)
    ctx.stroke(hl, with: hShade(hot, 0.95), lineWidth: 1.2)
  }
}
