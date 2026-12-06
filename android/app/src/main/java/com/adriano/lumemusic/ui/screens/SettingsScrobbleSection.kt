package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.data.LbConnect
import com.adriano.lumemusic.data.ListenBrainz
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.GlassButton
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.launch

/** Ajustes › "Registrar o que eu ouço" › ListenBrainz (contrato 5.2 B). Desligado até colar um token válido. */
@Composable
fun SettingsScrobbleSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val user = ListenBrainz.connectedUser

    SettingsGroup(
        L("Registrar o que eu ouço"),
        L("Envia ao ListenBrainz as músicas que você ouve (a faixa que começa agora e as que passam da metade). Fica desligado até você conectar. O token fica guardado com segurança no Keychain."),
    ) {
        if (user != null) {
            SettingsInfoRow("person.crop.circle.badge.checkmark", SettingsTint.green, L("Conectado como"), value = user)
            if (ListenBrainz.queuedCount > 0) {
                SettingsDivider()
                SettingsInfoRow("tray.and.arrow.up", SettingsTint.peach, L("Aguardando envio"), value = "${ListenBrainz.queuedCount}")
            }
            SettingsDivider()
            SettingsActionRow("xmark.circle", SettingsTint.red, L("Desconectar"), titleColor = Theme.danger) {
                ListenBrainz.disconnect(); token = ""; AppModel.showToast(L("ListenBrainz desconectado"))
            }
        } else {
            Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                if (token.isEmpty()) Text(L("Cole o seu token do ListenBrainz"), style = Theme.font(17f, color = Theme.tertiary))
                BasicTextField(
                    token, { token = it.trim(); error = null }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), textStyle = Theme.font(17f, color = Theme.text),
                    cursorBrush = SolidColor(Theme.accent), visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                )
            }
            SettingsDivider(false)
            SettingsActionRow("arrow.up.right.square", SettingsTint.sky, L("Pegar meu token")) {
                try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ListenBrainz.TOKEN_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            }
            SettingsDivider()
            SettingsActionRow("link", SettingsTint.blue, if (busy) L("Conectando…") else L("Conectar")) {
                if (busy) return@SettingsActionRow
                busy = true
                scope.launch {
                    try {
                        when (val r = ListenBrainz.connect(token)) {
                            is LbConnect.Ok -> { token = ""; AppModel.showToast(L("Conectado como {0}", r.user)) }
                            is LbConnect.Failed -> error = r.message
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        error = L("Sem conexão. Tente de novo mais tarde.")
                    } finally {
                        busy = false
                    }
                }
            }
            error?.let {
                SettingsDivider(false)
                Text(it, style = Theme.font(13.5f, color = Theme.danger), modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            }
        }
    }
}
