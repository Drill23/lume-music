import SwiftUI

/// Ajustes › "Backup da biblioteca" (contrato 5.2 A).
struct SettingsBackupSection: View {
  @ObservedObject private var backup = LibraryBackupService.shared
  @ObservedObject private var access = AccessService.shared
  @State private var confirmRestore = false

  private var ready: Bool { backup.sessionReady }

  var body: some View {
    Section {
      SettingsLabel(LibraryBackupService.lastBackupText(backup.lastBackupAt), "clock.arrow.circlepath", SettingsTint.gray)
      Button {
        Haptics.light()
        backup.message = nil
        Task { await backup.backupNow(manual: true) }
      } label: {
        row(L("Fazer backup agora"), icon: "icloud.and.arrow.up", color: SettingsTint.sky)
      }
      .buttonStyle(.plain)
      .disabled(!ready || backup.busy)
      Button {
        Haptics.light()
        backup.message = nil
        confirmRestore = true
      } label: {
        row(L("Restaurar do backup"), icon: "icloud.and.arrow.down", color: SettingsTint.mint)
      }
      .buttonStyle(.plain)
      .disabled(!ready || backup.busy)
      if let m = backup.message {
        Text(m)
          .font(Theme.font(13.5))
          .foregroundStyle(Theme.secondary)
          .fixedSize(horizontal: false, vertical: true)
      }
    } header: {
      Text(L("Backup da biblioteca"))
    } footer: {
      Text(L("Suas playlists, curtidas e artistas ficam guardados com o seu acesso. Ao levar o Vitalício para outro celular, tudo vem junto.")
        + (ready ? "" : " " + L("O backup funciona quando o seu acesso está ativo.")))
    }
    .listRowBackground(Theme.canvasRaised)
    .confirmationDialog(L("Restaurar do backup?"), isPresented: $confirmRestore, titleVisibility: .visible) {
      Button(L("Restaurar")) { Task { await backup.restoreNow(manual: true) } }
      Button(L("Cancelar"), role: .cancel) {}
    } message: {
      Text(L("O que está guardado no backup é mesclado com a sua biblioteca daqui. Nada do que você tem neste celular é apagado."))
    }
  }

  private func row(_ title: String, icon: String, color: Color) -> some View {
    HStack {
      SettingsLabel(title, icon, color)
      Spacer()
      if backup.busy { ProgressView().controlSize(.small) }
    }
    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
    .contentShape(Rectangle())
    .opacity(ready ? 1 : 0.45)
  }
}
