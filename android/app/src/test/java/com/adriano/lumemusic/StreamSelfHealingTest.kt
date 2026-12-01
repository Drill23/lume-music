package com.adriano.lumemusic

import com.adriano.lumemusic.engine.MusicEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StreamSelfHealingTest {
    @Test fun parsesRealDocsStreamConfigJsonAndPromotesWinner() {
        val cfgFile = listOf(File("../../docs/stream-config.json"), File("../docs/stream-config.json"), File("docs/stream-config.json"))
            .firstOrNull { it.exists() } ?: File("../../docs/stream-config.json")
        assertTrue("docs/stream-config.json não encontrado em ${cfgFile.absolutePath}", cfgFile.exists())
        val parsed = MusicEngine.parseStreamConfig(cfgFile.readText())
        assertNotNull("Falhou ao ler docs/stream-config.json", parsed)
        val (clients, ttlMs) = parsed!!
        assertTrue("Esperado >= 4 clientes no stream-config.json, veio ${clients.size}", clients.size >= 4)
        assertTrue("TTL inválido: $ttlMs", ttlMs >= 30 * 60_000L)

        // Testa promoção de cliente vencedor
        MusicEngine.recordWinnerClient("ios")
        val ordered = MusicEngine.orderedClients()
        assertEquals("ios", ordered.first().id)
    }

    @Test fun liveSelfHealingStreamResolutionWorks() = runBlocking {
        val stream = MusicEngine.resolveStream("dQw4w9WgXcQ")
        assertNotNull("resolveStream retornou null para vídeo público de teste", stream)
        assertTrue("URL inválida: ${stream!!.url}", stream.url.startsWith("https://"))
        println("=== LIVE STREAM OK: itag=${stream.itag}, winner=${MusicEngine.orderedClients().first().id} ===")
    }
}
