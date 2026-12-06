package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.access.AccessState
import com.adriano.lumemusic.data.BackupOutcome
import com.adriano.lumemusic.data.BackupText
import com.adriano.lumemusic.data.LibraryBackup
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.GlassButton
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.coroutines.launch

/** Ajustes › "Backup da biblioteca" (contrato 5.2 A). Só aparece com acesso ativo (teste grátis ou vitalício). */
@Composable
fun SettingsBackupSection() {
    val state by Access.service.state.collectAsState()
    if (state !is AccessState.Active) return
    val scope = rememberCoroutineScope()
    var confirmRestore by remember { mutableStateOf(false) }
    val busy = LibraryBackup.busy

    SettingsGroup(
        L("Backup da biblioteca"),
        L("Suas playlists, curtidas e artistas ficam guardados com o seu acesso. Ao levar o Vitalício para outro celular, tudo vem junto."),
    ) {
        SettingsInfoRow("clock.arrow.circlepath", SettingsTint.gray, if (busy) L("Sincronizando…") else BackupText.last(LibraryBackup.lastBackupAt))
        SettingsDivider()
        SettingsActionRow("icloud.and.arrow.up", SettingsTint.sky, if (busy) L("Aguarde…") else L("Fazer backup agora")) {
            if (busy) return@SettingsActionRow
            scope.launch {
                try {
                    when (val r = LibraryBackup.backup(manual = true)) {
                        is BackupOutcome.Done -> AppModel.showToast(L("Backup feito"))
                        is BackupOutcome.Failed -> AppModel.showToast(r.message)
                        BackupOutcome.Skipped -> AppModel.showToast(L("Não foi possível fazer o backup agora"))
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    AppModel.showToast(L("Não foi possível fazer o backup agora"))
                }
            }
        }
        SettingsDivider()
        SettingsActionRow("icloud.and.arrow.down", SettingsTint.mint, L("Restaurar do backup")) { if (!busy) confirmRestore = true }
    }

    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false }, containerColor = Theme.canvasRaised,
        title = { Text(L("Restaurar do backup?"), color = Theme.text) },
        text = { Text(L("Vamos juntar o que está guardado com a sua biblioteca deste celular. Nada do que você tem aqui é apagado: só entram playlists, curtidas e artistas que estiverem faltando."), color = Theme.secondary) },
        confirmButton = { TextButton({
            confirmRestore = false
            scope.launch {
                try {
                    when (val r = LibraryBackup.restore(manual = true)) {
                        is BackupOutcome.Done -> AppModel.showToast(
                            if (r.changed) L("Biblioteca restaurada e mesclada") else if (r.savedAt > 0) L("Sua biblioteca já está igual ao backup") else L("Ainda não há backup guardado"))
                        is BackupOutcome.Failed -> AppModel.showToast(r.message)
                        BackupOutcome.Skipped -> AppModel.showToast(L("Não foi possível restaurar agora"))
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    AppModel.showToast(L("Não foi possível restaurar agora"))
                }
            }
        }) { Text(L("Restaurar"), color = Theme.accent) } },
        dismissButton = { TextButton({ confirmRestore = false }) { Text(L("Cancelar"), color = Theme.secondary) } },
    )
}
