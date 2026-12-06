import Combine
import Foundation
import SwiftUI
import UIKit

/// Lume HyperCore Engine — Governador de desempenho, fluidez e eficiência térmica (6.5).
///
/// Centraliza o orçamento de quadros, sensores e camadas GPU para evitar aquecimento no iPhone:
///  • Sincronização dupla com `scenePhase` + `UIApplication` (nunca trava pausado no LiveContainer);
///  • Escalonamento térmico adaptativo (nominal → fair → serious/critical);
///  • Dormência automática de abas ocultas quando o Tocando Agora está em tela cheia;
///  • Liberação proativa de caches em memória sob aviso de pressão térmica/RAM.
@MainActor
final class PerfGovernor: ObservableObject {
  static let shared = PerfGovernor()

  /// Efeitos reduzidos (menos fps, sem brilhos extras).
  @Published private(set) var reduced = false
  /// App em primeiro plano e ativo. Falso com a tela bloqueada ou no fundo: pause tudo que é contínuo.
  @Published private(set) var isActive = true
  /// Aparelho quente (thermalState ≥ .serious) — além de reduzir, corta camadas pesadas.
  @Published private(set) var isHot = false
  /// Aparelho morno (thermalState == .fair) — baixa suavemente o ritmo sem perder fluidez.
  @Published private(set) var isWarm = false
  /// Tocando Agora em tela cheia: abas de trás entram em dormência de GPU.
  @Published private(set) var playerFullScreen = false

  private var bag = Set<AnyCancellable>()

  /// Intervalo mínimo para animações principais (disco de vinil, ondas): 60 fps frio, 45 fps morno, 30 fps economia/quente.
  var frameInterval: Double {
    if reduced { return 1.0 / 30.0 }
    if isWarm { return 1.0 / 45.0 }
    return 1.0 / 60.0
  }

  /// Intervalo para reflexos de inclinação e medidores VU (30 fps frio, 20 fps morno/reduzido).
  var glossInterval: Double {
    if reduced { return 1.0 / 20.0 }
    if isWarm { return 1.0 / 24.0 }
    return 1.0 / 30.0
  }

  /// Movimento decorativo (paralaxe/inclinação) — respeita Reduzir Movimento.
  /// Nota: a rotação do disco de Vinil e dos carretéis da fita K7 continua ativa ao tocar música!
  var allowsMotion: Bool { isActive && !UIAccessibility.isReduceMotionEnabled }

  private init() {
    let nc = NotificationCenter.default
    let app = UIApplication.shared
    // Considera ativo tudo que não estiver em background (evita congelar durante transição inicial ou LiveContainer).
    isActive = app.applicationState != .background
    nc.publisher(for: UIApplication.didBecomeActiveNotification)
      .sink { [weak self] _ in MainActor.assumeIsolated { self?.setActive(true) } }
      .store(in: &bag)
    nc.publisher(for: UIApplication.willEnterForegroundNotification)
      .sink { [weak self] _ in MainActor.assumeIsolated { self?.setActive(true) } }
      .store(in: &bag)
    nc.publisher(for: UIApplication.didEnterBackgroundNotification)
      .sink { [weak self] _ in MainActor.assumeIsolated { self?.setActive(false) } }
      .store(in: &bag)
    nc.publisher(for: ProcessInfo.thermalStateDidChangeNotification)
      .merge(with: nc.publisher(for: Notification.Name.NSProcessInfoPowerStateDidChange))
      .receive(on: DispatchQueue.main)
      .sink { [weak self] _ in MainActor.assumeIsolated { self?.recompute() } }
      .store(in: &bag)
    nc.publisher(for: UIApplication.didReceiveMemoryWarningNotification)
      .receive(on: DispatchQueue.main)
      .sink { _ in MainActor.assumeIsolated { BlurredArtworkCache.clear() } }
      .store(in: &bag)
    LibraryStore.shared.$economyMode
      .removeDuplicates()
      .sink { [weak self] eco in MainActor.assumeIsolated { self?.recompute(economy: eco) } }
      .store(in: &bag)
    recompute()
  }

  /// Alimentado pelo `@Environment(\.scenePhase)` no `LumeMusicApp` e `RootView`.
  func syncScenePhase(_ phase: ScenePhase) {
    setActive(phase != .background)
  }

  func setPlayerFullScreen(_ open: Bool) {
    if playerFullScreen != open { playerFullScreen = open }
  }

  private func setActive(_ v: Bool) {
    if isActive != v {
      isActive = v
      DeviceTilt.shared.handleActiveChanged(v)
    }
  }

  private func recompute(economy: Bool? = nil) {
    let eco = economy ?? LibraryStore.shared.economyMode
    let thermal = ProcessInfo.processInfo.thermalState
    let warm = thermal == .fair
    let hot = thermal == .serious || thermal == .critical
    let r = eco || hot || ProcessInfo.processInfo.isLowPowerModeEnabled
    if isWarm != warm { isWarm = warm }
    if isHot != hot { isHot = hot }
    if reduced != r { reduced = r }
    if hot { BlurredArtworkCache.clear() }
  }
}
