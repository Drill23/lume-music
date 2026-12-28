package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.rememberImeVisible
import com.adriano.lumemusic.ui.rememberKeyboardCloser
import com.adriano.lumemusic.ui.keyboardDismissing
import com.adriano.lumemusic.ui.blockTouchesBehind
import com.adriano.lumemusic.ui.KeyboardOkButton
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.access.AccessService
import com.adriano.lumemusic.access.PurchaseService
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.access.AccessState
import com.adriano.lumemusic.access.ActivateResult
import com.adriano.lumemusic.access.Purchase
import com.adriano.lumemusic.access.PurchaseResult
import com.adriano.lumemusic.access.PurchaseOrder
import com.adriano.lumemusic.access.isValidPin
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.GlassButton
import com.adriano.lumemusic.ui.PrismButton
import com.adriano.lumemusic.ui.PrismIcon
import com.adriano.lumemusic.ui.QrMatrix
import com.adriano.lumemusic.ui.UpgradeModel
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import com.adriano.lumemusic.update.UpdateController
import com.adriano.lumemusic.update.UpdatePhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.sin

// ============================================================ Base: overlay de vidro

fun copyToClipboard(ctx: Context, text: String, sensitive: Boolean = false) {
    try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Lume", text)
        if (sensitive && android.os.Build.VERSION.SDK_INT >= 33) clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        cm.setPrimaryClip(clip)
    } catch (_: Exception) {}
}

/**
 * Pop-up/sheet de vidro sobre tudo: fundo escurecido, painel com blur do Haze (Liquid Glass) que entra com mola (escala + fade).
 * [onDismiss] nulo = obrigatório (o botão voltar não fecha). [sheet] ancora embaixo em vez de centralizar.
 */
@Composable
fun GlassOverlay(onDismiss: (() -> Unit)?, sheet: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
    val scrim by animateFloatAsState(if (appear.targetState) 0.58f else 0f, tween(260), label = "scrim")
    BackHandler { onDismiss?.invoke() }
    val closeKeyboard = rememberKeyboardCloser()
    val imeOpen = rememberImeVisible()
    val scroll = rememberScrollState()
    // Com o teclado aberto o painel encolhe: rola até o fim para o campo e o botão principal continuarem visíveis.
    LaunchedEffect(imeOpen) { if (imeOpen) { delay(320); scroll.animateScrollTo(scroll.maxValue) } }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrim)).clickable(remember { MutableInteractionSource() }, null) { if (imeOpen) closeKeyboard() else onDismiss?.invoke() },
        contentAlignment = if (sheet) Alignment.BottomCenter else Alignment.Center,
    ) {
        AnimatedVisibility(
            appear,
            enter = if (sheet) slideInVertically(spring(0.86f, 380f)) { it / 2 } + fadeIn(tween(200)) else scaleIn(spring(0.72f, 420f), 0.86f) + fadeIn(tween(220)),
        ) {
            val shape = RoundedCornerShape(30.dp)
            Column(
                Modifier.statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 14.dp)
                    .widthIn(max = 440.dp).fillMaxWidth()
                    .shadow(24.dp, shape, ambientColor = Color.Black.copy(0.35f), spotColor = Color.Black.copy(0.35f))
                    .glass(shape, blur = true).background(Theme.canvasRaised.copy(alpha = 0.40f))
                    .keyboardDismissing()
                    .verticalScroll(scroll).padding(horizontal = 22.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )
        }
        // (o botão fechar fica dentro do conteúdo: ver CloseRow)
    }
}

@Composable
private fun CloseRow(onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Box(Modifier.size(48.dp).pressable(0.9f) { Haptics.light(); onClose() }.glass(CircleShape), contentAlignment = Alignment.Center) {
            Icon(sf("xmark"), L("Fechar"), tint = Theme.text, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun HeaderIcon(icon: String) {
    Box(Modifier.size(72.dp).glass(CircleShape), contentAlignment = Alignment.Center) { PrismIcon(icon, 36.dp) }
}

@Composable
private fun Title(text: String) = Text(text, style = Theme.font(24f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center)

@Composable
private fun Body(text: String, color: Color = Theme.secondary, size: Float = 15f) =
    Text(text, style = Theme.font(size, color = color), textAlign = TextAlign.Center)

@Composable
private fun ErrorText(text: String?) {
    if (text != null) Text(text, style = Theme.font(14f, FontWeight.Medium, Theme.danger), textAlign = TextAlign.Center)
}

/** Botão de cópia com confirmação "Copiado ✓" por 1,5 s. */
@Composable
private fun CopyButton(title: String, text: String, prism: Boolean = false, sensitive: Boolean = false) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    val label = if (copied) L("Copiado ✓") else title
    if (prism) PrismButton(label, "doc.on.doc") { copyToClipboard(ctx, text, sensitive); copied = true }
    else GlassButton(label, "doc.on.doc") { copyToClipboard(ctx, text, sensitive); copied = true }
}

@Composable
private fun Busy() = CircularProgressIndicator(Modifier.size(26.dp), color = Theme.rose, strokeWidth = 2.5.dp)

// ============================================================ Caixas de código (código, PIN, transferência)

@Composable
fun CodeBoxes(
    value: String, count: Int, onChange: (String) -> Unit, hidden: Boolean = false, numeric: Boolean = false,
    autoFocus: Boolean = false, onDone: () -> Unit = {}, boxHeight: Dp = 56.dp, stripPrefix: String? = null,
    showOkButton: Boolean = true, enabled: Boolean = true,
) {
    val focus = remember { FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val closeKeyboard = rememberKeyboardCloser()
    var focused by remember { mutableStateOf(false) }
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    // Apenas na entrada da etapa. Fechar o teclado não deve reabrir por recomposição.
    LaunchedEffect(autoFocus) {
        if (!autoFocus || !enabled) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { window.isWindowFocused }.first { it }
        androidx.compose.runtime.withFrameNanos { }
        focus.requestFocus()
        androidx.compose.runtime.withFrameNanos { }
        if (focused) keyboard?.show()
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BasicTextField(
            value = value,
            onValueChange = { v ->
                onChange(
                    if (numeric) v.filter { it in '0'..'9' }.take(count)
                    else {
                        var n = AccessService.normalizeCode(v).filter { it.isLetterOrDigit() }
                        if (stripPrefix != null && n.startsWith(stripPrefix) && n.length > count) n = n.removePrefix(stripPrefix)
                        n.take(count)
                    },
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .onFocusChanged { focused = it.isFocused },
            enabled = enabled,
            visualTransformation = if (hidden) androidx.compose.ui.text.input.PasswordVisualTransformation()
                else androidx.compose.ui.text.input.VisualTransformation.None,
            singleLine = true,
            cursorBrush = SolidColor(Color.Transparent),
            textStyle = Theme.font(18f, color = Color.Transparent),
            keyboardOptions = KeyboardOptions(
                capitalization = if (numeric) KeyboardCapitalization.None else KeyboardCapitalization.Characters,
                keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone(); closeKeyboard() }),
            decorationBox = { innerTextField ->
                // O próprio BasicTextField recebe o toque em toda a fileira, mesmo depois de ocultar o teclado.
                Box(Modifier.fillMaxWidth().height(boxHeight), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.fillMaxWidth().graphicsLayer { alpha = 0f }) { innerTextField() }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (count > 6) 5.dp else 8.dp)) {
                        for (i in 0 until count) {
                            val ch = value.getOrNull(i)
                            val active = focused && i == value.length.coerceAtMost(count - 1)
                            Box(
                                Modifier.weight(1f).height(boxHeight).glass(RoundedCornerShape(14.dp))
                                    .then(if (active) Modifier.border(1.5.dp, Theme.prismDiagonal, RoundedCornerShape(14.dp)) else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (ch == null) "" else if (hidden) "●" else ch.toString(),
                                    style = Theme.rounded(if (count > 6) 22f else 26f, FontWeight.Bold, Theme.text),
                                )
                            }
                        }
                    }
                }
            },
        )
    }
    // Botão OK sempre visível enquanto o teclado está aberto: envia se o código está completo, senão só fecha o teclado.
    if (showOkButton && focused) KeyboardOkButton { if (value.length >= count) onDone() }
    }
}

/** Código só para ler (caixas preenchidas). */
@Composable
private fun CodeDisplay(code: String) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 0 until 6) Box(Modifier.weight(1f).height(58.dp).glass(RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                Text(code.getOrNull(i)?.toString() ?: "", style = Theme.rounded(26f, FontWeight.Bold, Theme.text))
            }
        }
    }
}

// ============================================================ QR Code (gerado no aparelho)

@Composable
fun QrCode(text: String, size: Dp = 224.dp) {
    val matrix = remember(text) { QrMatrix.build(text) }
    Canvas(Modifier.size(size).clip(RoundedCornerShape(18.dp)).background(Color.White)) {
        val m = matrix ?: return@Canvas
        val n = m.size
        val quiet = 3
        val total = n + quiet * 2
        val module = floor(this.size.minDimension / total).coerceAtLeast(1f)   // módulos de pixels inteiros: borda nítida
        val off = Offset((this.size.width - module * total) / 2f, (this.size.height - module * total) / 2f)
        for (y in 0 until n) for (x in 0 until n) if (m[y][x]) {
            drawRect(Color.Black, Offset(off.x + (x + quiet) * module, off.y + (y + quiet) * module), Size(module, module))
        }
    }
}

// ============================================================ Boas-vindas

@Composable
fun WelcomeDialog(days: Int, reminder: Boolean) {
    val dayText = if (days == 1) L("1 dia") else L("{0} dias", days)
    GlassOverlay(onDismiss = { UpgradeModel.dismissWelcome() }) {
        HeaderIcon("sparkles")
        Title(if (reminder) (if (days <= 1) L("Seu acesso grátis termina amanhã") else L("Faltam {0} do seu acesso", dayText)) else L("Bem-vindo à Lume ✨"))
        Text(
            if (reminder) L("Garanta o vitalício e continue ouvindo sem limites.") else L("Você tem {0} grátis para curtir tudo.", dayText),
            style = Theme.font(17f, FontWeight.SemiBold, Theme.text), textAlign = TextAlign.Center,
        )
        Body(if (reminder) L("É um pagamento único: sem mensalidade e com todas as atualizações.") else L("Músicas, letras, ondas, vinil e K7 — sem pressa. Se gostar, o vitalício é um pagamento único."))
        Spacer(Modifier.height(2.dp))
        PrismButton(L("Começar a ouvir")) { UpgradeModel.dismissWelcome() }
        GlassButton(L("Quero o vitalício · {0}", UpgradeModel.shortPrice)) { UpgradeModel.openUpgrade() }
    }
}

// ============================================================ Tela de upgrade

@Composable
fun UpgradeSheet() {
    val ctx = LocalContext.current
    val order = UpgradeModel.order
    val close = { UpgradeModel.closeUpgrade() }
    val scope = rememberCoroutineScope()
    // A real window isolates the field from RootScreen.keyboardDismissing. Its
    // automatic bring-into-view scroll must never be interpreted as a dismissal.
    val screen = androidx.compose.ui.platform.LocalConfiguration.current
    // Keep the header stable across IME resizing, and re-evaluate after a rotation.
    val compact = remember(screen.screenWidthDp) { screen.screenHeightDp < 790 }
    InputDialog(onDismiss = close, sheet = true, compact = compact, header = {
        if (compact) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.align(Alignment.CenterStart).size(48.dp), contentAlignment = Alignment.Center) {
                    PrismIcon("sparkles", 26.dp)
                }
                Text(L("Lume Vitalício"), modifier = Modifier.padding(horizontal = 48.dp),
                    style = Theme.font(20f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center)
                CloseRow(close)
            }
        } else CloseRow(close)
    }) {
        val closeIme = rememberKeyboardCloser()
        if (!compact) {
            HeaderIcon("sparkles")
            Title(L("Lume Vitalício"))
        }
        val matchingOrderPrice = order?.takeIf { it.isStripe == (UpgradeModel.selectedMethod == "stripe") }?.amountText?.ifBlank { null }
        Text(com.adriano.lumemusic.access.PurchaseService.localizedPrice(matchingOrderPrice ?: UpgradeModel.activePriceText), style = Theme.rounded(40f, FontWeight.Bold, Theme.text))
        Body(L("pagamento único"), Theme.tertiary, 13f)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
            for (b in listOf(L("Para sempre no seu aparelho"), L("Todas as atualizações"), L("Sem mensalidade"))) {
                Row(Modifier.heightIn(min = if (compact) 24.dp else 30.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrismIcon("checkmark", 18.dp)
                    Text(b, style = Theme.font(16f, FontWeight.Medium, Theme.text))
                }
            }
        }
        if (UpgradeModel.hasBothMethods) {
            Row(
                Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((id, label) in listOf("pix" to L("Pix (Brasil)"), "stripe" to L("Cartão · Google Pay"))) {
                    val active = UpgradeModel.selectedMethod == id
                    val shape = RoundedCornerShape(15.dp)
                    Box(
                        Modifier.weight(1f).heightIn(min = 42.dp).pressable(0.96f) { closeIme(); Haptics.light(); UpgradeModel.selectMethod(id) }
                            .then(if (active) Modifier.clip(shape).background(Theme.prismDiagonal) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, style = Theme.font(13f, FontWeight.SemiBold, if (active) Theme.onPrism else Theme.text), maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }
            }
        }
        fun openCheckout(url: String) {
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
        if (UpgradeModel.selectedMethod == "pix") PixEmailField()
        val url = order?.checkoutUrl
        when {
            UpgradeModel.loading && order == null -> { Spacer(Modifier.height(6.dp)); Busy(); Body(L("Preparando seu pagamento…")) }
            order != null && order.isStripe && url != null -> {
                PrismButton(L("Abrir pagamento (Cartão · Google Pay)"), "creditcard.fill") { Haptics.light(); openCheckout(url) }
                WaitingIndicator()
                Body(L("Conclua o pagamento no navegador e volte para o Lume Music — seu acesso vitalício é liberado sozinho."), Theme.secondary, 14f)
                ErrorText(UpgradeModel.loadError)
            }
            order?.pix != null -> {
                if (url != null) PrismButton(L("Pagar com Pix ou cartão")) { openCheckout(url) }
                PixSection(order, hasCheckout = url != null)
            }
            UpgradeModel.loadError != null -> {
                ErrorText(UpgradeModel.loadError ?: L("Não foi possível preparar o pagamento agora."))
                PrismButton(
                    if (UpgradeModel.selectedMethod == "pix") L("Gerar Pix para pagar") else L("Tentar de novo"),
                    if (UpgradeModel.selectedMethod == "pix") "qrcode" else "arrow.clockwise",
                ) {
                    closeIme()
                    Haptics.light()
                    scope.launch {
                        val o = UpgradeModel.loadOrder()
                        if (o != null && o.isStripe && !o.checkoutUrl.isNullOrBlank()) openCheckout(o.checkoutUrl)
                    }
                }
            }
            UpgradeModel.selectedMethod == "stripe" -> {
                PrismButton(L("Pagar com Cartão ou Google Pay"), "creditcard.fill") {
                    Haptics.light()
                    scope.launch {
                        val o = UpgradeModel.loadOrder("stripe")
                        if (o != null && !o.checkoutUrl.isNullOrBlank()) openCheckout(o.checkoutUrl)
                    }
                }
                Body(L("Pagamento internacional seguro via Cartão ou Google Pay. Assim que confirmar, volte ao app e o vitalício libera na hora."), Theme.secondary, 13.5f)
            }
            else -> {
                PrismButton(L("Gerar Pix para pagar"), "qrcode") { closeIme(); Haptics.light(); scope.launch { UpgradeModel.loadOrder("pix") } }
                Body(L("O recibo e o código serão enviados a esse e-mail após a aprovação do Pix."), Theme.secondary, 13.5f)
            }
        }
    }
}

@Composable
private fun PixEmailField() {
    val closeKeyboard = rememberKeyboardCloser()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(L("E-mail para gerar o Pix"), style = Theme.font(13f, FontWeight.SemiBold, Theme.secondary), modifier = Modifier.padding(start = 4.dp))
        BasicTextField(
            value = UpgradeModel.buyerEmail,
            // Keep composing text and cursor untouched. loadOrder normalizes once on submit.
            onValueChange = { UpgradeModel.buyerEmail = it },
            keyboardActions = KeyboardActions(onDone = { closeKeyboard() }),
            singleLine = true,
            textStyle = Theme.font(15f, FontWeight.Medium, Theme.text),
            cursorBrush = SolidColor(Theme.accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email, imeAction = ImeAction.Done,
                autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                .clip(RoundedCornerShape(14.dp)).background(Theme.canvas)
                .border(1.dp, Theme.text.copy(0.14f), RoundedCornerShape(14.dp)),
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(sf("envelope.fill"), null, tint = Theme.accent, modifier = Modifier.size(18.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (UpgradeModel.buyerEmail.isEmpty()) Text(L("seuemail@exemplo.com"), style = Theme.font(15f, color = Theme.tertiary), maxLines = 1)
                        inner()
                    }
                }
            },
        )
    }
}

@Composable
private fun PixSection(order: PurchaseOrder, hasCheckout: Boolean) {
    val pix = order.pix ?: return
    val automatic = pix.automatic
    // Reveal the complete code and copy control once per order. Never use
    // text focus or keyboard visibility as a reason to scroll the email form.
    val target = remember(order.orderId) { BringIntoViewRequester() }
    var revealed by remember(order.orderId) { mutableStateOf(false) }
    val typing = rememberImeVisible()
    LaunchedEffect(target, typing) {
        if (typing || revealed) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        target.bringIntoView()
        revealed = true
    }
    Column(
        Modifier.fillMaxWidth().bringIntoViewRequester(target),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(if (hasCheckout) L("Ou pague com Pix") else L("Pague com Pix"), style = Theme.font(18f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center)
        QrCode(pix.copiaECola)
        CopyButton(L("Copiar Pix copia e cola"), pix.copiaECola, prism = !hasCheckout)
    }
    if (automatic) {
        val scope = rememberCoroutineScope()
        WaitingIndicator()
        Body(
            if (UpgradeModel.claimState == "review") {
                UpgradeModel.statusMessage ?: L("Pagamento recebido pelo Mercado Pago e em confirmação automática. Assim que liberar, seu acesso ativa sozinho.")
            } else {
                L("Assim que o Pix cair, seu acesso vitalício é liberado sozinho — pode deixar esta tela aberta")
            },
            Theme.secondary,
            14.5f,
        )
        LinkButton(L("Gerar novo código Pix")) { scope.launch { UpgradeModel.resetOrderAndCreate() } }
    } else {
        val key = pix.key
        if (key != null) CopyButton(L("Copiar chave"), key)
        if (UpgradeModel.claimState == "review") {
            WaitingIndicator()
            Text(L("Aguardando confirmação"), style = Theme.font(16f, FontWeight.SemiBold, Theme.text), textAlign = TextAlign.Center)
            Body(UpgradeModel.statusMessage ?: L("Recebemos seu aviso. Assim que o pagamento for confirmado, seu código aparece aqui."), Theme.secondary, 14f)
        } else if (UpgradeModel.claimState == "sending") Busy()
        else GlassButton(L("Já paguei"), "checkmark") { UpgradeModel.claim() }
    }
    ErrorText(UpgradeModel.loadError)
    UpgradeModel.statusMessage?.takeIf { UpgradeModel.claimState != "review" }?.let { Body(it, Theme.secondary, 13.5f) }
}

/** Três pontos pulsando em sequência (espera pelo Pix). */
@Composable
private fun WaitingIndicator() {
    val t = rememberInfiniteTransition(label = "wait")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "p")
    Row(Modifier.height(24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until 3) {
            val s = 0.55f + 0.45f * (0.5f + 0.5f * sin((phase * 2f - i * 0.33f) * Math.PI.toFloat()))
            Box(Modifier.size(10.dp).graphicsLayer { scaleX = s; scaleY = s; alpha = s }.background(Theme.prismDiagonal, CircleShape))
        }
    }
}


// ============================================================ Pagamento confirmado

@Composable
fun PaidDialog() {
    val code = UpgradeModel.paidCode ?: return
    val phase = UpgradeModel.paidPhase
    GlassOverlay(onDismiss = null) {
        Confetti()
        HeaderIcon("checkmark.seal.fill")
        Title(L("Pagamento confirmado!"))
        when (phase) {
            "done" -> {
                Text(L("Acesso vitalício ✨ Obrigado por comprar!"), style = Theme.font(17f, FontWeight.SemiBold, Theme.text), textAlign = TextAlign.Center)
                Body(L("Seu código vitalício:"))
                CodeDisplay(code)
                UpgradeModel.paidOrder?.let { Text(L("Pedido {0}", it), style = Theme.rounded(17f, FontWeight.Bold, Theme.text)) }
                CopyButton(L("Copiar código"), code, sensitive = true)
                Body(L("Guarde o número do pedido e o seu PIN: com eles você recupera a conta em outro celular. O número também aparece no comprovante do seu Pix."), Theme.secondary, 13.5f)
                PrismButton(L("Continuar")) { UpgradeModel.finishPaid() }
            }
            "error", "denied" -> {
                Body(L("Seu código vitalício:"))
                CodeDisplay(code)
                ErrorText(UpgradeModel.paidError)
                if (phase == "error") PrismButton(L("Tentar de novo")) { UpgradeModel.activatePaid() }
                else GlassButton(L("Fechar")) { UpgradeModel.finishPaid() }
            }
            else -> { Busy(); Body(L("Liberando seu acesso vitalício…")) }
        }
    }
}

/** Confete leve: partículas caem e somem em ~3 s. */
@Composable
private fun Confetti() {
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    val p by animateFloatAsState(if (started) 1f else 0f, tween(3200, easing = LinearEasing), label = "confetti")
    val colors = Theme.prismColors + Theme.mint
    Canvas(Modifier.fillMaxWidth().height(0.dp)) {
        val rnd = java.util.Random(7)
        for (i in 0 until 34) {
            val x = rnd.nextFloat() * size.width
            val speed = 0.7f + rnd.nextFloat() * 0.8f
            val y = -20f + (p * speed) * 560.dp.toPx() * 0.6f
            val a = (1f - p).coerceIn(0f, 1f)
            drawRect(colors[i % colors.size].copy(alpha = a), Offset(x + sin(p * 6f + i) * 14f, y), Size(6.dp.toPx(), 9.dp.toPx()))
        }
    }
}

// ============================================================ PIN de recuperação

/**
 * A janela do Pix e do PIN tem foco próprio. Os gestos e a rolagem da tela principal não podem
 * dispensar seu teclado. O rodapé permanece acima do IME, mesmo em telas baixas.
 */
@Composable
private fun InputDialog(
    onDismiss: (() -> Unit)?,
    sheet: Boolean = false,
    compact: Boolean = false,
    header: @Composable () -> Unit = {},
    actions: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = { onDismiss?.invoke() },
        properties = DialogProperties(
            dismissOnBackPress = onDismiss != null,
            dismissOnClickOutside = onDismiss != null,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        if (sheet) {
            // A sibling behind the form handles taps on the backdrop only.
            val close = rememberKeyboardCloser()
            val typing = rememberImeVisible()
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {
                if (typing) close() else onDismiss?.invoke()
            })
        }
        Box(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp),
            contentAlignment = if (sheet) Alignment.BottomCenter else Alignment.Center,
        ) {
            val shape = RoundedCornerShape(30.dp)
            Column(
                Modifier.widthIn(max = 440.dp).fillMaxWidth().shadow(24.dp, shape)
                    .clip(shape).background(Theme.canvasRaised)
                    .then(if (sheet) Modifier.blockTouchesBehind() else Modifier).padding(if (compact) 18.dp else 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
            ) {
                header()
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
                    content = content,
                )
                actions()
            }
        }
    }
}

/** Campo de texto de vidro (resposta de recuperação, número do pedido…). */
@Composable
private fun GlassField(value: String, onChange: (String) -> Unit, placeholder: String, maxLen: Int = 80, keyboard: KeyboardType = KeyboardType.Text, onDone: () -> Unit = {}) {
    val closeKeyboard = rememberKeyboardCloser()
    BasicTextField(
        value, { onChange(it.take(maxLen)) }, singleLine = true,
        textStyle = Theme.font(17f, FontWeight.Medium, Theme.text), cursorBrush = SolidColor(Theme.rose),
        visualTransformation = if (keyboard == KeyboardType.NumberPassword) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { closeKeyboard(); onDone() }),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { innerTextField ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).glass(RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, style = Theme.font(17f, color = Theme.tertiary))
                innerTextField()
            }
        },
    )
}

/** Texto-botão discreto ("Esqueci meu PIN"). */
@Composable
private fun LinkButton(text: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).pressable(0.97f) { Haptics.light(); onClick() }, contentAlignment = Alignment.Center) {
        Text(text, style = Theme.font(14.5f, FontWeight.SemiBold, Theme.accent), textAlign = TextAlign.Center)
    }
}

/** Lista das perguntas de recuperação (uma marcada). */
@Composable
private fun QuestionPicker(selected: String, onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (q in PurchaseService.RECOVERY_QUESTIONS) {
            val on = q == selected
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).pressable(0.98f) { Haptics.selection(); onSelect(q) }
                    .then(if (on) Modifier.clip(shape).background(Theme.prismDiagonal) else Modifier.glass(shape)).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(L(q), style = Theme.font(14.5f, if (on) FontWeight.SemiBold else FontWeight.Medium, if (on) Theme.onPrism else Theme.text), modifier = Modifier.weight(1f))
                if (on) Icon(sf("checkmark"), null, tint = Theme.onPrism, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * Criar / trocar PIN. Modos de [UpgradeModel.pinMode]:
 * "create" (obrigatório, depois da compra), "change" (Ajustes › Trocar PIN), "reset" (depois de acertar a pergunta em "Esqueci meu PIN":
 * só o PIN novo, a pergunta continua) e "question" (usuário antigo cadastra só a pergunta, confirmando o PIN atual).
 * Passos: 0 PIN → 1 confirmar → 2 pergunta de recuperação.
 */
@Composable
fun PinScreen() {
    val mode = UpgradeModel.pinMode ?: return
    val mandatory = mode == "create"
    val svc = Purchase.service
    val reset = mode == "reset"
    val questionOnly = mode == "question"
    val hadQuestion = remember { svc.recoveryQuestion() }
    var step by remember { mutableStateOf(0) }
    var first by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var question by remember { mutableStateOf(hadQuestion ?: PurchaseService.RECOVERY_QUESTIONS[0]) }
    var answer by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun save(pinToSave: String) {
        if (busy) return
        // Trocar PIN de quem já tem pergunta: resposta vazia mantém a antiga (nem manda os campos).
        val keepOld = mode == "change" && hadQuestion != null && answer.isBlank() && question == hadQuestion
        val wantsQuestion = !reset && !keepOld
        if (wantsQuestion && answer.isBlank()) { error = L("Escreva a sua resposta."); return }
        if (wantsQuestion && answer.trim().length > 80) { error = L("A resposta pode ter até 80 caracteres."); return }
        busy = true; error = null
        scope.launch {
            try {
                if (UpgradeModel.debugFake) { delay(500); done = true; return@launch }
                when (val r = if (wantsQuestion) svc.setPin(pinToSave, question, answer) else svc.setPin(pinToSave)) {
                    is PurchaseResult.Ok -> done = true
                    is PurchaseResult.Err -> error = r.message
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                error = L("Sem conexão. Verifique a internet e tente de novo.")
            } finally {
                busy = false
            }
        }
    }

    fun advance(closeKeyboard: () -> Unit) {
        if (busy) return
        if (!isValidPin(pin)) { error = L("O PIN tem 6 números."); return }
        if (questionOnly) {
            // O PIN atual NÃO pode mudar aqui: só segue se for o PIN que este aparelho conhece.
            if (svc.verifyLocalPin(pin) != true) { error = L("PIN incorreto."); pin = ""; return }
            closeKeyboard()
            first = pin; pin = ""; step = 2; error = null; return
        }
        if (step == 0) { first = pin; pin = ""; step = 1; error = null; return }
        if (pin != first) { error = L("Os PINs não são iguais. Tente de novo."); pin = ""; first = ""; step = 0; return }
        closeKeyboard()
        if (reset) { save(first); return }
        step = 2; error = null
    }
    InputDialog(
        onDismiss = if (mandatory) null else ({ UpgradeModel.pinMode = null }),
        actions = {
            if (!done && step == 2) {
                val closeKeyboard = rememberKeyboardCloser()
                if (busy) Busy() else PrismButton(if (questionOnly) L("Salvar pergunta") else L("Salvar PIN")) {
                    closeKeyboard()
                    save(first)
                }
            }
        },
    ) {
        val closeKeyboard = rememberKeyboardCloser()
        if (!mandatory) CloseRow { UpgradeModel.pinMode = null }
        HeaderIcon("lock.fill")
        if (done) {
            Title(if (questionOnly) L("Pergunta de recuperação salva") else L("PIN criado ✨"))
            Body(if (questionOnly) L("Se um dia você esquecer o PIN, é só responder esta pergunta para criar um novo.") else L("Guarde seu PIN em um lugar seguro. Você vai usar o código vitalício + PIN se perder o aparelho."))
            PrismButton(L("Pronto")) { UpgradeModel.pinMode = null }
        } else if (step == 2) {
            Title(L("Pergunta de recuperação"))
            Body(L("Se um dia você esquecer o PIN, é só responder esta pergunta para criar um novo."))
            QuestionPicker(question) { question = it; error = null }
            GlassField(answer, { answer = it; error = null }, L("Sua resposta"))
            Text(L("Não importa se usar maiúsculas, minúsculas ou acentos."), style = Theme.font(12.5f, color = Theme.tertiary), textAlign = TextAlign.Center)
            ErrorText(error)
            if (mandatory) LinkButton(L("Criar depois")) { UpgradeModel.pinMode = null }
        } else {
            when {
                questionOnly -> { Title(L("Digite seu PIN")); Body(L("Digite o seu PIN atual para cadastrar a pergunta de recuperação.")) }
                step == 1 -> { Title(L("Crie um PIN para proteger seu código")); Body(L("Digite o PIN de novo para confirmar")) }
                reset -> { Title(L("Crie um novo PIN")); Body(L("6 números. Com ele você traz sua conta vitalícia para outro celular se perder este.")) }
                else -> {
                    Title(L("Crie um PIN para proteger seu código"))
                    Body(L("Seu código vitalício é a chave da sua compra. Para ninguém ver esse código sem você deixar, o app pede este PIN de 6 números sempre que você tocar em “Ver meu código”. Ele também serve para levar sua conta para outro celular."))
                }
            }
            CodeBoxes(pin, 6, { pin = it; error = null }, hidden = true, numeric = true, autoFocus = true, onDone = { advance(closeKeyboard) })
            ErrorText(error)
            if (busy) Busy() else PrismButton(L("Continuar")) { advance(closeKeyboard) }
            if (mandatory) LinkButton(L("Criar depois")) { UpgradeModel.pinMode = null }
        }
    }
}

// ============================================================ Esqueci meu PIN

/**
 * Recuperação pelo painel (pergunta + resposta + PIN novo). Serve ao "Esqueci meu PIN" deste celular (sem pergunta local)
 * e ao de OUTRO celular (pede o número do pedido). [onSuccess] recebe o PIN novo e a identificação usada.
 */
@Composable
private fun PinRecoveryDialog(
    activeDevice: Boolean, prefill: String, askId: Boolean,
    onSuccess: (newPin: String, order: String?, code: String?, question: String, answer: String) -> Unit, onClose: () -> Unit,
) {
    val svc = Purchase.service
    var step by remember { mutableStateOf(if (askId) "id" else "lookup") }
    var idText by remember { mutableStateOf(prefill) }
    var order by remember { mutableStateOf(if (askId) null else Access.service.lifetimeOrder()) }
    var code by remember { mutableStateOf(if (askId || Access.service.lifetimeOrder() != null) null else Access.service.lifetimeCode()) }
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun lookup() {
        busy = true; error = null
        scope.launch {
            try {
                if (UpgradeModel.debugFake) { delay(300); step = "none"; return@launch }
                if (order == null && code == null) { step = "none"; return@launch }
                when (val r = svc.fetchRecoveryQuestion(order, code)) {
                    is PurchaseResult.Ok -> { question = r.value; step = "answer" }
                    is PurchaseResult.Err -> if (r.error == "no_recovery" || r.error == "no_route") step = "none" else { error = r.message; step = if (askId) "id" else "retry" }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                error = L("Sem conexão. Verifique a internet e tente de novo.")
                step = if (askId) "id" else "retry"
            } finally {
                busy = false
            }
        }
    }
    fun submitId() {
        if (busy) return
        val parsed = AccessService.parseRestoreInput(idText)
        if (parsed == null) { error = L("Digite o código vitalício (6 caracteres) ou o número do pedido (LM-XXXXXX)."); return }
        code = parsed.first; order = parsed.second
        lookup()
    }
    fun finish() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try {
                if (UpgradeModel.debugFake) { delay(300); onSuccess(first, order, code, question, answer); return@launch }
                when (val r = svc.recoverPin(order, code, answer, first)) {
                    is PurchaseResult.Ok -> onSuccess(first, order, code, question, answer)
                    is PurchaseResult.Err -> {
                        if (r.error == "no_route" || r.error == "no_recovery") step = "none"
                        else { error = r.message; pin = ""; first = ""; if (r.error == "wrong_answer" || r.error == "locked") { answer = ""; step = "answer" } else step = "pin" }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                error = L("Sem conexão. Verifique a internet e tente de novo.")
            } finally {
                busy = false
            }
        }
    }
    fun advancePin() {
        if (busy) return
        if (!isValidPin(pin)) error = L("O PIN tem 6 números.")
        else if (first.isEmpty()) { first = pin; pin = "" }
        else if (pin != first) { error = L("Os PINs não são iguais. Tente de novo."); pin = ""; first = "" }
        else finish()
    }
    LaunchedEffect(Unit) { if (!askId) lookup() }
    InputDialog(
        onDismiss = onClose,
        actions = {
            if (step == "answer") {
                val closeKeyboard = rememberKeyboardCloser()
                PrismButton(L("Continuar")) {
                    if (answer.isBlank()) error = L("Escreva a sua resposta.")
                    else { closeKeyboard(); step = "pin"; error = null }
                }
            }
        },
    ) {
        CloseRow(onClose)
        HeaderIcon("lock.fill")
        when (step) {
            "id" -> {
                Title(L("Esqueci meu PIN"))
                Body(L("Digite o código vitalício (6 caracteres) ou o número do pedido (LM-XXXXXX)."), Theme.secondary, 14f)
                GlassField(idText, { idText = it.uppercase(); error = null }, L("Número do pedido"), maxLen = 14, onDone = { submitId() })
                ErrorText(error)
                if (busy) Busy() else PrismButton(L("Continuar")) { submitId() }
            }
            "lookup" -> { Title(L("Esqueci meu PIN")); Busy() }
            "retry" -> { Title(L("Esqueci meu PIN")); ErrorText(error); GlassButton(L("Tentar de novo"), "arrow.clockwise") { step = "lookup"; lookup() } }
            "answer" -> {
                Title(L("Pergunta de recuperação"))
                Body(L(question))
                GlassField(answer, { answer = it; error = null }, L("Sua resposta"))
                ErrorText(error)
            }
            "pin" -> {
                Title(L("Crie um novo PIN"))
                Body(if (first.isEmpty()) L("6 números. Com ele você traz sua conta vitalícia para outro celular se perder este.") else L("Digite o PIN de novo para confirmar"))
                CodeBoxes(pin, 6, { pin = it; error = null }, hidden = true, numeric = true, autoFocus = true, onDone = { advancePin() })
                ErrorText(error)
                if (busy) Busy() else PrismButton(if (first.isEmpty()) L("Continuar") else L("Salvar PIN")) { advancePin() }
            }
            else -> {
                Title(L("Esqueci meu PIN"))
                if (activeDevice) {
                    Body(L("Esta conta ainda não tem pergunta de recuperação. Como você está com o acesso ativo neste celular, pode criar um PIN novo agora."))
                    PrismButton(L("Criar PIN novo")) { onClose(); UpgradeModel.pinMode = "change" }
                } else {
                    Body(L("Para recuperar sem o PIN, gere um código de transferência no celular antigo (Ajustes › Acesso › Transferir) ou fale com o suporte."))
                    GlassButton(L("Fechar")) { onClose() }
                }
            }
        }
    }
}

/** "Esqueci meu PIN" no mesmo celular (acesso ativo): pergunta salva aqui → confere local; senão pergunta ao painel. */
@Composable
fun ForgotPinDialog() {
    val close = { UpgradeModel.showForgotPin = false }
    val svc = Purchase.service
    val local = remember { svc.recoveryQuestion() }
    if (local == null) {
        PinRecoveryDialog(activeDevice = true, prefill = "", askId = false, onClose = close, onSuccess = { newPin, _, _, q, a ->
            svc.rememberPinLocally(newPin)
            svc.rememberRecoveryLocally(q, a)
            close()
            AppModel.showToast(L("PIN criado ✨"))
        })
        return
    }
    var answer by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun confirm() {
        when (svc.checkRecoveryAnswer(answer)) {
            PurchaseService.AnswerCheck.Correct -> { close(); UpgradeModel.pinMode = "reset" }
            is PurchaseService.AnswerCheck.Locked -> { error = L("Muitas tentativas. Tente de novo em 15 minutos."); answer = "" }
            else -> { error = L("Resposta incorreta."); answer = "" }
        }
    }
    InputDialog(
        onDismiss = close,
        actions = {
            val closeKeyboard = rememberKeyboardCloser()
            PrismButton(L("Confirmar")) { closeKeyboard(); confirm() }
        },
    ) {
        CloseRow(close)
        HeaderIcon("lock.fill")
        Title(L("Pergunta de recuperação"))
        Body(L(local))
        GlassField(answer, { answer = it; error = null }, L("Sua resposta"))
        ErrorText(error)
    }
}

// ============================================================ Transferência (aparelho antigo)

@Composable
fun TransferDialog() {
    val close = { UpgradeModel.showTransfer = false }
    var code by remember { mutableStateOf<String?>(null) }
    var expires by remember { mutableLongStateOf(0L) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var generation by remember { mutableStateOf(0) }
    LaunchedEffect(generation) {
        loading = true; error = null; code = null
        if (UpgradeModel.debugFake) { delay(400); code = "K7M2P9QX"; expires = System.currentTimeMillis() + 15 * 60_000L }
        else when (val r = Purchase.service.transferCode()) {
            is PurchaseResult.Ok -> { code = r.value.code; expires = r.value.expiresAt }
            is PurchaseResult.Err -> error = r.message
        }
        loading = false
    }
    LaunchedEffect(code) { while (code != null) { now = System.currentTimeMillis(); delay(1000) } }
    val left = ((expires - now) / 1000).coerceAtLeast(0)
    GlassOverlay(onDismiss = close) {
        CloseRow(close)
        HeaderIcon("arrow.left.arrow.right")
        Title(L("Transferir para outro aparelho"))
        when {
            loading -> { Busy(); Body(L("Gerando seu código…")) }
            code != null && left > 0 -> {
                Body(L("No aparelho novo, abra a Lume › Já sou vitalício › Tenho um código de transferência e digite:"))
                Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                    Text(code!!.chunked(4).joinToString("  "), style = Theme.rounded(34f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center)
                }
                Text(L("Vale por {0} · uso único", "%d:%02d".format(left / 60, left % 60)), style = Theme.font(14f, FontWeight.SemiBold, Theme.secondary))
                CopyButton(L("Copiar"), code!!, prism = true, sensitive = true)
                Body(L("Ao usar o código, este aparelho deixa de ter o vitalício."), Theme.tertiary, 12.5f)
            }
            code != null -> { Body(L("O código expirou.")); PrismButton(L("Gerar novo código")) { generation++ } }
            else -> { ErrorText(error); GlassButton(L("Tentar de novo"), "arrow.clockwise") { generation++ } }
        }
    }
}

// ============================================================ Já sou vitalício (aparelho novo)

@Composable
fun RecoverSheet() {
    val close = { UpgradeModel.showRecover = false }
    var mode by remember { mutableStateOf(0) }
    var tcode by remember { mutableStateOf("") }
    var code by remember { mutableStateOf(Access.service.lifetimeCode() ?: "") }
    var pin by remember { mutableStateOf("") }
    var orderText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf<com.adriano.lumemusic.access.AccessInfo?>(null) }
    var showForgot by remember { mutableStateOf(false) }
    var recoveredQa by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (busy) return
        busy = true; error = null
        val usedMode = mode
        val usedPin = pin
        val qa = recoveredQa
        scope.launch {
            try {
                val r = when (usedMode) {
                    0 -> Access.service.transferWithCode(tcode)
                    1 -> Access.service.transferWithPin(code, usedPin)
                    else -> Access.service.transferWithOrder(orderText, usedPin)
                }
                when (r) {
                    is ActivateResult.Success -> {
                        if (usedMode != 0 && isValidPin(usedPin)) Purchase.service.rememberPinLocally(usedPin)
                        if (qa != null) Purchase.service.rememberRecoveryLocally(qa.first, qa.second)
                        success = r.info
                    }
                    is ActivateResult.Failure -> error = r.message
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                error = L("Sem conexão. Verifique a internet e tente de novo.")
            } finally {
                busy = false
            }
        }
    }
    val info = success
    InputDialog(
        onDismiss = close,
        actions = {
            if (info != null) {
                PrismButton(L("Continuar")) { close() }
            } else {
                ErrorText(error)
                if (busy) Busy() else PrismButton(L("Trazer minha conta")) { submit() }
                if (mode != 0) LinkButton(L("Esqueci meu PIN")) { showForgot = true }
            }
        },
    ) {
        CloseRow(close)
        if (info != null) {
            HeaderIcon("checkmark.seal.fill")
            Text(info.successMessage(), style = Theme.font(22f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center)
            Body(L("Sua conta Lume Vitalício está neste aparelho."))
        } else {
            HeaderIcon("key.fill")
            Title(L("Já sou vitalício"))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((i, label) in listOf(L("Código de transferência"), L("Código + PIN"), L("Esqueci meu código")).withIndex()) {
                    val active = mode == i
                    val shape = RoundedCornerShape(50)
                    Box(
                        Modifier.weight(1f).heightIn(min = 52.dp).pressable(0.96f) { mode = i; error = null }
                            .then(if (active) Modifier.clip(shape).background(Theme.prismDiagonal) else Modifier.glass(shape)),
                        contentAlignment = Alignment.Center,
                    ) { Text(label, style = Theme.font(12f, FontWeight.SemiBold, if (active) Theme.onPrism else Theme.text), maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 6.dp)) }
                }
            }
            if (mode == 0) {
                Body(L("No aparelho antigo: Ajustes › Seu acesso › Transferir para outro aparelho. Digite o código de 8 caracteres que aparecer."), Theme.secondary, 14f)
                CodeBoxes(tcode, 8, { tcode = it; error = null }, autoFocus = true, onDone = { submit() }, showOkButton = false)
            } else if (mode == 2) {
                Body(L("Perdeu o código? Digite o número do pedido (aparece no comprovante do Pix) e o PIN de recuperação."), Theme.secondary, 14f)
                Text(L("Número do pedido"), style = Theme.font(12.5f, FontWeight.SemiBold, Theme.secondary))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("LM-", style = Theme.rounded(24f, FontWeight.Bold, Theme.text))
                    Box(Modifier.weight(1f)) { CodeBoxes(orderText, 6, { orderText = it; error = null }, autoFocus = true, stripPrefix = "LM", showOkButton = false) }
                }
                Text(L("PIN de recuperação"), style = Theme.font(12.5f, FontWeight.SemiBold, Theme.secondary))
                CodeBoxes(pin, 6, { pin = it; error = null }, hidden = true, numeric = true, onDone = { submit() }, showOkButton = false)
                Body(L("Isso desconecta a Lume do outro aparelho."), Theme.tertiary, 12.5f)
            } else {
                Body(L("Perdeu o aparelho antigo? Digite seu código vitalício e o PIN de recuperação."), Theme.secondary, 14f)
                Text(L("Código vitalício"), style = Theme.font(12.5f, FontWeight.SemiBold, Theme.secondary))
                CodeBoxes(code, 6, { code = it; error = null }, autoFocus = code.isEmpty(), showOkButton = false)
                Text(L("PIN de recuperação"), style = Theme.font(12.5f, FontWeight.SemiBold, Theme.secondary))
                CodeBoxes(pin, 6, { pin = it; error = null }, hidden = true, numeric = true, autoFocus = code.length == 6, onDone = { submit() }, showOkButton = false)
            }
        }
    }
    if (showForgot) PinRecoveryDialog(
        activeDevice = false, askId = true, prefill = if (mode == 2) (if (orderText.isBlank()) "" else "LM-$orderText") else code,
        onClose = { showForgot = false },
        onSuccess = { newPin, o, c, q, a ->
            showForgot = false
            pin = newPin
            recoveredQa = q to a
            // Em seguida faz a transferência que já existe, agora com o PIN novo.
            if (o != null) { orderText = o.removePrefix("LM-"); mode = 2 } else if (c != null) { code = c; mode = 1 }
            submit()
        },
    )
}

// ============================================================ Ver meu código (PIN)

@Composable
fun RevealCodeDialog() {
    val close = { UpgradeModel.showReveal = false }
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val hideInput = rememberKeyboardCloser()
    fun submit() {
        if (busy) return
        if (!isValidPin(pin)) { error = L("O PIN tem 6 números."); return }
        hideInput()
        busy = true; error = null
        val typed = pin
        scope.launch {
            try {
                if (UpgradeModel.debugFake) { delay(400); UpgradeModel.revealed = "AB12CD" to "LM-7K3Q9X"; close(); return@launch }
                when (val r = Purchase.service.revealCode(typed)) {
                    is PurchaseResult.Ok -> { UpgradeModel.revealed = r.value; close() }
                    is PurchaseResult.Err -> { error = r.message; pin = "" }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                error = L("Sem conexão. Verifique a internet e tente de novo.")
            } finally {
                busy = false
            }
        }
    }
    InputDialog(onDismiss = close, header = { CloseRow(close) }) {
        HeaderIcon("lock.fill")
        Title(L("Digite seu PIN"))
        Body(L("Para ver seu código vitalício, digite o PIN de 6 números que você criou."))
        CodeBoxes(pin, 6, { pin = it; error = null }, hidden = true, numeric = true, autoFocus = true, enabled = !busy, onDone = { submit() })
        ErrorText(error)
        if (busy) Busy() else PrismButton(L("Mostrar")) { submit() }
        LinkButton(L("Esqueci meu PIN")) { close(); UpgradeModel.showForgotPin = true }
    }
}

// ============================================================ Tenho um código / Restaurar compra

@Composable
fun CodeEntryDialog() {
    val close = { UpgradeModel.showCodeEntry = false }
    var info by remember { mutableStateOf<com.adriano.lumemusic.access.AccessInfo?>(null) }
    InputDialog(onDismiss = close, header = { CloseRow(close) }) {
        val i = info
        if (i != null) {
            AccessSuccessView(i, L("Continuar")) { close(); UpgradeModel.onActivated(i) }
        } else {
            AccessCodeEntry(L("Tenho um código"), L("Digite o código que você recebeu."), L("Ativar"), autoFocus = true) { info = it }
        }
    }
}

@Composable
fun RestoreDialog() {
    val close = { UpgradeModel.showRestore = false }
    var text by remember { mutableStateOf(Access.service.lifetimeCode() ?: Access.service.lifetimeOrder() ?: "") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf<com.adriano.lumemusic.access.AccessInfo?>(null) }
    val scope = rememberCoroutineScope()
    val closeKeyboard = rememberKeyboardCloser()
    fun submit() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try {
                when (val r = Purchase.service.restore(text)) {
                    is ActivateResult.Success -> ok = r.info
                    is ActivateResult.Failure -> error = r.message
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                error = L("Sem conexão. Verifique a internet e tente de novo.")
            } finally {
                busy = false
            }
        }
    }
    InputDialog(onDismiss = close, header = { CloseRow(close) }) {
        val info = ok
        if (info != null) {
            HeaderIcon("checkmark.seal.fill")
            Text(info.successMessage(), style = Theme.font(22f, FontWeight.Bold, Theme.text), textAlign = TextAlign.Center)
            PrismButton(L("Continuar")) { close() }
        } else {
            HeaderIcon("arrow.counterclockwise")
            Title(L("Restaurar compra"))
            EmailRecoveryButton()
            Body(L("Digite o código vitalício ou o número do pedido (LM-XXXXXX). Funciona neste aparelho; para trazer a conta de outro, use Já sou vitalício."), Theme.secondary, 14f)
            BasicTextField(
                text, { text = it.uppercase().take(12); error = null }, singleLine = true,
                textStyle = Theme.rounded(20f, FontWeight.Bold, Theme.text), cursorBrush = SolidColor(Theme.rose),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { closeKeyboard(); submit() }),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).glass(RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 14.dp),
            )
            ErrorText(error)
            KeyboardOkButton { if (text.isNotBlank()) submit() }
            if (busy) Busy() else PrismButton(L("Restaurar")) { submit() }
            GlassButton(L("Já sou vitalício em outro aparelho")) { close(); UpgradeModel.showRecover = true }
        }
    }
}

// ============================================================ Atualização

@Composable
fun UpdateDialog() {
    val info = UpdateController.available ?: return
    val ctx = LocalContext.current
    val phase = UpdateController.phase
    GlassOverlay(onDismiss = if (info.mandatory || phase == UpdatePhase.Downloading) null else ({ UpdateController.later() })) {
        HeaderIcon("system.update")
        Title(L("Nova versão {0} disponível", info.versionName))
        if (info.notes.isNotBlank()) {
            Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).glass(RoundedCornerShape(18.dp)).verticalScroll(rememberScrollState()).padding(14.dp)) {
                Text(info.notes.trim(), style = Theme.font(14f, color = Theme.text))
            }
        }
        when (phase) {
            UpdatePhase.Downloading -> {
                val p = UpdateController.progress
                val got = UpdateController.downloadedBytes
                val total = UpdateController.totalBytes
                fun fmtMb(bytes: Long) = String.format(com.adriano.lumemusic.i18n.Lang.locale(), "%.1f MB", bytes / 1_048_576.0)
                Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Theme.fillStrong)) {
                    Box(Modifier.fillMaxWidth(if (total > 0) p.coerceIn(0.03f, 1f) else 0.35f).fillMaxSize().background(Theme.prismHorizontal))
                }
                val label = if (total > 0) L("Baixando… {0}% · {1} / {2}", (p * 100).toInt(), fmtMb(got), fmtMb(total)) else L("Baixando… {0}", fmtMb(got))
                Body(label, Theme.secondary, 14f)
            }
            UpdatePhase.NeedPermission -> {
                Body(L("Libere \"Instalar apps desconhecidos\" para a Lume nas configurações que abriram. Ao voltar, a atualização continua sozinha."), Theme.secondary, 14f)
                PrismButton(L("Abrir configurações")) { UpdateController.start(ctx) }
            }
            else -> {
                ErrorText(UpdateController.error)
                if (phase != UpdatePhase.Error) {
                    Body(L("O download e a instalação acontecem direto por aqui, sem perder suas playlists."), Theme.tertiary, 12.5f)
                }
                PrismButton(if (phase == UpdatePhase.Error) L("Tentar de novo") else L("Atualizar agora")) { UpdateController.start(ctx) }
                if (phase == UpdatePhase.Error) {
                    GlassButton(L("Baixar pelo navegador")) { UpdateController.openInBrowser(ctx) }
                }
            }
        }
        if (!info.mandatory && phase != UpdatePhase.Downloading) GlassButton(L("Depois")) { UpdateController.later() }
    }
}

// ============================================================ Host global

/** Fica sobre tudo no RootScreen: polling do pedido, lembretes de prazo e todos os pop-ups. */
@Composable
fun UpgradeHost(onboarding: Boolean) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by Access.service.state.collectAsState()
    val blocked = onboarding || state is AccessState.Locked

    LaunchedEffect(Unit) { UpgradeModel.init() }

    // Auto-checagem de pedidos pagos + polling do pedido pendente em primeiro plano (retoma ao voltar do banco/Stripe!).
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            UpdateController.resume(ctx)
            UpgradeModel.checkPaidOrderForDevice(force = true)
            var waited = 0L
            while (true) {
                delay(1000); waited += 1000
                if (waited >= UpgradeModel.pollDelayMs()) { waited = 0; if (UpgradeModel.hasPending()) UpgradeModel.pollOnce() }
            }
        }
    }
    // Lembretes de 3 e 1 dia.
    LaunchedEffect(state, blocked) {
        if (blocked) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { (state as? AccessState.Active)?.info?.let { UpgradeModel.checkMilestones(it) } }
    }

    // Verifica oferta especial de testador beta (tanto durante o teste quanto no portão expirado).
    LaunchedEffect(onboarding, state) {
        if (onboarding) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            UpgradeModel.checkBetaOffer(state is AccessState.Locked)
        }
    }

    val anyOther = UpgradeModel.welcomeDays != null || UpgradeModel.showUpgrade || UpgradeModel.paidCode != null || UpgradeModel.pinMode != null ||
        UpgradeModel.showReveal || UpgradeModel.showForgotPin || UpgradeModel.showTransfer || UpgradeModel.showRecover || UpgradeModel.showRestore || UpgradeModel.showCodeEntry ||
        UpgradeModel.showBetaPopup
    val lifetime = (state as? AccessState.Active)?.info?.takeIf { it.lifetime }
    val mayOffer = !blocked && !anyOther && !UpgradeModel.gateSuccessVisible && UpdateController.available == null
    var emailPrompt by remember(lifetime?.code) { mutableStateOf(false) }
    LaunchedEffect(mayOffer, lifetime?.code) {
        val code = lifetime?.code ?: return@LaunchedEffect
        if (!mayOffer || Purchase.service.mailOffered(code)) return@LaunchedEffect
        delay(750)
        if (!TermsConsent.isAccepted(ctx)) return@LaunchedEffect
        val result = Purchase.service.recoveryMail("status")
        if (result is PurchaseResult.Ok) {
            emailPrompt = !result.value.verified
            Purchase.service.markMailOffered(code)
        }
    }
    if (emailPrompt && mayOffer) EmailRecoveryDialog(true, true) { emailPrompt = false }
    if (!blocked && !anyOther && UpdateController.available != null) UpdateDialog()
    UpgradeModel.welcomeDays?.let { if (!blocked) WelcomeDialog(it, UpgradeModel.welcomeReminder) }
    if (!onboarding && UpgradeModel.showBetaPopup && (!blocked || UpgradeModel.betaPopupIsExpiry)) BetaOfferDialog()
    if (UpgradeModel.showUpgrade) UpgradeSheet()
    if (UpgradeModel.showCodeEntry) CodeEntryDialog()
    if (UpgradeModel.showRestore) RestoreDialog()
    if (UpgradeModel.showReveal) RevealCodeDialog()
    if (UpgradeModel.showForgotPin) ForgotPinDialog()
    if (UpgradeModel.showRecover) RecoverSheet()
    if (UpgradeModel.showTransfer) TransferDialog()
    if (UpgradeModel.paidCode != null) PaidDialog()
    if (UpgradeModel.pinMode != null) PinScreen()
}

@Composable
private fun BetaOfferDialog() {
    val offer = UpgradeModel.betaOffer ?: return
    val isExpiry = UpgradeModel.betaPopupIsExpiry
    var confirmDecline by remember(offer.noticeId, isExpiry) { mutableStateOf(false) }
    val specialPrice = PurchaseService.localizedPrice(PurchaseService.shortPrice(offer.priceText), short = true)
    val regularPrice = PurchaseService.localizedPrice(PurchaseService.shortPrice(offer.regularPriceText), short = true)
    val bodyText = if (isExpiry) {
        offer.expiryMessage.ifBlank {
            L("O Lume Music agora custa {0}, mas para você que é testador beta o Vitalício ainda sai por apenas {1} (pagamento único). Se você clicar em Não, o valor será atualizado para {0} e não será mais possível pagar {1}.", regularPrice, specialPrice)
        }
    } else {
        offer.noticeMessage.ifBlank {
            L("O Lume Music agora custa {0}, mas como você já estava testando antes da mudança, mantivemos o valor especial de {1} até o fim do seu período de teste. Se recusar quando o teste acabar, o valor passará para {0}.", regularPrice, specialPrice)
        }
    }

    GlassOverlay(onDismiss = if (isExpiry) null else ({ UpgradeModel.dismissBetaNotice() })) {
        HeaderIcon("sparkles")
        Box(
            Modifier.clip(RoundedCornerShape(50)).background(Theme.rose.copy(0.16f)).padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Text(
                if (isExpiry) L("ÚLTIMA CHANCE · TESTADOR BETA") else L("TESTADOR BETA"),
                style = Theme.font(10.5f, FontWeight.ExtraBold, Theme.rose),
            )
        }
        Title(offer.title.ifBlank { L("Oferta especial para testadores beta") })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                regularPrice,
                style = Theme.font(15f, FontWeight.SemiBold, Theme.tertiary).copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough),
            )
            Text(specialPrice, style = Theme.rounded(24f, FontWeight.ExtraBold, Theme.rose))
        }
        Body(bodyText, Theme.secondary, 14f)
        ErrorText(UpgradeModel.betaError)

        if (confirmDecline && isExpiry) {
            Body(
                L("Tem certeza? Ao confirmar, o valor muda definitivamente para {0} e não será mais possível pagar {1}.", regularPrice, specialPrice),
                Theme.rose,
                13.5f,
            )
            PrismButton(L("Voltar e manter {0}", specialPrice)) { confirmDecline = false }
            if (UpgradeModel.decliningBeta) {
                Busy()
            } else {
                GlassButton(L("Sim, mudar para {0}", regularPrice)) { UpgradeModel.declineBetaOffer() }
            }
        } else {
            PrismButton(L("Garantir Vitalício por {0}", specialPrice), "sparkles") { UpgradeModel.acceptBetaOffer() }
            if (isExpiry) {
                GlassButton(L("Não, atualizar para {0}", regularPrice)) { confirmDecline = true }
            } else {
                GlassButton(L("Entendi, decidir depois")) { UpgradeModel.dismissBetaNotice() }
            }
        }
    }
}

@Composable
fun EmailRecoveryButton(register: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val closeKeyboard = rememberKeyboardCloser()
    LinkButton(L(if (register) "E-mail de recuperação" else "Esqueci meu código")) {
        closeKeyboard()
        open = true
    }
    if (open) EmailRecoveryDialog(register, false) { open = false }
}

@Composable
private fun EmailRecoveryDialog(enroll: Boolean, automatic: Boolean, close: () -> Unit) {
    var register by remember { mutableStateOf(enroll) }
    var email by remember { mutableStateOf("") }
    var otp by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var challenge by remember { mutableStateOf(false) }
    var needsPin by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val keyboard = rememberKeyboardCloser()
    val scope = rememberCoroutineScope()
    fun submit(action: String) {
        if (busy) return
        busy = true
        keyboard()
        error = null
        scope.launch {
            try {
                when (val result = Purchase.service.recoveryMail(action, email, otp, pin)) {
                    is PurchaseResult.Ok -> {
                        done = result.value.verified || action == "recover"
                        needsPin = result.value.needsPin
                        if (action == "start") { challenge = true; otp = "" }
                    }
                    is PurchaseResult.Err -> error = result.message
                }
            } finally { busy = false; pin = "" }
        }
    }
    LaunchedEffect(Unit) { if (enroll && !automatic) submit("status") }
    InputDialog(onDismiss = close, header = { CloseRow(close) }) {
        Title(L(if (register) "E-mail de recuperação" else "Esqueci meu código"))
        if (done) {
            Body(L(if (register) "E-mail confirmado." else "Se o e-mail estiver cadastrado, enviaremos seu código. Confira também o spam."))
            if (register && !needsPin) Body(L("Crie um PIN em Ajustes › Seu acesso para proteger a visualização do código."))
            if (register) LinkButton(L("Esqueci meu código")) { register = false; done = false; challenge = false; otp = "" }
            PrismButton(L("Pronto")) { close() }
        } else {
            if (challenge) {
                Body(L("Digite os 6 números do e-mail em até 10 minutos."))
                Body(email)
                GlassField(otp, { if (!busy) otp = it.filter { c -> c in '0'..'9' } }, "000000", 6, KeyboardType.Number)
                if (needsPin) GlassField(pin, { if (!busy) pin = it.filter { c -> c in '0'..'9' } }, L("Digite seu PIN"), 6, KeyboardType.NumberPassword)
            } else {
                Body(L(if (register) "Confirme seu e-mail para recuperar o código vitalício mesmo sem PIN." else "Informe o e-mail confirmado para receber seu código vitalício."))
                GlassField(email, { if (!busy) email = it }, "nome@exemplo.com", 254, KeyboardType.Email)
            }
            ErrorText(error)
            if (busy) Busy()
            else {
                PrismButton(L(if (challenge) "Confirmar" else "Enviar por e-mail")) {
                    submit(if (!register) "recover" else if (challenge) "confirm" else "start")
                }
                if (challenge) {
                    LinkButton(L("Reenviar")) { submit("start") }
                    LinkButton(L("Voltar")) { challenge = false; otp = ""; pin = ""; error = null }
                }
                LinkButton(L("Agora não")) { close() }
            }
        }
    }
}
