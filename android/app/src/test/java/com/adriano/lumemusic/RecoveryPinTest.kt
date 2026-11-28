package com.adriano.lumemusic

import com.adriano.lumemusic.access.AccessHttp
import com.adriano.lumemusic.access.AccessService
import com.adriano.lumemusic.access.HttpResult
import com.adriano.lumemusic.access.PurchaseResult
import com.adriano.lumemusic.access.PurchaseService
import com.adriano.lumemusic.access.SecureStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private class RMem : SecureStore {
    val m = HashMap<String, String>()
    override fun get(key: String) = m[key]
    override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
}

private class RHttp : AccessHttp {
    val routes = HashMap<String, HttpResult?>()
    val bodies = HashMap<String, String>()
    override suspend fun get(url: String, timeoutMs: Long): HttpResult =
        if (url.contains("painel.json")) HttpResult(200, """{"apiBase":"https://painel.test","required":true}""") else HttpResult(404, "")
    override suspend fun post(url: String, json: String, bearer: String?, timeoutMs: Long): HttpResult {
        val key = routes.keys.firstOrNull { url.endsWith(it) } ?: return HttpResult(404, "")
        bodies[key] = json
        return routes[key] ?: throw IOException("offline")
    }
}

class RecoveryPinTest {
    private val lifetime = """{"ok":true,"token":"tok_${"y".repeat(43)}","code":"AB12CD","lifetime":true,"expires":null,"plan":{"kind":"lifetime","value":0},"message":"Vitalício","purchase":"LM-7K3Q9X"}"""

    private fun setup(now: () -> Long = { 1_000_000L }): Triple<RHttp, PurchaseService, RMem> {
        val http = RHttp(); val prefs = RMem()
        val access = AccessService(RMem(), http, now = now, lifetimeStore = RMem())
        runBlocking { access.refreshConfig(); http.routes["/api/access/activate"] = HttpResult(200, lifetime); access.activate("AB12CD") }
        return Triple(http, PurchaseService(http, prefs, access, now = now), prefs)
    }

    @Test fun answerNormalization() {
        assertEquals("bob", PurchaseService.normalizeAnswer("  Bób "))
        assertEquals("sao paulo", PurchaseService.normalizeAnswer("  São   PAULO\t"))
        assertEquals("", PurchaseService.normalizeAnswer("   "))
    }

    @Test fun localDigestIsStableAndIgnoresCaseAccentsAndSpaces() {
        val d = PurchaseService.recoveryDigest("dev-1", "  Bób ")
        val expected = java.security.MessageDigest.getInstance("SHA-256").digest("lume|dev-1|rec|bob".toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, d)
        assertEquals(d, PurchaseService.recoveryDigest("dev-1", "BOB"))
        assertNotEquals(d, PurchaseService.recoveryDigest("dev-2", "bob"))
        assertNotEquals(d, PurchaseService.recoveryDigest("dev-1", "bobo"))
    }

    @Test fun setPinWithQuestionSendsFieldsAndKeepsExistingPinStorage() = runBlocking {
        val (http, p, prefs) = setup()
        http.routes["/api/purchase/pin"] = HttpResult(200, """{"ok":true}""")
        val q = PurchaseService.RECOVERY_QUESTIONS[1]
        assertTrue(p.setPin("123456", q, "São Paulo") is PurchaseResult.Ok)
        val body = http.bodies["/api/purchase/pin"]!!
        assertTrue(body.contains("\"pin\":\"123456\""))
        assertTrue(body.contains("\"recoveryQuestion\""))
        assertTrue(body.contains("\"recoveryAnswer\":\"São Paulo\""))
        assertEquals(q, p.recoveryQuestion())
        assertEquals(true, p.verifyLocalPin("123456"))            // o cofre antigo do PIN continua funcionando
        assertNotEquals(null, prefs.get(PurchaseService.K_PIN_HASH))
        assertTrue(p.hasRecovery())
    }

    @Test fun setPinWithoutQuestionDoesNotSendOrEraseIt() = runBlocking {
        val (http, p, _) = setup()
        http.routes["/api/purchase/pin"] = HttpResult(200, """{"ok":true}""")
        p.setPin("123456", PurchaseService.RECOVERY_QUESTIONS[0], "Rex")
        assertTrue(p.setPin("654321") is PurchaseResult.Ok)
        val body = http.bodies["/api/purchase/pin"]!!
        assertFalse(body.contains("recoveryQuestion")); assertFalse(body.contains("recoveryAnswer"))
        assertEquals(PurchaseService.RECOVERY_QUESTIONS[0], p.recoveryQuestion())
        assertEquals(PurchaseService.AnswerCheck.Correct, p.checkRecoveryAnswer("  REX "))
        assertEquals(true, p.verifyLocalPin("654321"))
    }

    @Test fun wrongAnswersLockAfterFiveForFifteenMinutes() = runBlocking {
        var now = 1_000_000L
        val (http, p, _) = setup { now }
        http.routes["/api/purchase/pin"] = HttpResult(200, """{"ok":true}""")
        p.setPin("123456", PurchaseService.RECOVERY_QUESTIONS[2], "Pizza")
        repeat(4) { assertEquals(PurchaseService.AnswerCheck.Wrong, p.checkRecoveryAnswer("x$it")) }
        assertTrue(p.checkRecoveryAnswer("errada") is PurchaseService.AnswerCheck.Locked)   // 5ª
        assertTrue(p.checkRecoveryAnswer("pizza") is PurchaseService.AnswerCheck.Locked)    // mesmo certa, travada
        now += 16 * 60_000L
        assertEquals(PurchaseService.AnswerCheck.Correct, p.checkRecoveryAnswer("PIZZA"))
    }

    @Test fun panelRoutesAbsentOrAnswering() = runBlocking {
        val (http, p, _) = setup()
        // rota que o painel ainda não tem (404 sem JSON)
        assertEquals("no_route", (p.fetchRecoveryQuestion("LM-7K3Q9X", null) as PurchaseResult.Err).error)
        http.routes["/api/purchase/pin/question"] = HttpResult(404, """{"ok":false,"error":"no_recovery","message":"Sem pergunta."}""")
        assertEquals("no_recovery", (p.fetchRecoveryQuestion("LM-7K3Q9X", null) as PurchaseResult.Err).error)
        http.routes["/api/purchase/pin/question"] = HttpResult(200, """{"ok":true,"question":"Em que cidade você nasceu?"}""")
        assertEquals("Em que cidade você nasceu?", (p.fetchRecoveryQuestion(null, "AB12CD") as PurchaseResult.Ok).value)
        assertTrue(http.bodies["/api/purchase/pin/question"]!!.contains("\"code\":\"AB12CD\""))
        http.routes["/api/purchase/pin/recover"] = HttpResult(403, """{"ok":false,"error":"wrong_answer","message":"Resposta incorreta."}""")
        assertEquals("wrong_answer", (p.recoverPin("LM-7K3Q9X", null, "x", "123456") as PurchaseResult.Err).error)
        http.routes["/api/purchase/pin/recover"] = HttpResult(429, """{"ok":false,"error":"locked","message":"Muitas tentativas. Tente de novo em 1 hora."}""")
        assertEquals("locked", (p.recoverPin("LM-7K3Q9X", null, "x", "123456") as PurchaseResult.Err).error)
        http.routes["/api/purchase/pin/recover"] = HttpResult(200, """{"ok":true,"pinSet":true}""")
        assertTrue(p.recoverPin("LM-7K3Q9X", null, "Bób", "123456") is PurchaseResult.Ok)
        assertTrue(http.bodies["/api/purchase/pin/recover"]!!.contains("\"newPin\":\"123456\""))
        assertNull(p.recoveryQuestion())   // a recuperação remota não inventa pergunta local
    }
}
