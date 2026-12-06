import SwiftUI
import UIKit

// MARK: - 6.4 · Plástico, vidro e profundidade da fita K7
//
// Tudo aqui é barato por quadro: faixas de brilho (`TiltSheen`) recortadas em formas fixas e traços com
// gradiente. O que é estático (sombra interna da janela) é pré-desenhado uma vez e fica em cache.

private func scaled(_ r: CGRect, _ W: CGFloat) -> CGRect {
  CGRect(x: r.minX * W, y: r.minY * W, width: r.width * W, height: r.height * W)
}

/// Corpo da fita sem o recorte da etiqueta (usar com `FillStyle(eoFill: true)`).
struct CassettePlasticShape: Shape {
  func path(in rect: CGRect) -> Path {
    let W = rect.width
    var p = Path(roundedRect: rect.insetBy(dx: 0.5, dy: 0.5), cornerRadius: 0.034 * W, style: .circular)
    p.addPath(Path(roundedRect: scaled(TapeGeo.labelRect, W), cornerRadius: 0.014 * W, style: .circular))
    return p
  }
}

/// Camada de reflexos e relevo por cima da fita pronta.
struct CassetteGloss: View {
  let style: CassetteStyle
  let tilt: DeviceTilt.Tilt
  let w: CGFloat
  let h: CGFloat
  /// Falso com desempenho reduzido: corta a segunda faixa e os detalhes finos.
  let fancy: Bool

  private struct Look {
    var plastic: Double      // intensidade da faixa larga no plástico
    var narrow: Double       // segunda faixa estreita
    var window: Double       // faixa na janelinha transparente
    var shadeLit: Double     // clareia o lado da luz
    var shadeDark: Double    // escurece o lado oposto
    var rimLit: Double       // borda acesa
    var rimDark: Double      // borda apagada
  }

  private var look: Look {
    switch style {
    case .smokedStudio:   return Look(plastic: 0.16, narrow: 0.30, window: 0.52, shadeLit: 0.07, shadeDark: 0.20, rimLit: 0.55, rimDark: 0.50)
    case .crystalClear:   return Look(plastic: 0.30, narrow: 0.38, window: 0.46, shadeLit: 0.10, shadeDark: 0.12, rimLit: 0.80, rimDark: 0.30)
    case .metallicChrome: return Look(plastic: 0.40, narrow: 0.52, window: 0.50, shadeLit: 0.14, shadeDark: 0.22, rimLit: 0.90, rimDark: 0.40)
    case .vintageCream:   return Look(plastic: 0.22, narrow: 0.30, window: 0.48, shadeLit: 0.10, shadeDark: 0.12, rimLit: 0.80, rimDark: 0.28)
    }
  }

  /// Direção (unitária) de onde vem a luz: parte de cima à esquerda e se desloca com a inclinação.
  static func lightDir(_ t: DeviceTilt.Tilt) -> CGPoint {
    let lx = max(-1.0, min(1.0, -0.55 + t.x * 1.15))
    let ly = max(-1.0, min(1.0, -0.62 - t.y * 0.85))
    let n = max(0.001, (lx * lx + ly * ly).squareRoot())
    return CGPoint(x: lx / n, y: ly / n)
  }

  var body: some View {
    let k = look
    let d = Self.lightDir(tilt)
    let win = scaled(TapeGeo.windowRect, w)
    let mag = tilt.magnitude
    let narrowTilt = DeviceTilt.Tilt(x: tilt.x + 0.55, y: tilt.y)
    let winNarrowTilt = DeviceTilt.Tilt(x: tilt.x - 0.50, y: tilt.y)
    // HyperCore Single-Pass Canvas: desenha todo o plástico, janelinha de vidro e biséis em 1 só passe GPU
    // (substitui 14 views SwiftUI + 4 GeometryReaders + 4 passes .blendMode(.screen) por quadro!).
    Canvas { ctx, size in
      let full = CGRect(origin: .zero, size: size)
      let pStart = CGPoint(x: size.width * (0.5 + d.x * 0.5), y: size.height * (0.5 + d.y * 0.5))
      let pEnd = CGPoint(x: size.width * (0.5 - d.x * 0.5), y: size.height * (0.5 - d.y * 0.5))

      // 1) plástico (corpo sem recorte da etiqueta)
      ctx.drawLayer { layer in
        let plasticPath = CassettePlasticShape().path(in: full)
        layer.clip(to: plasticPath, style: FillStyle(eoFill: true))
        layer.fill(Path(full), with: .linearGradient(
          Gradient(stops: [
            .init(color: .white.opacity(k.shadeLit), location: 0),
            .init(color: .clear, location: 0.42),
            .init(color: .black.opacity(k.shadeDark), location: 1),
          ]),
          startPoint: pStart, endPoint: pEnd))
        TiltSheen.draw(in: &layer, rect: full, tilt: tilt, intensity: k.plastic, width: 0.34, angle: -28)
        if fancy {
          TiltSheen.draw(in: &layer, rect: full, tilt: narrowTilt, intensity: k.narrow, width: 0.055, angle: -28)
        }
      }

      // 2) janelinha de vidro
      let winPath = Path(roundedRect: win, cornerRadius: 0.06 * w, style: .circular)
      ctx.drawLayer { layer in
        layer.clip(to: winPath)
        TiltSheen.draw(in: &layer, rect: win, tilt: tilt, intensity: k.window, width: 0.40, angle: -22)
        if fancy {
          TiltSheen.draw(in: &layer, rect: win, tilt: winNarrowTilt, intensity: k.window * 0.8, width: 0.07, angle: -22)
        }
      }

      // 3) biséis
      let outerGrad = Gradient(stops: [
        .init(color: .white.opacity(min(1, k.rimLit * (0.55 + 0.45 * mag))), location: 0),
        .init(color: .white.opacity(0.05), location: 0.42),
        .init(color: .black.opacity(0.0), location: 0.58),
        .init(color: .black.opacity(min(1, k.rimDark)), location: 1),
      ])
      let outerStroke = max(1, 0.0075 * w)
      ctx.stroke(Path(roundedRect: full.insetBy(dx: outerStroke / 2, dy: outerStroke / 2), cornerRadius: 0.034 * w, style: .circular),
                 with: .linearGradient(outerGrad, startPoint: pStart, endPoint: pEnd), lineWidth: outerStroke)

      if fancy {
        let innerGrad = Gradient(stops: [
          .init(color: .white.opacity(min(1, k.rimLit * 0.30)), location: 0),
          .init(color: .white.opacity(0.03), location: 0.42),
          .init(color: .black.opacity(0.0), location: 0.58),
          .init(color: .black.opacity(min(1, k.rimDark * 0.45)), location: 1),
        ])
        ctx.stroke(Path(roundedRect: full.insetBy(dx: 0.0095 * w, dy: 0.0095 * w), cornerRadius: 0.028 * w, style: .circular),
                   with: .linearGradient(innerGrad, startPoint: pEnd, endPoint: pStart), lineWidth: max(0.8, 0.0026 * w))
        let lipGrad = Gradient(stops: [
          .init(color: .white.opacity(min(1, k.rimLit * 0.50)), location: 0),
          .init(color: .white.opacity(0.04), location: 0.42),
          .init(color: .black.opacity(0.35), location: 1),
        ])
        ctx.stroke(winPath, with: .linearGradient(lipGrad, startPoint: pStart, endPoint: pEnd), lineWidth: max(0.8, 0.0035 * w))
      }
    }
    .frame(width: w, height: h)
    .allowsHitTesting(false)
    .accessibilityHidden(true)
  }

  private func rim(_ a: UnitPoint, _ b: UnitPoint, lit: Double, dark: Double) -> LinearGradient {
    LinearGradient(stops: [
      .init(color: .white.opacity(min(1, lit)), location: 0),
      .init(color: .white.opacity(0.05), location: 0.42),
      .init(color: .black.opacity(0.0), location: 0.58),
      .init(color: .black.opacity(min(1, dark)), location: 1),
    ], startPoint: a, endPoint: b)
  }
}

// MARK: - Sombra interna da janela (pré-desenhada)

/// Guarda a sombra interna da janelinha por estilo e tamanho.
final class CassetteGlossCache: @unchecked Sendable {
  static let shared = CassetteGlossCache()
  private let lock = NSLock()
  private var store: [String: UIImage] = [:]
  private init() {}

  private func key(_ style: CassetteStyle, _ px: Int) -> String { "k7win_v64_\(style.rawValue)_\(px)" }

  func cachedDepth(style: CassetteStyle, px: Int) -> UIImage? {
    lock.lock(); defer { lock.unlock() }
    return store[key(style, px)]
  }

  func depth(style: CassetteStyle, px: Int) async -> UIImage {
    if let hit = cachedDepth(style: style, px: px) { return hit }
    let img = await Task.detached(priority: .userInitiated) { LumeTextures.renderWindowDepth(style: style, wpx: px) }.value
    lock.lock()
    if store.count > 12 { store.removeAll() }
    store[key(style, px)] = img
    lock.unlock()
    return img
  }
}

extension LumeTextures {
  /// Janela vista "por dentro": escurece levemente o que está atrás do plástico e projeta a sombra do lábio de cima.
  nonisolated static func renderWindowDepth(style: CassetteStyle, wpx: Int) -> UIImage {
    let W = CGFloat(max(2, wpx))
    let win = CGRect(x: 0, y: 0, width: (TapeGeo.windowRect.width * W).rounded(), height: (TapeGeo.windowRect.height * W).rounded())
    let tint: CGFloat
    switch style {
    case .smokedStudio: tint = 0.22
    case .crystalClear: tint = 0.09
    case .metallicChrome: tint = 0.18
    case .vintageCream: tint = 0.15
    }
    return canvas(Int(win.width), Int(win.height)) { ctx in
      let path = UIBezierPath(roundedRect: win, cornerRadius: 0.06 * W)
      ctx.saveGState()
      ctx.addPath(path.cgPath); ctx.clip()
      // plástico por cima: mais escuro no alto, mais claro embaixo
      ctx.drawLinearGradient(gradient([gray(0, tint * 1.5), gray(0, tint * 0.55), gray(0, tint * 0.9)], [0, 0.5, 1]),
                             start: .zero, end: CGPoint(x: 0, y: win.height), options: [])
      // cantos laterais mais fechados
      ctx.drawLinearGradient(gradient([gray(0, 0.30), gray(0, 0), gray(0, 0), gray(0, 0.30)], [0, 0.13, 0.87, 1]),
                             start: .zero, end: CGPoint(x: win.width, y: 0), options: [])
      // sombra interna: o lábio de cima projeta sombra para dentro
      ctx.setShadow(offset: CGSize(width: 0, height: 0.016 * W), blur: 0.028 * W, color: gray(0, 0.78).cgColor)
      ctx.setFillColor(gray(0).cgColor)
      ctx.addRect(win.insetBy(dx: -0.2 * W, dy: -0.2 * W))
      ctx.addPath(path.cgPath)
      ctx.fillPath(using: .evenOdd)
      ctx.restoreGState()
      // luz que volta do lábio de baixo
      ctx.saveGState()
      ctx.addPath(path.cgPath); ctx.clip()
      ctx.drawLinearGradient(gradient([gray(1, 0), gray(1, style == .smokedStudio ? 0.10 : 0.16)], [0, 1]),
                             start: CGPoint(x: 0, y: win.height * 0.84), end: CGPoint(x: 0, y: win.height), options: [])
      ctx.restoreGState()
    }
  }
}
