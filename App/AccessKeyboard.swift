import SwiftUI
import UIKit

/// Entrada real sobre toda a fileira de caixas. Mantém o pedido de foco até a
/// apresentação entrar na janela, inclusive em uma troca de tela do LiveContainer.
struct AccessKeyboard: UIViewRepresentable {
  @Binding var text: String
  @Binding var focused: Bool
  var pin: Bool
  var disabled: Bool
  var request: Int
  var onSubmit: () -> Void = {}

  final class Field: UITextField {
    var wantsKeyboard = false
    private weak var observingWindow: UIWindow?
    private var retry: DispatchWorkItem?

    override func didMoveToWindow() {
      super.didMoveToWindow()
      if let old = observingWindow {
        NotificationCenter.default.removeObserver(self, name: UIWindow.didBecomeKeyNotification, object: old)
      }
      observingWindow = window
      guard let window else { retry?.cancel(); return }
      NotificationCenter.default.addObserver(self, selector: #selector(activateIfNeeded),
        name: UIWindow.didBecomeKeyNotification, object: window)
      activateIfNeeded()
    }

    @objc func activateIfNeeded() {
      guard wantsKeyboard, isEnabled, window != nil else { return }
      retry?.cancel()
      // O primeiro evento pode chegar antes do fim da apresentação da folha.
      attempt(remaining: 5)
    }

    private func attempt(remaining: Int) {
      let job = DispatchWorkItem { [weak self] in
        guard let self, self.wantsKeyboard, self.window != nil, self.isEnabled else { return }
        if self.isFirstResponder || self.becomeFirstResponder() {
          self.wantsKeyboard = false
        } else if remaining > 0 {
          self.attempt(remaining: remaining - 1)
        }
      }
      retry = job
      DispatchQueue.main.asyncAfter(deadline: .now() + (remaining == 5 ? 0 : 0.1), execute: job)
    }

    @objc func openInput() {
      guard isEnabled else { return }
      wantsKeyboard = true
      if isFirstResponder { reloadInputViews(); wantsKeyboard = false }
      else if !becomeFirstResponder() { activateIfNeeded() }
    }

    @objc func closeInput() {
      wantsKeyboard = false
      retry?.cancel()
      if isFirstResponder { resignFirstResponder() }
    }
  }

  func makeCoordinator() -> Coordinator { Coordinator(self) }

  func makeUIView(context: Context) -> Field {
    let field = Field()
    field.keyboardType = pin ? .numberPad : .asciiCapable
    field.isSecureTextEntry = pin
    field.textContentType = .oneTimeCode
    field.autocapitalizationType = pin ? .none : .allCharacters
    field.autocorrectionType = .no
    field.spellCheckingType = .no
    field.smartQuotesType = .no
    field.smartDashesType = .no
    field.returnKeyType = .go
    field.textColor = .clear
    field.tintColor = .clear
    field.backgroundColor = .clear
    field.borderStyle = .none
    field.accessibilityLabel = pin ? L("PIN de 6 dígitos") : L("Código de acesso")
    field.accessibilityIdentifier = pin ? "access.pin" : "access.code"
    field.delegate = context.coordinator
    field.addTarget(field, action: #selector(Field.openInput), for: .touchDown)
    field.setContentHuggingPriority(.defaultLow, for: .horizontal)
    field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
    let bar = UIToolbar()
    bar.sizeToFit()
    bar.items = [UIBarButtonItem(systemItem: .flexibleSpace),
                 UIBarButtonItem(title: L("OK"), style: .done, target: field, action: #selector(Field.closeInput))]
    field.inputAccessoryView = bar
    return field
  }

  func updateUIView(_ field: Field, context: Context) {
    let coordinator = context.coordinator
    coordinator.parent = self
    if text != field.text { field.text = text }
    if disabled { field.closeInput() }
    field.isEnabled = !disabled
    if !disabled && request != coordinator.lastRequest {
      coordinator.lastRequest = request
      field.wantsKeyboard = true
      field.activateIfNeeded()
    }
  }

  static func dismantleUIView(_ field: Field, coordinator: Coordinator) {
    coordinator.stopWatching()
    field.delegate = nil
    field.closeInput()
  }

  @MainActor final class Coordinator: NSObject, UITextFieldDelegate, UIGestureRecognizerDelegate {
    var parent: AccessKeyboard
    var lastRequest = 0
    private weak var editing: Field?
    private var outside: UITapGestureRecognizer?
    init(_ parent: AccessKeyboard) { self.parent = parent }

    func textField(_ tf: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
      // As caixas preenchem da esquerda para a direita. Ao reabrir um campo seguro,
      // preserve os números já digitados mesmo que o iOS tente limpar o conteúdo.
      let old = tf.text ?? ""
      let allSelected = range.location == 0 && range.length == old.utf16.count
      let raw: String
      if string.isEmpty {
        raw = allSelected ? "" : String(old.dropLast())
      } else if allSelected || string.count >= 6 {
        raw = string
      } else {
        raw = old + string
      }
      let value = parent.pin ? String(raw.filter(\.isNumber).prefix(6)) : AccessService.normalize(raw)
      tf.text = value
      if parent.text != value { parent.text = value }
      return false
    }

    func textFieldShouldReturn(_ tf: UITextField) -> Bool {
      if !parent.pin && parent.text.count == 6 { parent.onSubmit() }
      else { tf.resignFirstResponder() }
      return false
    }

    func textFieldDidBeginEditing(_ tf: UITextField) {
      guard let field = tf as? Field else { return }
      field.wantsKeyboard = false
      stopWatching()
      editing = field
      let tap = UITapGestureRecognizer(target: self, action: #selector(tappedOutside))
      tap.cancelsTouchesInView = false
      tap.delaysTouchesEnded = false
      tap.delegate = self
      field.window?.addGestureRecognizer(tap)
      outside = tap
      DispatchQueue.main.async { [weak self, weak field] in
        guard field?.isFirstResponder == true else { return }
        self?.parent.focused = true
      }
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
      guard let field = editing, touch.window === field.window else { return false }
      if field.bounds.contains(touch.location(in: field)) { return false }
      var view = touch.view
      while let node = view {
        if node is UITextField || node is UITextView || node is UIToolbar { return false }
        view = node.superview
      }
      return true
    }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
    @objc private func tappedOutside() { editing?.closeInput() }

    func stopWatching() {
      if let outside { outside.view?.removeGestureRecognizer(outside) }
      outside = nil
      editing = nil
    }

    func textFieldDidEndEditing(_ tf: UITextField) {
      stopWatching()
      DispatchQueue.main.async { [weak self, weak tf] in
        guard tf?.isFirstResponder != true else { return }
        self?.parent.focused = false
      }
    }
  }
}
