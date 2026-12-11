package com.adriano.lumemusic.ui

import com.adriano.lumemusic.i18n.L
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.access.AccessInfo
import com.adriano.lumemusic.access.AccessService
import com.adriano.lumemusic.access.AccessState
import com.adriano.lumemusic.access.ActivateResult
import com.adriano.lumemusic.access.PixData
import com.adriano.lumemusic.access.Purchase
import com.adriano.lumemusic.access.PurchaseOrder
import com.adriano.lumemusic.access.PurchaseResult
import com.adriano.lumemusic.access.PurchaseService
import com.adriano.lumemusic.access.TrialResult
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Estado global do upgrade: pop-ups de boas-vindas, tela de compra, pagamento confirmado, PIN, transferência, recuperação. */
object UpgradeModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + com.adriano.lumemusic.engine.LumeCoroutineHandler)
    private val createMutex = Mutex()
    private val svc get() = Purchase.service

    // ---- pop-ups / telas ----
    var welcomeDays by mutableStateOf<Int?>(null); private set
    var welcomeReminder by mutableStateOf(false); private set
    var showUpgrade by mutableStateOf(false); private set
    var paidCode by mutableStateOf<String?>(null); private set
    var paidOrder by mutableStateOf<String?>(null); private set
    /** "Ver meu código": depois do PIN, (código, pedido) ficam visíveis no cartão enquanto os Ajustes estão abertos. */
    var revealed by mutableStateOf<Pair<String, String?>?>(null)
    var showReveal by mutableStateOf(false)
    /** "Esqueci meu PIN" (mesmo celular, acesso ativo). */
    var showForgotPin by mutableStateOf(false)
    /** "activating" | "done" | "error" (erro de rede: tenta de novo) | "denied" (recusa do servidor). */
    var paidPhase by mutableStateOf("activating"); private set
    var paidError by mutableStateOf<String?>(null); private set
    /** null | "create" (obrigatório, depois do pagamento) | "change" (Ajustes › Trocar PIN) | "reset" (PIN novo depois de acertar a pergunta) | "question" (só cadastrar a pergunta). */
    var pinMode by mutableStateOf<String?>(null)
    var showTransfer by mutableStateOf(false)
    var showRecover by mutableStateOf(false)
    var showRestore by mutableStateOf(false)
    var showCodeEntry by mutableStateOf(false)
    var gateSuccessVisible by mutableStateOf(false)

    // ---- pedido ----
    var order by mutableStateOf<PurchaseOrder?>(null); private set
    var loading by mutableStateOf(false); private set
    var loadError by mutableStateOf<String?>(null); private set
    /** "none" | "sending" | "review" */
    var claimState by mutableStateOf("none"); private set
    var statusMessage by mutableStateOf<String?>(null); private set
    var priceText by mutableStateOf("R$ 10,00"); private set
    var pixMethod by mutableStateOf<com.adriano.lumemusic.access.PaymentMethodOption?>(null); private set
    var stripeMethod by mutableStateOf<com.adriano.lumemusic.access.PaymentMethodOption?>(null); private set
    var selectedMethod by mutableStateOf("pix"); private set
    var buyerEmail by mutableStateOf("")
    private var userPickedMethod = false
    val stripeAvailable get() = stripeMethod?.available == true
    val pixAvailable get() = pixMethod?.available ?: true
    val hasBothMethods get() = pixAvailable && stripeAvailable
    val activePriceText: String
        get() = if (selectedMethod == "stripe") {
            stripeMethod?.amountText?.takeIf { it.isNotBlank() } ?: "US$ 5.00"
        } else {
            pixMethod?.amountText?.takeIf { it.isNotBlank() }
                ?: priceText.takeIf { it.isNotBlank() && !PurchaseService.isUsdPrice(it) }
                ?: "R$ 10,00"
        }
    val shortPrice get() = PurchaseService.localizedPrice(activePriceText, short = true)
    val priceDisplay get() = PurchaseService.localizedPrice(activePriceText)

    fun selectMethod(method: String) {
        val target = if (method == "stripe" && stripeAvailable) "stripe" else "pix"
        userPickedMethod = true
        selectedMethod = target
        loadError = null
        val cur = order
        if (cur != null && cur.isStripe != (target == "stripe")) {
            order = null
            svc.clearPending()
        }
        priceText = activePriceText
    }

    // ---- oferta testador beta (R$ 5 → R$ 10) ----
    var betaOffer by mutableStateOf<com.adriano.lumemusic.access.BetaOfferInfo?>(null); private set
    var showBetaPopup by mutableStateOf(false); private set
    var betaPopupIsExpiry by mutableStateOf(false); private set
    var decliningBeta by mutableStateOf(false); private set
    var betaError by mutableStateOf<String?>(null); private set

    // ---- teste grátis automático (v2.3) ----
    /** null (não rodou) | "running" | "ok" | "disabled" | "used" | "nopanel" | "offline" | "error". */
    var trialOutcome by mutableStateOf<String?>(null); private set
    /** Motivo vindo do painel quando o teste não pôde começar (ex.: limite da rede): aparece no passo de código. */
    var trialMessage by mutableStateOf<String?>(null); private set
    var debugTrialDays by mutableStateOf<Int?>(null); private set
    var debugTrialUsed by mutableStateOf(false); private set

    /** Chamado nas boas-vindas do onboarding, sem travar a animação (timeout de 8 s no serviço). */
    fun runTrial() {
        if (trialOutcome != null) return
        trialOutcome = "running"
        debugTrialDays?.let { trialOutcome = "ok"; return }
        if (debugTrialUsed) { trialOutcome = "used"; return }
        scope.launch {
            trialOutcome = when (val t = Access.service.startTrial(firstOpen = true)) {
                is TrialResult.Started -> "ok"
                TrialResult.Disabled -> "disabled"
                TrialResult.NoPanel -> "nopanel"
                is TrialResult.Used -> "used"
                is TrialResult.Failed -> { trialMessage = t.message.takeIf { !t.network && it.isNotBlank() }; if (t.network) "offline" else "error" }
            }
        }
    }

    suspend fun awaitTrial() { withTimeoutOrNull(10_000) { while (trialOutcome == "running") delay(100) } }

    /** O passo de código só aparece quando o painel desligou o teste (ou o teste foi recusado) e ainda não há acesso. */
    fun trialNeedsCodeStep(): Boolean =
        Access.service.gateEnabled() && Access.service.state.value !is AccessState.Active && trialOutcome in setOf("disabled", "error")

    // ---- depuração ----
    var debugFake by mutableStateOf(false); private set
    var debugManual by mutableStateOf(false); private set

    fun init() {
        priceText = svc.priceText()
        buyerEmail = svc.buyerEmail()
        if (!debugFake) {
            order = svc.pendingOrder()
            order?.let { selectedMethod = if (it.isStripe) "stripe" else "pix" }
        }
        svc.paidCode()?.let { startPaid(it, svc.paidOrder()) }
        if (svc.pinPending() && (Access.service.state.value as? AccessState.Active)?.info?.lifetime == true) pinMode = "create"
    }

    // ============================================================ Boas-vindas

    private fun shown(code: String, n: Int) = Purchase.prefs.get("welcome.$code.$n") == "1"
    private fun mark(code: String, n: Int) = Purchase.prefs.put("welcome.$code.$n", "1")

    /** Chamado quando o usuário passou da tela de sucesso da ativação. */
    fun onActivated(info: AccessInfo) {
        if (info.lifetime) return
        val d = info.daysLeft(System.currentTimeMillis()) ?: return
        mark(info.code, 0); if (d <= 3) mark(info.code, 3); if (d <= 1) mark(info.code, 1)
        welcomeReminder = false; welcomeDays = d
    }

    /** Reaparece uma vez com 3 e com 1 dia restantes. */
    fun checkMilestones(info: AccessInfo) {
        if (info.lifetime || welcomeDays != null || showUpgrade || paidCode != null) return
        val d = info.daysLeft(System.currentTimeMillis()) ?: return
        // Teste automático: "Você tem N dias grátis" uma vez, no fim do onboarding.
        if (info.trial && !shown(info.code, 0)) {
            mark(info.code, 0); if (d <= 3) mark(info.code, 3); if (d <= 1) mark(info.code, 1)
            welcomeReminder = false; welcomeDays = d; return
        }
        val n = when { d == 1 -> 1; d in 2..3 -> 3; else -> return }
        if (shown(info.code, n)) return
        mark(info.code, n); if (n == 1) mark(info.code, 3)
        welcomeReminder = true; welcomeDays = d
    }

    fun dismissWelcome() { welcomeDays = null }

    // ============================================================ Tela de upgrade

    fun openUpgrade() {
        welcomeDays = null; loadError = null; showUpgrade = true
        scope.launch { prepareUpgrade() }
    }

    fun closeUpgrade() { showUpgrade = false }

    private fun isLifetime(): Boolean =
        (Access.service.state.value as? AccessState.Active)?.info?.lifetime == true

    private fun applyConfig(cfg: com.adriano.lumemusic.access.PurchaseConfigResult) {
        pixMethod = cfg.pixMethod
        stripeMethod = cfg.stripeMethod
        val existing = order
        if (existing != null) {
            if (existing.isStripe && cfg.stripeMethod?.available != true) {
                order = null
                svc.clearPending()
                selectedMethod = "pix"
            } else {
                selectedMethod = if (existing.isStripe) "stripe" else "pix"
            }
        } else if (!userPickedMethod) {
            selectedMethod = if (cfg.defaultMethod == "stripe" && cfg.stripeMethod?.available == true) "stripe" else "pix"
        } else if (selectedMethod == "stripe" && !stripeAvailable) {
            selectedMethod = "pix"
        }
        priceText = activePriceText
    }

    /** Ao abrir a tela: primeiro verifica se já há pedido PAGO no servidor (inclusive travados), depois atualiza o preço. */
    suspend fun prepareUpgrade() {
        if (debugFake) { order = fakeOrder(); loading = false; return }
        if (checkPaidOrderForDevice(force = true)) return
        if (order != null) {
            pollOnce()
        }
        when (val r = svc.fetchConfigWithOffer()) {
            is PurchaseResult.Ok -> {
                applyConfig(r.value)
                if (isLifetime()) betaOffer = null else betaOffer = r.value.betaOffer
            }
            is PurchaseResult.Err -> {}
        }
    }

    private var lastAutoCheckAt = 0L

    /** Checa automaticamente na abertura/retorno do app se existe pedido pago para este aparelho e ativa na hora! */
    suspend fun checkPaidOrderForDevice(force: Boolean = false): Boolean {
        if (debugFake || isLifetime() || paidCode != null) return false
        val now = System.currentTimeMillis()
        if (!force && now - lastAutoCheckAt < 12_000L) return false
        lastAutoCheckAt = now
        val res = svc.checkPaidOrderForDevice() ?: return false
        showUpgrade = false
        showBetaPopup = false
        welcomeDays = null
        order = null
        paidOrder = res.info.purchase
        paidCode = res.info.code
        paidPhase = "done"
        paidError = null
        return true
    }

    /** Verifica no painel se este aparelho tem oferta beta (R$ 5) ativa ou pendente de decisão no fim do teste. */
    suspend fun checkBetaOffer(isExpired: Boolean) {
        if (debugFake || isLifetime()) {
            betaOffer = null
            showBetaPopup = false
            return
        }
        val res = svc.fetchConfigWithOffer()
        if (res !is PurchaseResult.Ok) return
        applyConfig(res.value)
        var bo = res.value.betaOffer
        if (bo == null) {
            betaOffer = null
            showBetaPopup = false
            return
        }
        if (com.adriano.lumemusic.i18n.Lang.resolved != com.adriano.lumemusic.i18n.Lang.SOURCE) {
            val tTitle = if (bo.title.isNotBlank()) com.adriano.lumemusic.engine.LyricsService.translatePlainText(bo.title) else bo.title
            val tNotice = if (bo.noticeMessage.isNotBlank()) com.adriano.lumemusic.engine.LyricsService.translatePlainText(bo.noticeMessage) else bo.noticeMessage
            val tExpiry = if (bo.expiryMessage.isNotBlank()) com.adriano.lumemusic.engine.LyricsService.translatePlainText(bo.expiryMessage) else bo.expiryMessage
            bo = bo.copy(title = tTitle, noticeMessage = tNotice, expiryMessage = tExpiry)
        }
        betaOffer = bo
        betaError = null
        if (bo.trialExpired || isExpired) {
            betaPopupIsExpiry = true
            showBetaPopup = true
        } else if (bo.noticeId.isNotBlank() && !svc.hasSeenBetaNotice(bo.noticeId)) {
            betaPopupIsExpiry = false
            showBetaPopup = true
        }
    }

    fun dismissBetaNotice() {
        betaOffer?.noticeId?.takeIf { it.isNotBlank() }?.let { svc.markBetaNoticeSeen(it) }
        showBetaPopup = false
    }

    fun acceptBetaOffer() {
        betaOffer?.noticeId?.takeIf { it.isNotBlank() }?.let { svc.markBetaNoticeSeen(it) }
        showBetaPopup = false
        openUpgrade()
    }

    fun declineBetaOffer() {
        if (decliningBeta) return
        decliningBeta = true
        betaError = null
        scope.launch {
            when (val r = svc.declineBetaOffer()) {
                is PurchaseResult.Ok -> {
                    betaOffer?.noticeId?.takeIf { it.isNotBlank() }?.let { svc.markBetaNoticeSeen(it) }
                    priceText = r.value
                    order = null
                    betaOffer = null
                    showBetaPopup = false
                }
                is PurchaseResult.Err -> betaError = r.message
            }
            decliningBeta = false
        }
    }

    suspend fun resetOrderAndCreate(): PurchaseOrder? {
        // Trava anti-duplicidade: checa se já existe pedido pago antes de criar um segundo Pix!
        if (checkPaidOrderForDevice(force = true)) return null
        if (selectedMethod == "pix" && !PurchaseService.isValidEmail(buyerEmail)) {
            loadError = L("Informe seu e-mail antes de gerar outro código Pix.")
            return null
        }
        order = null
        svc.clearPending()
        loadError = null
        return loadOrder(forceMethod = selectedMethod)
    }

    suspend fun loadOrder(forceMethod: String? = null): PurchaseOrder? = createMutex.withLock {
        if (debugFake) { order = fakeOrder(); loading = false; return@withLock order }
        val useMethod = forceMethod ?: selectedMethod
        val existing = order
        if (existing != null && loadError == null && existing.isStripe == (useMethod == "stripe")) return@withLock existing
        val cleanEmail = buyerEmail.trim().lowercase()
        if (useMethod == "pix" && !PurchaseService.isValidEmail(cleanEmail)) {
            loadError = L("Digite um e-mail válido para aprovar o Pix e receber seu código vitalício.")
            return@withLock null
        }
        if (PurchaseService.isValidEmail(cleanEmail)) svc.saveBuyerEmail(cleanEmail)
        loadError = null; loading = true
        var created: PurchaseOrder? = null
        val userName = com.adriano.lumemusic.data.LibraryStore.userName.trim().takeIf { it.isNotEmpty() }
        when (val r = svc.create(useMethod, email = cleanEmail.ifEmpty { null }, name = userName)) {
            is PurchaseResult.Ok -> {
                selectedMethod = if (r.value.isStripe) "stripe" else "pix"
                priceText = if (r.value.amountText.isNotBlank()) r.value.amountText else activePriceText
                if (r.value.status == "paid" && r.value.code != null) {
                    startPaid(r.value.code, r.value.orderId)
                } else {
                    order = r.value
                    created = r.value
                    claimState = if (r.value.status == "review") "review" else "none"
                }
            }
            is PurchaseResult.Err -> loadError = r.message
        }
        loading = false
        created
    }

    fun claim() {
        val o = order ?: return
        if (claimState != "none") return
        if (debugFake) { claimState = "review"; statusMessage = L("Recebemos seu aviso. Assim que o pagamento for confirmado, seu código aparece aqui."); return }
        claimState = "sending"; loadError = null
        scope.launch {
            when (val r = svc.claim(o.orderId)) {
                is PurchaseResult.Ok -> { claimState = "review"; statusMessage = L("Recebemos seu aviso. Assim que o pagamento for confirmado, seu código aparece aqui.") }
                is PurchaseResult.Err -> { claimState = "none"; loadError = r.message }
            }
        }
    }

    /** Intervalo do polling: pollSeconds com a tela aberta; mais espaçado só com o pedido pendente em segundo plano de tela. */
    fun pollDelayMs(): Long {
        val s = (order?.pollSeconds ?: 5).coerceIn(2, 60) * 1000L
        return if (showUpgrade) s else maxOf(s, 30_000L)
    }

    fun hasPending(): Boolean = !debugFake && paidCode == null && (order != null || svc.pendingOrder() != null)

    suspend fun pollOnce() {
        if (debugFake) return
        val id = order?.orderId ?: svc.pendingOrder()?.orderId ?: return
        when (val r = svc.status(id)) {
            is PurchaseResult.Ok -> when (r.value.status) {
                "paid" -> r.value.code?.let { startPaid(it, id) }
                "review" -> { claimState = "review"; statusMessage = r.value.message.ifBlank { null } }
                "canceled" -> { order = null; statusMessage = r.value.message.ifBlank { L("Pedido cancelado.") } }
            }
            is PurchaseResult.Err -> {}
        }
    }

    // ============================================================ Pagamento confirmado

    private fun startPaid(code: String, orderId: String?) {
        showUpgrade = false; welcomeDays = null; order = null
        paidOrder = orderId; paidCode = code; paidPhase = "activating"; paidError = null
        activatePaid()
    }

    fun activatePaid() {
        val code = paidCode ?: return
        val cur = (Access.service.state.value as? AccessState.Active)?.info
        if (cur?.lifetime == true && cur.code == code) {
            paidPhase = "done"
            return
        }
        paidPhase = "activating"; paidError = null
        scope.launch {
            when (val r = svc.activatePaid(code, paidOrder)) {
                is ActivateResult.Success -> paidPhase = "done"
                is ActivateResult.Failure -> { paidPhase = if (r.explicit) "denied" else "error"; paidError = r.message }
            }
        }
    }

    fun finishPaid() {
        paidCode = null; paidOrder = null; svc.setPaidCode(null)
        if (!debugFake && svc.pinPending()) pinMode = "create"
    }

    // ============================================================ Depuração

    private fun fakeOrder() = PurchaseOrder(
        orderId = "LM-DEBUG1", status = "pending", amount = 1000, amountText = "R$ 10,00", plan = "Vitalício",
        checkoutUrl = null,
        pix = PixData(
            key = if (debugManual) "d0a9a4ea-96dd-4125-b161-1d7fc83ffd1d" else null, name = if (debugManual) "ADRIANO ALMEIDA" else "Lume Music",
            copiaECola = "00020126580014br.gov.bcb.pix0136d0a9a4ea-96dd-4125-b161-1d7fc83ffd1d52040000530398654041.005802BR5913ADRIANO ALMEIDA6006BRASIL62100506LMDEBUG63041D3F",
            automatic = !debugManual,
        ),
        pollSeconds = 5,
    )

    fun debugUpgrade(manual: Boolean) { debugFake = true; debugManual = manual; order = fakeOrder(); claimState = "none"; showUpgrade = true }
    fun debugTrial(days: Int) { debugTrialDays = days; welcomeReminder = false; welcomeDays = days }
    fun debugTrialUsed() { debugTrialUsed = true }
    fun debugWelcome(days: Int) { welcomeReminder = false; welcomeDays = days }
    fun debugPaid(code: String) { debugFake = true; showUpgrade = false; paidOrder = "LM-7K3Q9X"; paidCode = code; paidPhase = "done"; paidError = null }
    fun debugTransfer() { debugFake = true; showTransfer = true }
    fun debugPin() { debugFake = true; pinMode = "create" }
}
