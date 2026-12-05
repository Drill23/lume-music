import CoreMotion
import SwiftUI
import UIKit

/// 6.4 · Inclinação do aparelho para os reflexos dos palcos (vinil, fita e ondas).
///
/// Lê a gravidade (CoreMotion, 60 Hz) só enquanto algum palco estiver na tela (`start()`/`stop()` com contador).
/// A posição "neutra" se adapta devagar (~2 s) a como a pessoa segura o celular, então o brilho reage ao
/// movimento e volta ao centro sozinho, como o efeito de profundidade da tela de início do iOS.
///
/// Não publica nada (não causa re-render): leia dentro do `TimelineView` com `sample(at:)`.
/// Sem sensor (Simulator): um balanço lento e sutil, para o brilho continuar vivo.
/// Reduzir Movimento ou desempenho reduzido: brilho parado numa posição bonita.
@MainActor
final class DeviceTilt {
  static let shared = DeviceTilt()

  /// x: inclinação para a direita (+) / esquerda (−). y: topo do celular indo para trás (+) / vindo para a pessoa (−). Faixa −1…1.
  struct Tilt: Equatable {
    var x: Double
    var y: Double
    static let rest = Tilt(x: 0.18, y: -0.12)
    /// Ângulo de luz em radianos (útil para girar um reflexo cônico).
    var angle: Double { atan2(y, x) }
    var magnitude: Double { min(1, (x * x + y * y).squareRoot()) }
  }

  private let manager = CMMotionManager()
  private var users = 0
  private var hasBase = false
  private var baseX = 0.0, baseZ = 0.0
  private var raw = Tilt(x: 0, y: 0)
  private var smooth = Tilt(x: 0, y: 0)
  private var lastSample: Double = 0

  /// Há leitura de sensor de verdade agora.
  var isLive: Bool { manager.isDeviceMotionActive }

  func start() {
    users += 1
    guard users == 1, manager.isDeviceMotionAvailable, !UIAccessibility.isReduceMotionEnabled else { return }
    hasBase = false
    manager.deviceMotionUpdateInterval = 1.0 / 60.0
    manager.startDeviceMotionUpdates(to: .main) { [weak self] motion, _ in
      guard let g = motion?.gravity else { return }
      MainActor.assumeIsolated { self?.ingest(x: g.x, z: g.z) }
    }
  }

  func stop() {
    users = max(0, users - 1)
    guard users == 0 else { return }
    manager.stopDeviceMotionUpdates()
    hasBase = false
  }

  private func ingest(x: Double, z: Double) {
    if !hasBase { baseX = x; baseZ = z; hasBase = true }
    // base adaptativa (~2 s a 60 Hz): o brilho segue o gesto e depois volta ao centro
    baseX += (x - baseX) * 0.008
    baseZ += (z - baseZ) * 0.008
    let gain = 2.6
    raw = Tilt(x: max(-1, min(1, (x - baseX) * gain)), y: max(-1, min(1, (z - baseZ) * gain)))
  }

  /// Inclinação suavizada para o quadro do tempo `t` (segundos, ex.: `timeline.date.timeIntervalSinceReferenceDate`).
  func sample(at t: Double) -> Tilt {
    let gov = PerfGovernor.shared
    if UIAccessibility.isReduceMotionEnabled || gov.reduced { return .rest }
    let target: Tilt
    if isLive {
      target = Tilt(x: Tilt.rest.x + raw.x * 0.85, y: Tilt.rest.y + raw.y * 0.85)
    } else {
      // Simulator / sem sensor: balanço lento
      target = Tilt(x: Tilt.rest.x + 0.32 * sin(t * 0.42), y: Tilt.rest.y + 0.22 * sin(t * 0.31 + 1.2))
    }
    let dt = lastSample == 0 ? 1 : max(0, min(0.25, t - lastSample))
    lastSample = t
    let k = 1 - exp(-dt * 10)
    smooth.x += (target.x - smooth.x) * k
    smooth.y += (target.y - smooth.y) * k
    return smooth
  }
}

/// Liga o leitor de inclinação enquanto a view estiver na tela.
private struct DeviceTiltLifetime: ViewModifier {
  func body(content: Content) -> some View {
    content
      .onAppear { DeviceTilt.shared.start() }
      .onDisappear { DeviceTilt.shared.stop() }
  }
}

extension View {
  /// Use no palco que desenha reflexos: liga o sensor só enquanto ele estiver visível.
  func usesDeviceTilt() -> some View { modifier(DeviceTiltLifetime()) }
}

/// Reflexo especular em faixa (vidro, plástico ou acrílico): uma faixa de luz macia que corre pela superfície
/// conforme o celular inclina. Desenhe por cima da superfície e recorte com a mesma forma (`.clipShape`).
struct TiltSheen: View {
  var tilt: DeviceTilt.Tilt
  /// 0…1
  var intensity: Double = 0.5
  /// Largura relativa da faixa (0.1 fina … 0.6 larga).
  var width: Double = 0.28
  /// Ângulo da faixa em graus (diagonal clássica = −28).
  var angle: Double = -28

  var body: some View {
    GeometryReader { geo in
      let w = geo.size.width, h = geo.size.height
      let d = (w * w + h * h).squareRoot()
      // a faixa corre pela diagonal conforme x; y muda o brilho (luz "de cima")
      let center = max(0.06, min(0.94, 0.5 + tilt.x * 0.42 - tilt.y * 0.18))
      let a = max(0.0, min(1.0, intensity * (0.75 + 0.35 * tilt.magnitude)))
      let half = width / 2
      LinearGradient(
        stops: [
          .init(color: .white.opacity(0), location: max(0, center - half)),
          .init(color: .white.opacity(a * 0.55), location: max(0, center - half * 0.35)),
          .init(color: .white.opacity(a), location: center),
          .init(color: .white.opacity(a * 0.55), location: min(1, center + half * 0.35)),
          .init(color: .white.opacity(0), location: min(1, center + half)),
        ],
        startPoint: .leading, endPoint: .trailing
      )
      .frame(width: d * 1.6, height: d * 1.6)
      .rotationEffect(.degrees(angle))
      .position(x: w / 2, y: h / 2)
      .blendMode(.screen)
    }
    .allowsHitTesting(false)
    .accessibilityHidden(true)
  }
}
