import SwiftUI

/// Ajustes › "Registrar o que eu ouço" › ListenBrainz (contrato 5.2 B).
struct SettingsScrobbleSection: View {
  @ObservedObject private var lb = ListenBrainzService.shared
  @State private var tokenText = ""
  @FocusState private var focused: Bool

  var body: some View {
    Section {
      if lb.connected {
        Toggle(isOn: $lb.enabled) {
          SettingsLabel(L("Registrar no ListenBrainz"), "waveform.badge.mic", SettingsTint.pink)
        }
        LabeledContent {
          Text(lb.userName ?? "").foregroundStyle(Theme.secondary)
        } label: {
          SettingsLabel(L("Conectado como"), "person.crop.circle.badge.checkmark", SettingsTint.green)
        }
        if lb.pending > 0 {
          LabeledContent {
            Text("\(lb.pending)").foregroundStyle(Theme.secondary)
          } label: {
            SettingsLabel(L("Aguardando envio"), "tray.and.arrow.up", SettingsTint.peach)
          }
        }
        Button(role: .destructive) {
          Haptics.light()
          tokenText = ""
          lb.disconnect()
        } label: {
          SettingsLabel(L("Desconectar"), "xmark.circle", SettingsTint.red, titleColor: Theme.danger)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .foregroundStyle(Theme.danger)
      } else {
        SecureField(L("Cole o seu token do ListenBrainz"), text: $tokenText)
          .textInputAutocapitalization(.never)
          .autocorrectionDisabled()
          .focused($focused)
          .submitLabel(.go)
          .onSubmit { connect() }
          .frame(minHeight: 44)
        if let url = URL(string: "https://listenbrainz.org/settings/") {
          Link(destination: url) {
            SettingsLabel(L("Pegar meu token"), "arrow.up.right.square", SettingsTint.sky)
              .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
              .contentShape(Rectangle())
          }
        }
        Button {
          connect()
        } label: {
          HStack {
            SettingsLabel(L("Conectar"), "link", SettingsTint.blue)
            Spacer()
            if lb.busy { ProgressView().controlSize(.small) }
          }
          .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(lb.busy || tokenText.trimmingCharacters(in: .whitespaces).isEmpty)
      }
      if let m = lb.message {
        Text(m)
          .font(Theme.font(13.5))
          .foregroundStyle(Theme.secondary)
          .fixedSize(horizontal: false, vertical: true)
      }
    } header: {
      Text(L("Registrar o que eu ouço"))
    } footer: {
      Text(L("Envia ao ListenBrainz as músicas que você ouve (a faixa que começa agora e as que passam da metade). Fica desligado até você conectar. O token fica guardado com segurança no Keychain."))
    }
    .listRowBackground(Theme.canvasRaised)
  }

  private func connect() {
    focused = false
    let t = tokenText
    Task {
      await lb.connect(token: t)
      if lb.connected { tokenText = "" }
    }
  }
}
