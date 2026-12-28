import Combine
import Foundation

/// Última sessão de reprodução (5.4.0): a faixa que a pessoa estava ouvindo, a fila e a posição.
/// Persistida em UserDefaults ("lume.lastSession.v1", JSON). Ao abrir o app o player restaura isto PAUSADO
/// (o mini player mostra a música; nada toca sozinho) e o "Continuar ouvindo" da Início usa a mesma faixa.
struct LastSession: Codable, Equatable {
  var track: Track
  /// Fila (no máximo 150, em volta da faixa atual).
  var queue: [Track]
  /// Índice da faixa atual dentro de `queue`.
  var index: Int
  /// Posição em segundos.
  var position: Double
  var context: String
  var shuffle: Bool
  /// Ordem original da fila (só preenchida com o aleatório ligado; no máximo 150).
  var originalQueue: [Track]
  var repeatMode: RepeatMode?
  var savedAt: Date
  var radioAnchor: Track? = nil

  static let maxQueue = 150
}

@MainActor
final class LastSessionStore: ObservableObject {
  static let shared = LastSessionStore()
  static let key = "lume.lastSession.v1"

  /// Só muda quando a FAIXA muda (a posição é gravada sem avisar a interface, para não redesenhar a Início a cada 15 s).
  @Published private(set) var session: LastSession?

  private init() {
    session = Self.load()
  }

  static func load() -> LastSession? {
    guard let data = UserDefaults.standard.data(forKey: key) else { return nil }
    return try? JSONDecoder().decode(LastSession.self, from: data)
  }

  private var saveTask: Task<Void, Never>?

  func save(_ s: LastSession) {
    if session?.track.id != s.track.id { session = s }
    saveTask?.cancel()
    saveTask = Task.detached(priority: .utility) {
      guard let data = try? JSONEncoder().encode(s) else { return }
      if Task.isCancelled { return }
      UserDefaults.standard.set(data, forKey: LastSessionStore.key)
    }
  }

  func clear() {
    saveTask?.cancel()
    UserDefaults.standard.removeObject(forKey: Self.key)
    session = nil
  }

  /// Janela de até `maxQueue` faixas em volta da atual, com o índice ajustado.
  static func window(_ queue: [Track], index: Int) -> (queue: [Track], index: Int) {
    guard queue.count > LastSession.maxQueue else { return (queue, index) }
    let start = max(0, min(index - 20, queue.count - LastSession.maxQueue))
    let end = min(queue.count, start + LastSession.maxQueue)
    return (Array(queue[start..<end]), index - start)
  }
}
