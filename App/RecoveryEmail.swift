import SwiftUI
import CryptoKit

@MainActor
enum RecoveryEmail {
  struct Result {
    let verified: Bool
    let needsPin: Bool
  }

  static func promptKey(_ code: String) -> String {
    let hash = SHA256.hash(data: Data((AccessService.shared.deviceId + ":" + code).utf8))
    return "lume.email.offer." + Data(hash).base64EncodedString()
  }

  static func call(_ action: String, email: String = "", otp: String = "", pin: String = "") async throws -> Result {
    let access = AccessService.shared
    var body = ["email": email.trimmingCharacters(in: .whitespacesAndNewlines)]
    var token: String?
    if action != "recover" {
      guard access.isLifetime, let saved = access.token else {
        throw AccessError(code: "session", message: L("Entre com seu código antes de criar o PIN."), isDenial: true)
      }
      token = saved
      body["device"] = access.deviceId
      if action == "confirm" { body["otp"] = otp; body["pin"] = pin }
    }
    let (status, reply) = try await access.send("POST", "/api/purchase/email/" + action, body: body, bearer: token, timeout: 20)
    guard status == 200, reply["ok"] as? Bool == true else {
      throw AccessError(code: "email", message: reply["message"] as? String ?? AccessService.defaultMessage(status), isDenial: false)
    }
    return Result(verified: reply["verified"] as? Bool == true, needsPin: reply["needsPin"] as? Bool == true)
  }
}

struct EmailRecoveryButton: View {
  var register = false
  @State private var open = false
  var body: some View {
    GlassButton(title: L(register ? "E-mail de recuperação" : "Esqueci meu código"), systemImage: "envelope", height: 46) {
      LumeKeyboard.dismiss()
      open = true
    }
    .sheet(isPresented: $open) { EmailRecoverySheet(register: register) }
  }
}

struct EmailRecoverySheet: View {
  let register: Bool
  @State private var requesting = false
  private var enrolling: Bool { register && !requesting }
  var initial: RecoveryEmail.Result?
  @Environment(\.dismiss) private var dismiss
  @State private var address = ""
  @State private var otp = ""
  @State private var pin = ""
  @State private var challenge = false
  @State private var needsPin = false
  @State private var busy = false
  @State private var done = false
  @State private var error: String?

  var body: some View {
    ZStack {
      Theme.canvas.ignoresSafeArea()
      ScrollView {
        VStack(spacing: 18) {
          Image(systemName: done ? "checkmark.circle.fill" : "envelope.fill")
            .font(.system(size: 40)).foregroundStyle(Theme.prismDiagonal)
          Text(L(enrolling ? "E-mail de recuperação" : "Esqueci meu código"))
            .font(.system(size: 25, weight: .bold, design: .rounded))
          if done {
            Text(L(enrolling ? "E-mail confirmado." : "Se o e-mail estiver cadastrado, enviaremos seu código. Confira também o spam."))
            if enrolling && !needsPin { Text(L("Crie um PIN em Ajustes › Seu acesso para proteger a visualização do código.")) }
            if enrolling { Button(L("Esqueci meu código")) { requesting = true; done = false; challenge = false; otp = "" } }
            PrismButton(title: L("Pronto"), height: 50) { dismiss() }
          } else {
            Text(L(challenge ? "Digite os 6 números do e-mail em até 10 minutos." : enrolling
                   ? "Confirme seu e-mail para recuperar o código vitalício mesmo sem PIN."
                   : "Informe o e-mail confirmado para receber seu código vitalício."))
              .foregroundStyle(Theme.secondary)
            if challenge {
              Text(address).font(Theme.font(15, .semibold)).textSelection(.enabled)
              TextField("000000", text: $otp).textContentType(.oneTimeCode).keyboardType(.numberPad)
                .onChange(of: otp) { _, s in otp = String(s.filter { $0.isASCII && $0.isNumber }.prefix(6)) }
                .accessibilityLabel(L("Confirmar")).modifier(EmailInput())
              if needsPin {
                SecureField(L("Digite seu PIN"), text: $pin).keyboardType(.numberPad)
                  .onChange(of: pin) { _, s in pin = String(s.filter { $0.isASCII && $0.isNumber }.prefix(6)) }
                  .modifier(EmailInput())
              }
            } else {
              TextField("nome@exemplo.com", text: $address).keyboardType(.emailAddress).textContentType(.emailAddress)
                .textInputAutocapitalization(.never).autocorrectionDisabled().modifier(EmailInput())
                .submitLabel(.done).onSubmit { LumeKeyboard.dismiss() }
            }
            if let error { Text(L(error)).foregroundStyle(Theme.danger).font(Theme.font(14)) }
            if busy { ProgressView() }
            else {
              PrismButton(title: L(challenge ? "Confirmar" : "Enviar por e-mail"), height: 52) {
                Task { await run(enrolling ? (challenge ? "confirm" : "start") : "recover") }
              }.disabled(challenge ? otp.count != 6 || (needsPin && pin.count != 6) : !address.contains("@"))
              if challenge {
                Button(L("Reenviar")) { Task { await run("start") } }
                Button(L("Voltar")) { challenge = false; otp = ""; pin = ""; error = nil }
              }
              Button(L("Agora não")) { dismiss() }.frame(minHeight: 44)
            }
          }
        }
        .disabled(busy)
        .multilineTextAlignment(.center).font(Theme.font(16)).foregroundStyle(Theme.text)
        .frame(maxWidth: 440).frame(maxWidth: .infinity).padding(24).padding(.top, 18)
      }
      .scrollDismissesKeyboard(.interactively)
    }
    .presentationDetents([.large]).presentationDragIndicator(.visible)
    .toolbar {
      ToolbarItemGroup(placement: .keyboard) { Spacer(); Button(L("Pronto")) { LumeKeyboard.dismiss() } }
    }
    .task {
      if let initial { needsPin = initial.needsPin; done = initial.verified }
      else if enrolling { await run("status") }
    }
  }

  private func run(_ action: String) async {
    guard !busy else { return }
    busy = true; error = nil
    LumeKeyboard.dismiss()
    defer { busy = false }
    do {
      let r = try await RecoveryEmail.call(action, email: address, otp: otp, pin: pin)
      needsPin = r.needsPin
      done = r.verified || action == "recover"
      if action == "start" { challenge = true; otp = ""; pin = "" }
    } catch let e as AccessError { errorMessage(e.message) }
      catch { errorMessage("Sem conexão. Verifique a internet e tente de novo.") }
  }

  private func errorMessage(_ message: String) { error = message; pin = "" }

  private struct EmailInput: ViewModifier {
    func body(content: Content) -> some View {
      content.font(Theme.font(18, .medium)).padding(.horizontal, 12).frame(height: 54)
        .background(RoundedRectangle(cornerRadius: 18).fill(Theme.text.opacity(0.07)))
    }
  }
}
