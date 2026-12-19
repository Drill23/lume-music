package com.adriano.lumemusic

import com.adriano.lumemusic.ui.screens.RadioBrowserService
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import java.io.File

class PotiguarRadioTest {
    @Test fun localCatalog() = runBlocking {
        val service = RadioBrowserService
        val source = generateSequence(File(".").canonicalFile) { it.parentFile }
            .map { File(it, "windows/style/radios-rn.json") }.first { it.exists() }
        service.loadRegional(source.readText())
        val all = service.stations("BR","br-rn","")
        assertEquals(11, all.size)
        assertEquals(11, all.map { it.id }.distinct().size)
        assertTrue(all.all { it.asTrack().videoId == "radio:" + it.streamUrl })
        assertEquals(6, service.stations("BR","br-rn","natal").size)
        assertEquals(2, service.stations("BR","br-rn","87.9").size)
        assertEquals(1, service.stations("BR","br-rn","olho d'agua").size)
        assertEquals(1, service.stations("BR","br-rn","95,0").size)
        assertEquals(1, service.stations("BR","br-rn","97.0").size)
        assertEquals(all, service.stations("BR","","RN"))
        assertTrue(service.curatedStations.any { it.id == "curated_98fm_prudente" })
    }
}
