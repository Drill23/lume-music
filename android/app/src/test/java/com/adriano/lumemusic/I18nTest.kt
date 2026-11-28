package com.adriano.lumemusic

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.Lang
import com.adriano.lumemusic.i18n.N
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class I18nTest {
    private val codes = setOf("pt-BR", "en", "es", "fr", "de", "ar", "zh-Hans", "zh-Hant", "ja", "id", "cs")

    @Test fun missingKeyReturnsPortugueseAndFillsPlaceholders() {
        assertEquals("Tocar", L("Tocar"))
        assertEquals("Mais de Anitta", L("Mais de {0}", "Anitta"))
        assertEquals("3 de 10 · x", L("{0} de {1} · {2}", 3, 10, "x"))
        assertEquals("sem {5} nem {x}", L("sem {5} nem {x}", "a"))
        assertEquals("Capa", N("Capa"))
    }

    @Test fun autoLanguageFollowsDeviceLocale() {
        assertEquals("pt-BR", Lang.resolveAuto(Locale("pt", "PT"), codes))
        assertEquals("pt-BR", Lang.resolveAuto(Locale("pt"), codes))
        assertEquals("zh-Hant", Lang.resolveAuto(Locale("zh", "TW"), codes))
        assertEquals("zh-Hant", Lang.resolveAuto(Locale("zh", "HK"), codes))
        assertEquals("zh-Hant", Lang.resolveAuto(Locale.forLanguageTag("zh-Hant-CN"), codes))
        assertEquals("zh-Hans", Lang.resolveAuto(Locale("zh", "CN"), codes))
        assertEquals("zh-Hans", Lang.resolveAuto(Locale("zh"), codes))
        assertEquals("id", Lang.resolveAuto(Locale("in", "ID"), codes))
        assertEquals("es", Lang.resolveAuto(Locale("es", "MX"), codes))
        assertEquals("en", Lang.resolveAuto(Locale("sw", "KE"), codes))
    }
}
