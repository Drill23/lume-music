import MediaPlayer
import UIKit

/// Capa padrão do Lume (5.4.0): gradiente prisma (pêssego → rosa → lavanda → céu) + disco, com título e artista.
/// Usada na tela de bloqueio / Central de Controle quando nenhuma capa real está disponível, para a arte NUNCA ficar vazia.
enum DefaultCoverArt {
  private static let cache: NSCache<NSString, UIImage> = {
    let c = NSCache<NSString, UIImage>()
    c.countLimit = 8
    return c
  }()

  /// 600 px quadrada. Cache pequeno por título+artista.
  static func image(title: String, artist: String, side: CGFloat = 600) -> UIImage {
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

      // Gradiente prisma diagonal.
      let colors = [UIColor(hex: 0xFFB27A), UIColor(hex: 0xFF7BA9), UIColor(hex: 0xAD8CFF), UIColor(hex: 0x7CC8FF)].map(\.cgColor) as CFArray
      if let g = CGGradient(colorsSpace: space, colors: colors, locations: [0, 0.38, 0.7, 1]) {
        ctx.drawLinearGradient(g, start: .zero, end: CGPoint(x: S, y: S), options: [])
      }
      // Brilho suave no canto superior.
      let glow = [UIColor(white: 1, alpha: 0.34).cgColor, UIColor(white: 1, alpha: 0).cgColor] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: glow, locations: [0, 1]) {
        ctx.drawRadialGradient(g, startCenter: CGPoint(x: S * 0.25, y: S * 0.18), startRadius: 0,
                               endCenter: CGPoint(x: S * 0.25, y: S * 0.18), endRadius: S * 0.7, options: [])
      }

      // Disco (vinil) — sobe um pouco para sobrar espaço ao texto embaixo.
      let hasText = !title.isEmpty || !artist.isEmpty
      let c = CGPoint(x: S / 2, y: hasText ? S * 0.40 : S * 0.5)
      let R = S * (hasText ? 0.27 : 0.32)
      ctx.saveGState()
      ctx.setShadow(offset: CGSize(width: 0, height: S * 0.02), blur: S * 0.05, color: UIColor.black.withAlphaComponent(0.30).cgColor)
      UIColor(white: 0.07, alpha: 0.92).setFill()
      ctx.fillEllipse(in: CGRect(x: c.x - R, y: c.y - R, width: 2 * R, height: 2 * R))
      ctx.restoreGState()
      // Sulcos
      ctx.setLineWidth(1)
      var r = R * 0.40
      while r < R * 0.97 {
        ctx.setStrokeColor(UIColor(white: 1, alpha: 0.07).cgColor)
        ctx.strokeEllipse(in: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r))
        r += R * 0.045
      }
      // Reflexo em cunha
      ctx.saveGState()
      ctx.addEllipse(in: CGRect(x: c.x - R, y: c.y - R, width: 2 * R, height: 2 * R))
      ctx.clip()
      let sheen = [UIColor(white: 1, alpha: 0.16).cgColor, UIColor(white: 1, alpha: 0).cgColor] as CFArray
      if let g = CGGradient(colorsSpace: space, colors: sheen, locations: [0, 1]) {
        ctx.drawLinearGradient(g, start: CGPoint(x: c.x - R, y: c.y - R), end: CGPoint(x: c.x, y: c.y), options: [])
      }
      ctx.restoreGState()
      // Selo com o mesmo gradiente prisma
      let L = R * 0.36
      ctx.saveGState()
      ctx.addEllipse(in: CGRect(x: c.x - L, y: c.y - L, width: 2 * L, height: 2 * L))
      ctx.clip()
      if let g = CGGradient(colorsSpace: space, colors: colors, locations: [0, 0.38, 0.7, 1]) {
        ctx.drawLinearGradient(g, start: CGPoint(x: c.x - L, y: c.y - L), end: CGPoint(x: c.x + L, y: c.y + L), options: [])
      }
      ctx.restoreGState()
      UIColor(white: 0.07, alpha: 1).setFill()
      let h = L * 0.14
      ctx.fillEllipse(in: CGRect(x: c.x - h, y: c.y - h, width: 2 * h, height: 2 * h))

      // Título e artista
      guard hasText else { return }
      let para = NSMutableParagraphStyle()
      para.alignment = .center
      para.lineBreakMode = .byTruncatingTail
      let shadow = NSShadow()
      shadow.shadowColor = UIColor.black.withAlphaComponent(0.28)
      shadow.shadowBlurRadius = 8
      shadow.shadowOffset = CGSize(width: 0, height: 2)
      let titleFont = UIFont.systemFont(ofSize: S * 0.062, weight: .bold)
      let artistFont = UIFont.systemFont(ofSize: S * 0.044, weight: .semibold)
      let margin = S * 0.09
      let titleRect = CGRect(x: margin, y: S * 0.735, width: S - 2 * margin, height: titleFont.lineHeight * 2.1)
      (title as NSString).draw(with: titleRect, options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], attributes: [
        .font: titleFont, .foregroundColor: UIColor.white, .paragraphStyle: para, .shadow: shadow,
      ], context: nil)
      let artistRect = CGRect(x: margin, y: S * 0.735 + titleFont.lineHeight * 2.15, width: S - 2 * margin, height: artistFont.lineHeight * 1.3)
      (artist as NSString).draw(with: artistRect, options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], attributes: [
        .font: artistFont, .foregroundColor: UIColor.white.withAlphaComponent(0.88), .paragraphStyle: para, .shadow: shadow,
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

  /// Miniatura do vídeo (reserva quando não há capa): `hqdefault` (4:3 com barras pretas em cima e embaixo).
  nonisolated static func thumbnailURL(videoId: String?) -> String? {
    guard let v = videoId, v.count == 11 else { return nil }
    return "https://i.ytimg.com/vi/\(v)/hqdefault.jpg"
  }

  /// Recorta o quadrado central (sem as barras pretas da miniatura 4:3) e limita o lado a `maxSide`.
  nonisolated static func squareCrop(_ img: UIImage, maxSide: CGFloat = 800) -> UIImage {
    guard let cg = img.cgImage else { return img }
    let w = CGFloat(cg.width), h = CGFloat(cg.height)
    guard w > 0, h > 0 else { return img }
    var rect = CGRect(x: 0, y: 0, width: w, height: h)
    // Miniatura 4:3 de vídeo 16:9: tira as barras pretas (1/8 em cima e embaixo).
    if abs(w / h - 4.0 / 3.0) < 0.04 { rect = CGRect(x: 0, y: h * 0.125, width: w, height: h * 0.75) }
    let side = min(rect.width, rect.height)
    let sq = CGRect(x: rect.midX - side / 2, y: rect.midY - side / 2, width: side, height: side).integral
    if abs(w - h) <= 2 { return img }     // já é quadrada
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
