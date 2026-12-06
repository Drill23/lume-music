import SwiftUI
import UIKit

// MARK: - Reflexos do toca-discos (6.4)
//
// Tudo aqui lê a inclinação do aparelho (`DeviceTilt`) dentro de um `TimelineView` e só move/gira
// imagens pré-desenhadas (cache) ou gradientes baratos. Nada de blur recalculado por quadro.
// Com `PerfGovernor.reduced` / Reduzir Movimento / app inativo o relógio pausa e o reflexo fica parado na posição de repouso.

// MARK: relógio de inclinação

/// `TimelineView` HyperCore que entrega a inclinação suavizada a 30 fps (ou 20 fps morno)
/// e PAUSA automaticamente quando o aparelho está parado (Smart Gyro Sleep → 0% GPU).
struct TiltTimeline<Content: View>: View {
  var live: Bool
  @ViewBuilder var content: (DeviceTilt.Tilt) -> Content
  @ObservedObject private var tiltSensor = DeviceTilt.shared
  @ObservedObject private var gov = PerfGovernor.shared

  var body: some View {
    let running = live && gov.isActive && !gov.reduced && (tiltSensor.isMoving || !tiltSensor.isLive)
    TimelineView(.animation(minimumInterval: gov.glossInterval, paused: !running)) { tl in
      content(DeviceTilt.shared.sample(at: tl.date.timeIntervalSinceReferenceDate))
    }
  }
}

/// Desloca um conteúdo já montado (e animado pelo pai) para o lado oposto da luz. Usado nas sombras.
struct TiltShadowShift<Content: View>: View {
  var live: Bool
  /// Pontos de deslocamento para inclinação máxima.
  var gain: CGFloat
  let content: Content

  init(live: Bool, gain: CGFloat, @ViewBuilder content: () -> Content) {
    self.live = live
    self.gain = gain
    self.content = content()
  }

  var body: some View {
    TiltTimeline(live: live) { tilt in
      content.offset(x: -CGFloat(tilt.x) * gain, y: -CGFloat(tilt.y) * gain)
    }
  }
}

// MARK: perfis por acabamento e edição

extension TurntableFinish {
  /// Quanto o tampo reflete a luz (acabamentos brilhantes refletem mais; madeira e fosco, menos).
  var glossStrength: Double {
    switch self {
    case .obsidian: return 0.32
    case .gold: return 0.24
    case .silver: return 0.17
    case .walnut: return 0.09
    }
  }

  /// Força da luz de borda (bisel).
  var bezelStrength: Double {
    switch self {
    case .obsidian: return 0.55
    case .gold: return 0.46
    case .silver: return 0.40
    case .walnut: return 0.26
    }
  }
}

struct VinylGlossProfile {
  var wedge: Double
  var rainbow: Double
  var tint: Color
  var paper: Double
}

extension VinylEdition {
  var glossProfile: VinylGlossProfile {
    switch self {
    case .classicBlack: return VinylGlossProfile(wedge: 1.0, rainbow: 0.45, tint: .white, paper: 1.0)
    case .prismCrystal: return VinylGlossProfile(wedge: 0.62, rainbow: 1.0, tint: .white, paper: 0.8)
    case .limitedGold: return VinylGlossProfile(wedge: 0.9, rainbow: 0.30, tint: Color(red: 1, green: 0.88, blue: 0.62), paper: 0.9)
    case .whiteMarble: return VinylGlossProfile(wedge: 0.55, rainbow: 0.22, tint: .white, paper: 0.7)
    }
  }
}

// MARK: texturas (cache)

struct GrooveGlossSet {
  /// Duas cunhas opostas (branco, alfa pré-multiplicado). Eixo no ângulo 0; o SwiftUI só gira.
  let white: UIImage
  /// Franja de arco-íris nas bordas das cunhas (difração dos sulcos).
  let rainbow: UIImage
}

final class GlossTextures: @unchecked Sendable {
  static let shared = GlossTextures()
  private let lock = NSLock()
  private var groove: GrooveGlossSet?
  private init() {}

  func cachedGroove() -> GrooveGlossSet? {
    lock.lock(); defer { lock.unlock() }
    return groove
  }

  func grooveSet() async -> GrooveGlossSet {
    if let hit = cachedGroove() { return hit }
    let set = await Task.detached(priority: .userInitiated) { Self.renderGroove(size: 480) }.value
    lock.lock(); groove = set; lock.unlock()
    return set
  }

  nonisolated private static func adiff(_ a: Double, _ b: Double) -> Double {
    var d = a - b
    while d > .pi { d -= 2 * .pi }
    while d < -.pi { d += 2 * .pi }
    return d
  }

  nonisolated private static func rgb(hue h: Double) -> (Double, Double, Double) {
    let k = h * 6
    let f = k - floor(k)
    let q = 1 - f
    switch Int(floor(k)) % 6 {
    case 0: return (1, f, 0)
    case 1: return (q, 1, 0)
    case 2: return (0, 1, f)
    case 3: return (0, q, 1)
    case 4: return (f, 0, 1)
    default: return (1, 0, q)
    }
  }

  /// Cunhas macias (gaussianas que alargam para a borda) + franja espectral. Renderizado uma vez.
  nonisolated static func renderGroove(size n: Int) -> GrooveGlossSet {
    var white = [UInt8](repeating: 0, count: n * n * 4)
    var bow = [UInt8](repeating: 0, count: n * n * 4)
    let half = Double(n) / 2
    for y in 0..<n {
      for x in 0..<n {
        let dx = Double(x) + 0.5 - half, dy = Double(y) + 0.5 - half
        let r = (dx * dx + dy * dy).squareRoot() / half
        guard r > 0.34, r < 1.0 else { continue }
        let th = atan2(dy, dx)
        let sigma = 0.15 + 0.24 * r
        let d1 = adiff(th, 0) / sigma
        let d2 = adiff(th, .pi) / (sigma * 1.12)
        let l1 = exp(-d1 * d1), l2 = 0.82 * exp(-d2 * d2)
        let q1 = adiff(th, .pi / 2) / 0.30, q2 = adiff(th, -.pi / 2) / 0.30
        let minor = 0.10 * (exp(-q1 * q1) + exp(-q2 * q2))
        let s = min(1, (r - 0.34) / 0.16)
        let fadeIn = s * s * (3 - 2 * s)
        let fadeOut = min(1, (1.0 - r) / 0.035)
        let radial = fadeIn * fadeOut * (0.50 + 0.50 * r)
        let i = (y * n + x) * 4

        let I = min(1, (l1 + l2 + minor) * radial)
        if I > 0.002 {
          let v = UInt8(min(255, I * 0.55 * 255))
          white[i] = v; white[i + 1] = v; white[i + 2] = v; white[i + 3] = v
        }

        // arco-íris: banda logo depois do flanco de cada cunha (vermelho por dentro, violeta por fora)
        let useFirst = abs(d1) < abs(d2)
        let ad = useFirst ? abs(d1) : abs(d2)
        let amp = useFirst ? 1.0 : 0.82
        let bt = (ad - 1.55) / 0.55
        let band = exp(-bt * bt)
        if band > 0.01 {
          let a = band * amp * radial * 0.45
          let t = max(0, min(1, (ad - 0.9) / 1.8)) * 0.78
          let (rr, gg, bb) = rgb(hue: t)
          bow[i] = UInt8(min(255, (0.35 + 0.65 * rr) * a * 255))
          bow[i + 1] = UInt8(min(255, (0.35 + 0.65 * gg) * a * 255))
          bow[i + 2] = UInt8(min(255, (0.35 + 0.65 * bb) * a * 255))
          bow[i + 3] = UInt8(min(255, a * 255))
        }
      }
    }
    return GrooveGlossSet(
      white: LumeTextures.imageFromRGBA(white, width: n, height: n, premultiplied: true),
      rainbow: LumeTextures.imageFromRGBA(bow, width: n, height: n, premultiplied: true)
    )
  }
}

// MARK: reflexos do disco

/// "X de luz" dos sulcos (parado, preso à luz), sombra do disco no prato e brilho de papel no selo.
struct VinylGlossLayer: View {
  let H: CGFloat
  let edition: VinylEdition
  let live: Bool
  let lite: Bool

  @State private var set: GrooveGlossSet? = GlossTextures.shared.cachedGroove()

  var body: some View {
    let S = (DeckGeo.platterD + 0.036) * H
    let R = DeckGeo.recordD * H
    let labelD = DeckGeo.labelD * H
    let p = edition.glossProfile
    TiltTimeline(live: live) { tilt in
      let strength = min(1, 0.50 + 0.9 * tilt.magnitude)
      let axis = Angle.radians(tilt.angle + .pi / 2)
      ZStack {
        discShadow(tilt, size: S)
        if let set {
          Image(uiImage: set.white)
            .resizable()
            .frame(width: R, height: R)
            .colorMultiply(p.tint)
            .opacity(p.wedge * strength)
            .rotationEffect(axis)
          if !lite {
            Image(uiImage: set.rainbow)
              .resizable()
              .frame(width: R, height: R)
              .opacity(p.rainbow * (0.45 + 0.55 * strength))
              .rotationEffect(axis)
          }
        }
        paperSheen(tilt, diameter: labelD, k: p.paper)
      }
      .frame(width: S, height: S)
    }
    .frame(width: S, height: S)
    .position(x: DeckGeo.platterC.x * H, y: DeckGeo.platterC.y * H)
    .allowsHitTesting(false)
    .accessibilityHidden(true)
    .task {
      if set == nil { set = await GlossTextures.shared.grooveSet() }
    }
  }

  /// Sombra macia do disco sobre o prato (só o crescente visível fora da borda do disco).
  private func discShadow(_ tilt: DeviceTilt.Tilt, size S: CGFloat) -> some View {
    let H = self.H
    return Canvas { ctx, size in
      let c = CGPoint(x: size.width / 2, y: size.height / 2)
      let rR = DeckGeo.recordD * H / 2
      var ring = Path()
      ring.addEllipse(in: CGRect(x: c.x - size.width / 2, y: c.y - size.height / 2, width: size.width, height: size.height))
      ring.addEllipse(in: CGRect(x: c.x - rR, y: c.y - rR, width: rR * 2, height: rR * 2))
      ctx.clip(to: ring, style: FillStyle(eoFill: true))

      // deslocada para o lado oposto da luz
      let k = H * 0.022
      let o = CGPoint(x: c.x - CGFloat(tilt.x) * k, y: c.y - CGFloat(tilt.y) * k + H * 0.004)
      let reach = rR + H * 0.062
      let core = (rR + H * 0.004) / reach
      ctx.fill(
        Path(ellipseIn: CGRect(x: o.x - reach, y: o.y - reach, width: reach * 2, height: reach * 2)),
        with: .radialGradient(
          Gradient(stops: [
            .init(color: .black.opacity(0.52), location: core),
            .init(color: .black.opacity(0.20), location: core + (1 - core) * 0.4),
            .init(color: .black.opacity(0), location: 1),
          ]),
          center: o, startRadius: 0, endRadius: reach)
      )
      // sombra de contato, fininha e sem deslocamento
      let contact = rR + H * 0.012
      ctx.fill(
        Path(ellipseIn: CGRect(x: c.x - contact, y: c.y - contact, width: contact * 2, height: contact * 2)),
        with: .radialGradient(
          Gradient(stops: [
            .init(color: .black.opacity(0.34), location: (rR) / contact),
            .init(color: .black.opacity(0), location: 1),
          ]),
          center: c, startRadius: 0, endRadius: contact)
      )
    }
    .frame(width: S, height: S)
  }

  /// Brilho suave de papel no selo (não leva o X dos sulcos).
  private func paperSheen(_ tilt: DeviceTilt.Tilt, diameter D: CGFloat, k: Double) -> some View {
    let dir = (cos(tilt.angle), sin(tilt.angle))
    let c = (0.5 + 0.26 * tilt.x, 0.5 + 0.26 * tilt.y)
    let a = (0.13 + 0.12 * tilt.magnitude) * k
    return Circle()
      .fill(LinearGradient(
        stops: [
          .init(color: .white.opacity(0), location: 0),
          .init(color: .white.opacity(a), location: 0.5),
          .init(color: .white.opacity(0), location: 1),
        ],
        startPoint: UnitPoint(x: c.0 - dir.0 * 0.36, y: c.1 - dir.1 * 0.36),
        endPoint: UnitPoint(x: c.0 + dir.0 * 0.36, y: c.1 + dir.1 * 0.36)))
      .frame(width: D, height: D)
  }
}

// MARK: tampo e bisel

/// Reflexo no tampo do toca-discos (intensidade pelo acabamento) + luz de borda no lado que inclina para a luz.
struct DeckTopSheen: View {
  let W: CGFloat
  let H: CGFloat
  let finish: TurntableFinish
  let live: Bool
  let lite: Bool

  var body: some View {
    let corner = H * 0.06
    let shape = RoundedRectangle(cornerRadius: corner)
    TiltTimeline(live: live) { tilt in
      ZStack {
        TiltSheen(tilt: tilt, intensity: lite ? finish.glossStrength * 0.7 : finish.glossStrength, width: 0.22, angle: -28)
        if !lite { bezel(tilt, shape: shape) }
      }
    }
    .frame(width: W, height: H)
    .clipShape(shape)
    .allowsHitTesting(false)
    .accessibilityHidden(true)
  }

  private func bezel(_ tilt: DeviceTilt.Tilt, shape: RoundedRectangle) -> some View {
    let m = tilt.magnitude
    let ux = m > 0.001 ? tilt.x / m : 0.7, uy = m > 0.001 ? tilt.y / m : -0.7
    let a = min(0.9, finish.bezelStrength * (0.45 + 0.9 * m))
    return shape
      .inset(by: 0.5)
      .strokeBorder(
        LinearGradient(
          stops: [
            .init(color: .white.opacity(a), location: 0),
            .init(color: .white.opacity(a * 0.85), location: 0.28),
            .init(color: .white.opacity(a * 0.08), location: 0.55),
            .init(color: .white.opacity(0), location: 1),
          ],
          startPoint: UnitPoint(x: 0.5 + 0.6 * ux, y: 0.5 + 0.6 * uy),
          endPoint: UnitPoint(x: 0.5 - 0.6 * ux, y: 0.5 - 0.6 * uy)),
        lineWidth: max(1, H * 0.010))
  }
}

// MARK: braço

/// Reflexo especular ao longo do braço (corre com a inclinação). Vai dentro do braço, já girado com ele.
struct ArmSpecular: View {
  let arm: UIImage
  let width: CGFloat
  let height: CGFloat
  let live: Bool
  let lite: Bool

  var body: some View {
    let top = Double(LumeTextures.armPivot.y / LumeTextures.armCanvas.height)
    let span = Double(DeckGeo.armL / LumeTextures.armCanvas.height)
    TiltTimeline(live: live) { tilt in
      let s = max(0.10, min(0.90, 0.5 + 0.40 * (tilt.x * 0.8 - tilt.y * 0.6)))
      let c = top + span * s
      let a = 0.50 * (0.6 + 0.4 * tilt.magnitude)
      let hw = span * 0.07
      let lo = max(0.0, c - hw), hi = min(1.0, c + hw)
      LinearGradient(
        stops: [
          .init(color: .white.opacity(0), location: 0),
          .init(color: .white.opacity(0), location: lo),
          .init(color: .white.opacity(a), location: max(lo, min(hi, c))),
          .init(color: .white.opacity(0), location: hi),
          .init(color: .white.opacity(0), location: 1),
        ],
        startPoint: .top, endPoint: .bottom)
    }
    .frame(width: width, height: height)
    .mask(Image(uiImage: arm).resizable().frame(width: width, height: height))
    .allowsHitTesting(false)
    .accessibilityHidden(true)
  }

  /// Ordena por posição (o degradê exige ordem crescente) e fecha as pontas em transparente.
  private func sorted(_ raw: [Gradient.Stop]) -> [Gradient.Stop] {
    let all = [Gradient.Stop(color: .white.opacity(0), location: 0)] + raw + [Gradient.Stop(color: .white.opacity(0), location: 1)]
    return all.enumerated().sorted { ($0.element.location, $0.offset) < ($1.element.location, $1.offset) }.map(\.element)
  }

  private func stops(center c: Double, half: Double, alpha a: Double) -> [Gradient.Stop] {
    let lo = max(0.0, c - half), hi = min(1.0, c + half)
    return [
      .init(color: .white.opacity(0), location: lo),
      .init(color: .white.opacity(a), location: max(lo, min(hi, c))),
      .init(color: .white.opacity(0), location: hi),
    ]
  }

  /// Segundo brilho, mais fraco, um pouco acima (cilindro com duas arestas de luz).
  private func secondary(center c: Double, half: Double, alpha a: Double) -> [Gradient.Stop] {
    let cc = max(0.0, c - half * 3.2)
    let lo = max(0.0, cc - half * 0.8), hi = min(1.0, cc + half * 0.8)
    guard hi > lo else { return [] }
    return [
      .init(color: .white.opacity(0), location: lo),
      .init(color: .white.opacity(a), location: cc),
      .init(color: .white.opacity(0), location: hi),
    ]
  }
}
