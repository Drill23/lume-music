package com.adriano.lumemusic

import com.adriano.lumemusic.access.PurchaseService
import com.adriano.lumemusic.data.ArtistInfo
import com.adriano.lumemusic.data.LyricsBundle
import com.adriano.lumemusic.data.newTrack
import com.adriano.lumemusic.engine.CatalogExplorerService
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.engine.DiscText
import com.adriano.lumemusic.engine.LyricsService
import com.adriano.lumemusic.engine.SuggestionService
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V53SafetyTest {
    /** Bug do gênero MPB: dois nomes diferentes viravam o MESMO artista do Deezer e a LazyRow caía com "Key was already used". */
    @Test fun artistsResolvedToSameDeezerIdAreDeduplicatedKeepingOrder() {
        val list = listOf(
            ArtistInfo("dz_4085", "Antônio Carlos Jobim", "", 4085, null, 1),
            ArtistInfo("dz_1", "Caetano Veloso", "", 1, null, 2),
            ArtistInfo("dz_4085", "Antônio Carlos Jobim", "", 4085, null, 3),
            ArtistInfo("art_fulano", "Fulano", "", null, null, 4),
        )
        val out = CatalogExplorerService.dedupeArtistsById(list)
        assertEquals(listOf("dz_4085", "dz_1", "art_fulano"), out.map { it.id })
        assertEquals(1, out.first().rank)
        assertEquals(out.map { it.id }.size, out.map { it.id }.toSet().size)
    }

    @Test fun urlEncodingHandlesSpecialArtistNames() {
        for (name in listOf("AC/DC", "Guns N' Roses", "Beyoncé", "Florence + The Machine", "#1 & ?", "Sigur Rós")) {
            val enc = DiscNet.enc(name)
            assertFalse(enc.contains('/')); assertFalse(enc.contains(' ')); assertFalse(enc.contains('&')); assertFalse(enc.contains('?')); assertFalse(enc.contains('#'))
        }
    }

    private fun deezerList(vararg rows: Triple<String, String, Long>): kotlinx.serialization.json.JsonElement {
        val body = rows.joinToString(",") { (title, artist, id) -> """{"title":"$title","duration":200,"artist":{"id":$id,"name":"$artist"},"album":{"title":"A","cover_xl":""}}""" }
        return DiscNet.parse("""{"data":[$body]}""")!!
    }

    @Test fun moreFromArtistDropsCurrentTrackAndDuplicates() {
        val cur = newTrack(title = "Toxicity", artist = "System Of A Down")
        val raw = SuggestionService.parseTracks(deezerList(
            Triple("Toxicity", "System Of A Down", 1L), Triple("Chop Suey!", "System Of A Down", 1L),
            Triple("Chop Suey! (Remastered)", "System Of A Down", 1L), Triple("B.Y.O.B.", "System Of A Down", 1L),
        ), "System Of A Down")
        val out = SuggestionService.moreFrom(raw, cur)
        assertEquals(listOf("Chop Suey!", "B.Y.O.B."), out.map { it.title })
        assertTrue(out.none { it.title == "Toxicity" })
    }

    @Test fun similarExcludesSameArtistLimitsTwoPerArtistAndDeduplicates() {
        val cur = newTrack(title = "Toxicity", artist = "System Of A Down")
        val raw = SuggestionService.parseTracks(deezerList(
            Triple("Aerials", "System Of A Down", 1L),
            Triple("Duality", "Slipknot", 2L), Triple("Wait and Bleed", "Slipknot", 2L), Triple("Psychosocial", "Slipknot", 2L),
            Triple("Duality", "Slipknot", 2L),
            Triple("Toxicity", "Outro", 3L),
            Triple("Bodies", "Drowning Pool", 4L),
        ), "x")
        val out = SuggestionService.similarTo(raw, cur, "System Of A Down", 1L)
        assertEquals(listOf("Duality", "Wait and Bleed", "Bodies"), out.map { it.title })
    }

    @Test fun turkishLocaleDoesNotBreakAnswerOrArtistNormalization() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("istanbul igdir", PurchaseService.normalizeAnswer("  İSTANBUL   IĞDIR "))
            assertEquals("istanbul", DiscText.normalize("İSTANBUL"))
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test fun discTextPreservesUnicodeScriptsAndAcDcAndShortNameBoundaries() {
        assertEquals("宇多田ヒカル", DiscText.normalize("宇多田ヒカル"))
        assertEquals("кино", DiscText.normalize("Кино"))
        assertEquals("فيروز", DiscText.normalize("فيروز"))
        assertEquals(listOf("ac dc"), DiscText.splitArtists("AC/DC"))
        assertEquals(listOf("artist a", "artist b"), DiscText.splitArtists("Artist A / Artist B"))
        assertFalse(DiscText.artistMatches("Sia", "Asia"))
        assertFalse(DiscText.artistMatches("Jão", "João Gomes"))
        assertTrue(DiscText.artistMatches("BTS", "BTS feat. Halsey"))
        assertTrue(DiscText.artistMatches("IU", "IU & SUGA"))
        assertTrue(DiscText.artistMatches("AC/DC", "AC/DC"))
    }

    @Test fun lyricsTargetLangAndLegacyCacheCompatibility() {
        assertEquals("pt", LyricsService.targetLang("pt-BR"))
        assertEquals("zh-CN", LyricsService.targetLang("zh-Hans"))
        assertEquals("zh-TW", LyricsService.targetLang("zh-Hant"))
        assertEquals("es", LyricsService.targetLang("es"))
        val legacy = LyricsBundle("k", true, emptyList(), "lrclib", translatedToPT = true, translatedLang = null)
        assertTrue(LyricsService.isTranslatedFor(legacy, "pt"))
        assertFalse(LyricsService.isTranslatedFor(legacy, "en"))
        val modern = LyricsBundle("k", true, emptyList(), "lrclib", translatedToPT = false, translatedLang = "en")
        assertTrue(LyricsService.isTranslatedFor(modern, "en"))
        assertFalse(LyricsService.isTranslatedFor(modern, "pt"))
    }
}
