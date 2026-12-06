import CoreMotion
import SwiftUI
import UIKit

/// Lume HyperCore — Inclinação inteligente do aparelho com Smart Gyro Sleep (6.5).
///
/// Melhorias de eficiência sobre a 6.4:
///  • CoreMotion roda em fila dedicada fora da main thread a 30 Hz (zero acordadas na main thread);
///  • Smart Gyro Sleep: quando o celular fica parado (~0,8 s), marca `isResting = true` e pausa os
///    relógios de reflexo (0% GPU com o aparelho apoiado na mesa), acordando instantaneamente ao mover;
///  • Desliga o hardware automaticamente em segundo plano / tela bloqueada mesmo com o palco aberto;
///  • `TiltSheen` redesenhado em `Canvas` puro (zero `GeometryReader` e zero `.blendMode(.screen)` por quadro).
@MainActor
final class DeviceTilt: ObservableObject {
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

  /// Acorda `TiltTimeline` quando o aparelho sai do repouso (publica RARAMENTE: só na transição parado ↔ movendo).
  @Published private(set) var isMoving = false

  private let manager = CMMotionManager()
  private let motionQueue: OperationQueue = {
    let q = OperationQueue()
    q.name = "com.adriano.lumemusic.hypercore.motion"
    q.maxConcurrentOperationCount = 1
    q.qualityOfService = .utility
    return q
  }()

  private final class SensorBox: @unchecked Sendable {
    private let lock = NSLock()
    private var hasBase = false
    private var baseX = 0.0, baseZ = 0.0
    private var rawX = 0.0, rawY = 0.0
    private var lastMotionWall = 0.0
    private var moving = false

    func reset(active: Bool) {
      lock.lock()
      hasBase = false
      lastMotionWall = CACurrentMediaTime()
      moving = active
      lock.unlock()
    }

    func ingest(x: Double, z: Double) -> Bool? {
      let now = CACurrentMediaTime()
      var notify: Bool? = nil
      lock.lock()
      if !hasBase { baseX = x; baseZ = z; hasBase = true; lastMotionWall = now }
      baseX += (x - baseX) * 0.016
      baseZ += (z - baseZ) * 0.016
      let nx = max(-1, min(1, (x - baseX) * 2.6))
      let ny = max(-1, min(1, (z - baseZ) * 2.6))
      let delta = abs(nx - rawX) + abs(ny - rawY)
      rawX = nx; rawY = ny
      if delta > 0.012 {
        lastMotionWall = now
        if !moving { moving = true; notify = true }
      } else if moving && (now - lastMotionWall) > 0.85 {
        moving = false; notify = false
      }
      lock.unlock()
      return notify
    }

    func readRaw() -> (Double, Double) {
      lock.lock(); defer { lock.unlock() }
      return (rawX, rawY)
    }
  }

  private let sensorBox = SensorBox()

  private var users = 0
  private var smooth = Tilt.rest
  private var lastSample: Double = 0

  /// Há leitura de sensor de verdade agora.
  var isLive: Bool { manager.isDeviceMotionActive }

  func start() {
    users += 1
    guard users == 1 else { return }
    startHardwareIfEligible()
  }

  func stop() {
    users = max(0, users - 1)
    guard users == 0 else { return }
    stopHardware()
  }

  func handleActiveChanged(_ active: Bool) {
    if active {
      if users > 0 { startHardwareIfEligible() }
    } else {
      stopHardware()
    }
  }

  private func startHardwareIfEligible() {
    guard !manager.isDeviceMotionActive,
          PerfGovernor.shared.isActive,
          !PerfGovernor.shared.reduced,
          manager.isDeviceMotionAvailable,
          !UIAccessibility.isReduceMotionEnabled else { return }
    sensorBox.reset(active: true)
    if !isMoving { isMoving = true }

    let box = sensorBox
    manager.deviceMotionUpdateInterval = 1.0 / 30.0
    manager.startDeviceMotionUpdates(to: motionQueue) { [weak self] motion, _ in
      guard let g = motion?.gravity else { return }
      if let changed = box.ingest(x: g.x, z: g.z) {
        Task { @MainActor [weak self] in
          guard let self, self.isMoving != changed else { return }
          self.isMoving = changed
        }
      }
    }
  }

  private func stopHardware() {
    if manager.isDeviceMotionActive {
      manager.stopDeviceMotionUpdates()
    }
    sensorBox.reset(active: false)
    if isMoving { isMoving = false }
  }

  /// Inclinação suavizada para o quadro do tempo `t` (segundos).
  func sample(at t: Double) -> Tilt {
    let gov = PerfGovernor.shared
    if UIAccessibility.isReduceMotionEnabled || gov.reduced { return .rest }
    let target: Tilt
    if isLive {
      let (rx, ry) = sensorBox.readRaw()
      target = Tilt(x: Tilt.rest.x + rx * 0.85, y: Tilt.rest.y + ry * 0.85)
    } else {
      // Simulator / sem sensor: balanço suave (só avança quando t > 0)
      target = t == 0
        ? .rest
        : Tilt(x: Tilt.rest.x + 0.28 * sin(t * 0.42), y: Tilt.rest.y + 0.20 * sin(t * 0.31 + 1.2))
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

/// Reflexo especular em faixa desenhado em `Canvas` puro (HyperCore: zero GeometryReader, zero blend offscreen).
struct TiltSheen: View {
  var tilt: DeviceTilt.Tilt
  /// 0…1
  var intensity: Double = 0.5
  /// Largura relativa da faixa (0.1 fina … 0.6 larga).
  var width: Double = 0.28
  /// Ângulo da faixa em graus (diagonal clássica = −28).
  var angle: Double = -28

  var body: some View {
    Canvas { ctx, size in
      Self.draw(in: &ctx, rect: CGRect(origin: .zero, size: size), tilt: tilt, intensity: intensity, width: width, angle: angle)
    }
    .allowsHitTesting(false)
    .accessibilityHidden(true)
  }

  /// Helper reutilizável para desenhar múltiplas faixas especulares em um único `Canvas` (1 só passe GPU).
  static func draw(in ctx: inout GraphicsContext, rect: CGRect, tilt: DeviceTilt.Tilt, intensity: Double, width: Double, angle: Double) {
    let w = rect.width, h = rect.height
    guard w > 1, h > 1, intensity > 0.005 else { return }
    let rad = angle * .pi / 180.0
    let dirX = cos(rad), dirY = sin(rad)
    let span = hypot(w, h) * 0.85
    let center = max(0.06, min(0.94, 0.5 + tilt.x * 0.42 - tilt.y * 0.18))
    let a = max(0.0, min(1.0, intensity * (0.75 + 0.35 * tilt.magnitude)))
    let half = width / 2.0

    let cx = rect.midX, cy = rect.midY
    let p0 = CGPoint(x: cx - dirX * span, y: cy - dirY * span)
    let p1 = CGPoint(x: cx + dirX * span, y: cy + dirY * span)
    let grad = Gradient(stops: [
      .init(color: .white.opacity(0), location: max(0, center - half)),
      .init(color: .white.opacity(a * 0.55), location: max(0, center - half * 0.35)),
      .init(color: .white.opacity(a), location: center),
      .init(color: .white.opacity(a * 0.55), location: min(1, center + half * 0.35)),
      .init(color: .white.opacity(0), location: min(1, center + half)),
    ])
    ctx.fill(Path(rect), with: .linearGradient(grad, startPoint: p0, endPoint: p1))
  }
}
