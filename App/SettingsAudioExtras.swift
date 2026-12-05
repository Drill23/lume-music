import SwiftUI

/// Ajustes › Som (5.2): volume igual entre as músicas, pular silêncio e Auto-EQ por dispositivo.
/// Devolve só as linhas: a SettingsView as coloca dentro do grupo "Som" (o rodapé vem de `footerText`).
struct SettingsAudioExtras: View {
  @AppStorage(AudioPrefs.normalizeKey) private var normalize = true
  @AppStorage(AudioPrefs.skipSilenceKey) private var skipSilence = false
  @ObservedObject private var route = AudioRouteManager.shared

  static var footerText: String {
    L("O volume igual deixa todas as faixas com a mesma força, sem você mexer no volume. Um limitador de pico protege contra distorção quando o som é aumentado. Pular silêncio corta só o vazio do começo e do fim de cada faixa, nunca as pausas no meio da música.")
  }

  var body: some View {
    Group {
      Toggle(isOn: $normalize) {
        SettingsLabel(L("Volume igual"), "speaker.wave.2.circle", SettingsTint.peach)
      }
      Toggle(isOn: $skipSilence) {
        SettingsLabel(L("Pular silêncio"), "forward.end.alt", SettingsTint.mint)
      }
      Toggle(isOn: $route.autoEQEnabled) {
        SettingsLabel(L("Auto-EQ por dispositivo"), route.currentDeviceIcon, SettingsTint.sky,
                      subtitle: L("Saída atual: {0}", route.currentDeviceName))
      }
    }
    .onChange(of: normalize) { _, _ in
      Haptics.selection()
      AudioPlayer.shared.audioPrefsChanged()
    }
    .onChange(of: skipSilence) { _, _ in
      Haptics.selection()
      AudioPlayer.shared.audioPrefsChanged()
    }
  }
}
