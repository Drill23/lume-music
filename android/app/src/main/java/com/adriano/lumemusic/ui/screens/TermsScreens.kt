package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.access.AccessState
import com.adriano.lumemusic.ui.DetailHeader
import com.adriano.lumemusic.ui.GlassIconButton
import com.adriano.lumemusic.ui.PrismButton
import com.adriano.lumemusic.ui.PrismIcon
import com.adriano.lumemusic.ui.UpgradeModel
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import androidx.compose.foundation.shape.CircleShape

/** Aceite do aviso legal (uma única vez, por chave de preferência nova — nada do que já existe é tocado). */
object TermsConsent {
    const val KEY = "lume.terms.accepted.v1"
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("lume_prefs", Context.MODE_PRIVATE)
    fun isAccepted(ctx: Context): Boolean = try { prefs(ctx).getBoolean(KEY, false) } catch (_: Exception) { false }
    fun accept(ctx: Context) { try { prefs(ctx).edit().putBoolean(KEY, true).apply() } catch (_: Exception) {} }
}

/** Conteúdo completo dos termos (títulos de seção em negrito), sem rolagem própria. */
@Composable
private fun TermsBody() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(L(TermsText.FULL_TITLE), style = Theme.font(26f, FontWeight.Bold, Theme.text))
        Text(L(TermsText.UPDATED), style = Theme.font(13f, color = Theme.tertiary))
        for ((title, paragraphs) in TermsText.SECTIONS) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(L(title), style = Theme.font(17f, FontWeight.Bold, Theme.text), modifier = Modifier.padding(top = 8.dp))
                for (p in paragraphs) {
                    if (p.bullet) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 6.dp)) {
                        Text("•", style = Theme.font(15f, color = Theme.secondary))
                        Text(L(p.text), style = Theme.font(15f, color = Theme.secondary), modifier = Modifier.weight(1f))
                    } else Text(L(p.text), style = Theme.font(15f, color = Theme.secondary))
                }
            }
        }
        Text(L(TermsText.CLOSING), style = Theme.font(15f, FontWeight.SemiBold, Theme.text), modifier = Modifier.padding(top = 12.dp))
    }
}

/** Tela dos Ajustes › "Termos de Uso e aviso legal". */
@Composable
fun TermsScreen(bottomInset: Dp) {
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("Termos de Uso"))
        Column(Modifier.fillMaxSize().verticalScroll(com.adriano.lumemusic.ui.rememberTopScrollState()).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = bottomInset + 12.dp)) { TermsBody() }
    }
}

/** Termos completos por cima de tudo (aberto a partir do aviso de primeira abertura). */
@Composable
private fun TermsFullOverlay(onClose: () -> Unit) {
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().background(Theme.canvas).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton("chevron.left", size = 42.dp, desc = L("Voltar")) { onClose() }
            Spacer(Modifier.width(10.dp))
            Text(L("Termos de Uso"), style = Theme.font(17f, FontWeight.SemiBold, Theme.text))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) { TermsBody() }
    }
}

/**
 * Aviso de primeira abertura: aparece UMA vez (também para quem acabou de atualizar), depois da apresentação inicial,
 * do portão de acesso e dos pop-ups de boas-vindas. Só fecha ao tocar em "Entendi, estou ciente".
 */
@Composable
fun TermsNoticeHost(onboarding: Boolean) {
    val ctx = LocalContext.current
    var accepted by remember { mutableStateOf(TermsConsent.isAccepted(ctx)) }
    var showFull by remember { mutableStateOf(false) }
    val access by Access.service.state.collectAsState()
    val otherPopup = UpgradeModel.welcomeDays != null || UpgradeModel.showUpgrade || UpgradeModel.paidCode != null || UpgradeModel.pinMode != null ||
        UpgradeModel.showReveal || UpgradeModel.showForgotPin || UpgradeModel.showTransfer || UpgradeModel.showRecover || UpgradeModel.showRestore || UpgradeModel.showCodeEntry ||
        com.adriano.lumemusic.update.UpdateController.available != null || UpgradeModel.gateSuccessVisible
    if (accepted || onboarding || access is AccessState.Locked || otherPopup) return

    if (showFull) { TermsFullOverlay { showFull = false }; return }
    GlassOverlay(onDismiss = null) {
        Box(Modifier.width(72.dp).height(72.dp).glass(CircleShape), contentAlignment = Alignment.Center) { PrismIcon("checkmark.seal.fill", 36.dp) }
        Text(L(TermsText.SHORT_TITLE), style = Theme.font(24f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (p in TermsText.SHORT_PARAGRAPHS) Text(L(p), style = Theme.font(15f, color = Theme.secondary), textAlign = TextAlign.Start)
        }
        Spacer(Modifier.height(2.dp))
        PrismButton(L(TermsText.ACCEPT_BUTTON)) { TermsConsent.accept(ctx); accepted = true }
        Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).pressable(0.97f) { showFull = true }, contentAlignment = Alignment.Center) {
            Text(L(TermsText.FULL_LINK), style = Theme.font(14.5f, FontWeight.SemiBold, Theme.accent).copy(textDecoration = TextDecoration.Underline), textAlign = TextAlign.Center)
        }
    }
}
