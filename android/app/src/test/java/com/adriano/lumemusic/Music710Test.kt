package com.adriano.lumemusic
import com.adriano.lumemusic.engine.ImportService
import com.adriano.lumemusic.engine.ImportException
import com.adriano.lumemusic.access.PurchaseService
import org.junit.Assert.*
import org.junit.Test

class Music710Test {
    @Test fun largeCsv() {
        val raw = buildString {
            appendLine("Track URI,Track Name,Artist Name(s)")
            repeat(10000) { appendLine("spotify:track:$it,Song $it,Artist") }
        }
        assertTrue(ImportService.isTable(raw))
        val songs = ImportService.importFromFile(raw,"spotify.csv").tracks
        assertEquals(10000,songs.size)
        assertEquals("Song 9999",songs.last().title)
    }
    @Test fun changedHtml() {
        val raw = """<script defer type="application/json" id='__NEXT_DATA__' >{"props":{"pageProps":{"state":{"data":{"entity":{"tracks":{"items":[{"track":{"name":"Intro","artists":[{"name":"Teste"}]}}]}}}}}}}</script>"""
        val songs = ImportService.parseSpotify(raw,"playlist").tracks
        assertEquals("Teste",songs.single().artist)
    }
    @Test(expected = ImportException::class) fun noEmptyList() {
        ImportService.parseSpotify("""<script id="__NEXT_DATA__">{"props":{"pageProps":{"state":{"data":{"entity":{"trackList":[]}}}}}}</script>""","playlist")
    }
    @Test fun distinctLocalCopies() {
        assertNotEquals(ImportService.deviceId(500,"Intro","Teste",1234), ImportService.deviceId(501,"Intro","Teste",1234))
    }
    @Test fun pixEmail() {
        assertTrue(PurchaseService.isValidEmail("  exemplo+teste@example.org "))
        assertFalse(PurchaseService.isValidEmail("a@b"))
        assertFalse(PurchaseService.isValidEmail(""))
    }
    @Test fun amazonFavorites() {
        val list = ImportService.importFromFile("Song Title,Artist,ASIN\nFriends,Chase Atlantic,TEST","Amazon.csv")
        assertEquals("Friends",list.tracks.single().title)
    }
}
