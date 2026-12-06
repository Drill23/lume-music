package com.adriano.lumemusic.ui.screens

import androidx.compose.runtime.Composable
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.AudioPrefs
import com.adriano.lumemusic.i18n.L

/**
 * Ajustes › Som (espelha SettingsAudioExtras.swift 6.4): só as linhas Volume igual, Pular silêncio e Auto-EQ por dispositivo.
 * SettingsScreens as coloca dentro do grupo "Som"; o rodapé vem de [audioExtrasFooter]. O limitador de pico segue automático
 * (explicado no rodapé, como no iPhone).
 */
@Composable
fun AudioExtrasRows() {
    SettingsToggleRow("speaker.wave.2.circle", SettingsTint.peach, L("Volume igual"), null, AudioPrefs.normalize) { AudioPlayer.setNormalizeVolume(it) }
    SettingsDivider()
    SettingsToggleRow("forward.end.alt", SettingsTint.mint, L("Pular silêncio"), null, AudioPrefs.skipSilence) { AudioPlayer.setSkipSilence(it) }
    SettingsDivider()
    SettingsToggleRow(
        com.adriano.lumemusic.audio.AudioRouteManager.currentDeviceIcon, SettingsTint.sky, L("Auto-EQ por dispositivo"),
        L("Saída atual: {0}", com.adriano.lumemusic.audio.AudioRouteManager.currentDeviceName),
        com.adriano.lumemusic.audio.AudioRouteManager.autoEQEnabled,
    ) { com.adriano.lumemusic.audio.AudioRouteManager.setAutoEQ(it) }
}

fun audioExtrasFooter(): String =
    L("O volume igual deixa todas as faixas com a mesma força, sem você mexer no volume. Um limitador de pico protege contra distorção quando o som é aumentado. Pular silêncio corta só o vazio do começo e do fim de cada faixa, nunca as pausas no meio da música.")
