import MediaPlayer
import UIKit

/// Capa padrão do Lume (5.5.0): vidro obsidian + aurora prisma + vinil com sulcos e tipografia refinada.
/// Usada na tela de bloqueio / Central de Controle quando nenhuma capa real está disponível, para a arte NUNCA ficar vazia ou sem qualidade.
enum DefaultCoverArt {
  private static let cache: NSCache<NSString, UIImage> = {
    let c = NSCache<NSString, UIImage>()
    c.countLimit = 8
    return c
  }()

  /// 1024 px quadrada. Cache pequeno por título+artista.
  static func image(title: String, artist: String, side: CGFloat = 1024) -> UIImage {
    let key = "\(Int(side))|\(title)|\(artist)" as NSString
    if let hit = cache.object(forKey: key) { return hit }
    let img = render(title: title, artist: artist, side: side)
    cache.setObject(img, forKey: key)
    return img
  }

  private static func render(title: String, artist: String, side S: CGFloat) -> UIImage {
    let fmt = UIGraphicsImageRendererFormat()
    fmt.scale = 1
    fmt.opaque = true
    return UIGraphicsImageRenderer(size: CGSize(width: S, height: S), format: fmt).image { rc in
      let ctx = rc.cgContext
      let space = CGColorSpaceCreateDeviceRGB()

      // Base profunda obsidian-indigo com aurora prisma luminosa.
      let bgColors = [
        UIColor(hex: 0x12101D).cgColor,
        UIColor(hex: 0x1D1633).cgColor,
        UIColor(hex: 0x0B0A12).cgColor,
      ] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: bgColors, locations: [0, 0.52, 1]) {
        ctx.drawLinearGradient(g, start: .zero, end: CGPoint(x: S, y: S), options: [])
      }

      // 3 focos suaves de luz prisma (pêssego, rosa, lavanda/céu).
      let orbs: [(CGPoint, CGFloat, UIColor)] = [
        (CGPoint(x: S * 0.18, y: S * 0.20), S * 0.56, UIColor(hex: 0xFF7BA9).withAlphaComponent(0.42)),
        (CGPoint(x: S * 0.84, y: S * 0.24), S * 0.52, UIColor(hex: 0x7CC8FF).withAlphaComponent(0.34)),
        (CGPoint(x: S * 0.52, y: S * 0.78), S * 0.58, UIColor(hex: 0xAD8CFF).withAlphaComponent(0.32)),
      ]
      for (pt, rad, col) in orbs {
        let cols = [col.cgColor, col.withAlphaComponent(0).cgColor] as CFArray
        if let g = CGGradient(colorsSpace: space, colors: cols, locations: [0, 1]) {
          ctx.drawRadialGradient(g, startCenter: pt, startRadius: 0, endCenter: pt, endRadius: rad, options: [])
        }
      }

      // Cartão de vidro interno sutil (borda especular).
      let inset = S * 0.055
      let cardRect = CGRect(x: inset, y: inset, width: S - inset * 2, height: S - inset * 2)
      let cardPath = UIBezierPath(roundedRect: cardRect, cornerRadius: S * 0.085)
      UIColor.white.withAlphaComponent(0.055).setFill()
      cardPath.fill()
      ctx.saveGState()
      ctx.setStrokeColor(UIColor.white.withAlphaComponent(0.16).cgColor)
      ctx.setLineWidth(max(1.5, S * 0.0025))
      cardPath.stroke()
      ctx.restoreGState()

      // Disco de vinil central com anel luminoso prisma.
      let hasText = !title.isEmpty || !artist.isEmpty
      let c = CGPoint(x: S / 2, y: hasText ? S * 0.41 : S * 0.50)
      let R = S * (hasText ? 0.275 : 0.335)

      let haloColors = [
        UIColor(hex: 0xFF7BA9).withAlphaComponent(0.28).cgColor,
        UIColor(hex: 0xAD8CFF).withAlphaComponent(0.12).cgColor,
        UIColor.clear.cgColor,
      ] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: haloColors, locations: [0, 0.55, 1]) {
        ctx.drawRadialGradient(g, startCenter: c, startRadius: R * 0.7, endCenter: c, endRadius: R * 1.38, options: [])
      }

      ctx.saveGState()
      ctx.setShadow(offset: CGSize(width: 0, height: S * 0.025), blur: S * 0.06, color: UIColor.black.withAlphaComponent(0.55).cgColor)
      UIColor(red: 0.055, green: 0.052, blue: 0.075, alpha: 1).setFill()
      ctx.fillEllipse(in: CGRect(x: c.x - R, y: c.y - R, width: 2 * R, height: 2 * R))
      ctx.restoreGState()

      // Borda metálica externa do disco.
      ctx.setStrokeColor(UIColor.white.withAlphaComponent(0.18).cgColor)
      ctx.setLineWidth(max(1.5, S * 0.0025))
      ctx.strokeEllipse(in: CGRect(x: c.x - R, y: c.y - R, width: 2 * R, height: 2 * R))

      // Sulcos finos.
      ctx.setLineWidth(max(1.0, S * 0.0014))
      var r = R * 0.40
      var idx = 0
      while r < R * 0.96 {
        let alpha: CGFloat = (idx % 3 == 0) ? 0.095 : 0.045
        ctx.setStrokeColor(UIColor(white: 1, alpha: alpha).cgColor)
        ctx.strokeEllipse(in: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r))
        r += R * 0.032
        idx += 1
      }

      // Reflexo anisotrópico em cunha dupla.
      ctx.saveGState()
      ctx.addEllipse(in: CGRect(x: c.x - R, y: c.y - R, width: 2 * R, height: 2 * R))
      ctx.clip()
      let sheen = [
        UIColor(white: 1, alpha: 0.22).cgColor,
        UIColor(white: 1, alpha: 0.02).cgColor,
        UIColor(white: 1, alpha: 0.14).cgColor,
      ] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: sheen, locations: [0, 0.5, 1]) {
        ctx.drawLinearGradient(g, start: CGPoint(x: c.x - R, y: c.y - R), end: CGPoint(x: c.x + R, y: c.y + R), options: [])
      }
      ctx.restoreGState()

      // Selo central prisma.
      let prismColors = [UIColor(hex: 0xFFB27A), UIColor(hex: 0xFF7BA9), UIColor(hex: 0xAD8CFF), UIColor(hex: 0x7CC8FF)].map(\.cgColor) as CFArray
      let L = R * 0.36
      let labelRect = CGRect(x: c.x - L, y: c.y - L, width: 2 * L, height: 2 * L)
      ctx.saveGState()
      ctx.addEllipse(in: labelRect)
      ctx.clip()
      if let g = CGGradient(colorsSpace: space, colors: prismColors, locations: [0, 0.36, 0.70, 1]) {
        ctx.drawLinearGradient(g, start: CGPoint(x: labelRect.minX, y: labelRect.minY), end: CGPoint(x: labelRect.maxX, y: labelRect.maxY), options: [])
      }
      ctx.restoreGState()
      ctx.setStrokeColor(UIColor.white.withAlphaComponent(0.35).cgColor)
      ctx.setLineWidth(max(1.5, S * 0.0022))
      ctx.strokeEllipse(in: labelRect)

      // Eixo metálico.
      let h = L * 0.16
      let spindleColors = [UIColor(white: 0.92, alpha: 1).cgColor, UIColor(white: 0.25, alpha: 1).cgColor] as CFArray
      ctx.saveGState()
      ctx.addEllipse(in: CGRect(x: c.x - h, y: c.y - h, width: 2 * h, height: 2 * h))
      ctx.clip()
      if let g = CGGradient(colorsSpace: space, colors: spindleColors, locations: [0, 1]) {
        ctx.drawLinearGradient(g, start: CGPoint(x: c.x - h, y: c.y - h), end: CGPoint(x: c.x + h, y: c.y + h), options: [])
      }
      ctx.restoreGState()
      UIColor(white: 0.06, alpha: 1).setFill()
      ctx.fillEllipse(in: CGRect(x: c.x - h * 0.42, y: c.y - h * 0.42, width: h * 0.84, height: h * 0.84))

      // Título e artista
      guard hasText else { return }
      let para = NSMutableParagraphStyle()
      para.alignment = .center
      para.lineBreakMode = .byTruncatingTail
      let shadow = NSShadow()
      shadow.shadowColor = UIColor.black.withAlphaComponent(0.45)
      shadow.shadowBlurRadius = S * 0.014
      shadow.shadowOffset = CGSize(width: 0, height: S * 0.004)
      let titleFont = UIFont.systemFont(ofSize: S * 0.056, weight: .bold)
      let artistFont = UIFont.systemFont(ofSize: S * 0.038, weight: .medium)
      let margin = S * 0.11
      let titleRect = CGRect(x: margin, y: S * 0.725, width: S - 2 * margin, height: titleFont.lineHeight * 1.9)
      (title as NSString).draw(with: titleRect, options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], attributes: [
        .font: titleFont, .foregroundColor: UIColor.white, .paragraphStyle: para, .shadow: shadow,
      ], context: nil)
      let artistRect = CGRect(x: margin, y: S * 0.725 + titleFont.lineHeight * 1.95, width: S - 2 * margin, height: artistFont.lineHeight * 1.25)
      (artist as NSString).draw(with: artistRect, options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], attributes: [
        .font: artistFont, .foregroundColor: UIColor.white.withAlphaComponent(0.76), .paragraphStyle: para, .shadow: shadow,
      ], context: nil)
    }
  }
}

/// Ajudantes da imagem que vai para o sistema (tela de bloqueio / Central de Controle).
enum NowPlayingArt {
  /// Sempre cria a MPMediaItemArtwork fora do isolamento do MainActor: o sistema chama o bloco em outra fila.
  nonisolated static func artwork(_ img: UIImage) -> MPMediaItemArtwork {
    MPMediaItemArtwork(boundsSize: img.size) { _ in img }
  }

  /// Miniaturas do vídeo em ordem decrescente de resolução (HD 1280×720 → SD 640×480 → HQ 480×360).
  nonisolated static func thumbnailCandidates(videoId: String?) -> [String] {
    guard let v = videoId, v.count == 11 else { return [] }
    return [
      "https://i.ytimg.com/vi/\(v)/maxresdefault.jpg",
      "https://i.ytimg.com/vi/\(v)/sddefault.jpg",
      "https://i.ytimg.com/vi/\(v)/hqdefault.jpg",
    ]
  }

  /// Miniatura de reserva (compatibilidade).
  nonisolated static func thumbnailURL(videoId: String?) -> String? {
    thumbnailCandidates(videoId: videoId).first
  }

  /// Recorta o quadrado central (sem as barras pretas da miniatura 4:3) e limita o lado a `maxSide`.
  nonisolated static func squareCrop(_ img: UIImage, maxSide: CGFloat = 1024) -> UIImage {
    guard let cg = img.cgImage else { return img }
    let w = CGFloat(cg.width), h = CGFloat(cg.height)
    guard w > 0, h > 0 else { return img }
    var rect = CGRect(x: 0, y: 0, width: w, height: h)
    // Miniatura 4:3 de vídeo 16:9 (hqdefault / sddefault): tira as barras pretas (1/8 em cima e embaixo).
    if abs(w / h - 4.0 / 3.0) < 0.04 { rect = CGRect(x: 0, y: h * 0.125, width: w, height: h * 0.75) }
    let side = min(rect.width, rect.height)
    let sq = CGRect(x: rect.midX - side / 2, y: rect.midY - side / 2, width: side, height: side).integral
    if abs(w - h) <= 2 && w <= maxSide { return img }
    guard let cropped = cg.cropping(to: sq) else { return img }
    let out = UIImage(cgImage: cropped)
    if side <= maxSide { return out }
    let fmt = UIGraphicsImageRendererFormat()
    fmt.scale = 1
    fmt.opaque = true
    return UIGraphicsImageRenderer(size: CGSize(width: maxSide, height: maxSide), format: fmt).image { _ in
      out.draw(in: CGRect(x: 0, y: 0, width: maxSide, height: maxSide))
    }
  }
}
