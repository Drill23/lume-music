import SwiftUI
import UIKit

// MARK: - Campo de PIN (6 caixas de vidro com UITextField nativo)

/// UITextField nativo por cima das 6 caixas: abre o teclado numérico de forma confiável no iOS 18/26,
/// sem conflito com AutoFill de senha e ocupando toda a área tocável das 6 caixas.
private struct PinInputField: UIViewRepresentable {
  @Binding var text: String
  @Binding var isFocused: Bool
  var disabled: Bool
  var focusTrigger: Int

  func makeCoordinator() -> Coordinator { Coordinator(self) }

  func makeUIView(context: Context) -> UITextField {
    let tf = UITextField()
    tf.keyboardType = .numberPad
    tf.autocorrectionType = .no
    tf.spellCheckingType = .no
    tf.smartQuotesType = .no
    tf.smartDashesType = .no
    tf.smartInsertDeleteType = .no
    tf.textColor = .clear
    tf.tintColor = .clear
    tf.backgroundColor = .clear
    tf.borderStyle = .none
    tf.delegate = context.coordinator
    tf.addTarget(context.coordinator, action: #selector(Coordinator.changed(_:)), for: .editingChanged)
    tf.setContentHuggingPriority(.defaultLow, for: .horizontal)
    tf.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
    return tf
  }

  func updateUIView(_ tf: UITextField, context: Context) {
    context.coordinator.parent = self
    tf.isEnabled = !disabled
    if tf.text != text { tf.text = text }
    if !disabled && context.coordinator.lastTrigger != focusTrigger {
      let coordinator = context.coordinator
      coordinator.lastTrigger = focusTrigger
      coordinator.pendingFocus?.cancel()
      let request = DispatchWorkItem { [weak tf] in
        if let tf, tf.window != nil && !tf.isFirstResponder && tf.isEnabled {
          tf.becomeFirstResponder()
        }
      }
      coordinator.pendingFocus = request
      DispatchQueue.main.asyncAfter(deadline: .now() + 0.15, execute: request)
    }
  }

  static func dismantleUIView(_ tf: UITextField, coordinator: Coordinator) {
    coordinator.pendingFocus?.cancel()
    tf.delegate = nil
    tf.resignFirstResponder()
  }

  final class Coordinator: NSObject, UITextFieldDelegate {
    var parent: PinInputField
    var lastTrigger = -1
    var pendingFocus: DispatchWorkItem?
    init(_ parent: PinInputField) { self.parent = parent }

    @objc func changed(_ tf: UITextField) {
      let digits = String((tf.text ?? "").filter(\.isNumber).prefix(6))
      if tf.text != digits { tf.text = digits }
      if parent.text != digits { parent.text = digits }
    }

    func textField(_ tf: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
      if string.isEmpty { return true }
      let digitsOnly = string.filter(\.isNumber)
      if digitsOnly.isEmpty { return false }
      let cur = tf.text ?? ""
      guard let r = Range(range, in: cur) else { return false }
      return cur.replacingCharacters(in: r, with: digitsOnly).count <= 6
    }

    func textFieldDidBeginEditing(_ tf: UITextField) {
      DispatchQueue.main.async { self.parent.isFocused = true }
    }

    func textFieldDidEndEditing(_ tf: UITextField) {
      DispatchQueue.main.async { self.parent.isFocused = false }
    }
  }
}

struct PinBoxes: View {
  @Binding var pin: String
  var shake: CGFloat = 0
  var failed = false
  var disabled = false
  @State private var focused = false
  @State private var focusTrigger = 1

  var body: some View {
    HStack(spacing: 10) {
      ForEach(0..<6, id: \.self) { i in
        let filled = i < pin.count
        let current = focused && i == min(pin.count, 5)
        ZStack {
          RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.clear)
            .frame(width: 44, height: 56)
            .glass(14, tint: failed ? Theme.danger.opacity(0.4) : (filled ? Theme.lavender.opacity(0.35) : nil))
          Circle().fill(Theme.text).frame(width: 12, height: 12)
            .scaleEffect(filled ? 1 : 0.2).opacity(filled ? 1 : 0)
            .animation(.spring(response: 0.28, dampingFraction: 0.6), value: filled)
        }
        .overlay(
          RoundedRectangle(cornerRadius: 14, style: .continuous)
            .stroke(current ? AnyShapeStyle(Theme.prismDiagonal) : AnyShapeStyle(Color.clear), lineWidth: 2)
            .frame(width: 44, height: 56)
        )
        .scaleEffect(current ? 1.05 : 1)
        .animation(.spring(response: 0.3, dampingFraction: 0.75), value: current)
      }
    }
    .allowsHitTesting(false)
    .environment(\.layoutDirection, .leftToRight)
    .modifier(ShakeEffect(shakes: shake))
    .overlay {
      PinInputField(text: $pin, isFocused: $focused, disabled: disabled, focusTrigger: focusTrigger)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityLabel(L("PIN de 6 dígitos"))
    }
    .contentShape(Rectangle())
    .onTapGesture { if !disabled { focusTrigger += 1 } }
    .onChange(of: disabled) { _, now in
      if !now { focusTrigger += 1 }
    }
  }
}

// MARK: - Pergunta de recuperação (lista + resposta)

/// Lista de perguntas + campo de resposta (usado ao criar/trocar o PIN e ao cadastrar a pergunta depois).
struct RecoveryQuestionForm: View {
  @Binding var question: String
  @Binding var answer: String

  var body: some View {
    VStack(spacing: 10) {
      ForEach(PurchaseService.recoveryQuestions, id: \.self) { q in
        Button {
          Haptics.selection()
          question = q
        } label: {
          HStack(spacing: 10) {
            Text(L(q)).font(Theme.font(14.5, .medium)).foregroundStyle(Theme.text)
              .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            Image(systemName: question == q ? "checkmark.circle.fill" : "circle")
              .font(.system(size: 19)).foregroundStyle(question == q ? Theme.accent : Theme.tertiary)
          }
          .padding(.horizontal, 14).padding(.vertical, 10)
          .frame(maxWidth: .infinity, minHeight: 48)
          .glass(16, tint: question == q ? Theme.lavender.opacity(0.3) : nil)
        }
        .buttonStyle(PressableStyle())
        .accessibilityAddTraits(question == q ? .isSelected : [])
      }
      TextField(L("Sua resposta"), text: $answer)
        .keyboardType(.default)
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .submitLabel(.done)
        .onSubmit { LumeKeyboard.dismiss() }
        .font(Theme.font(17, .medium)).foregroundStyle(Theme.text)
        .multilineTextAlignment(.center)
        .padding(.horizontal, 14)
        .frame(height: 52)
        .background {
          RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color.clear)
            .glass(16, tint: answer.isEmpty ? nil : Theme.lavender.opacity(0.3))
            .allowsHitTesting(false)
        }
        .onChange(of: answer) { _, new in if new.count > 80 { answer = String(new.prefix(80)) } }
      Text(L("Não importa se usar maiúsculas, minúsculas ou acentos."))
        .font(Theme.font(12.5)).foregroundStyle(Theme.tertiary).multilineTextAlignment(.center)
    }
  }
}

// MARK: - Criar / trocar PIN de recuperação

/// Como a tela de PIN é usada.
enum PinSetupMode {
  /// PIN novo (obrigatório após a compra, "Criar PIN de recuperação"): explica o PIN e pede a pergunta.
  case create
  /// "Trocar PIN": a pergunta atual vem selecionada e pode ser mantida (resposta vazia = mantém).
  case change
  /// "Esqueci meu PIN" já com a pergunta respondida neste aparelho: só o PIN novo; a pergunta continua.
  case reset
  /// Quem já tem PIN mas não tem pergunta: confirma o PIN atual e cadastra só a pergunta.
  case addQuestion
  /// "Esqueci meu PIN" respondendo a pergunta guardada no painel (pedido/código): grava o PIN novo no painel.
  case recoverRemote(question: String, answer: String, order: String?, code: String?)
}

struct PinSetupView: View {
  let mandatory: Bool
  var mode: PinSetupMode? = nil
  /// Resposta errada/bloqueio vindos do painel (recuperação remota): volta para a tela da pergunta.
  var onRejected: ((String) -> Void)? = nil
  let onDone: () -> Void

  private enum Stage { case current, enter, confirm, question, saving, done }

  @ObservedObject private var purchase = PurchaseService.shared
  @State private var stage: Stage = .enter
  @State private var started = false
  @State private var pin = ""
  @State private var first = ""
  @State private var currentPin = ""
  @State private var question = PurchaseService.recoveryQuestions[0]
  @State private var answer = ""
  @State private var errorText: String?
  @State private var shakes: CGFloat = 0
  @State private var appear = false

  /// Fixado ao abrir: `pinSet` vira true no meio do fluxo e não pode trocar o modo.
  @State private var fixedMode: PinSetupMode?
  private var resolved: PinSetupMode { mode ?? fixedMode ?? (purchase.pinSet ? .change : .create) }
  private var isReset: Bool { if case .reset = resolved { return true }; if case .recoverRemote = resolved { return true }; return false }
  private var isAddQuestion: Bool { if case .addQuestion = resolved { return true }; return false }
  private var needsQuestionStep: Bool {
    switch resolved { case .create, .change: return true; default: return false }
  }
  private var keepsOldQuestion: Bool {
    if case .change = resolved { return purchase.recoveryQuestion != nil && question == purchase.recoveryQuestion && answer.trimmingCharacters(in: .whitespaces).isEmpty }
    return false
  }
  private var questionReady: Bool { keepsOldQuestion || !answer.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
  private var showsQuestion: Bool { stage == .question || (stage == .saving && savingFrom == .question) }

  var body: some View {
    ZStack {
      Theme.canvas.ignoresSafeArea()
      OnboardingBackdrop(phase: 1, running: true).ignoresSafeArea().allowsHitTesting(false)
      VStack(spacing: 12) {
        HStack {
          Spacer()
          if stage != .done {
            Button { onDone() } label: {
              Text(mandatory ? L("Criar depois") : L("Cancelar"))
                .font(Theme.font(mandatory ? 14 : 15, mandatory ? .medium : .semibold))
                .foregroundStyle(mandatory ? Theme.secondary : Theme.text)
                .padding(.horizontal, 16).frame(minHeight: 44).glassCapsule(interactive: true)
            }
            .buttonStyle(PressableStyle())
          }
        }
        .frame(height: 44)
        // O formulário rola e o botão de salvar fica acima do teclado.
        ScrollView {
          VStack(spacing: 22) {
            if stage == .done { doneView } else if showsQuestion { questionView } else { formView }
            if !showsQuestion {
              Text(L("Seu PIN fica guardado só no painel, de forma protegida."))
                .font(Theme.font(12.5)).foregroundStyle(Theme.tertiary)
                .multilineTextAlignment(.center)
            }
          }
          .frame(maxWidth: .infinity)
          .padding(.vertical, 8)
        }
        .scrollBounceBehavior(.basedOnSize)
        .scrollDismissesKeyboard(.never)
        if showsQuestion { questionSaveButton }
      }
      .padding(.horizontal, 24)
      .padding(.vertical, 12)
    }
    .toolbar {
      ToolbarItemGroup(placement: .keyboard) {
        Spacer()
        Button(L("OK")) { LumeKeyboard.dismiss() }
      }
    }
    .onAppear {
      guard !started else { return }
      started = true
      if mode == nil { fixedMode = purchase.pinSet ? .change : .create }
      if case .addQuestion = resolved { stage = .current }
      if let q = purchase.recoveryQuestion, PurchaseService.recoveryQuestions.contains(q) { question = q }
    }
  }

  @State private var savingFrom: Stage = .confirm

  private var titleText: String {
    switch stage {
    case .current: return L("Digite seu PIN")
    case .enter: return isReset ? L("Crie um novo PIN") : L("Crie um PIN para proteger seu código")
    default: return L("Digite o PIN de novo para confirmar")
    }
  }

  private var bodyText: String {
    switch stage {
    case .current: return L("Para cadastrar a pergunta, confirme o PIN que você já usa.")
    case .enter:
      return isReset
        ? L("Escolha 6 números para o seu novo PIN. Só você deve saber.")
        : L("Seu código vitalício é a chave da sua compra. Para ninguém ver esse código sem você deixar, o app pede este PIN de 6 números sempre que você tocar em “Ver meu código”. Ele também serve para levar sua conta para outro celular.")
    default: return L("Digite o mesmo PIN mais uma vez.")
    }
  }

  private var formView: some View {
    VStack(spacing: 18) {
      ZStack {
        Circle().fill(Color.clear).frame(width: 64, height: 64).glassCircle(tint: Theme.lavender.opacity(0.35))
        Image(systemName: "lock.shield.fill").font(.system(size: 26, weight: .bold)).foregroundStyle(Theme.prismDiagonal)
      }
      VStack(spacing: 8) {
        Text(titleText)
          .font(.system(size: 26, weight: .bold, design: .rounded)).foregroundStyle(Theme.text).multilineTextAlignment(.center)
        Text(bodyText)
          .font(Theme.font(14.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
          .fixedSize(horizontal: false, vertical: true)
      }
      PinBoxes(pin: $pin, shake: shakes, failed: errorText != nil, disabled: stage == .saving)
        .onChange(of: pin) { _, new in if new.count == 6 { Task { await advance() } } else if errorText != nil { errorText = nil } }
      Group {
        if let errorText {
          Label(L(errorText), systemImage: "exclamationmark.circle.fill")
            .font(Theme.font(14, .medium)).foregroundStyle(Theme.danger).multilineTextAlignment(.center)
        } else if stage == .saving {
          HStack(spacing: 8) { PrismSpinner(size: 18); Text(L("Guardando seu PIN…")).font(Theme.font(14, .medium)).foregroundStyle(Theme.secondary) }
        } else {
          Text(" ").font(Theme.font(14))
        }
      }
      .frame(minHeight: 32)
      if stage == .confirm {
        GlassButton(title: L("Voltar"), systemImage: "chevron.backward", height: 46) { pin = ""; first = ""; stage = .enter; errorText = nil }
      }
    }
  }

  private var questionView: some View {
    VStack(spacing: 16) {
      ZStack {
        Circle().fill(Color.clear).frame(width: 64, height: 64).glassCircle(tint: Theme.lavender.opacity(0.35))
        Image(systemName: "questionmark.circle.fill").font(.system(size: 28, weight: .bold)).foregroundStyle(Theme.prismDiagonal)
      }
      Text(L("Pergunta de recuperação"))
        .font(.system(size: 26, weight: .bold, design: .rounded)).foregroundStyle(Theme.text).multilineTextAlignment(.center)
      Text(L("Se um dia você esquecer o PIN, é só responder esta pergunta para criar um novo."))
        .font(Theme.font(14.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
      RecoveryQuestionForm(question: $question, answer: $answer)
      if let errorText {
        Label(L(errorText), systemImage: "exclamationmark.circle.fill")
          .font(Theme.font(14, .medium)).foregroundStyle(Theme.danger).multilineTextAlignment(.center)
      }
      if stage != .saving && !isAddQuestion {
        GlassButton(title: L("Voltar"), systemImage: "chevron.backward", height: 46) { pin = ""; first = ""; stage = .enter; errorText = nil }
      }
    }
  }

  private var questionSaveButton: some View {
    Button {
      LumeKeyboard.dismiss()
      Task { await save() }
    } label: {
      HStack(spacing: 8) {
        if stage == .saving { PrismSpinner(size: 18) }
        Text(isAddQuestion ? L("Salvar pergunta") : L("Salvar PIN")).font(Theme.font(16, .semibold))
      }
      .foregroundStyle(Theme.onPrism).frame(maxWidth: .infinity, minHeight: 52)
      .background(Capsule().fill(Theme.prismDiagonal))
      .overlay(Capsule().stroke(Color.white.opacity(0.5), lineWidth: 0.8))
    }
    .buttonStyle(PressableStyle())
    .disabled(!questionReady || stage == .saving)
    .opacity(questionReady ? 1 : 0.45)
  }

  private var doneView: some View {
    VStack(spacing: 20) {
      ZStack {
        SparkleBurst()
        Circle().fill(Color.clear).frame(width: 96, height: 96).glassCircle(tint: Theme.mint.opacity(0.4))
        Image(systemName: "checkmark").font(.system(size: 40, weight: .bold)).foregroundStyle(Theme.text)
          .scaleEffect(appear ? 1 : 0.3)
      }
      .frame(height: 120)
      Text(isAddQuestion ? L("Pergunta de recuperação salva") : L("PIN criado!"))
        .font(.system(size: 26, weight: .bold, design: .rounded)).foregroundStyle(Theme.text).multilineTextAlignment(.center)
      Text(isAddQuestion
           ? L("Se um dia você esquecer o PIN, é só responder esta pergunta para criar um novo.")
           : L("Guarde-o em um lugar seguro. Você vai precisar dele para trazer sua conta a outro celular se perder este."))
        .font(Theme.font(14.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
      PrismButton(title: L("Concluir"), systemImage: "arrow.forward", height: 52) { onDone() }
    }
    .onAppear { withAnimation(.spring(response: 0.6, dampingFraction: 0.7)) { appear = true } }
  }

  private func fail(_ message: String) {
    withAnimation(.easeOut(duration: 0.5)) { shakes += 1 }
    withAnimation { errorText = message }
    UINotificationFeedbackGenerator().notificationOccurred(.error)
  }

  private func advance() async {
    guard pin.count == 6 else { return }
    switch stage {
    case .current:
      guard purchase.verifyPin(pin) else { fail(L("PIN incorreto.")); pin = ""; return }
      LumeKeyboard.dismiss()
      currentPin = pin; first = pin; pin = ""; stage = .question
      Haptics.light()
    case .enter:
      first = pin; pin = ""; stage = .confirm
      Haptics.light()
    case .confirm:
      if pin != first {
        fail(L("Os PINs não são iguais. Tente de novo."))
        pin = ""; first = ""; stage = .enter
        return
      }
      if needsQuestionStep {
        LumeKeyboard.dismiss()
        pin = ""; stage = .question
        Haptics.light()
      } else {
        await save()
      }
    default: break
    }
  }

  private func save() async {
    guard stage != .saving else { return }
    let from = stage
    savingFrom = from
    stage = .saving
    errorText = nil
    let pinToSave = first
    do {
      switch resolved {
      case .create, .change, .addQuestion:
        let a = answer.trimmingCharacters(in: .whitespacesAndNewlines)
        if keepsOldQuestion { try await purchase.setPin(pinToSave) }
        else { try await purchase.setPin(pinToSave, question: question, answer: a) }
      case .reset:
        try await purchase.setPin(pinToSave)
      case .recoverRemote(let q, let a, let order, let code):
        try await purchase.recoverPin(order: order, code: code, answer: a, newPin: pinToSave)
        purchase.adoptRecoveredPin(pinToSave, question: q, answer: a)
      }
      Haptics.success()
      withAnimation(.spring(response: 0.5, dampingFraction: 0.85)) { stage = .done }
    } catch {
      let msg = (error as? AccessError)?.message ?? error.localizedDescription
      pin = ""
      if let rejected = onRejected, let code = (error as? AccessError)?.code, ["wrong_answer", "locked", "no_recovery"].contains(code) {
        rejected(msg); return
      }
      if from == .question { stage = .question; withAnimation { errorText = msg } }
      else { stage = .confirm; fail(msg) }
    }
  }
}

// MARK: - Código de transferência (aparelho antigo)

struct TransferCodeView: View {
  var autoStart = false
  @ObservedObject private var purchase = PurchaseService.shared
  @State private var code: String?
  @State private var expires = Date()
  @State private var loading = false
  @State private var errorText: String?
  @State private var copied = false

  var body: some View {
    VStack(spacing: 18) {
      ZStack {
        Circle().fill(Color.clear).frame(width: 72, height: 72).glassCircle(tint: Theme.lavender.opacity(0.35))
        Image(systemName: "iphone.and.arrow.forward").font(.system(size: 28, weight: .bold)).foregroundStyle(Theme.prismDiagonal)
      }
      Text(L("Transferir para outro aparelho"))
        .font(.system(size: 22, weight: .bold, design: .rounded)).foregroundStyle(Theme.text).multilineTextAlignment(.center)

      if let code {
        TimelineView(.periodic(from: .now, by: 1)) { ctx in
          let left = max(0, Int(expires.timeIntervalSince(ctx.date)))
          VStack(spacing: 12) {
            if left > 0 {
              Text("\(code.prefix(4)) \(code.suffix(4))")
                .font(.system(size: 36, weight: .bold, design: .monospaced)).foregroundStyle(Theme.text)
                .minimumScaleFactor(0.6).lineLimit(1)
                .padding(.horizontal, 18).padding(.vertical, 14)
                .glass(20, tint: Theme.lavender.opacity(0.3))
                .accessibilityLabel(L("Código de transferência {0}", code.map(String.init).joined(separator: " ")))
              Label(L("Vale por mais {0}", String(format: "%02d:%02d", left / 60, left % 60)), systemImage: "timer")
                .font(Theme.font(14, .semibold)).foregroundStyle(left < 60 ? Theme.danger : Theme.secondary)
                .monospacedDigit()
              GlassButton(title: copied ? L("Copiado") : L("Copiar"), systemImage: copied ? "checkmark" : "doc.on.doc", height: 50) {
                UIPasteboard.general.string = code
                Haptics.success(); copied = true
                Task { try? await Task.sleep(for: .seconds(1.6)); copied = false }
              }
            } else {
              Text(L("O código venceu.")).font(Theme.font(15, .medium)).foregroundStyle(Theme.secondary)
              GlassButton(title: L("Gerar novo código"), systemImage: "arrow.clockwise", height: 50) { Task { await generate() } }
            }
          }
        }
        Text(L("No aparelho novo: abra a Lume › “Já sou vitalício” › “Tenho um código de transferência” e digite este código. Vale uma vez só. Depois, este aparelho perde o acesso."))
          .font(Theme.font(13)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
          .fixedSize(horizontal: false, vertical: true)
      } else {
        Text(L("Gere um código de uso único (vale 15 minutos) e digite no aparelho novo. Depois da transferência, este aparelho perde o acesso vitalício."))
          .font(Theme.font(14)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
          .fixedSize(horizontal: false, vertical: true)
        if loading {
          HStack(spacing: 8) { PrismSpinner(size: 18); Text(L("Gerando…")).font(Theme.font(14, .medium)).foregroundStyle(Theme.secondary) }
            .frame(minHeight: 50)
        } else {
          PrismButton(title: L("Gerar código de transferência"), systemImage: "key.radiowaves.forward.fill", height: 52) { Task { await generate() } }
        }
      }
      if let errorText {
        Label(L(errorText), systemImage: "exclamationmark.circle.fill")
          .font(Theme.font(14, .medium)).foregroundStyle(Theme.danger).multilineTextAlignment(.center)
      }
    }
    .task { if autoStart, code == nil { await generate() } }
  }

  private func generate() async {
    loading = true; errorText = nil
    defer { loading = false }
    do {
      let r = try await purchase.transferCode()
      code = r.code; expires = r.expires
      Haptics.success()
    } catch {
      errorText = (error as? AccessError)?.message ?? error.localizedDescription
    }
  }
}

struct TransferDemoCard: View {
  @ObservedObject private var popups = Popups.shared
  var body: some View {
    GlassPopup {
      TransferCodeView(autoStart: true)
      GlassButton(title: L("Fechar"), height: 46) { popups.dismiss() }
    }
  }
}

struct TransferSheet: View {
  @Environment(\.dismiss) private var dismiss
  var body: some View {
    ZStack {
      Theme.canvas.ignoresSafeArea()
      ScrollView {
        TransferCodeView()
          .padding(.horizontal, 24).padding(.top, 36).padding(.bottom, 30)
          .frame(maxWidth: 480).frame(maxWidth: .infinity)
      }
      .lumeSheetScroll()
    }
    .presentationDetents([.large])
    .presentationDragIndicator(.visible)
  }
}

// MARK: - "Já sou vitalício" (aparelho novo)

/// Campo de texto de vidro (código de 6/8 caracteres).
private struct GlassCodeField: View {
  let title: String
  @Binding var text: String
  let length: Int
  var secure = false
  var numeric = false

  var body: some View {
    Group {
      if secure {
        SecureField(title, text: $text).keyboardType(.numberPad).textContentType(.oneTimeCode)
      } else {
        TextField(title, text: $text)
          .keyboardType(.asciiCapable)
          .textInputAutocapitalization(.characters)
          .autocorrectionDisabled()
      }
    }
    .font(.system(size: 22, weight: .bold, design: .monospaced))
    .multilineTextAlignment(.center)
    .foregroundStyle(Theme.text)
    .submitLabel(.done)
    .onSubmit { LumeKeyboard.dismiss() }
    .padding(.horizontal, 14)
    .frame(height: 56)
    .background {
      RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color.clear)
        .glass(18, tint: text.isEmpty ? nil : Theme.lavender.opacity(0.3))
        .allowsHitTesting(false)
    }
    .onChange(of: text) { _, new in
      let f = numeric ? String(new.filter(\.isNumber).prefix(length)) : String(new.uppercased().filter { $0.isLetter || $0.isNumber }.prefix(length))
      if f != new { text = f }
    }
  }
}

struct ClaimLifetimeSheet: View {
  var prefillCode: String?
  /// Chamado ao tocar em "Pronto" depois do sucesso (o portão se fecha aqui).
  var onFinished: () -> Void = {}

  private enum Mode { case transfer, codePin, forgot }

  @Environment(\.dismiss) private var dismiss
  @ObservedObject private var access = AccessService.shared
  @State private var mode: Mode = .transfer
  @State private var transferCode = ""
  @State private var code = ""
  @State private var pin = ""
  @State private var orderText = ""
  @State private var loading = false
  @State private var errorText: String?
  @State private var done: AccessInfo?
  @State private var recovering = false

  private var orderReady: Bool { (orderText.count == 8 && orderText.hasPrefix("LM")) || orderText.count == 6 }
  private var ready: Bool {
    switch mode {
    case .transfer: return transferCode.count == 8
    case .codePin: return code.count == 6 && pin.count == 6
    case .forgot: return orderReady && pin.count == 6
    }
  }

  var body: some View {
    ZStack {
      Theme.canvas.ignoresSafeArea()
      ScrollView {
        VStack(spacing: 20) {
          if let done {
            AccessSuccessView(info: done, buttonTitle: L("Pronto"), showsWelcome: false) { onFinished(); dismiss() }
              .padding(.top, 40)
          } else if recovering {
            RemotePinRecoveryView(initialOrder: mode == .forgot ? orderText : "", initialCode: mode == .codePin ? code : "") { info in
              withAnimation(.spring(response: 0.5, dampingFraction: 0.85)) { done = info }
            } onCancel: { recovering = false }
          } else { form }
        }
        .padding(.horizontal, 24).padding(.vertical, 30)
        .frame(maxWidth: 480).frame(maxWidth: .infinity)
      }
      .lumeSheetScroll()
    }
    .presentationDetents([.large])
    .presentationDragIndicator(.visible)
    .onAppear { if let p = prefillCode, code.isEmpty { code = p } }
  }

  private var form: some View {
    VStack(spacing: 18) {
      VStack(spacing: 8) {
        Text(L("Já sou vitalício")).font(.system(size: 26, weight: .bold, design: .rounded)).foregroundStyle(Theme.text)
        Text(L("Traga sua conta para este aparelho. O aparelho antigo deixa de ter o acesso."))
          .font(Theme.font(14.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
          .fixedSize(horizontal: false, vertical: true)
      }
      option(.transfer, L("Tenho um código de transferência"), L("Gerado no aparelho antigo, em Ajustes"), "iphone.and.arrow.forward")
      option(.codePin, L("Código vitalício + PIN"), L("Se o aparelho antigo se perdeu"), "lock.shield")
      option(.forgot, L("Esqueci meu código"), L("Número do pedido + PIN"), "questionmark.circle.fill")

      Group {
        if mode == .transfer {
          GlassCodeField(title: L("Código de 8 caracteres"), text: $transferCode, length: 8)
        } else if mode == .forgot {
          VStack(spacing: 12) {
            GlassCodeField(title: "LM-______", text: $orderText, length: 8)
            GlassCodeField(title: L("PIN de 6 dígitos"), text: $pin, length: 6, secure: true, numeric: true)
            Text(L("O número do pedido aparece no comprovante do seu Pix. Isso desconecta a Lume do outro aparelho."))
              .font(Theme.font(12.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
              .fixedSize(horizontal: false, vertical: true)
          }
        } else {
          VStack(spacing: 12) {
            GlassCodeField(title: L("Código vitalício"), text: $code, length: 6)
            GlassCodeField(title: L("PIN de 6 dígitos"), text: $pin, length: 6, secure: true, numeric: true)
          }
        }
      }

      if let errorText {
        Label(L(errorText), systemImage: "exclamationmark.circle.fill")
          .font(Theme.font(14, .medium)).foregroundStyle(Theme.danger).multilineTextAlignment(.center)
      }

      if mode == .forgot || mode == .codePin {
        Button {
          Haptics.light(); errorText = nil; recovering = true
        } label: {
          Text(L("Esqueci meu PIN")).font(Theme.font(14.5, .medium)).foregroundStyle(Theme.accent)
            .frame(maxWidth: .infinity, minHeight: 40).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }

      Button {
        Task { await submit() }
      } label: {
        HStack(spacing: 8) {
          if loading { PrismSpinner(size: 18) }
          Text(loading ? L("Conferindo…") : L("Trazer minha conta")).font(Theme.font(16, .semibold))
        }
        .foregroundStyle(Theme.onPrism)
        .frame(maxWidth: .infinity, minHeight: 52)
        .background(Capsule().fill(Theme.prismDiagonal))
        .overlay(Capsule().stroke(Color.white.opacity(0.5), lineWidth: 0.8))
        .shadow(color: Theme.rose.opacity(0.3), radius: 12, y: 5)
      }
      .buttonStyle(PressableStyle())
      .disabled(!ready || loading)
      .opacity(ready ? 1 : 0.45)
    }
  }

  private func option(_ m: Mode, _ title: String, _ sub: String, _ icon: String) -> some View {
    Button {
      Haptics.selection()
      withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) { mode = m; errorText = nil }
    } label: {
      HStack(spacing: 14) {
        Image(systemName: icon).font(.system(size: 18, weight: .semibold)).foregroundStyle(Theme.text)
          .frame(width: 40, height: 40).glassCircle()
        VStack(alignment: .leading, spacing: 2) {
          Text(title).font(Theme.font(15.5, .semibold)).foregroundStyle(Theme.text)
          Text(sub).font(Theme.font(12.5)).foregroundStyle(Theme.secondary)
        }
        Spacer(minLength: 0)
        Image(systemName: mode == m ? "checkmark.circle.fill" : "circle")
          .font(.system(size: 20)).foregroundStyle(mode == m ? Theme.accent : Theme.tertiary)
      }
      .padding(.horizontal, 14).padding(.vertical, 10)
      .frame(maxWidth: .infinity, minHeight: 60)
      .glass(20, tint: mode == m ? Theme.lavender.opacity(0.3) : nil)
      .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous)
        .stroke(mode == m ? AnyShapeStyle(Theme.prismDiagonal) : AnyShapeStyle(Color.clear), lineWidth: 1.6))
    }
    .buttonStyle(PressableStyle())
    .accessibilityAddTraits(mode == m ? .isSelected : [])
  }

  private func submit() async {
    guard ready, !loading else { return }
    loading = true; errorText = nil
    defer { loading = false }
    Haptics.medium()
    do {
      let info: AccessInfo
      switch mode {
      case .transfer: info = try await access.transfer(transferCode: transferCode)
      case .codePin: info = try await access.transfer(code: code, pin: pin)
      case .forgot: info = try await access.transfer(order: orderText, pin: pin)
      }
      SoundFX.shared.play(.success); Haptics.success()
      withAnimation(.spring(response: 0.5, dampingFraction: 0.85)) { done = info }
    } catch {
      SoundFX.shared.play(.error)
      UINotificationFeedbackGenerator().notificationOccurred(.error)
      withAnimation(.spring(response: 0.35, dampingFraction: 0.8)) { errorText = (error as? AccessError)?.message ?? error.localizedDescription }
    }
  }
}

// MARK: - Restaurar compra (mesmo aparelho)

struct RestorePurchaseSheet: View {
  var prefillCode: String?
  var onFinished: () -> Void = {}

  @Environment(\.dismiss) private var dismiss
  @ObservedObject private var purchase = PurchaseService.shared
  @State private var input = ""
  @State private var loading = false
  @State private var errorText: String?
  @State private var done: AccessInfo?

  var body: some View {
    ZStack {
      Theme.canvas.ignoresSafeArea()
      ScrollView {
        VStack(spacing: 18) {
          if let done {
            AccessSuccessView(info: done, buttonTitle: L("Pronto"), showsWelcome: false) { onFinished(); dismiss() }.padding(.top, 40)
          } else {
            Text(L("Restaurar compra")).font(.system(size: 26, weight: .bold, design: .rounded)).foregroundStyle(Theme.text)
            Text(L("Digite o código vitalício (6 caracteres) ou o número do pedido (LM-XXXXXX). Serve para este mesmo aparelho. Para trazer a conta de outro celular, use “Já sou vitalício”."))
              .font(Theme.font(14.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
              .fixedSize(horizontal: false, vertical: true)
            TextField(L("Código ou LM-XXXXXX"), text: $input)
              .keyboardType(.asciiCapable).textInputAutocapitalization(.characters).autocorrectionDisabled()
              .font(.system(size: 20, weight: .bold, design: .monospaced)).multilineTextAlignment(.center)
              .foregroundStyle(Theme.text).padding(.horizontal, 14).frame(height: 56)
              .background {
                RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color.clear)
                  .glass(18, tint: input.isEmpty ? nil : Theme.lavender.opacity(0.3))
                  .allowsHitTesting(false)
              }
              .submitLabel(.go).onSubmit { Task { await submit() } }
            if let errorText {
              Label(L(errorText), systemImage: "exclamationmark.circle.fill")
                .font(Theme.font(14, .medium)).foregroundStyle(Theme.danger).multilineTextAlignment(.center)
            }
            Button { Task { await submit() } } label: {
              HStack(spacing: 8) {
                if loading { PrismSpinner(size: 18) }
                Text(loading ? L("Conferindo…") : L("Restaurar")).font(Theme.font(16, .semibold))
              }
              .foregroundStyle(Theme.onPrism).frame(maxWidth: .infinity, minHeight: 52)
              .background(Capsule().fill(Theme.prismDiagonal))
              .overlay(Capsule().stroke(Color.white.opacity(0.5), lineWidth: 0.8))
            }
            .buttonStyle(PressableStyle())
            .disabled(input.trimmingCharacters(in: .whitespaces).count < 6 || loading)
            .opacity(input.trimmingCharacters(in: .whitespaces).count < 6 ? 0.45 : 1)
          }
        }
        .padding(.horizontal, 24).padding(.vertical, 30)
        .frame(maxWidth: 480).frame(maxWidth: .infinity)
      }
      .lumeSheetScroll()
    }
    .presentationDetents([.large])
    .presentationDragIndicator(.visible)
    .onAppear { if let p = prefillCode, input.isEmpty { input = p } }
  }

  private func submit() async {
    guard !loading else { return }
    loading = true; errorText = nil
    defer { loading = false }
    do {
      let info = try await purchase.restore(input: input)
      SoundFX.shared.play(.success); Haptics.success()
      withAnimation(.spring(response: 0.5, dampingFraction: 0.85)) { done = info }
    } catch {
      SoundFX.shared.play(.error)
      UINotificationFeedbackGenerator().notificationOccurred(.error)
      withAnimation { errorText = (error as? AccessError)?.message ?? error.localizedDescription }
    }
  }
}

// MARK: - Ver meu código (protegido pelo PIN)

struct RevealCodeSheet: View {
  private enum Stage { case pin, loading, shown(code: String, order: String?) }

  @Environment(\.dismiss) private var dismiss
  @ObservedObject private var purchase = PurchaseService.shared
  @State private var stage: Stage = .pin
  @State private var canVerify = PurchaseService.shared.canVerifyPinLocally
  @State private var creatingPin = false
  @State private var pinMode: PinSetupMode = .create
  @State private var forgot = false
  @State private var showRecoveryCard = false
  @State private var pin = ""
  @State private var errorText: String?
  @State private var shakes: CGFloat = 0
  @State private var attempts = 0
  @State private var lockedUntil = Date.distantPast
  @State private var copiedCode = false
  @State private var copiedOrder = false

  var body: some View {
    ZStack {
      Theme.canvas.ignoresSafeArea()
      if creatingPin {
        PinSetupView(mandatory: false, mode: pinMode) { creatingPin = false; canVerify = purchase.canVerifyPinLocally }
      } else if forgot {
        ForgotPinView { forgot = false; pin = ""; errorText = nil; canVerify = purchase.canVerifyPinLocally }
      } else {
        ScrollView {
          VStack(spacing: 22) { content }
            .padding(.horizontal, 24).padding(.vertical, 36)
            .frame(maxWidth: 480).frame(maxWidth: .infinity)
        }
        .lumeSheetScroll()
      }
    }
    .presentationDetents([.large])
    .presentationDragIndicator(.visible)
    .onAppear {
      // Nunca criou PIN: "Ver meu código" leva direto para criar o PIN (a tela explica o motivo).
      if !canVerify && !purchase.pinSet { pinMode = .create; creatingPin = true }
    }
  }

  @ViewBuilder private var content: some View {
    ZStack {
      Circle().fill(Color.clear).frame(width: 72, height: 72).glassCircle(tint: Theme.lavender.opacity(0.35))
      Image(systemName: "eye.fill").font(.system(size: 28, weight: .bold)).foregroundStyle(Theme.prismDiagonal)
    }
    switch stage {
    case .pin where !canVerify:
      Text(L("Crie um PIN neste aparelho")).font(.system(size: 24, weight: .bold, design: .rounded)).foregroundStyle(Theme.text)
      Text(L("Para proteger o seu código, ele só aparece depois do PIN. Este aparelho ainda não conhece o seu PIN: crie (ou troque) o PIN agora."))
        .font(Theme.font(14.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
      PrismButton(title: L("Criar PIN"), systemImage: "lock.shield.fill", height: 52) { pinMode = purchase.pinSet ? .change : .create; creatingPin = true }
      forgotButton
    case .pin:
      Text(L("Digite seu PIN")).font(.system(size: 24, weight: .bold, design: .rounded)).foregroundStyle(Theme.text)
      Text(L("Para ver seu código vitalício, digite o PIN de 6 números que você criou."))
        .font(Theme.font(14.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
      PinBoxes(pin: $pin, shake: shakes, failed: errorText != nil)
        .onChange(of: pin) { _, new in
          if new.count == 6 { Task { await verify() } } else if errorText != nil { errorText = nil }
        }
      Group {
        if let errorText {
          Label(L(errorText), systemImage: "exclamationmark.circle.fill")
            .font(Theme.font(14, .medium)).foregroundStyle(Theme.danger).multilineTextAlignment(.center)
        } else { Text(" ").font(Theme.font(14)) }
      }
      .frame(minHeight: 40)
      forgotButton
    case .loading:
      HStack(spacing: 8) { PrismSpinner(size: 18); Text(L("Buscando seu código…")).font(Theme.font(14, .medium)).foregroundStyle(Theme.secondary) }
        .frame(minHeight: 60)
    case .shown(let code, let order):
      Text(L("Seu acesso vitalício")).font(.system(size: 24, weight: .bold, design: .rounded)).foregroundStyle(Theme.text)
      CodeBoxesRow(code: code)
      if let order {
        Text(L("Pedido {0}", order)).font(.system(size: 17, weight: .semibold, design: .monospaced)).foregroundStyle(Theme.text)
      }
      VStack(spacing: 10) {
        GlassButton(title: copiedCode ? L("Código copiado") : L("Copiar código"), systemImage: copiedCode ? "checkmark" : "doc.on.doc", height: 48) {
          UIPasteboard.general.string = code; Haptics.success(); copiedCode = true
          Task { try? await Task.sleep(for: .seconds(1.6)); copiedCode = false }
        }
        if let order {
          GlassButton(title: copiedOrder ? L("Pedido copiado") : L("Copiar nº do pedido"), systemImage: copiedOrder ? "checkmark" : "doc.on.doc", height: 48) {
            UIPasteboard.general.string = order; Haptics.success(); copiedOrder = true
            Task { try? await Task.sleep(for: .seconds(1.6)); copiedOrder = false }
          }
        }
      }
      Text(L("Guarde o número do pedido e o seu PIN: com eles você recupera a conta em outro celular. O número também aparece no comprovante do seu Pix."))
        .font(Theme.font(12.5)).foregroundStyle(Theme.tertiary).multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
      if showRecoveryCard {
        VStack(spacing: 10) {
          Text(L("Cadastre uma pergunta de recuperação para não perder o acesso se esquecer o PIN."))
            .font(Theme.font(13.5, .medium)).foregroundStyle(Theme.text).multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
          HStack(spacing: 10) {
            GlassButton(title: L("Cadastrar agora"), systemImage: "questionmark.circle.fill", height: 44) {
              showRecoveryCard = false; pinMode = .addQuestion; creatingPin = true
            }
            GlassButton(title: L("Agora não"), height: 44) { showRecoveryCard = false }
          }
        }
        .padding(14).glass(20, tint: Theme.lavender.opacity(0.2))
      }
      PrismButton(title: L("Fechar"), height: 50) { dismiss() }
    }
  }

  private var forgotButton: some View {
    Button {
      Haptics.light()
      forgot = true
    } label: {
      Text(L("Esqueci meu PIN")).font(Theme.font(14.5, .medium)).foregroundStyle(Theme.accent)
        .frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
  }

  private func verify() async {
    guard pin.count == 6 else { return }
    if lockedUntil > Date() {
      let s = Int(lockedUntil.timeIntervalSinceNow.rounded(.up))
      withAnimation { errorText = L("Muitas tentativas. Tente de novo em {0} s.", s) }
      pin = ""; return
    }
    guard purchase.verifyPin(pin) else {
      attempts += 1
      if attempts >= 5 { attempts = 0; lockedUntil = Date().addingTimeInterval(60) }
      withAnimation(.easeOut(duration: 0.5)) { shakes += 1 }
      withAnimation { errorText = L("PIN incorreto.") }
      UINotificationFeedbackGenerator().notificationOccurred(.error)
      pin = ""; return
    }
    stage = .loading
    do {
      let r = try await purchase.loadLifetimeCredentials()
      Haptics.success()
      showRecoveryCard = purchase.recoveryCardPending
      if showRecoveryCard { purchase.markRecoveryCardShown() }   // aparece uma única vez
      withAnimation(.spring(response: 0.5, dampingFraction: 0.85)) { stage = .shown(code: r.code, order: r.order) }
    } catch {
      stage = .pin
      pin = ""
      errorText = (error as? AccessError)?.message ?? error.localizedDescription
    }
  }
}


// MARK: - "Esqueci meu PIN" (no mesmo celular, com o acesso ativo)

struct ForgotPinView: View {
  let onDone: () -> Void

  private enum Phase {
    case loading
    case answer(question: String, local: Bool)
    case noRecovery
    case error(String)
    case newPin(PinSetupMode)
  }

  @ObservedObject private var purchase = PurchaseService.shared
  @ObservedObject private var access = AccessService.shared
  @State private var phase: Phase = .loading
  @State private var answer = ""
  @State private var errorText: String?
  @State private var busy = false

  var body: some View {
    ZStack {
      switch phase {
      case .newPin(let m):
        PinSetupView(mandatory: false, mode: m, onRejected: { msg in
          answer = ""; errorText = msg
          Task { await start(keepError: true) }
        }) { onDone() }
      default:
        ScrollView {
          VStack(spacing: 20) { content }
            .padding(.horizontal, 24).padding(.vertical, 36)
            .frame(maxWidth: 480).frame(maxWidth: .infinity)
        }
        .lumeSheetScroll()
      }
    }
    .task { await start(keepError: false) }
  }

  @ViewBuilder private var content: some View {
    ZStack {
      Circle().fill(Color.clear).frame(width: 72, height: 72).glassCircle(tint: Theme.lavender.opacity(0.35))
      Image(systemName: "questionmark.circle.fill").font(.system(size: 28, weight: .bold)).foregroundStyle(Theme.prismDiagonal)
    }
    Text(L("Esqueci meu PIN")).font(.system(size: 24, weight: .bold, design: .rounded)).foregroundStyle(Theme.text)
    switch phase {
    case .loading:
      HStack(spacing: 8) { PrismSpinner(size: 18); Text(L("Conferindo…")).font(Theme.font(14, .medium)).foregroundStyle(Theme.secondary) }
        .frame(minHeight: 60)
      if let errorText { errorLine(errorText) }
    case .answer(let q, let local):
      Text(L(q)).font(Theme.font(16, .semibold)).foregroundStyle(Theme.text).multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
      TextField(L("Sua resposta"), text: $answer)
        .textInputAutocapitalization(.never).autocorrectionDisabled()
        .font(Theme.font(17, .medium)).foregroundStyle(Theme.text).multilineTextAlignment(.center)
        .padding(.horizontal, 14).frame(height: 52)
        .background {
          RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color.clear)
            .glass(16, tint: answer.isEmpty ? nil : Theme.lavender.opacity(0.3))
            .allowsHitTesting(false)
        }
        .submitLabel(.done).onSubmit { confirm(q, local: local) }
      Text(L("Não importa se usar maiúsculas, minúsculas ou acentos."))
        .font(Theme.font(12.5)).foregroundStyle(Theme.tertiary).multilineTextAlignment(.center)
      if let errorText { errorLine(errorText) }
      PrismButton(title: L("Confirmar"), systemImage: "checkmark", height: 52) { confirm(q, local: local) }
        .disabled(answer.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        .opacity(answer.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? 0.45 : 1)
      cancelButton
    case .noRecovery:
      Text(L("Esta conta ainda não tem pergunta de recuperação. Como você está com o acesso ativo neste celular, pode criar um PIN novo agora."))
        .font(Theme.font(14.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
      if let errorText { errorLine(errorText) }
      PrismButton(title: L("Criar PIN novo"), systemImage: "lock.shield.fill", height: 52) { phase = .newPin(.create) }
      cancelButton
    case .error(let msg):
      errorLine(msg)
      PrismButton(title: L("Tentar de novo"), systemImage: "arrow.clockwise", height: 52) {
        Task { await start(keepError: false) }
      }
      cancelButton
    case .newPin:
      EmptyView()
    }
  }

  private var cancelButton: some View {
    Button { onDone() } label: {
      Text(L("Cancelar")).font(Theme.font(14.5, .medium)).foregroundStyle(Theme.secondary)
        .frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
  }

  private func errorLine(_ t: String) -> some View {
    Label(L(t), systemImage: "exclamationmark.circle.fill")
      .font(Theme.font(14, .medium)).foregroundStyle(Theme.danger).multilineTextAlignment(.center)
  }

  private func start(keepError: Bool) async {
    if !keepError { errorText = nil }
    if purchase.hasLocalRecovery, let q = purchase.recoveryQuestion {
      phase = .answer(question: q, local: true)
      return
    }
    // Sem pergunta neste aparelho: tenta o painel com o nº do pedido (ou o código) guardado.
    let order = access.lifetimeOrder, code = access.lifetimeCode
    guard order != nil || code != nil else { phase = .noRecovery; return }
    phase = .loading
    do {
      let q = try await purchase.fetchRecoveryQuestion(order: order, code: order == nil ? code : nil)
      phase = .answer(question: q, local: false)
    } catch {
      if (error as? AccessError)?.code == "no_recovery" {
        phase = .noRecovery
      } else {
        let msg = (error as? AccessError)?.message ?? error.localizedDescription
        phase = .error(msg)
      }
    }
  }

  private func confirm(_ question: String, local: Bool) {
    let a = answer.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !a.isEmpty else { return }
    LumeKeyboard.dismiss()
    if local {
      if let err = purchase.checkLocalRecovery(a) {
        errorText = err; answer = ""
        UINotificationFeedbackGenerator().notificationOccurred(.error)
        return
      }
      errorText = nil
      phase = .newPin(.reset)
    } else {
      let order = access.lifetimeOrder, code = access.lifetimeCode
      errorText = nil
      phase = .newPin(.recoverRemote(question: question, answer: a, order: order, code: order == nil ? code : nil))
    }
  }
}


// MARK: - "Esqueci meu PIN" em outro celular (pergunta de recuperação → PIN novo → transferência)

private struct RemotePinRecoveryView: View {
  let initialOrder: String
  let initialCode: String
  let onSuccess: (AccessInfo) -> Void
  let onCancel: () -> Void

  @ObservedObject private var purchase = PurchaseService.shared
  @ObservedObject private var access = AccessService.shared
  @State private var orderText = ""
  @State private var question: String?
  @State private var answer = ""
  @State private var newPin = ""
  @State private var newPin2 = ""
  @State private var loading = false
  @State private var errorText: String?

  private var cleanedInput: String {
    orderText.uppercased().filter { $0.isLetter || $0.isNumber }
  }
  private var orderNorm: String? {
    let trimmed = orderText.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
    let raw = cleanedInput
    if trimmed.hasPrefix("LM-") || (raw.count == 8 && raw.hasPrefix("LM")) {
      return AccessService.normalizeOrder(raw)
    }
    return nil
  }
  private var codeNorm: String? {
    guard orderNorm == nil else { return nil }
    let raw = cleanedInput
    if raw.count == 6 { return raw }
    if raw.isEmpty, initialCode.count == 6 { return initialCode }
    return nil
  }
  private var canAsk: Bool { orderNorm != nil || codeNorm != nil }
  private var canRecover: Bool {
    !answer.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && newPin.count == 6 && newPin == newPin2
  }

  var body: some View {
    VStack(spacing: 18) {
      ZStack {
        Circle().fill(Color.clear).frame(width: 72, height: 72).glassCircle(tint: Theme.lavender.opacity(0.35))
        Image(systemName: "questionmark.circle.fill").font(.system(size: 28, weight: .bold)).foregroundStyle(Theme.prismDiagonal)
      }
      Text(L("Esqueci meu PIN")).font(.system(size: 24, weight: .bold, design: .rounded)).foregroundStyle(Theme.text)
      if let question {
        Text(L(question)).font(Theme.font(16, .semibold)).foregroundStyle(Theme.text).multilineTextAlignment(.center)
          .fixedSize(horizontal: false, vertical: true)
        TextField(L("Sua resposta"), text: $answer)
          .textInputAutocapitalization(.never).autocorrectionDisabled()
          .submitLabel(.done).onSubmit { LumeKeyboard.dismiss() }
          .font(Theme.font(17, .medium)).foregroundStyle(Theme.text).multilineTextAlignment(.center)
          .padding(.horizontal, 14).frame(height: 52)
          .background {
            RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color.clear)
              .glass(16, tint: answer.isEmpty ? nil : Theme.lavender.opacity(0.3))
              .allowsHitTesting(false)
          }
        Text(L("Não importa se usar maiúsculas, minúsculas ou acentos."))
          .font(Theme.font(12.5)).foregroundStyle(Theme.tertiary).multilineTextAlignment(.center)
        Text(L("Crie um novo PIN")).font(Theme.font(15, .semibold)).foregroundStyle(Theme.text)
        GlassCodeField(title: L("PIN de 6 dígitos"), text: $newPin, length: 6, secure: true, numeric: true)
        GlassCodeField(title: L("Digite o PIN de novo para confirmar"), text: $newPin2, length: 6, secure: true, numeric: true)
        if newPin.count == 6, newPin2.count == 6, newPin != newPin2 {
          Text(L("Os PINs não são iguais. Tente de novo.")).font(Theme.font(13, .medium)).foregroundStyle(Theme.danger)
        }
      } else {
        Text(L("Digite o número do pedido (LM-XXXXXX) ou o código vitalício (6 caracteres) para ver a sua pergunta de recuperação."))
          .font(Theme.font(14.5)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
          .fixedSize(horizontal: false, vertical: true)
        GlassCodeField(title: L("Código ou LM-XXXXXX"), text: $orderText, length: 8)
      }
      if let errorText {
        Label(L(errorText), systemImage: "exclamationmark.circle.fill")
          .font(Theme.font(14, .medium)).foregroundStyle(Theme.danger).multilineTextAlignment(.center)
      }
      Button {
        LumeKeyboard.dismiss()
        Task { if question == nil { await ask() } else { await recover() } }
      } label: {
        HStack(spacing: 8) {
          if loading { PrismSpinner(size: 18) }
          Text(question == nil ? L("Continuar") : L("Trazer minha conta")).font(Theme.font(16, .semibold))
        }
        .foregroundStyle(Theme.onPrism).frame(maxWidth: .infinity, minHeight: 52)
        .background(Capsule().fill(Theme.prismDiagonal))
        .overlay(Capsule().stroke(Color.white.opacity(0.5), lineWidth: 0.8))
      }
      .buttonStyle(PressableStyle())
      .disabled(loading || (question == nil ? !canAsk : !canRecover))
      .opacity((question == nil ? canAsk : canRecover) ? 1 : 0.45)
      Button { onCancel() } label: {
        Text(L("Voltar")).font(Theme.font(14.5, .medium)).foregroundStyle(Theme.secondary)
          .frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
    }
    .onAppear {
      if orderText.isEmpty {
        orderText = !initialOrder.isEmpty ? initialOrder : initialCode
      }
    }
  }

  private func message(_ error: Error) -> String {
    if let e = error as? AccessError, e.code == "no_recovery" { return PurchaseService.noRecoveryMessage }
    return (error as? AccessError)?.message ?? error.localizedDescription
  }

  private func ask() async {
    loading = true; errorText = nil
    defer { loading = false }
    do {
      let q = try await purchase.fetchRecoveryQuestion(order: orderNorm, code: codeNorm)
      withAnimation { question = q }
    } catch {
      errorText = message(error)
    }
  }

  private func recover() async {
    guard let question else { return }
    loading = true; errorText = nil
    defer { loading = false }
    let a = answer.trimmingCharacters(in: .whitespacesAndNewlines)
    do {
      try await purchase.recoverPin(order: orderNorm, code: codeNorm, answer: a, newPin: newPin)
    } catch {
      errorText = message(error)
      UINotificationFeedbackGenerator().notificationOccurred(.error)
      return
    }
    // PIN novo gravado no painel: agora a transferência de sempre, com o PIN novo.
    do {
      let info: AccessInfo
      if let o = orderNorm { info = try await access.transfer(order: o, pin: newPin) }
      else if let c = codeNorm { info = try await access.transfer(code: c, pin: newPin) }
      else { throw AccessError(code: "invalid", message: L("Informe o número do pedido ou o código vitalício."), isDenial: true) }
      purchase.adoptRecoveredPin(newPin, question: question, answer: a)
      SoundFX.shared.play(.success); Haptics.success()
      onSuccess(info)
    } catch {
      errorText = L("PIN novo criado, mas não foi possível trazer a conta agora. Volte e use o número do pedido com o PIN novo.") + " " + message(error)
      UINotificationFeedbackGenerator().notificationOccurred(.error)
    }
  }
}
