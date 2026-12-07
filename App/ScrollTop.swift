import SwiftUI
import UIKit

// MARK: - Casinha: "subir a tela" (5.5.0 — rolagem nativa UIKit 120Hz sem travar)
//
// Cada tela rolável principal (as que usam `.lumeTabScroll()`) encontra o `UIScrollView` vertical
// subjacente e se registra aqui:
//  • "estou no topo?"  → leitura direta de `contentOffset.y + adjustedContentInset.top` (e fallback via `onScrollGeometryChange`);
//  • "role para o topo" → `UIScrollView.setContentOffset(..., animated: true)` nativo (cancela inércia antes e nunca trava em LazyVStack).
// O `AppModel.homeTapped()` e o toque na aba ativa usam isto com fluidez nativa.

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

  @MainActor
  struct Item {
    let tab: AppTab
    let birth: Int
    var seq: Int
    var visible: Bool
    var atTopFlag: Bool
    weak var scrollView: UIScrollView?
    var fallbackScroll: () -> Void

    var isAtTop: Bool {
      if let sv = scrollView {
        let y = sv.contentOffset.y + sv.adjustedContentInset.top
        return y <= 4
      }
      return atTopFlag
    }

    func scrollToTop() {
      if let sv = scrollView {
        // Interrompe desaceleração ativa para não brigar com o setContentOffset animado.
        if sv.isDecelerating || sv.isDragging {
          sv.setContentOffset(sv.contentOffset, animated: false)
        }
        let targetY = -sv.adjustedContentInset.top
        if sv.contentOffset.y > targetY + 1 {
          sv.setContentOffset(CGPoint(x: sv.contentOffset.x, y: targetY), animated: true)
          return
        }
      }
      fallbackScroll()
    }
  }

  private var items: [UUID: Item] = [:]
  private var counter = 0

  /// A tela apareceu: vira a "mais recente" da aba (a visível, quando há várias empilhadas).
  func appear(id: UUID, tab: AppTab, scrollView: UIScrollView?, fallback: @escaping () -> Void) {
    counter += 1
    if var it = items[id] {
      it.seq = counter
      it.visible = true
      if let scrollView { it.scrollView = scrollView }
      it.fallbackScroll = fallback
      items[id] = it
    } else {
      items[id] = Item(tab: tab, birth: counter, seq: counter, visible: true, atTopFlag: true, scrollView: scrollView, fallbackScroll: fallback)
    }
  }

  func attach(id: UUID, scrollView: UIScrollView) {
    items[id]?.scrollView = scrollView
  }

  func disappear(id: UUID) {
    items[id]?.visible = false
  }

  func setAtTop(id: UUID, _ atTop: Bool) {
    items[id]?.atTopFlag = atTop
  }

  func remove(id: UUID) {
    items.removeValue(forKey: id)
  }

  /// A tela visível da aba: a que apareceu por último entre as ainda visíveis.
  func visibleItem(tab: AppTab) -> Item? {
    items.values.filter { $0.tab == tab && $0.visible }.max { $0.seq < $1.seq }
      ?? items.values.filter { $0.tab == tab && $0.scrollView?.window != nil }.max { $0.seq < $1.seq }
  }

  /// A raiz da aba: a primeira que se registrou e ainda existe.
  func rootItem(tab: AppTab) -> Item? {
    items.values.filter { $0.tab == tab }.min { $0.birth < $1.birth }
  }
}

/// Dono do registro de uma tela: ao ser destruída (tela desempilhada) tira o registro.
private final class ScrollTopToken {
  let id = UUID()
  weak var scrollView: UIScrollView?
  deinit {
    let id = self.id
    Task { @MainActor in ScrollTopRegistry.shared.remove(id: id) }
  }
}

/// Localiza silenciosamente o `UIScrollView` vertical principal associado à tela (ignorando carrosséis horizontais).
private struct VerticalScrollViewFinder: UIViewRepresentable {
  let onFind: (UIScrollView) -> Void

  func makeUIView(context: Context) -> ProbeView {
    let v = ProbeView()
    v.isUserInteractionEnabled = false
    v.backgroundColor = .clear
    v.onFind = onFind
    return v
  }

  func updateUIView(_ uiView: ProbeView, context: Context) {
    uiView.onFind = onFind
    // 120 Hz: não refaz BFS na árvore de UIViews a cada re-render se o UIScrollView já foi encontrado.
    if !uiView.hasResolvedScrollView {
      uiView.scheduleResolve()
    }
  }

  final class ProbeView: UIView {
    var onFind: ((UIScrollView) -> Void)?
    private weak var resolved: UIScrollView?
    var hasResolvedScrollView: Bool { resolved?.window != nil }

    override func didMoveToWindow() {
      super.didMoveToWindow()
      if window != nil && !hasResolvedScrollView { scheduleResolve() }
    }

    override func layoutSubviews() {
      super.layoutSubviews()
      if !hasResolvedScrollView { scheduleResolve() }
    }

    func scheduleResolve() {
      guard !hasResolvedScrollView else { return }
      DispatchQueue.main.async { [weak self] in
        guard let self, self.window != nil, !self.hasResolvedScrollView else { return }
        if let sv = self.findPrimaryVerticalScrollView() {
          if self.resolved !== sv {
            self.resolved = sv
            self.onFind?(sv)
          }
        }
      }
    }

    private func isVerticalScrollView(_ sv: UIScrollView) -> Bool {
      if sv.alwaysBounceVertical { return true }
      if sv.contentSize.height > sv.bounds.height + 1 { return true }
      if sv.alwaysBounceHorizontal && !sv.alwaysBounceVertical { return false }
      if sv.contentSize.width > sv.bounds.width + 1 && sv.contentSize.height <= sv.bounds.height + 1 { return false }
      return sv.bounds.height > 200
    }

    private func findPrimaryVerticalScrollView() -> UIScrollView? {
      // 1) Ancestral direto (quando o ProbeView está dentro do conteúdo do ScrollView/List).
      var cur: UIView? = superview
      while let v = cur {
        if let sv = v as? UIScrollView, isVerticalScrollView(sv) { return sv }
        cur = v.superview
      }
      // 2) Irmão/subview do container imediato (quando o modificador envolve o ScrollView/List).
      var root: UIView? = superview
      for _ in 0..<3 {
        guard let r = root else { break }
        if let sv = firstVerticalScrollView(in: r) { return sv }
        root = r.superview
      }
      return nil
    }

    private func firstVerticalScrollView(in view: UIView) -> UIScrollView? {
      var queue: [UIView] = view.subviews
      var idx = 0
      while idx < queue.count {
        let v = queue[idx]; idx += 1
        if let sv = v as? UIScrollView, isVerticalScrollView(sv) { return sv }
        queue.append(contentsOf: v.subviews)
      }
      return nil
    }
  }
}

/// Registra a tela e informa se está no topo. Aplicado por `.lumeTabScroll()`, dentro de um `ScrollViewReader`.
struct LumeScrollTopTracker: ViewModifier {
  let proxy: ScrollViewProxy
  @Environment(\.lumeTab) private var tab
  @State private var token = ScrollTopToken()

  func body(content: Content) -> some View {
    // 120 Hz ProMotion: lê `contentOffset.y` direto do UIScrollView sob demanda ao tocar na aba,
    // sem `.onScrollGeometryChange` disparando 120x/s no grafo SwiftUI a cada quadro rolado.
    content
      .background(
        VerticalScrollViewFinder { sv in
          token.scrollView = sv
          ScrollTopRegistry.shared.attach(id: token.id, scrollView: sv)
        }
        .frame(width: 0, height: 0)
        .allowsHitTesting(false)
      )
      .onAppear {
        guard let tab else { return }
        ScrollTopRegistry.shared.appear(id: token.id, tab: tab, scrollView: token.scrollView) {
          withAnimation(.easeOut(duration: 0.35)) {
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
  /// Âncora invisível no topo do conteúdo (não muda o layout): alvo reserva do "rolar para o topo".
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
      content
        .lumeScrollAnchor()
        // iOS 26 Liquid Glass / 120 Hz ProMotion (diretriz oficial da Apple):
        // O vidro refrativo em tempo real fica na camada flutuante (dock, cabeçalho de detalhe, popups).
        // Conteúdo rolando dentro do ScrollView usa superfície translúcida leve (`lumeFlatGlass = true`),
        // evitando dezenas de passes de refração Metal a cada 8,3 ms no iPhone 17 Pro.
        .environment(\.lumeFlatGlass, true)
    }
  }
}
