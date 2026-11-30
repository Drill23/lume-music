import SwiftUI

// MARK: - Casinha: "subir a tela" (5.4.0)
//
// Cada tela rolável principal (as que usam `.lumeTabScroll()`) se registra aqui com:
//  • "estou no topo?"  → lido por `onScrollGeometryChange` (ignora rolagens horizontais internas);
//  • "role para o topo" → `ScrollViewReader` + uma âncora invisível no topo do conteúdo (`LumeScroll` / `.lumeScrollAnchor()`).
// O `AppModel.homeTapped()` usa isto: 1 toque rola a tela VISÍVEL (a de cima da pilha da aba atual) até o topo; se já está
// no topo, vai para a raiz da aba Início. 2 toques rápidos sempre vão para a raiz da Início.
// Telas sem rolagem (ou sem registro) contam como "no topo".

private struct LumeTabKey: EnvironmentKey { static let defaultValue: AppTab? = nil }

extension EnvironmentValues {
  /// Aba em que esta tela está (definido no `tabStack`). nil = fora das abas (sheets etc.): não registra.
  var lumeTab: AppTab? {
    get { self[LumeTabKey.self] }
    set { self[LumeTabKey.self] = newValue }
  }
}

enum LumeScrollTop {
  static let anchorId = "lume.scrollTop.anchor"
}

@MainActor
final class ScrollTopRegistry {
  static let shared = ScrollTopRegistry()

  struct Item {
    let tab: AppTab
    let birth: Int
    var seq: Int
    var visible: Bool
    var atTop: Bool
    var scroll: () -> Void
  }

  private var items: [UUID: Item] = [:]
  private var counter = 0

  /// A tela apareceu: vira a "mais recente" da aba (a visível, quando há várias empilhadas).
  func appear(id: UUID, tab: AppTab, scroll: @escaping () -> Void) {
    counter += 1
    if var it = items[id] {
      it.seq = counter
      it.visible = true
      it.scroll = scroll
      items[id] = it
    } else {
      items[id] = Item(tab: tab, birth: counter, seq: counter, visible: true, atTop: true, scroll: scroll)
    }
  }

  func disappear(id: UUID) {
    items[id]?.visible = false
  }

  func setAtTop(id: UUID, _ atTop: Bool) {
    items[id]?.atTop = atTop
  }

  func remove(id: UUID) {
    items.removeValue(forKey: id)
  }

  /// A tela visível da aba: a que apareceu por último entre as ainda visíveis.
  func visibleItem(tab: AppTab) -> Item? {
    items.values.filter { $0.tab == tab && $0.visible }.max { $0.seq < $1.seq }
  }

  /// A raiz da aba: a primeira que se registrou e ainda existe.
  func rootItem(tab: AppTab) -> Item? {
    items.values.filter { $0.tab == tab }.min { $0.birth < $1.birth }
  }
}

/// Dono do registro de uma tela: ao ser destruída (tela desempilhada) tira o registro.
private final class ScrollTopToken {
  let id = UUID()
  deinit {
    let id = self.id
    Task { @MainActor in ScrollTopRegistry.shared.remove(id: id) }
  }
}

/// Registra a tela e informa se está no topo. Aplicado por `.lumeTabScroll()`, dentro de um `ScrollViewReader`.
struct LumeScrollTopTracker: ViewModifier {
  let proxy: ScrollViewProxy
  @Environment(\.lumeTab) private var tab
  @State private var token = ScrollTopToken()

  func body(content: Content) -> some View {
    content
      .onScrollGeometryChange(for: Int.self) { g in
        // 1 = no topo · 0 = rolou · -1 = ignorar (rolagem horizontal interna, ex.: carrosséis).
        let scrollsVertically = g.contentSize.height > g.containerSize.height + 1
        let horizontalOnly = !scrollsVertically && g.contentSize.width > g.containerSize.width + 1
        if horizontalOnly { return -1 }
        let y = g.contentOffset.y + g.contentInsets.top
        return y <= 2 ? 1 : 0
      } action: { _, now in
        guard now >= 0, let _ = tab else { return }
        ScrollTopRegistry.shared.setAtTop(id: token.id, now == 1)
      }
      .onAppear {
        guard let tab else { return }
        ScrollTopRegistry.shared.appear(id: token.id, tab: tab) {
          withAnimation(.easeInOut(duration: 0.45)) {
            proxy.scrollTo(LumeScrollTop.anchorId, anchor: .top)
          }
        }
      }
      .onDisappear {
        ScrollTopRegistry.shared.disappear(id: token.id)
      }
  }
}

extension View {
  /// Âncora invisível no topo do conteúdo (não muda o layout): alvo do "rolar para o topo".
  /// Use na raiz do conteúdo de um ScrollView/List — ou deixe o `LumeScroll` fazer isso.
  func lumeScrollAnchor(_ id: String = LumeScrollTop.anchorId) -> some View {
    overlay(alignment: .top) {
      Color.clear
        .frame(width: 1, height: 1)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .id(id)
    }
  }
}

/// ScrollView vertical padrão do Lume (sem indicador) com a âncora de "rolar para o topo" no começo do conteúdo.
struct LumeScroll<Content: View>: View {
  private let content: Content

  init(@ViewBuilder content: () -> Content) {
    self.content = content()
  }

  var body: some View {
    ScrollView(showsIndicators: false) {
      content.lumeScrollAnchor()
    }
  }
}
