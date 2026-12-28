package com.adriano.lumemusic

import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.engine.MusicEngine
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StreamSelfHealingTest {
    @Test fun parsesRealDocsStreamConfigJsonAndDemotesFailingClient() {
        val cfgFile = listOf(File("../../docs/stream-config.json"), File("../docs/stream-config.json"), File("docs/stream-config.json"), File("../../../site/docs/stream-config.json"))
            .firstOrNull { it.exists() } ?: File("../../docs/stream-config.json")
        assertTrue("docs/stream-config.json não encontrado em ${cfgFile.absolutePath}", cfgFile.exists())
        val parsed = MusicEngine.parseStreamConfig(cfgFile.readText())
        assertNotNull("Falhou ao ler docs/stream-config.json", parsed)
        val (clients, ttlMs) = parsed!!
        assertTrue("Esperado >= 4 clientes no stream-config.json, veio ${clients.size}", clients.size >= 4)
        assertEquals("ANDROID deve ser o cliente primário no config", "ANDROID", clients.first().clientName)
        assertTrue("TTL inválido: $ttlMs", ttlMs >= 30 * 60_000L)

        // Simula promoção de 'ios' seguida de falha real -> deve rebaixar 'ios' e não deixá-lo em 1º
        MusicEngine.recordWinnerClient("ios")
        assertEquals("ios", MusicEngine.orderedClients().first().id)
        // Synthetic success metadata exercises the failure path without fetching media.
        val field = MusicEngine::class.java.getDeclaredField("streamClientByVideoId").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val clientsById = field.get(MusicEngine) as MutableMap<String, String>
        clientsById["fixture-local"] = "ios"
        MusicEngine.reportStreamFailed("fixture-local")
        assertNotEquals("ios", MusicEngine.orderedClients().first().id)
    }

    @Test fun liveOfficialYouTubeMusicTrackReturnsPlayable206Beyond1MB() = runBlocking {
        org.junit.Assume.assumeTrue("Teste externo opcional", System.getenv("LUME_LIVE_TEST") == "1")
        // Mesma faixa oficial do YouTube Music que quebrou no print do usuário ('Sweet Like Candy' -> k25Z3iRrCoI)
        val vid = "k25Z3iRrCoI"
        MusicEngine.invalidateStream(vid)
        val stream = MusicEngine.resolveStream(vid)
        assertNotNull("resolveStream retornou null para música oficial do YouTube Music ($vid)", stream)
        assertTrue("URL inválida: ${stream!!.url}", stream.url.startsWith("https://"))
        val ua = stream.headers["User-Agent"] ?: ""
        val r0 = DiscNet.client.newCall(Request.Builder().url(stream.url).header("User-Agent", ua).header("Range", "bytes=0-32767").build()).execute().use { it.code }
        val r1 = DiscNet.client.newCall(Request.Builder().url(stream.url).header("User-Agent", ua).header("Range", "bytes=1100000-1132767").build()).execute().use { it.code }
        println("=== LIVE OFFICIAL YTM TRACK OK: itag=${stream.itag}, winner=${MusicEngine.orderedClients().first().id}, r0=$r0, r1MB=$r1 ===")
        assertTrue("Esperado HTTP 200/206 no início, veio $r0", r0 == 200 || r0 == 206)
        assertTrue("Esperado HTTP 200/206 acima de 1 MB (sem 403!), veio $r1", r1 == 200 || r1 == 206)

        // Verifica que reportStreamFailed rebaixa o cliente que falhou na hora
        val prevWinner = MusicEngine.orderedClients().first().id
        MusicEngine.reportStreamFailed(vid)
        assertNotEquals("Cliente que falhou não foi rebaixado!", prevWinner, MusicEngine.orderedClients().first().id)
    }
}
