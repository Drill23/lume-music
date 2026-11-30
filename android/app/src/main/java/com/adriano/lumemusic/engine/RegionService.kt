package com.adriano.lumemusic.engine

import android.content.Context
import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.adriano.lumemusic.i18n.Lang
import java.util.Locale

/**
 * País da pessoa: UMA fonte só para paradas, feed do Início, buscas, rádio e gêneros.
 * Ordem: escolha manual (Ajustes › País da música) → região do aparelho → país típico do idioma do app → "world".
 * NUNCA cai no Brasil por falta: Brasil só se o país for o Brasil.
 */
object RegionService {
    const val PREF_KEY = "lume.region"
    const val WORLD = "world"

    /** País típico de cada idioma do app (só vale quando o aparelho não informa região). */
    val languageDefault: Map<String, String> = mapOf(
        "pt-BR" to "br", "en" to "us", "es" to "es", "fr" to "fr", "de" to "de", "it" to "it", "nl" to "nl", "pl" to "pl",
        "ru" to "ru", "uk" to "ua", "tr" to "tr", "ar" to "sa", "hi" to "in", "zh-Hans" to "sg", "zh-Hant" to "tw",
        "ja" to "jp", "ko" to "kr", "id" to "id", "vi" to "vn", "th" to "th", "sv" to "se", "el" to "gr", "ro" to "ro", "cs" to "cz",
    )

    private val iso: Set<String> by lazy { Locale.getISOCountries().map { it.lowercase() }.toSet() }

    /** Código ISO-2 minúsculo válido, ou null (vazio, numérico "001", "ZZ"…). */
    fun normalize(raw: String?): String? {
        val c = raw?.trim()?.lowercase() ?: return null
        return if (c.length == 2 && c in iso) c else null
    }

    /** Lógica pura da resolução (testada à parte). [manual] pode ser null/"auto"/"world". */
    fun resolve(manual: String?, deviceCountry: String?, langCode: String): String {
        if (manual.equals(WORLD, ignoreCase = true)) return WORLD
        normalize(manual)?.let { return it }
        normalize(deviceCountry)?.let { return it }
        languageDefault[langCode]?.let { return it }
        // idioma sem país típico (ou código desconhecido): tenta pelo idioma base; senão o mundo — nunca o Brasil por omissão
        val base = langCode.substringBefore('-')
        languageDefault.entries.firstOrNull { it.key.substringBefore('-') == base }?.let { return it.value }
        return WORLD
    }

    private var prefs: android.content.SharedPreferences? = null

    /** Escolha manual ("br", "tr"…), "world", ou null = Automático. */
    var manual by mutableStateOf<String?>(null); private set

    /** País em uso (código ISO-2 minúsculo ou "world"). Observável pelo Compose. */
    var current by mutableStateOf(WORLD); private set

    /** País detectado sem a escolha manual (para mostrar em "Automático (<país>)"). */
    val detected: String get() = resolve(null, deviceCountry(), Lang.resolved)

    /** Chamado quando o país em uso muda (HomeStore/feed recarregam e limpam o que era da região antiga). */
    @Volatile var onChange: ((old: String, new: String) -> Unit)? = null

    private fun deviceCountry(): String? = try { Resources.getSystem().configuration.locales.get(0).country } catch (_: Throwable) { Locale.getDefault().country }

    fun init(ctx: Context) {
        prefs = ctx.applicationContext.getSharedPreferences("lume_prefs", Context.MODE_PRIVATE)
        manual = try { prefs?.getString(PREF_KEY, null)?.takeIf { it.isNotBlank() && it != "auto" } } catch (_: Throwable) { null }
        current = resolve(manual, deviceCountry(), Lang.resolved)
    }

    /** Ajustes › País da música. null = Automático. */
    fun chooseManual(cc: String?) {
        val v = if (cc == null || cc == "auto") null else if (cc.equals(WORLD, true)) WORLD else normalize(cc)
        manual = v
        try { prefs?.edit()?.apply { if (v == null) remove(PREF_KEY) else putString(PREF_KEY, v) }?.apply() } catch (_: Throwable) {}
        refresh()
    }

    /** Recalcula (a escolha manual mudou ou o idioma do app mudou). Avisa só se o país de fato mudou. */
    fun refresh() {
        val old = current
        val new = resolve(manual, deviceCountry(), Lang.resolved)
        if (new == old) return
        current = new
        try { onChange?.invoke(old, new) } catch (_: Throwable) {}
    }

    // ---------------- derivados ----------------

    /** Loja da Apple (RSS/iTunes): o país; "world" usa "us". Resposta vazia → o chamador tenta "us". */
    fun appleCountry(cc: String = current): String = if (cc == WORLD) "us" else cc

    /** "gl" do YouTube: país em MAIÚSCULAS ("world" → "US"). */
    fun ytGl(cc: String = current): String = if (cc == WORLD) "US" else cc.uppercase()

    /** Nome do país no idioma do app (ex.: "Türkiye", "Turquia"). */
    fun countryName(cc: String, locale: Locale = Lang.locale()): String =
        if (cc == WORLD) "" else Locale("", cc.uppercase()).getDisplayCountry(locale).ifBlank { cc.uppercase() }

    /** Bandeira (emoji) a partir do código. */
    fun flag(cc: String): String {
        if (cc == WORLD || cc.length != 2) return "🌎"
        val a = 0x1F1E6 - 'a'.code
        return String(Character.toChars(a + cc[0].lowercaseChar().code)) + String(Character.toChars(a + cc[1].lowercaseChar().code))
    }

    /** Todos os países (código, nome no idioma do app), ordenados por nome, para a lista de escolha. */
    fun allCountries(locale: Locale = Lang.locale()): List<Pair<String, String>> =
        iso.map { it to countryName(it, locale) }.filter { it.second.isNotBlank() }
            .sortedWith(compareBy(java.text.Collator.getInstance(locale)) { it.second })
}

/** Contexto do YouTube Music (hl/gl) centralizado: idioma do app + país da pessoa. */
object YTContext {
    /** Código de idioma do YouTube a partir do idioma do app (pt-BR→"pt", zh-Hans→"zh-CN", zh-Hant→"zh-TW", demais = código). */
    fun hlFor(lang: String): String = when (lang) {
        "pt-BR" -> "pt"
        "zh-Hans" -> "zh-CN"
        "zh-Hant" -> "zh-TW"
        else -> lang
    }

    /**
     * Idioma para as chamadas que o app LÊ por estrutura (busca, rádio, listas): os rótulos de tipo ("Música", "Song", "Vídeo")
     * são conhecidos pelo leitor só em português e inglês; nos outros idiomas usa "en" para o leitor nunca confundir um rótulo
     * com o nome do artista. Nada disso aparece na tela (títulos/artistas não dependem do hl).
     */
    fun parseHlFor(lang: String): String = hlFor(lang).let { if (it == "pt" || it == "en") it else "en" }

    fun hl(): String = parseHlFor(Lang.resolved)
    fun gl(): String = RegionService.ytGl()

    /** Cliente do contexto (web): hl do idioma do app (seguro para o leitor) + gl do país da pessoa. */
    fun webClient(): Map<String, Any> = mapOf(
        "clientName" to "WEB_REMIX", "clientVersion" to "1.20250101.01.00", "hl" to hl(), "gl" to gl(),
    )

    /** Para as listas de "paradas" do YouTube: país escolhido, mas o título da lista é procurado em português OU inglês. */
    fun chartsClient(cc: String): Map<String, Any> = mapOf(
        "clientName" to "WEB_REMIX", "clientVersion" to "1.20250101.01.00", "hl" to "pt",
        "gl" to (RegionService.normalize(cc)?.uppercase() ?: "US"),
    )

    /** Idioma REAL do app (para textos que a pessoa lê direto, como sugestões de busca). */
    fun displayHl(): String = hlFor(Lang.resolved)
}

/** iTunes Search/Lookup na loja do país da pessoa; resposta vazia (loja inexistente ou sem resultado) → tenta "us". */
object Itunes {
    /** Devolve (loja usada, resposta). [build] monta a URL para a loja informada. */
    suspend fun query(build: (country: String) -> String): Pair<String, kotlinx.serialization.json.JsonElement?> {
        val own = RegionService.appleCountry()
        val first = DiscNet.json(build(own))
        if (own == "us" || first["results"].objs().isNotEmpty()) return own to first
        val us = DiscNet.json(build("us"))
        return if (us["results"].objs().isNotEmpty()) "us" to us else own to first
    }
}
