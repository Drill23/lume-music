package com.adriano.lumemusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adriano.lumemusic.BuildConfig
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.update.*

@Composable
internal fun TvUpdateButton(focus: FocusRequester? = null) {
    val ctx = LocalContext.current
    val u = UpdateController
    val tv = LocalTvPalette.current
    var status by remember { mutableStateOf("") }
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            TvText("Lume Music " + BuildConfig.VERSION_NAME + "  ·  " + BuildConfig.VERSION_CODE, 20f, FontWeight.Bold, tv.ink)
            TvText(if (u.checking) L("Verificando atualizações…") else status.ifEmpty { L("Avisos automáticos pelo painel. Busca manual no site e GitHub.") },
                16f, color = tv.inkMuted, modifier = Modifier.fillMaxWidth(), maxLines = 2)
        }
        TvButton(L("Buscar e baixar"), icon = "arrow.clockwise", primary = true, focusRequester = focus) {
            if (!u.checking) u.checkManual(ctx.applicationContext) {
                status = when (it) {
                    UpdateCheckOutcome.Found -> ""
                    UpdateCheckOutcome.UpToDate -> L("Você já está na versão mais recente.")
                    UpdateCheckOutcome.Offline -> L("Não foi possível verificar. Tente novamente.")
                }
            }
        }
    }
}

@Composable
internal fun TvUpdateDialog() {
    val u = UpdateController
    val info = u.available ?: return
    val ctx = LocalContext.current
    val tv = LocalTvPalette.current
    val downloading = u.phase == UpdatePhase.Downloading
    val canClose = !info.mandatory && !downloading
    Dialog(onDismissRequest = { if (canClose) u.later() },
        properties = DialogProperties(usePlatformDefaultWidth=false,dismissOnBackPress=canClose,dismissOnClickOutside=false)) {
        val focus = rememberInitialFocus(u.phase)
        Column(Modifier.fillMaxWidth(.74f).background(tv.surface, RoundedCornerShape(26.dp)).padding(28.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            TvText(L("Nova versão disponível") + "  ·  " + info.versionName, 28f, FontWeight.Bold, tv.ink)
            if (info.notes.isNotBlank()) TvText(info.notes, 18f, color = tv.inkMuted, maxLines = 3)
            if (downloading) {
                TvText(L("Baixando…") + "  " + if (u.totalBytes>0) ((u.progress*100).toInt().toString()+"%")
                    else (u.downloadedBytes/1024).toString()+" KB", 20f, color = tv.ink)
                Box(Modifier.fillMaxWidth().height(6.dp).background(tv.ink.copy(.2f))) {
                    Box(Modifier.fillMaxWidth(u.progress).height(6.dp).background(if (tv.isDark) Color(0xffb7a4ff) else Color(0xFF13263E)))
                }
            } else {
                val permission = u.phase == UpdatePhase.NeedPermission
                TvText(when {
                    permission -> L("Autorize o Lume Music a instalar aplicativos e volte para continuar.")
                    u.phase == UpdatePhase.Error -> u.error.orEmpty()
                    else -> L("Confirme a instalação na próxima tela. Sua conta e biblioteca serão mantidas.")
                }, 18f, color = tv.ink, maxLines = 3)
                Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    TvButton(if (permission) L("Abrir configurações") else if (u.phase == UpdatePhase.Error) L("Tentar de novo")
                        else L("Atualizar agora"), primary=true, focusRequester=focus) { u.start(ctx) }
                    if (canClose) TvButton(L("Depois")) { u.later() }
                }
            }
        }
    }
}
