import CoreImage
import SwiftUI
import UIKit

/// Arte composta de estúdio para a tela de bloqueio / Central de Controle (MPNowPlayingInfo) e Widgets.
///
/// Desenhamos UMA imagem de altíssima qualidade por faixa+estilo:
///  • Vinil: prato de alumínio + disco com sulcos + selo em alta definição + braço metálico fotorrealista do palco;
///  • Fita K7: cassete com iluminação de estúdio, carretéis, janela acrílica com brilho, etiqueta e capinha nítida.
/// Renderização em Core Graphics fora da main thread (1024 px), com cache em memória.
actor LockScreenArtwork {
  static let shared = LockScreenArtwork()

  private var cache: [String: UIImage] = [:]
  private var order: [String] = []
  private static let side: CGFloat = 1024

  func image(for track: Track, cover: UIImage, style: LockArtStyle, palette: ArtworkPalette) async -> UIImage? {
    guard style != .cover, style != .automatic else { return cover }
    let (edition, tapeStyle) = await MainActor.run { (LibraryStore.shared.vinylEdition, LibraryStore.shared.cassetteStyle) }
    let key = "\(track.id)#\(style.rawValue)#\(edition.rawValue)#\(tapeStyle.rawValue)"
    if let hit = cache[key] { return hit }
    let accent = await MainActor.run { (UIColor(palette.vibrant), UIColor(palette.vibrant2)) }
    let title = track.title
    let artist = track.artist
    let img = await Task.detached(priority: .utility) { () -> UIImage? in
      switch style {
      case .vinyl: return Self.renderVinyl(cover: cover, accent: accent.0, accent2: accent.1, edition: edition)
      case .cassette: return Self.renderTape(cover: cover, title: title, artist: artist, accent: accent.0, accent2: accent.1, style: tapeStyle)
      default: return cover
      }
    }.value
    guard let img else { return nil }
    cache[key] = img
    order.removeAll { $0 == key }
    order.append(key)
    while order.count > 4 { cache.removeValue(forKey: order.removeFirst()) }
    return img
  }

  // MARK: - Fundo de estúdio (capa desfocada com saturação + foco luminoso + vinheta)

  private static let ci = CIContext(options: [.cacheIntermediates: false])

  private static func drawBackdrop(_ ctx: CGContext, cover: UIImage, accent: UIColor, accent2: UIColor, size S: CGFloat) {
    let space = CGColorSpaceCreateDeviceRGB()
    if let cg = cover.cgImage {
      let input = CIImage(cgImage: cg)
      let scale = 256 / max(input.extent.width, 1)
      let small = input.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
      let vibrant = small.applyingFilter("CIColorControls", parameters: [kCIInputSaturationKey: 1.28, kCIInputContrastKey: 1.06])
      let blurred = vibrant.clampedToExtent().applyingGaussianBlur(sigma: 22).cropped(to: small.extent)
      if let out = ci.createCGImage(blurred, from: small.extent) {
        UIImage(cgImage: out).draw(in: CGRect(x: -S * 0.15, y: -S * 0.15, width: S * 1.3, height: S * 1.3))
      }
    } else {
      UIColor(red: 0.06, green: 0.055, blue: 0.09, alpha: 1).setFill()
      ctx.fill(CGRect(x: 0, y: 0, width: S, height: S))
    }
    let veil = [UIColor.black.withAlphaComponent(0.24).cgColor, UIColor.black.withAlphaComponent(0.56).cgColor] as CFArray
    if let g = CGGradient(colorsSpace: space, colors: veil, locations: [0, 1]) {
      ctx.drawLinearGradient(g, start: .zero, end: CGPoint(x: 0, y: S), options: [])
    }
    let glow = [accent.withAlphaComponent(0.32).cgColor, accent2.withAlphaComponent(0.10).cgColor, UIColor.clear.cgColor] as CFArray
    if let g = CGGradient(colorsSpace: space, colors: glow, locations: [0, 0.5, 1]) {
      ctx.drawRadialGradient(g, startCenter: CGPoint(x: S * 0.45, y: S * 0.25), startRadius: 0,
                             endCenter: CGPoint(x: S * 0.45, y: S * 0.45), endRadius: S * 0.72, options: [])
    }
    let vignette = [UIColor.clear.cgColor, UIColor.black.withAlphaComponent(0.46).cgColor] as CFArray
    if let g = CGGradient(colorsSpace: space, colors: vignette, locations: [0.45, 1]) {
      ctx.drawRadialGradient(g, startCenter: CGPoint(x: S * 0.5, y: S * 0.5), startRadius: S * 0.22,
                             endCenter: CGPoint(x: S * 0.5, y: S * 0.5), endRadius: S * 0.78, options: [])
    }
  }

  static func drawCover(_ cover: UIImage, in rect: CGRect) {
    let s = cover.size
    guard s.width > 0, s.height > 0 else { return }
    let k = max(rect.width / s.width, rect.height / s.height)
    let w = s.width * k, h = s.height * k
    cover.draw(in: CGRect(x: rect.midX - w / 2, y: rect.midY - h / 2, width: w, height: h))
  }

  // MARK: - Vinil (estúdio hi-fi com o braço fotorrealista do palco)

  static func renderVinyl(cover: UIImage, accent: UIColor, accent2: UIColor = UIColor(hex: 0xAD8CFF), edition: VinylEdition) -> UIImage {
    let S = side
    let fmt = UIGraphicsImageRendererFormat()
    fmt.scale = 1
    fmt.opaque = true
    let (armImg, armShadow) = LumeTextures.renderArm()
    return UIGraphicsImageRenderer(size: CGSize(width: S, height: S), format: fmt).image { rc in
      let ctx = rc.cgContext
      let space = CGColorSpaceCreateDeviceRGB()
      drawBackdrop(ctx, cover: cover, accent: accent, accent2: accent2, size: S)

      let c = CGPoint(x: S * 0.445, y: S * 0.515)
      let R = S * 0.405
      let P = 2 * R * DeckGeo.platterD / DeckGeo.recordD
      let platter = CGRect(x: c.x - P / 2, y: c.y - P / 2, width: P, height: P)
      let disc = CGRect(x: c.x - R, y: c.y - R, width: 2 * R, height: 2 * R)

      let rimGlow = [accent.withAlphaComponent(0.36).cgColor, UIColor.clear.cgColor] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: rimGlow, locations: [0.55, 1]) {
        ctx.drawRadialGradient(g, startCenter: c, startRadius: P * 0.44, endCenter: c, endRadius: P * 0.62, options: [])
      }

      ctx.saveGState()
      ctx.setShadow(offset: CGSize(width: 0, height: S * 0.028), blur: S * 0.065, color: UIColor.black.withAlphaComponent(0.78).cgColor)
      LumeTextures.renderRecord(edition: edition, px: Int(P)).draw(in: platter)
      ctx.restoreGState()
      LumeTextures.renderSheen(prism: edition == .prismCrystal, size: Int(2 * R)).draw(in: disc, blendMode: .normal, alpha: 1)

      // Selo = capa em alta resolução + anel prensado + brilho acetinado.
      let L = R * DeckGeo.labelD / DeckGeo.recordD
      let label = CGRect(x: c.x - L, y: c.y - L, width: 2 * L, height: 2 * L)
      ctx.saveGState()
      ctx.addEllipse(in: label)
      ctx.clip()
      drawCover(cover, in: label)
      let gloss = [UIColor(white: 1, alpha: 0.24).cgColor, UIColor(white: 1, alpha: 0).cgColor] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: gloss, locations: [0, 1]) {
        ctx.drawRadialGradient(g, startCenter: CGPoint(x: label.minX + L * 0.55, y: label.minY + L * 0.45), startRadius: 0,
                               endCenter: CGPoint(x: label.minX + L * 0.55, y: label.minY + L * 0.45), endRadius: L * 1.25, options: [])
      }
      ctx.restoreGState()
      ctx.setStrokeColor(UIColor(white: 0, alpha: 0.58).cgColor)
      ctx.setLineWidth(4)
      ctx.strokeEllipse(in: label)
      ctx.setStrokeColor(UIColor(white: 1, alpha: 0.22).cgColor)
      ctx.setLineWidth(1.5)
      ctx.strokeEllipse(in: label.insetBy(dx: 3.5, dy: 3.5))

      // Eixo central cromado em 3D.
      let h = R * 0.036
      let spindleRect = CGRect(x: c.x - h, y: c.y - h, width: 2 * h, height: 2 * h)
      ctx.saveGState()
      ctx.setShadow(offset: CGSize(width: 0, height: 2), blur: 5, color: UIColor.black.withAlphaComponent(0.65).cgColor)
      ctx.addEllipse(in: spindleRect)
      ctx.clip()
      let metal = [UIColor(white: 0.98, alpha: 1).cgColor, UIColor(white: 0.58, alpha: 1).cgColor, UIColor(white: 0.20, alpha: 1).cgColor] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: metal, locations: [0, 0.55, 1]) {
        ctx.drawLinearGradient(g, start: CGPoint(x: spindleRect.minX, y: spindleRect.minY), end: CGPoint(x: spindleRect.maxX, y: spindleRect.maxY), options: [])
      }
      ctx.restoreGState()
      UIColor(white: 0.14, alpha: 1).setFill()
      ctx.fillEllipse(in: CGRect(x: c.x - h * 0.34, y: c.y - h * 0.34, width: h * 0.68, height: h * 0.68))

      // Braço metálico fotorrealista (mesma textura do palco Vinil) pousado nos sulcos!
      let H = P / DeckGeo.platterD
      let aw = LumeTextures.armCanvas.width * H
      let ah = LumeTextures.armCanvas.height * H
      let pivX = LumeTextures.armPivot.x * H
      let pivY = LumeTextures.armPivot.y * H
      let pivotPos = CGPoint(x: S * 0.89, y: S * 0.19)
      let angleRad = CGFloat(DeckGeo.angle(forProgress: 0.32) * .pi / 180.0)

      ctx.saveGState()
      ctx.translateBy(x: pivotPos.x + H * 0.016, y: pivotPos.y + H * 0.022)
      ctx.rotate(by: angleRad)
      armShadow.draw(in: CGRect(x: -pivX, y: -pivY, width: aw, height: ah), blendMode: .normal, alpha: 0.55)
      ctx.restoreGState()

      ctx.saveGState()
      ctx.translateBy(x: pivotPos.x, y: pivotPos.y)
      ctx.rotate(by: angleRad)
      armImg.draw(in: CGRect(x: -pivX, y: -pivY, width: aw, height: ah))
      ctx.restoreGState()
    }
  }

  // MARK: - Fita K7 (mesmas camadas do palco K7 do app, com iluminação de estúdio e capa nítida)

  static func renderTape(cover: UIImage, title: String, artist: String, accent: UIColor = UIColor(hex: 0xFF7BA9), accent2: UIColor = UIColor(hex: 0xAD8CFF), style: CassetteStyle) -> UIImage {
    let S = side
    let fmt = UIGraphicsImageRendererFormat()
    fmt.scale = 1
    fmt.opaque = true
    let w = S * 0.88
    let h = w / TapeGeo.aspect
    let layers = LumeTextures.renderCassette(style: style, sideB: false, wpx: Int(w))
    let hub = LumeTextures.renderHub(px: Int(TapeGeo.hubR * 2 * w))
    let pack = LumeTextures.renderPack(px: Int(TapeGeo.rFull * 2 * w))
    return UIGraphicsImageRenderer(size: CGSize(width: S, height: S), format: fmt).image { rc in
      let ctx = rc.cgContext
      let space = CGColorSpaceCreateDeviceRGB()
      drawBackdrop(ctx, cover: cover, accent: accent, accent2: accent2, size: S)

      let o = CGPoint(x: (S - w) / 2, y: (S - h) / 2 - S * 0.01)
      let sw = w * (1 + 2 * TapeGeo.shadowMarginX)
      let sh = h + w * (TapeGeo.shadowMarginTop + TapeGeo.shadowMarginBottom)
      layers.shadow.draw(in: CGRect(x: o.x - w * TapeGeo.shadowMarginX, y: o.y - w * TapeGeo.shadowMarginTop, width: sw, height: sh))
      layers.back.draw(in: CGRect(x: o.x, y: o.y, width: w, height: h))
      let q: CGFloat = 0.36
      let a = TapeGeo.rFull * TapeGeo.rFull - TapeGeo.rEmpty * TapeGeo.rEmpty
      let rL = sqrt(TapeGeo.rFull * TapeGeo.rFull - q * a)
      let rR = sqrt(TapeGeo.rEmpty * TapeGeo.rEmpty + q * a)
      for (center, r, ang) in [(TapeGeo.reelL, rL, 0.45), (TapeGeo.reelR, rR, 1.15)] as [(CGPoint, CGFloat, CGFloat)] {
        let cc = CGPoint(x: o.x + center.x * w, y: o.y + center.y * w)
        pack.draw(in: CGRect(x: cc.x - r * w, y: cc.y - r * w, width: 2 * r * w, height: 2 * r * w))
        ctx.saveGState()
        ctx.translateBy(x: cc.x, y: cc.y)
        ctx.rotate(by: ang)
        let hr = TapeGeo.hubR * w
        hub.draw(in: CGRect(x: -hr, y: -hr, width: 2 * hr, height: 2 * hr))
        ctx.restoreGState()
      }
      layers.front.draw(in: CGRect(x: o.x, y: o.y, width: w, height: h))

      let hand = UIFont(name: "BradleyHandITCTT-Bold", size: w * 0.052) ?? UIFont(name: "Noteworthy-Bold", size: w * 0.052) ?? .boldSystemFont(ofSize: w * 0.048)
      let hand2 = hand.withSize(w * 0.039)
      func write(_ text: String, font: UIFont, color: UIColor, y: CGFloat) {
        let para = NSMutableParagraphStyle(); para.lineBreakMode = .byTruncatingTail
        let attrs: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: color, .paragraphStyle: para]
        let rect = CGRect(x: o.x + w * 0.082, y: o.y + w * y - font.lineHeight / 2, width: w * 0.65, height: font.lineHeight * 1.2)
        ctx.saveGState()
        ctx.translateBy(x: rect.midX, y: rect.midY); ctx.rotate(by: -0.011); ctx.translateBy(x: -rect.midX, y: -rect.midY)
        (text as NSString).draw(with: rect, options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], attributes: attrs, context: nil)
        ctx.restoreGState()
      }
      write(title, font: hand, color: UIColor(red: 0.08, green: 0.12, blue: 0.44, alpha: 1), y: 0.132)
      write(artist, font: hand2, color: UIColor(red: 0.15, green: 0.17, blue: 0.38, alpha: 0.88), y: 0.172)

      let sideThumb = w * 0.098
      let thumb = CGRect(x: o.x + w * 0.865 - sideThumb / 2, y: o.y + w * 0.148 - sideThumb / 2, width: sideThumb, height: sideThumb)
      ctx.saveGState()
      ctx.setShadow(offset: CGSize(width: 0, height: 2), blur: 5, color: UIColor.black.withAlphaComponent(0.32).cgColor)
      UIColor.white.setFill()
      UIBezierPath(roundedRect: thumb.insetBy(dx: -3, dy: -3), cornerRadius: w * 0.008).fill()
      ctx.restoreGState()
      ctx.saveGState()
      UIBezierPath(roundedRect: thumb, cornerRadius: w * 0.005).addClip()
      drawCover(cover, in: thumb)
      ctx.restoreGState()

      let win = CGRect(x: o.x + TapeGeo.windowRect.minX * w, y: o.y + TapeGeo.windowRect.minY * w,
                       width: TapeGeo.windowRect.width * w, height: TapeGeo.windowRect.height * w)
      ctx.saveGState()
      UIBezierPath(roundedRect: win, cornerRadius: w * 0.015).addClip()
      let sheenCols = [UIColor.white.withAlphaComponent(0.16).cgColor, UIColor.white.withAlphaComponent(0).cgColor] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: sheenCols, locations: [0, 1]) {
        ctx.drawLinearGradient(g, start: CGPoint(x: win.minX, y: win.minY), end: CGPoint(x: win.midX, y: win.maxY), options: [])
      }
      ctx.restoreGState()
    }
  }
}

// MARK: - Widgets (Vinil e K7) — fundo transparente, alta definição (720 px)

extension LockScreenArtwork {
  /// Disco de vinil para o widget: prato + disco + selo = capa, sem fundo e sem o braço. Quadrada, `side` px.
  nonisolated static func renderVinylWidget(cover: UIImage, edition: VinylEdition, side S: CGFloat = 720) -> UIImage {
    let fmt = UIGraphicsImageRendererFormat()
    fmt.scale = 1
    fmt.opaque = false
    return UIGraphicsImageRenderer(size: CGSize(width: S, height: S), format: fmt).image { rc in
      let ctx = rc.cgContext
      let space = CGColorSpaceCreateDeviceRGB()
      let c = CGPoint(x: S / 2, y: S / 2)
      let P = S * 0.98
      let R = P / 2 * DeckGeo.recordD / DeckGeo.platterD
      let platter = CGRect(x: c.x - P / 2, y: c.y - P / 2, width: P, height: P)
      let disc = CGRect(x: c.x - R, y: c.y - R, width: 2 * R, height: 2 * R)
      LumeTextures.renderRecord(edition: edition, px: Int(P)).draw(in: platter)
      LumeTextures.renderSheen(prism: edition == .prismCrystal, size: Int(2 * R)).draw(in: disc, blendMode: .normal, alpha: 1)

      let L = R * DeckGeo.labelD / DeckGeo.recordD
      let label = CGRect(x: c.x - L, y: c.y - L, width: 2 * L, height: 2 * L)
      ctx.saveGState()
      ctx.addEllipse(in: label)
      ctx.clip()
      drawCover(cover, in: label)
      let gloss = [UIColor(white: 1, alpha: 0.24).cgColor, UIColor(white: 1, alpha: 0).cgColor] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: gloss, locations: [0, 1]) {
        ctx.drawRadialGradient(g, startCenter: CGPoint(x: label.minX + L * 0.55, y: label.minY + L * 0.45), startRadius: 0,
                               endCenter: CGPoint(x: label.minX + L * 0.55, y: label.minY + L * 0.45), endRadius: L * 1.25, options: [])
      }
      ctx.restoreGState()
      ctx.setStrokeColor(UIColor(white: 0, alpha: 0.55).cgColor)
      ctx.setLineWidth(3.5)
      ctx.strokeEllipse(in: label)
      ctx.setStrokeColor(UIColor(white: 1, alpha: 0.20).cgColor)
      ctx.setLineWidth(1.2)
      ctx.strokeEllipse(in: label.insetBy(dx: 3, dy: 3))

      let h = R * 0.036
      let sp = CGRect(x: c.x - h, y: c.y - h, width: 2 * h, height: 2 * h)
      ctx.saveGState()
      ctx.addEllipse(in: sp)
      ctx.clip()
      let metal = [UIColor(white: 0.96, alpha: 1).cgColor, UIColor(white: 0.55, alpha: 1).cgColor, UIColor(white: 0.22, alpha: 1).cgColor] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: metal, locations: [0, 0.55, 1]) {
        ctx.drawLinearGradient(g, start: CGPoint(x: sp.minX, y: sp.minY), end: CGPoint(x: sp.maxX, y: sp.maxY), options: [])
      }
      ctx.restoreGState()
      UIColor(white: 0.14, alpha: 1).setFill()
      ctx.fillEllipse(in: CGRect(x: c.x - h * 0.35, y: c.y - h * 0.35, width: h * 0.70, height: h * 0.70))
    }
  }

  /// Fita K7 para o widget (sem fundo): `side` px de largura, altura = largura / proporção + folga da sombra.
  nonisolated static func renderTapeWidget(cover: UIImage, title: String, artist: String, style: CassetteStyle, side: CGFloat = 720) -> UIImage {
    let padX = side * 0.04
    let w = side - 2 * padX
    let h = w / TapeGeo.aspect
    let H = (h + side * 0.07).rounded()
    let layers = LumeTextures.renderCassette(style: style, sideB: false, wpx: Int(w))
    let hub = LumeTextures.renderHub(px: Int(TapeGeo.hubR * 2 * w))
    let pack = LumeTextures.renderPack(px: Int(TapeGeo.rFull * 2 * w))
    let fmt = UIGraphicsImageRendererFormat()
    fmt.scale = 1
    fmt.opaque = false
    return UIGraphicsImageRenderer(size: CGSize(width: side, height: H), format: fmt).image { rc in
      let ctx = rc.cgContext
      let space = CGColorSpaceCreateDeviceRGB()
      let o = CGPoint(x: padX, y: side * 0.01)
      let sw = w * (1 + 2 * TapeGeo.shadowMarginX)
      let sh = h + w * (TapeGeo.shadowMarginTop + TapeGeo.shadowMarginBottom)
      layers.shadow.draw(in: CGRect(x: o.x - w * TapeGeo.shadowMarginX, y: o.y - w * TapeGeo.shadowMarginTop, width: sw, height: sh))
      layers.back.draw(in: CGRect(x: o.x, y: o.y, width: w, height: h))
      let q: CGFloat = 0.36
      let a = TapeGeo.rFull * TapeGeo.rFull - TapeGeo.rEmpty * TapeGeo.rEmpty
      let rL = sqrt(TapeGeo.rFull * TapeGeo.rFull - q * a)
      let rR = sqrt(TapeGeo.rEmpty * TapeGeo.rEmpty + q * a)
      for (center, r, ang) in [(TapeGeo.reelL, rL, 0.45), (TapeGeo.reelR, rR, 1.15)] as [(CGPoint, CGFloat, CGFloat)] {
        let cc = CGPoint(x: o.x + center.x * w, y: o.y + center.y * w)
        pack.draw(in: CGRect(x: cc.x - r * w, y: cc.y - r * w, width: 2 * r * w, height: 2 * r * w))
        ctx.saveGState()
        ctx.translateBy(x: cc.x, y: cc.y)
        ctx.rotate(by: ang)
        let hr = TapeGeo.hubR * w
        hub.draw(in: CGRect(x: -hr, y: -hr, width: 2 * hr, height: 2 * hr))
        ctx.restoreGState()
      }
      layers.front.draw(in: CGRect(x: o.x, y: o.y, width: w, height: h))
      let hand = UIFont(name: "BradleyHandITCTT-Bold", size: w * 0.052) ?? UIFont(name: "Noteworthy-Bold", size: w * 0.052) ?? .boldSystemFont(ofSize: w * 0.048)
      let hand2 = hand.withSize(w * 0.039)
      func write(_ text: String, font: UIFont, color: UIColor, y: CGFloat) {
        let para = NSMutableParagraphStyle(); para.lineBreakMode = .byTruncatingTail
        let attrs: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: color, .paragraphStyle: para]
        let rect = CGRect(x: o.x + w * 0.082, y: o.y + w * y - font.lineHeight / 2, width: w * 0.65, height: font.lineHeight * 1.2)
        ctx.saveGState()
        ctx.translateBy(x: rect.midX, y: rect.midY); ctx.rotate(by: -0.011); ctx.translateBy(x: -rect.midX, y: -rect.midY)
        (text as NSString).draw(with: rect, options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], attributes: attrs, context: nil)
        ctx.restoreGState()
      }
      write(title, font: hand, color: UIColor(red: 0.08, green: 0.12, blue: 0.44, alpha: 1), y: 0.132)
      write(artist, font: hand2, color: UIColor(red: 0.15, green: 0.17, blue: 0.38, alpha: 0.88), y: 0.172)
      let sideW = w * 0.098
      let thumb = CGRect(x: o.x + w * 0.865 - sideW / 2, y: o.y + w * 0.148 - sideW / 2, width: sideW, height: sideW)
      ctx.saveGState()
      UIColor.white.setFill()
      UIBezierPath(roundedRect: thumb.insetBy(dx: -2, dy: -2), cornerRadius: w * 0.007).fill()
      ctx.restoreGState()
      ctx.saveGState()
      UIBezierPath(roundedRect: thumb, cornerRadius: w * 0.005).addClip()
      drawCover(cover, in: thumb)
      ctx.restoreGState()

      let win = CGRect(x: o.x + TapeGeo.windowRect.minX * w, y: o.y + TapeGeo.windowRect.minY * w,
                       width: TapeGeo.windowRect.width * w, height: TapeGeo.windowRect.height * w)
      ctx.saveGState()
      UIBezierPath(roundedRect: win, cornerRadius: w * 0.015).addClip()
      let sheenCols = [UIColor.white.withAlphaComponent(0.14).cgColor, UIColor.white.withAlphaComponent(0).cgColor] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: sheenCols, locations: [0, 1]) {
        ctx.drawLinearGradient(g, start: CGPoint(x: win.minX, y: win.minY), end: CGPoint(x: win.midX, y: win.maxY), options: [])
      }
      ctx.restoreGState()
    }
  }
}
