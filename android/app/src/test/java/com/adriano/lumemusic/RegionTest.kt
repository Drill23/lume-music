package com.adriano.lumemusic

import com.adriano.lumemusic.access.PurchaseService
import com.adriano.lumemusic.data.LocalGenres
import com.adriano.lumemusic.data.MusicGenre
import com.adriano.lumemusic.engine.ChartPlace
import com.adriano.lumemusic.engine.RegionService
import com.adriano.lumemusic.engine.YTContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class RegionTest {
    @Test fun manualChoiceWinsOverEverything() {
        assertEquals("jp", RegionService.resolve("jp", "TR", "tr"))
        assertEquals("world", RegionService.resolve("world", "BR", "pt-BR"))
        assertEquals("tr", RegionService.resolve("TR", "BR", "pt-BR"))
    }

    @Test fun deviceRegionBeatsLanguage() {
        assertEquals("tr", RegionService.resolve(null, "TR", "pt-BR"))      // turco com o app em português: Turquia
        assertEquals("br", RegionService.resolve("auto", "BR", "en"))
        assertEquals("de", RegionService.resolve("", "de", "en"))
    }

    @Test fun languageDefaultWhenDeviceHasNoRegion() {
        val expected = mapOf("tr" to "tr", "de" to "de", "ja" to "jp", "ko" to "kr", "ar" to "sa", "hi" to "in", "id" to "id", "vi" to "vn", "th" to "th",
            "sv" to "se", "el" to "gr", "ro" to "ro", "cs" to "cz", "uk" to "ua", "ru" to "ru", "pl" to "pl", "nl" to "nl", "it" to "it", "fr" to "fr",
            "es" to "es", "en" to "us", "zh-Hans" to "sg", "zh-Hant" to "tw", "pt-BR" to "br")
        for ((lang, cc) in expected) assertEquals(lang, cc, RegionService.resolve(null, "", lang))
        assertEquals(24, RegionService.languageDefault.size)
    }

    @Test fun invalidDeviceRegionsAreIgnored() {
        assertEquals("tr", RegionService.resolve(null, "001", "tr"))   // M49 numérico
        assertEquals("tr", RegionService.resolve(null, "ZZ", "tr"))
        assertEquals("tr", RegionService.resolve(null, null, "tr"))
        assertNull(RegionService.normalize("XX"))
        assertNull(RegionService.normalize("bra"))
    }

    @Test fun neverFallsBackToBrazilByOmission() {
        // idioma desconhecido e sem região: mundo, nunca Brasil
        assertEquals("world", RegionService.resolve(null, "", "sw"))
        assertEquals("world", RegionService.resolve(null, null, ""))
        assertNotEquals("br", RegionService.resolve(null, "", "xx-YY"))
        // Brasil só quando o país é o Brasil
        for (lang in RegionService.languageDefault.keys) if (lang != "pt-BR") assertNotEquals(lang, "br", RegionService.resolve(null, "", lang))
        assertEquals("br", RegionService.resolve(null, "BR", "tr"))
        // idioma base: "pt" sozinho (sem região) é o português do Brasil do app
        assertEquals("br", RegionService.resolve(null, "", "pt"))
    }

    @Test fun placeForAnyCountry() {
        val tr = ChartPlace.forCountry("tr")
        assertEquals("tr", tr.id); assertEquals("tr", tr.apple); assertEquals("TR", tr.ytm); assertNull(tr.deezerPlaylist)
        assertEquals("🇹🇷", tr.flag)
        // país curado mantém a playlist; país sem nada vira uma parada montada na hora
        assertEquals(1111141961L, ChartPlace.forCountry("br").deezerPlaylist)
        val ke = ChartPlace.forCountry("ke")
        assertEquals("ke", ke.id); assertEquals("ke", ke.apple); assertEquals("KE", ke.ytm)
        // inválido → Global (nunca Brasil)
        assertTrue(ChartPlace.forCountry("xx").isGlobal)
        assertTrue(ChartPlace.forCountry("world").isGlobal)
        assertEquals("tr", ChartPlace.place("tr")!!.id)
        assertNull(ChartPlace.place("xx"))
        // as paradas pedidas existem
        for (cc in ChartPlace.extraCodes) assertEquals(cc, ChartPlace.forCountry(cc).id)
        for (cc in listOf("tr", "ru", "ua", "pl", "nl", "be", "at", "ch", "gr", "ro", "cz", "hu", "dk", "no", "fi", "ie", "nz", "za", "eg", "sa", "ae", "ma", "il", "id", "my", "ph", "sg", "th", "vn", "tw", "hk", "pe", "ve", "ec", "uy", "py", "bo", "cr", "gt", "do", "pr", "ke", "gh"))
            assertTrue(cc, ChartPlace.extraCodes.contains(cc))
    }

    @Test fun chipsPutPersonsCountryFirstThenGlobalThenNeighbors() {
        val chips = ChartPlace.chips("tr")
        assertEquals("tr", chips[0].id)
        assertTrue(chips[1].isGlobal)
        assertEquals(chips.size, chips.map { it.id }.distinct().size)
        // vizinhos da mesma região (Europa) vêm antes dos de outra região
        val europe = chips.drop(2).takeWhile { it.region == chips[0].region }
        assertTrue(europe.isNotEmpty())
        assertTrue(chips.any { it.id == "br" })      // o resto continua disponível
        assertTrue(ChartPlace.chips("world")[0].isGlobal)
    }

    @Test fun youtubeContext() {
        assertEquals("pt", YTContext.hlFor("pt-BR"))
        assertEquals("zh-CN", YTContext.hlFor("zh-Hans"))
        assertEquals("zh-TW", YTContext.hlFor("zh-Hant"))
        assertEquals("tr", YTContext.hlFor("tr"))
        // leitor estrutural só conhece rótulos em pt/en
        assertEquals("pt", YTContext.parseHlFor("pt-BR"))
        assertEquals("en", YTContext.parseHlFor("en"))
        assertEquals("en", YTContext.parseHlFor("tr"))
        assertEquals("US", RegionService.ytGl("world"))
        assertEquals("TR", RegionService.ytGl("tr"))
        assertEquals("us", RegionService.appleCountry("world"))
        assertEquals("tr", RegionService.appleCountry("tr"))
    }

    @Test fun flagsAndNames() {
        assertEquals("🇧🇷", RegionService.flag("br"))
        assertEquals("🌎", RegionService.flag("world"))
        assertEquals("Türkiye", RegionService.countryName("tr", Locale.forLanguageTag("tr")))
        assertTrue(RegionService.allCountries(Locale.ENGLISH).size > 200)
        assertTrue(RegionService.allCountries(Locale.ENGLISH).any { it.first == "tr" })
    }

    @Test fun localGenresPerCountry() {
        val tr = LocalGenres.forRegion("tr", "Türkiye")
        assertEquals(listOf("Türkçe Pop", "Arabesk", "Türkçe Rap", "Anadolu Rock", "Türk Halk Müziği"), tr.map { it.title })
        assertTrue(tr.all { it.group == MusicGenre.Group.LOCAL && it.appleGenreId == null })
        assertEquals(tr.size, tr.map { it.id }.distinct().size)
        assertEquals(listOf("J-Pop", "Anime", "City Pop"), LocalGenres.forRegion("jp", "Japan").map { it.title })
        // Brasil: os gêneros brasileiros atuais
        assertTrue(LocalGenres.forRegion("br", "Brasil").all { it.group == MusicGenre.Group.BRASIL })
        // sem tabela: Pop / Hip-Hop / Mais tocadas do país
        val nz = LocalGenres.forRegion("nz", "New Zealand")
        assertEquals(3, nz.size)
        assertTrue(nz.all { it.title.contains("New Zealand") && it.searchQuery.contains("New Zealand") })
        assertEquals(3, LocalGenres.seeds("tr").size)
        // as tabelas pedidas existem
        for (cc in listOf("tr", "mx", "ar", "co", "es", "pt", "us", "gb", "fr", "de", "it", "jp", "kr", "in", "id", "ph", "th", "vn", "ru", "ua", "pl", "gr", "ro", "ng", "gh", "za", "eg", "sa", "ae", "ma", "se", "nl"))
            assertTrue(cc, LocalGenres.names(cc).isNotEmpty())
        assertFalse(LocalGenres.names("br").isNotEmpty())
    }

    @Test fun priceFormattedWithAppLocaleButStillInReais() {
        assertEquals("R$ 5", PurchaseService.shortPrice("R$ 5,00"))
        val br = PurchaseService.localizedPrice("R$ 5,00", locale = Locale.forLanguageTag("pt-BR"))
        assertTrue(br, br.contains("5,00") && br.contains("R$"))
        val tr = PurchaseService.localizedPrice("R$ 5,00", locale = Locale.forLanguageTag("tr"))
        assertTrue(tr, tr.contains("5,00"))                   // formato do idioma, valor em reais
        val short = PurchaseService.localizedPrice("R$ 5,00", short = true, locale = Locale.forLanguageTag("pt-BR"))
        assertFalse(short, short.contains(",00"))
        assertEquals("sem preço", PurchaseService.localizedPrice("sem preço", locale = Locale.US))
    }
}
