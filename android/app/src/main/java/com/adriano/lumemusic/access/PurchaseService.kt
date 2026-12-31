package com.adriano.lumemusic.access

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException

/** Contrato v2/v2.1/v2.2: compra do vitalício por Pix (Mercado Pago automático ou chave manual) + PIN + transferência. */
@Serializable
data class PixData(
    val key: String? = null,
    val name: String = "",
    val copiaECola: String = "",
    val automatic: Boolean = false,
)

@Serializable
data class PurchaseOrder(
    val orderId: String,
    val status: String = "pending",
    val amount: Int = 0,
    val amountText: String = "",
    val plan: String = "",
    val checkoutUrl: String? = null,
    val pix: PixData? = null,
    val pollSeconds: Int = 5,
    val expiresAt: Long = 0,
    val code: String? = null,
    val method: String? = null,
) {
    val isStripe: Boolean get() = method == "stripe" || (pix == null && !checkoutUrl.isNullOrBlank())
}

data class PaymentMethodOption(
    val available: Boolean,
    val amount: Int,
    val amountText: String,
    val currency: String,
)

data class PurchaseStatus(val orderId: String, val status: String, val code: String?, val message: String)
data class TransferCode(val code: String, val expiresAt: Long)

data class BetaOfferInfo(
    val noticeId: String,
    val priceCents: Int,
    val priceText: String,
    val regularPriceText: String,
    val title: String,
    val noticeMessage: String,
    val expiryMessage: String,
    val trialExpired: Boolean,
    val expiresAt: Long = 0L,
)

data class PurchaseConfigResult(
    val priceText: String,
    val betaOffer: BetaOfferInfo? = null,
    val defaultMethod: String = "pix",
    val pixMethod: PaymentMethodOption? = null,
    val stripeMethod: PaymentMethodOption? = null,
)

sealed class PurchaseResult<out T> {
    data class Ok<T>(val value: T) : PurchaseResult<T>()
    data class Err(val error: String, val message: String) : PurchaseResult<Nothing>()
}

class PurchaseService(
    private val http: AccessHttp,
    private val store: SecureStore,
    private val access: AccessService,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    internal var browserOrigin: suspend (String) -> String? = { null }
    companion object {
        const val K_PENDING = "purchase.pending.json"
        const val K_PAID_CODE = "purchase.paid.code"
        const val K_PAID_ORDER = "purchase.paid.order"
        const val K_PIN_HASH = "purchase.pin.hash"
        const val K_PRICE = "purchase.price"
        const val K_PIN_PENDING = "purchase.pin.pending"
        // Recuperação do PIN por pergunta (5.3.0). Chaves NOVAS: nada do que já existia muda.
        const val K_REC_QUESTION = "lume.purchase.recoveryQuestion"
        const val K_REC_HASH = "lume.purchase.recoveryHash"
        const val K_REC_FAILS = "lume.purchase.recoveryFails"
        const val K_REC_LOCK = "lume.purchase.recoveryLockUntil"
        const val K_REC_PROMPTED = "lume.purchase.recoveryPrompted"
        const val K_BETA_SEEN = "lume.betaNotice.seenId"
        const val K_BUYER_EMAIL = "lume.purchase.buyerEmail"
        const val MAX_RECOVERY_FAILS = 5

        fun isValidEmail(raw: String?): Boolean {
            val s = raw?.trim()?.lowercase() ?: return false
            if (s.length !in 5..120 || s.contains(' ')) return false
            val parts = s.split('@')
            if (parts.size != 2 || parts[0].isEmpty() || !parts[1].contains('.')) return false
            val dom = parts[1].split('.')
            return dom.size >= 2 && dom.all { it.isNotEmpty() } && dom.last().length >= 2
        }
        const val RECOVERY_LOCK_MS = 15 * 60_000L

        /** Perguntas oferecidas (a frase em português é a chave de tradução e também o que vai para o painel). */
        val RECOVERY_QUESTIONS: List<String> = listOf(
            N("Qual é o nome do seu primeiro animal de estimação?"),
            N("Em que cidade você nasceu?"),
            N("Qual é a sua comida favorita?"),
            N("Qual foi o nome da sua primeira escola?"),
            N("Qual era o seu apelido de infância?"),
            N("Qual é o nome do seu melhor amigo de infância?"),
        )

        private val reMarks = Regex("\\p{M}+")
        private val reSpaces = Regex("\\s+")

        /** NFD sem acentos, minúsculas, trim e espaços repetidos viram um só ("  Bób " → "bob"). Igual ao painel e ao iPhone. */
        fun normalizeAnswer(raw: String): String =
            java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD).replace(reMarks, "").lowercase(java.util.Locale.ROOT).trim().replace(reSpaces, " ")

        /** SHA256("lume|<deviceId>|rec|" + normalizar(resposta)) em hexa minúsculo (mesmo padrão do pinDigest do iPhone). */
        fun recoveryDigest(deviceId: String, answer: String): String =
            java.security.MessageDigest.getInstance("SHA-256").digest("lume|$deviceId|rec|${normalizeAnswer(answer)}".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
        private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

        fun parseOrder(body: String): PurchaseOrder? = try {
            val o = Json.parseToJsonElement(body) as? JsonObject
            if (o == null || o.b("ok") != true) null else {
                val px = o["pix"] as? JsonObject
                val orderId = o.s("orderId")
                val checkout = o.s("checkoutUrl")?.takeIf { it.isNotBlank() && it != "null" }
                val parsedMethod = o.s("method")?.lowercase() ?: if (px == null && checkout != null) "stripe" else "pix"
                if (orderId.isNullOrEmpty()) null else PurchaseOrder(
                    orderId = orderId,
                    status = o.s("status") ?: "pending",
                    amount = o.l("amount")?.toInt() ?: 0,
                    amountText = o.s("amountText") ?: "",
                    plan = o.s("plan") ?: "",
                    checkoutUrl = checkout,
                    pix = px?.let { PixData(it.s("key")?.takeIf { k -> k.isNotBlank() }, it.s("name") ?: "", it.s("copiaECola") ?: "", it.b("automatic") ?: false) },
                    pollSeconds = (o.l("pollSeconds")?.toInt() ?: if (parsedMethod == "stripe") 3 else 5).coerceIn(2, 60),
                    expiresAt = o.l("expiresAt") ?: (px?.l("expiresAt") ?: 0L),
                    code = o.s("code")?.takeIf { it.isNotBlank() }?.let { AccessService.normalizeCode(it) }?.takeIf { AccessService.isValidCodeFormat(it) },
                    method = parsedMethod,
                )
            }
        } catch (_: Exception) { null }

        fun parseStatus(body: String): PurchaseStatus? = try {
            val o = Json.parseToJsonElement(body) as? JsonObject
            if (o == null || o.b("ok") != true) null else PurchaseStatus(
                orderId = o.s("orderId") ?: "", status = o.s("status") ?: "pending",
                code = o.s("code")?.takeIf { it.isNotBlank() }?.let { AccessService.normalizeCode(it) }, message = o.s("message") ?: "",
            )
        } catch (_: Exception) { null }

        fun parseTransferCode(body: String, now: Long): TransferCode? = try {
            val o = Json.parseToJsonElement(body) as? JsonObject
            val c = o?.s("transferCode") ?: o?.s("code")
            if (o == null || o.b("ok") != true || c.isNullOrBlank()) null
            else TransferCode(AccessService.normalizeCode(c), o.l("expiresAt") ?: o.l("expires") ?: (now + 15 * 60_000L))
        } catch (_: Exception) { null }

        /** "R$ 10,00" -> "R$ 10" · "US$ 5.00" -> "US$ 5" (rótulos curtos dos botões). */
        fun shortPrice(text: String): String = text.replace(Regex("[,.]00$"), "").ifBlank { "R$ 10" }

        fun isUsdPrice(text: String): Boolean {
            val upper = text.uppercase(java.util.Locale.ROOT)
            return upper.contains("US$") || upper.contains("USD") || (upper.contains("$") && !upper.contains("R$"))
        }

        private val BRAZIL_TIMEZONES: Set<String> = setOf(
            "America/Sao_Paulo", "America/Fortaleza", "America/Recife", "America/Bahia",
            "America/Belem", "America/Manaus", "America/Cuiaba", "America/Campo_Grande",
            "America/Porto_Velho", "America/Rio_Branco", "America/Boa_Vista", "America/Maceio",
            "America/Araguaina", "America/Santarem", "America/Noronha", "America/Eirunepe",
            "Brazil/East", "Brazil/West", "Brazil/Acre", "Brazil/DeNoronha",
        )

        fun isBrazilTimeZone(tz: java.util.TimeZone = java.util.TimeZone.getDefault()): Boolean = tz.id in BRAZIL_TIMEZONES

        /** No Brasil (IP BR ou fuso horário brasileiro, mesmo sob VPN/Starlink/operadora com IP fora), o padrão é sempre Pix em Real. */
        fun resolveDefaultMethod(
            serverDefault: String?,
            stripeAvailable: Boolean,
            tz: java.util.TimeZone = java.util.TimeZone.getDefault(),
        ): String {
            if (!stripeAvailable) return "pix"
            if (isBrazilTimeZone(tz)) return "pix"
            return if (serverDefault?.lowercase() == "stripe") "stripe" else "pix"
        }

        private val numRe = Regex("""([0-9]+)(?:[,.]([0-9]{1,2}))?""")

        /** Formata preços em BRL ("R$ 10,00") ou USD ("US$ 5.00") de acordo com o idioma do app. */
        fun localizedPrice(text: String, short: Boolean = false, locale: java.util.Locale = com.adriano.lumemusic.i18n.Lang.locale()): String {
            val m = numRe.find(text) ?: return if (short) shortPrice(text) else text
            val wholePart = m.groupValues[1].toLongOrNull() ?: return if (short) shortPrice(text) else text
            val fracRaw = m.groupValues[2]
            val cents = when (fracRaw.length) {
                0 -> 0
                1 -> (fracRaw.toIntOrNull() ?: 0) * 10
                else -> fracRaw.take(2).toIntOrNull() ?: 0
            }
            val value = wholePart + cents / 100.0
            val isUsd = isUsdPrice(text)
            return try {
                val f = java.text.NumberFormat.getCurrencyInstance(locale)
                f.currency = java.util.Currency.getInstance(if (isUsd) "USD" else "BRL")
                if (short && cents == 0) f.maximumFractionDigits = 0
                f.format(value)
            } catch (_: Throwable) { if (short) shortPrice(text) else text }
        }
    }

    private fun err(code: Int, body: String?, fallback: String): PurchaseResult.Err {
        val (e, m) = AccessService.parseError(code, body)
        val msg = when (e) {
            "rate_limited" -> if (code == 429 && body?.contains("message") != true) L("Muitas tentativas. Tente de novo mais tarde.") else m
            "purchase_disabled" -> if (body?.contains("message") != true) L("A compra ainda não está disponível. Tente mais tarde.") else m
            else -> if (m == L("Não foi possível validar o código agora.")) fallback else m
        }
        return PurchaseResult.Err(e, msg)
    }

    private val noNet get() = PurchaseResult.Err("network", L("Sem conexão. Verifique a internet e tente de novo."))
    private val noPanel get() = PurchaseResult.Err("no_panel", L("O painel ainda não está disponível."))
    private fun base() = access.effectiveApiBase()

    internal suspend fun browserReady(device: String, secret: String): Boolean {
        val body = "{\"device\":${JsonPrimitive(device)},\"originSecret\":${JsonPrimitive(secret)}}"
        val result = http.post("${base()}/api/purchase/origin/status", body, null, 6000)
        if (result.code != 200 || result.body == null) throw IOException("Browser status unavailable")
        val payload = runCatching { json.parseToJsonElement(result.body) as? JsonObject }.getOrNull()
        return (payload?.get("ready") as? JsonPrimitive)?.booleanOrNull ?: throw IOException("Unknown checkout state")
    }

    // ---------------- pedido pendente / preço / flags ----------------

    /** Lê pedido pendente salvo mesmo que o prazo local tenha vencido há pouco (permite consultar se foi pago antes de descartar). */
    fun pendingOrderRaw(): PurchaseOrder? =
        store.get(K_PENDING)?.let { try { json.decodeFromString(PurchaseOrder.serializer(), it) } catch (_: Exception) { null } }

    fun pendingOrder(): PurchaseOrder? {
        val o = pendingOrderRaw() ?: return null
        if (o.expiresAt in 1 until now()) return null
        return o
    }
    fun clearPending() = store.put(K_PENDING, null)
    fun priceText(): String = store.get(K_PRICE)?.takeIf { it.isNotBlank() && !isUsdPrice(it) } ?: "R$ 10,00"
    fun paidCode(): String? = store.get(K_PAID_CODE)
    fun paidOrder(): String? = store.get(K_PAID_ORDER)
    fun setPaidCode(c: String?, order: String? = null) { store.put(K_PAID_CODE, c); store.put(K_PAID_ORDER, if (c == null) null else order) }

    // PIN: o painel guarda só o hash; aqui fica um hash local com sal só para travar o "Ver meu código" neste aparelho.
    private fun pinHash(pin: String, salt: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest("$salt:$pin".toByteArray()).joinToString("") { "%02x".format(it) }
    private fun savePinLocally(pin: String) {
        val salt = java.util.UUID.randomUUID().toString().take(12)
        store.put(K_PIN_HASH, "$salt:${pinHash(pin, salt)}")
    }
    /** true/false = conferido localmente; null = este aparelho não conhece o PIN (criado em outro). */
    fun verifyLocalPin(pin: String): Boolean? {
        val v = store.get(K_PIN_HASH) ?: return null
        val (salt, h) = v.split(":", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        return pinHash(pin, salt) == h
    }

    // ---------------- Pergunta de recuperação ----------------

    fun recoveryQuestion(): String? = store.get(K_REC_QUESTION)?.takeIf { it.isNotBlank() && store.get(K_REC_HASH) != null }
    fun hasRecovery(): Boolean = recoveryQuestion() != null
    /** Este aparelho conhece um PIN (criado/confirmado aqui). */
    fun hasLocalPin(): Boolean = store.get(K_PIN_HASH) != null
    data class MailState(val verified: Boolean, val needsPin: Boolean)
    private fun offerKey(code: String) = "lume.mail.offer." + recoveryDigest(access.deviceId(), code)
    fun mailOffered(code: String) = store.get(offerKey(code)) == "1"
    fun markMailOffered(code: String) = store.put(offerKey(code), "1")

    suspend fun recoveryMail(action: String, email: String = "", otp: String = "", pin: String = ""): PurchaseResult<MailState> {
        val url = base()
        if (url.isEmpty()) return noPanel
        val fields = mutableMapOf("email" to JsonPrimitive(email.trim()))
        val token = if (action == "recover") null else {
            fields["device"] = JsonPrimitive(access.deviceId())
            if (action == "confirm") {
                fields["otp"] = JsonPrimitive(otp)
                fields["pin"] = JsonPrimitive(pin)
            }
            access.savedToken() ?: return PurchaseResult.Err("session", L("Ative seu acesso antes de criar o PIN."))
        }
        val response = try { http.post("$url/api/purchase/email/$action", JsonObject(fields).toString(), token, 20_000) }
        catch (_: IOException) { return noNet }
        if (response.code != 200) return err(response.code, response.body, L("Não foi possível concluir agora. Tente de novo."))
        val o = runCatching { Json.parseToJsonElement(response.body ?: "") as? JsonObject }.getOrNull() ?: return noNet
        fun flag(name: String) = (o[name] as? JsonPrimitive)?.booleanOrNull == true
        if (!flag("ok")) return noNet
        return PurchaseResult.Ok(MailState(flag("verified"), flag("needsPin")))
    }

    fun recoveryPrompted(): Boolean = store.get(K_REC_PROMPTED) == "1"
    fun setRecoveryPrompted() = store.put(K_REC_PROMPTED, "1")

    private fun saveRecoveryLocally(question: String, answer: String) {
        store.put(K_REC_QUESTION, question)
        store.put(K_REC_HASH, recoveryDigest(access.deviceId(), answer))
        store.put(K_REC_FAILS, null); store.put(K_REC_LOCK, null)
    }

    /** Minutos que faltam da trava local (5 erros seguidos = 15 min); 0 = livre. */
    fun recoveryLockedMinutes(): Int {
        val until = store.get(K_REC_LOCK)?.toLongOrNull() ?: return 0
        val left = until - now()
        if (left <= 0) { store.put(K_REC_LOCK, null); store.put(K_REC_FAILS, null); return 0 }
        return ((left + 59_999) / 60_000).toInt()
    }

    sealed class AnswerCheck {
        data object Correct : AnswerCheck()
        data object Wrong : AnswerCheck()
        data class Locked(val minutes: Int) : AnswerCheck()
        data object NoRecovery : AnswerCheck()
    }

    /** Confere a resposta só neste aparelho. Após 5 erros seguidos trava por 15 minutos. */
    fun checkRecoveryAnswer(answer: String): AnswerCheck {
        val m = recoveryLockedMinutes()
        if (m > 0) return AnswerCheck.Locked(m)
        val saved = store.get(K_REC_HASH) ?: return AnswerCheck.NoRecovery
        if (normalizeAnswer(answer).isEmpty()) return AnswerCheck.Wrong
        if (recoveryDigest(access.deviceId(), answer) == saved) {
            store.put(K_REC_FAILS, null); store.put(K_REC_LOCK, null)
            return AnswerCheck.Correct
        }
        val fails = (store.get(K_REC_FAILS)?.toIntOrNull() ?: 0) + 1
        if (fails >= MAX_RECOVERY_FAILS) {
            store.put(K_REC_FAILS, null); store.put(K_REC_LOCK, (now() + RECOVERY_LOCK_MS).toString())
            return AnswerCheck.Locked(15)
        }
        store.put(K_REC_FAILS, fails.toString())
        return AnswerCheck.Wrong
    }

    private fun recoveryErr(code: Int, body: String?, fallback: String): PurchaseResult.Err {
        val o = try { body?.let { Json.parseToJsonElement(it) as? JsonObject } } catch (_: Exception) { null }
        val e = o?.s("error")
        val m = o?.s("message")
        return when {
            code == 404 && e == "no_recovery" ->
                PurchaseResult.Err("no_recovery", m ?: L("Esta conta ainda não tem pergunta de recuperação. Como você está com o acesso ativo neste celular, pode criar um PIN novo agora."))
            code == 404 || code == 405 -> PurchaseResult.Err("no_route", fallback)   // o painel ainda não tem a rota
            code == 403 && e == "wrong_answer" -> PurchaseResult.Err("wrong_answer", m ?: L("Resposta incorreta."))
            code == 429 -> PurchaseResult.Err("locked", m ?: L("Muitas tentativas. Tente de novo em 1 hora."))
            code >= 500 -> PurchaseResult.Err("server", L("O servidor está indisponível. Tente de novo em instantes."))
            else -> PurchaseResult.Err(e ?: "http_$code", m ?: fallback)
        }
    }

    private fun idFields(order: String?, code: String?): String = buildString {
        if (!order.isNullOrBlank()) append("\"order\":${JsonPrimitive(order)},")
        if (!code.isNullOrBlank()) append("\"code\":${JsonPrimitive(code)},")
    }

    /** POST /api/purchase/pin/question: pergunta cadastrada para o pedido (ou código). Rota ausente → Err("no_route"). */
    suspend fun fetchRecoveryQuestion(order: String?, code: String?): PurchaseResult<String> {
        val b = base(); if (b.isEmpty()) return noPanel
        val body = "{${idFields(order, code)}\"device\":\"${access.deviceId()}\",\"platform\":\"${AccessConfig.PLATFORM}\",\"appVersion\":\"${AccessConfig.APP_VERSION}\"}"
        val r = try { http.post("$b/api/purchase/pin/question", body, null, 10_000) } catch (_: IOException) { return noNet }
        if (r.code == 200 && r.body != null) {
            val o = try { Json.parseToJsonElement(r.body) as? JsonObject } catch (_: Exception) { null }
            val q = o?.s("question")?.takeIf { it.isNotBlank() }
            return if (o?.b("ok") == true && q != null) PurchaseResult.Ok(q) else PurchaseResult.Err("no_recovery", L("Esta conta ainda não tem pergunta de recuperação. Como você está com o acesso ativo neste celular, pode criar um PIN novo agora."))
        }
        return recoveryErr(r.code, r.body, L("Para recuperar sem o PIN, gere um código de transferência no celular antigo (Ajustes › Acesso › Transferir) ou fale com o suporte."))
    }

    /** POST /api/purchase/pin/recover: responde à pergunta e define um PIN novo. NÃO transfere aparelho (a transferência é outra chamada). */
    suspend fun recoverPin(order: String?, code: String?, answer: String, newPin: String): PurchaseResult<Unit> {
        if (!isValidPin(newPin)) return PurchaseResult.Err("bad_request", L("O PIN tem 6 números."))
        val b = base(); if (b.isEmpty()) return noPanel
        val body = "{${idFields(order, code)}\"answer\":${JsonPrimitive(answer)},\"newPin\":\"$newPin\",\"device\":\"${access.deviceId()}\"}"
        val r = try { http.post("$b/api/purchase/pin/recover", body, null, 10_000) } catch (_: IOException) { return noNet }
        if (r.code == 200) return PurchaseResult.Ok(Unit)
        return recoveryErr(r.code, r.body, L("Para recuperar sem o PIN, gere um código de transferência no celular antigo (Ajustes › Acesso › Transferir) ou fale com o suporte."))
    }

    /** Neste aparelho (acesso ativo) o PIN novo passa a valer também no cofre local. */
    fun rememberPinLocally(pin: String) { if (isValidPin(pin)) { savePinLocally(pin); setPinPending(false) } }

    /** Salva pergunta e resposta de recuperação no cofre local após recuperação confirmada pelo painel. */
    fun rememberRecoveryLocally(question: String, answer: String) {
        if (question.isNotBlank() && answer.isNotBlank() && normalizeAnswer(answer).isNotEmpty()) {
            saveRecoveryLocally(question, answer)
        }
    }

    /**
     * "Ver meu código": exige o PIN. Com PIN conhecido localmente e código salvo, mostra direto; senão pergunta ao painel
     * (/api/purchase/restore, mesmo aparelho; a resposta traz code e order) e salva.
     */
    suspend fun revealCode(pin: String): PurchaseResult<Pair<String, String?>> {
        if (!isValidPin(pin)) return PurchaseResult.Err("bad_request", L("O PIN tem 6 números."))
        val local = verifyLocalPin(pin)
        if (local == false) return PurchaseResult.Err("bad_pin", L("PIN incorreto."))
        val saved = access.lifetimeCode()
        if (local == true && saved != null) return PurchaseResult.Ok(saved to access.lifetimeOrder())
        return when (val r = access.restorePurchase(saved, access.lifetimeOrder(), pin)) {
            is ActivateResult.Success -> {
                // Sem PIN conhecido neste aparelho, só mostra o código se o PAINEL confirmou o PIN.
                if (local != true && !r.info.pinVerified) {
                    PurchaseResult.Err("pin_unverified", L("Não foi possível confirmar o seu PIN agora. Tente de novo em instantes."))
                } else {
                    savePinLocally(pin)
                    PurchaseResult.Ok(r.info.code to (r.info.purchase ?: access.lifetimeOrder()))
                }
            }
            is ActivateResult.Failure -> PurchaseResult.Err(r.error, r.message)
        }
    }
    fun pinPending(): Boolean = store.get(K_PIN_PENDING) == "1"
    fun setPinPending(v: Boolean) = store.put(K_PIN_PENDING, if (v) "1" else null)

    // ---------------- API ----------------

    fun hasSeenBetaNotice(noticeId: String): Boolean = noticeId.isBlank() || store.get(K_BETA_SEEN) == noticeId
    fun markBetaNoticeSeen(noticeId: String) { if (noticeId.isNotBlank()) store.put(K_BETA_SEEN, noticeId) }

    /** GET /api/purchase/config: lê preço atual e oferta beta do aparelho sem criar pedido pendente no painel. */
    suspend fun fetchConfigWithOffer(): PurchaseResult<PurchaseConfigResult> {
        var b = base()
        if (b.isEmpty()) {
            access.refreshConfig()
            b = base()
        }
        if (b.isEmpty()) return noPanel
        val dev = java.net.URLEncoder.encode(access.deviceId(), "UTF-8")
        val hw = java.net.URLEncoder.encode(access.hardwareHash(), "UTF-8")
        val r = try { http.get("$b/api/purchase/config?device=$dev&hw=$hw", 8_000) } catch (_: IOException) { return noNet }
        if (r.code == 200 && r.body != null) {
            val o = try { Json.parseToJsonElement(r.body) as? JsonObject } catch (_: Exception) { null }
            val text = o?.s("amountText")?.takeIf { it.isNotBlank() }
            if (o?.b("ok") == true && text != null) {
                val methods = o["methods"] as? JsonObject
                val pxObj = methods?.get("pix") as? JsonObject
                val stObj = methods?.get("stripe") as? JsonObject
                val pixOpt = pxObj?.let { j ->
                    PaymentMethodOption(
                        available = j.b("available") ?: true,
                        amount = j.l("amount")?.toInt() ?: (o.l("amount")?.toInt() ?: 1000),
                        amountText = j.s("amountText")?.takeIf { it.isNotBlank() } ?: text,
                        currency = j.s("currency")?.takeIf { it.isNotBlank() } ?: "BRL",
                    )
                }
                val stripeOpt = stObj?.let { j ->
                    PaymentMethodOption(
                        available = j.b("available") ?: false,
                        amount = j.l("amount")?.toInt() ?: 500,
                        amountText = j.s("amountText")?.takeIf { it.isNotBlank() } ?: "US$ 5.00",
                        currency = j.s("currency")?.takeIf { it.isNotBlank() } ?: "USD",
                    )
                }
                val defMethod = resolveDefaultMethod(o.s("defaultMethod"), stripeOpt?.available == true)
                val pixPrice = pixOpt?.amountText ?: text
                val effectivePrice = if (defMethod == "stripe" && stripeOpt != null) stripeOpt.amountText else pixPrice
                store.put(K_PRICE, pixPrice)
                val bo = (o["betaOffer"] as? JsonObject)?.takeIf { it.b("eligible") == true }?.let { j ->
                    BetaOfferInfo(
                        noticeId = j.s("noticeId")?.trim().orEmpty(),
                        priceCents = j.l("priceCents")?.toInt() ?: 500,
                        priceText = j.s("priceText")?.trim().takeIf { !it.isNullOrBlank() } ?: "R$ 5,00",
                        regularPriceText = j.s("regularPriceText")?.trim().takeIf { !it.isNullOrBlank() } ?: "R$ 10,00",
                        title = j.s("title")?.trim().orEmpty(),
                        noticeMessage = j.s("noticeMessage")?.trim().orEmpty(),
                        expiryMessage = j.s("expiryMessage")?.trim().orEmpty(),
                        trialExpired = j.b("trialExpired") == true,
                        expiresAt = j.l("expiresAt") ?: 0L,
                    )
                }
                return PurchaseResult.Ok(PurchaseConfigResult(effectivePrice, bo, defMethod, pixOpt, stripeOpt))
            }
        }
        return err(r.code, r.body, L("Não foi possível consultar o preço agora."))
    }

    suspend fun fetchConfig(): PurchaseResult<String> = when (val r = fetchConfigWithOffer()) {
        is PurchaseResult.Ok -> PurchaseResult.Ok(r.value.priceText)
        is PurchaseResult.Err -> r
    }

    /** Recusa definitivamente a oferta beta de R$ 5 no painel; aparelho passa para o preço normal (R$ 10). */
    suspend fun declineBetaOffer(): PurchaseResult<String> {
        val b = base(); if (b.isEmpty()) return noPanel
        val hw = access.hardwareHash()
        val body = "{\"device\":\"${access.deviceId()}\",\"hw\":\"$hw\"}"
        val r = try { http.post("$b/api/purchase/beta-offer/decline", body, null, 10_000) } catch (_: IOException) { return noNet }
        if (r.code == 200 && r.body != null) {
            val o = try { Json.parseToJsonElement(r.body) as? JsonObject } catch (_: Exception) { null }
            if (o?.b("ok") == true) {
                val text = o.s("amountText")?.takeIf { it.isNotBlank() } ?: "R$ 10,00"
                store.put(K_PRICE, text)
                clearPending()
                return PurchaseResult.Ok(text)
            }
        }
        return err(r.code, r.body, L("Não foi possível atualizar a oferta agora."))
    }

    /**
     * Verifica no servidor se já existe pedido PAGO (Pix ou Stripe) para este aparelho — mesmo que o usuário tenha
     * fechado a tela do Pix, o prazo local tenha expirado ou o app tenha sido reaberto sem orderId salvo.
     * Ativa automaticamente o Vitalício e devolve ActivateResult.Success quando encontrado!
     */
    suspend fun checkPaidOrderForDevice(): ActivateResult.Success? {
        val cur = (access.state.value as? AccessState.Active)?.info
        if (cur?.lifetime == true) return null
        var b = base()
        if (b.isEmpty()) {
            access.refreshConfig()
            b = base()
        }
        if (b.isEmpty()) return null

        // 1) Se há pedido salvo localmente (mesmo se acabou de vencer), consulta /api/purchase/status primeiro!
        val rawPending = pendingOrderRaw()
        if (rawPending != null) {
            when (val st = status(rawPending.orderId)) {
                is PurchaseResult.Ok -> {
                    if (st.value.status == "paid" && st.value.code != null) {
                        val act = activatePaid(st.value.code, rawPending.orderId)
                        if (act is ActivateResult.Success) return act
                    } else if (rawPending.expiresAt in 1 until now() && st.value.status != "review") {
                        clearPending()
                    }
                }
                is PurchaseResult.Err -> {}
            }
        }

        // 2) Consulta direta por deviceId (POST /api/purchase/restore { device }): recupera pedidos pagos travados!
        val r = access.restorePurchase(code = null, order = null, pin = null, deviceOnly = true)
        if (r is ActivateResult.Success && r.info.lifetime) {
            clearPending()
            setPaidCode(null)
            if (!hasLocalPin()) setPinPending(true)
            return r
        }
        return null
    }

    fun buyerEmail(): String = store.get(K_BUYER_EMAIL)?.trim().orEmpty()
    fun saveBuyerEmail(raw: String) {
        val clean = raw.trim().lowercase()
        if (isValidEmail(clean)) store.put(K_BUYER_EMAIL, clean)
    }

    suspend fun create(method: String = "pix", email: String? = null, name: String? = null): PurchaseResult<PurchaseOrder> {
        // Trava anti-duplicidade: nunca cria um segundo Pix/Stripe se já existir pedido pago para este aparelho!
        val alreadyPaid = checkPaidOrderForDevice()
        if (alreadyPaid != null) {
            return PurchaseResult.Ok(
                PurchaseOrder(
                    orderId = alreadyPaid.info.purchase ?: "",
                    status = "paid",
                    amount = 0,
                    amountText = priceText(),
                    plan = "Vitalício",
                    code = alreadyPaid.info.code,
                    method = method,
                ),
            )
        }
        val cleanEmail = (email ?: buyerEmail()).trim().lowercase()
        if (isValidEmail(cleanEmail)) store.put(K_BUYER_EMAIL, cleanEmail)
        val b = base(); if (b.isEmpty()) return noPanel
        val hw = access.hardwareHash()
        val emailField = if (isValidEmail(cleanEmail)) ",\"email\":${JsonPrimitive(cleanEmail)}" else ""
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() }
        val nameField = if (cleanName != null) ",\"name\":${JsonPrimitive(cleanName)}" else ""
        val device = access.deviceId()
        val secret = try {
            if (method == "pix" && pendingOrderRaw() == null) browserOrigin(device) else null
        } catch (_: IOException) {
            return PurchaseResult.Err("expired", L("Não foi possível criar o pedido agora."))
        }
        val originField = if (secret == null) "" else ",\"originSecret\":${JsonPrimitive(secret)}"
        val body = "{\"device\":\"$device\",\"hw\":\"$hw\",\"platform\":\"${AccessConfig.PLATFORM}\",\"app\":\"${AccessConfig.APP_VERSION}\",\"method\":\"$method\"$emailField$nameField$originField}"
        val r = try { http.post("$b/api/purchase/create", body, null, 12_000) } catch (_: IOException) { return noNet }
        if (r.code == 200 && r.body != null) {
            val o = parseOrder(r.body) ?: return PurchaseResult.Err("bad_response", L("Resposta inesperada do servidor."))
            if (o.amountText.isNotBlank() && !o.isStripe) store.put(K_PRICE, o.amountText)
            if (o.status == "paid" && o.code != null) {
                access.rememberLifetime(o.code, o.orderId)
                setPaidCode(o.code, o.orderId)
                clearPending()
            } else {
                store.put(K_PENDING, json.encodeToString(PurchaseOrder.serializer(), o))
            }
            return PurchaseResult.Ok(o)
        }
        if (r.code >= 500 && r.code != 503) return PurchaseResult.Err("server", L("O servidor está indisponível. Tente de novo em instantes."))
        return err(r.code, r.body, L("Não foi possível criar o pedido agora."))
    }

    /** Consulta o pedido. Se vier `paid` com código: guarda o código (vitalício pegajoso) e limpa o pedido pendente. */
    suspend fun status(orderId: String): PurchaseResult<PurchaseStatus> {
        val b = base(); if (b.isEmpty()) return noPanel
        val url = "$b/api/purchase/status?order=${java.net.URLEncoder.encode(orderId, "UTF-8")}&device=${java.net.URLEncoder.encode(access.deviceId(), "UTF-8")}"
        val r = try { http.get(url, 8000) } catch (_: IOException) { return noNet }
        if (r.code == 200 && r.body != null) {
            val st = parseStatus(r.body) ?: return PurchaseResult.Err("bad_response", L("Resposta inesperada do servidor."))
            when (st.status) {
                "paid" -> if (st.code != null) { access.rememberLifetime(st.code, orderId); setPaidCode(st.code, orderId); clearPending() }
                "canceled" -> clearPending()
            }
            return PurchaseResult.Ok(st)
        }
        if (r.code >= 500) return PurchaseResult.Err("server", L("O servidor está indisponível."))
        return err(r.code, r.body, L("Não foi possível consultar o pedido agora."))
    }

    suspend fun claim(orderId: String): PurchaseResult<Unit> {
        val b = base(); if (b.isEmpty()) return noPanel
        val body = "{\"order\":\"$orderId\",\"device\":\"${access.deviceId()}\"}"
        val r = try { http.post("$b/api/purchase/claim", body, null, 10_000) } catch (_: IOException) { return noNet }
        if (r.code == 200) return PurchaseResult.Ok(Unit)
        if (r.code >= 500) return PurchaseResult.Err("server", L("O servidor está indisponível. Tente de novo em instantes."))
        return err(r.code, r.body, L("Não foi possível avisar o pagamento agora."))
    }

    /** "Restaurar compra" (mesmo aparelho): código vitalício ou número do pedido. */
    suspend fun restore(raw: String): ActivateResult {
        val parsed = AccessService.parseRestoreInput(raw)
            ?: return ActivateResult.Failure("bad_request", L("Digite o código vitalício (6 caracteres) ou o número do pedido (LM-XXXXXX)."))
        return access.restorePurchase(parsed.first, parsed.second)
    }

    /** Ativa o código vitalício recebido pelo pagamento usando /api/purchase/restore (reivindica a vaga 1/1 reservada para o aparelho). */
    suspend fun activatePaid(code: String, orderId: String? = null): ActivateResult {
        val r = access.restorePurchase(code, orderId ?: paidOrder())
        if (r is ActivateResult.Success) {
            setPaidCode(null)
            if (!hasLocalPin()) setPinPending(true)
        }
        return r
    }

    /**
     * POST /api/purchase/pin: PIN de recuperação (6 dígitos). Com [question] e [answer] manda também a pergunta de recuperação
     * (o painel antigo ignora campos a mais); sem eles, a pergunta que já existe fica como está.
     */
    suspend fun setPin(pin: String, question: String? = null, answer: String? = null): PurchaseResult<Unit> {
        if (!isValidPin(pin)) return PurchaseResult.Err("bad_request", L("O PIN tem 6 números."))
        val withQuestion = !question.isNullOrBlank() && !answer.isNullOrBlank() && normalizeAnswer(answer).isNotEmpty()
        if (withQuestion && answer!!.trim().length > 80) return PurchaseResult.Err("bad_request", L("A resposta pode ter até 80 caracteres."))
        val b = base(); if (b.isEmpty()) return noPanel
        val token = access.savedToken() ?: return PurchaseResult.Err("no_token", L("Ative seu acesso antes de criar o PIN."))
        val extra = if (withQuestion) ",\"recoveryQuestion\":${JsonPrimitive(question)},\"recoveryAnswer\":${JsonPrimitive(answer!!.trim())}" else ""
        val body = "{\"device\":\"${access.deviceId()}\",\"token\":${JsonPrimitive(token)},\"pin\":\"$pin\"$extra}"
        val r = try { http.post("$b/api/purchase/pin", body, token, 10_000) } catch (_: IOException) { return noNet }
        if (r.code == 200) {
            setPinPending(false); savePinLocally(pin)
            if (withQuestion) saveRecoveryLocally(question!!, answer!!)
            return PurchaseResult.Ok(Unit)
        }
        if (r.code >= 500) return PurchaseResult.Err("server", L("O servidor está indisponível. Tente de novo em instantes."))
        return err(r.code, r.body, L("Não foi possível salvar o PIN agora."))
    }

    /** POST /api/purchase/transfer-code: código de 8 caracteres, 15 min, uso único. */
    suspend fun transferCode(): PurchaseResult<TransferCode> {
        val b = base(); if (b.isEmpty()) return noPanel
        val token = access.savedToken() ?: return PurchaseResult.Err("no_token", L("Abra a Lume com internet para gerar o código de transferência."))
        val body = "{\"device\":\"${access.deviceId()}\",\"token\":${JsonPrimitive(token)}}"
        val r = try { http.post("$b/api/purchase/transfer-code", body, token, 10_000) } catch (_: IOException) { return noNet }
        if (r.code == 200 && r.body != null) {
            val tc = parseTransferCode(r.body, now()) ?: return PurchaseResult.Err("bad_response", L("Resposta inesperada do servidor."))
            return PurchaseResult.Ok(tc)
        }
        if (r.code >= 500) return PurchaseResult.Err("server", L("O servidor está indisponível. Tente de novo em instantes."))
        return err(r.code, r.body, L("Não foi possível gerar o código agora."))
    }
}
