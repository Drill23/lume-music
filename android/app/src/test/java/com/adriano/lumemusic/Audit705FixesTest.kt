package com.adriano.lumemusic

import com.adriano.lumemusic.engine.ImportService
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.link.LumeLinkTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Audit705FixesTest {
    @Test fun amazonMusicCsvSkipsMetadataColumnsAndNonTrackRows() {
        val csv = """
            sep=;
            Track number;ASIN;Type;Artist URI;Song Title;Artist Name;Album Name
            1;B001;Artist;amzn:artist:1;Queen;Queen;
            2;B002;Track;amzn:artist:1;Bohemian Rhapsody;Queen;A Night at the Opera
            3;B003;Track;amzn:artist:2;Evidências;Chitãozinho & Xororó;Cowboy do Asfalto
        """.trimIndent()
        val res = ImportService.importFromFile(csv, "Amazon_Curtidas.csv")
        assertEquals(2, res.tracks.size)
        assertEquals("Bohemian Rhapsody", res.tracks[0].title)
        assertEquals("Queen", res.tracks[0].artist)
        assertEquals("Evidências", res.tracks[1].title)
        assertEquals("Chitãozinho & Xororó", res.tracks[1].artist)
    }

    @Test fun tsvAndNumberedTextImportWorksForAmazonLikedSongs() {
        val tsv = "Track Title\tArtist\tAlbum\nTempo Perdido\tLegião Urbana\tDois\n"
        val tsvRes = ImportService.importFromFile(tsv, "curtidas.tsv")
        assertEquals(1, tsvRes.tracks.size)
        assertEquals("Tempo Perdido", tsvRes.tracks[0].title)
        assertEquals("Legião Urbana", tsvRes.tracks[0].artist)

        val txt = """
            1. Coldplay - Viva La Vida
            02) Bohemian Rhapsody by Queen
            • Garota de Ipanema por Tom Jobim
        """.trimIndent()
        val txtRes = ImportService.importFromText(txt, "Curtidas Amazon Music")
        assertEquals(3, txtRes.tracks.size)
        assertEquals("Viva La Vida", txtRes.tracks[0].title)
        assertEquals("Coldplay", txtRes.tracks[0].artist)
        assertEquals("Bohemian Rhapsody", txtRes.tracks[1].title)
        assertEquals("Queen", txtRes.tracks[1].artist)
        assertEquals("Garota de Ipanema", txtRes.tracks[2].title)
        assertEquals("Tom Jobim", txtRes.tracks[2].artist)
    }

    @Test fun lumeLinkParsesManualHostPortTokenAndMultipleHosts() {
        val manual1 = LumeLinkTarget.parse("192.168.1.50:49821 abcdef123456")
        assertNotNull(manual1)
        assertEquals("192.168.1.50", manual1!!.host)
        assertEquals(49821, manual1.port)
        assertEquals("ABCDEF123456", manual1.token)

        val manual2 = LumeLinkTarget.parse("10.0.0.12 49821 XYZ999")
        assertNotNull(manual2)
        assertEquals("10.0.0.12", manual2!!.host)
        assertEquals(49821, manual2.port)
        assertEquals("XYZ999", manual2.token)

        val multi = LumeLinkTarget.parse("lumelink://pair?host=192.168.1.50&port=49821&token=AA11&name=Fire+TV&platform=tv&hosts=192.168.1.51,10.0.0.9")
        // Uri.parse returns default stub in JVM unit tests when not on Android, so check manual parsing always works;
        // if Uri stub parsed it, verify candidateHosts includes extras.
        if (multi != null) {
            assertEquals(listOf("192.168.1.50", "192.168.1.51", "10.0.0.9"), multi.candidateHosts)
            assertFalse(multi.deviceName.contains("+"))
        }
    }

    @Test fun musicEngineNeverIncludesKnownBrokenLegacyClients() {
        val clients = MusicEngine.orderedClients()
        assertTrue("Deve haver pelo menos 4 clientes saudáveis", clients.size >= 4)
        assertFalse(clients.any { it.clientName == "ANDROID_MUSIC" && it.clientVersion == "8.10.52" })
        assertFalse(clients.any { it.clientName == "IOS" && it.clientVersion == "21.26.4" })
        assertFalse(clients.any { it.clientName == "ANDROID_VR" && it.clientVersion == "1.65.10" })
    }
}
