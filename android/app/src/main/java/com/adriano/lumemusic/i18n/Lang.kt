package com.adriano.lumemusic.i18n

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/**
 * Idiomas do Lume Music. O TEXTO EM PORTUGUÊS É A CHAVE: pt-BR não tem arquivo; chave ausente → o próprio português.
 * Dicionários em assets/i18n/<código>.json (copiados da pasta i18n/ da raiz do repositório pelo Gradle).
 */
object Lang {
    data class Language(val code: String, val name: String, val rtl: Boolean)

    const val PREF_KEY = "lume.language"
    const val AUTO = "auto"
    const val SOURCE = "pt-BR"

    private val fallbackLanguages = listOf(
        Language("pt-BR", "Português (Brasil)", false), Language("en", "English", false), Language("es", "Español", false),
        Language("fr", "Français", false), Language("de", "Deutsch", false), Language("it", "Italiano", false),
        Language("nl", "Nederlands", false), Language("pl", "Polski", false), Language("ru", "Русский", false),
        Language("uk", "Українська", false), Language("tr", "Türkçe", false), Language("ar", "العربية", true),
        Language("hi", "हिन्दी", false), Language("zh-Hans", "简体中文", false), Language("zh-Hant", "繁體中文", false),
        Language("ja", "日本語", false), Language("ko", "한국어", false), Language("id", "Bahasa Indonesia", false),
        Language("vi", "Tiếng Việt", false), Language("th", "ไทย", false), Language("sv", "Svenska", false),
        Language("el", "Ελληνικά", false), Language("ro", "Română", false), Language("cs", "Čeština", false),
    )

    /** Os 24 idiomas (languages.json). */
    var languages: List<Language> = fallbackLanguages; private set

    /** Preferência salva: "auto" ou um código da lista. Observável pelo Compose. */
    var preference by mutableStateOf(AUTO); private set

    /** Código do idioma em uso (já resolvido). Observável: ler isto numa composição a redesenha na troca. */
    var resolved by mutableStateOf(SOURCE); private set

    val isRtl: Boolean get() = languages.firstOrNull { it.code == resolved }?.rtl ?: false

    @Volatile private var dict: Map<String, String> = emptyMap()
    private var appContext: Context? = null
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Chamar no Application.onCreate (antes da interface, do serviço de mídia e do widget). */
    fun init(ctx: Context) {
        val app = ctx.applicationContext
        appContext = app
        languages = loadLanguages(app) ?: fallbackLanguages
        preference = try { app.getSharedPreferences("lume_prefs", Context.MODE_PRIVATE).getString(PREF_KEY, AUTO) ?: AUTO } catch (_: Exception) { AUTO }
        if (preference != AUTO && languages.none { it.code == preference }) preference = AUTO
        apply()
    }

    /** Troca o idioma ("auto" ou código) e redesenha a interface na hora. */
    fun set(code: String) {
        val c = if (code == AUTO || languages.any { it.code == code }) code else AUTO
        preference = c
        try { appContext?.getSharedPreferences("lume_prefs", Context.MODE_PRIVATE)?.edit()?.putString(PREF_KEY, c)?.apply() } catch (_: Exception) {}
        apply()
        try { appContext?.let { com.adriano.lumemusic.widget.LumeWidget.requestUpdate(it) } } catch (_: Throwable) {}
        try { com.adriano.lumemusic.audio.PlaybackService.notifyLanguageChanged() } catch (_: Throwable) {}
    }

    private fun apply() {
        val code = if (preference == AUTO) resolveAuto(Locale.getDefault(), languages.map { it.code }.toSet()) else preference
        dict = if (code == SOURCE) emptyMap() else loadDict(code)
        resolved = code
    }

    /** Idioma do aparelho → código da lista: pt-* → pt-BR; zh Hant/TW/HK/MO → zh-Hant; zh-* → zh-Hans; senão o código, se existir; senão "en". */
    fun resolveAuto(locale: Locale, available: Set<String>): String {
        var lang = locale.language.lowercase()
        if (lang == "in") lang = "id"
        return when (lang) {
            "pt" -> SOURCE
            "zh" -> {
                val country = locale.country.uppercase()
                if (locale.script.equals("Hant", true) || country == "TW" || country == "HK" || country == "MO") "zh-Hant" else "zh-Hans"
            }
            else -> if (lang in available) lang else "en"
        }
    }

    private fun loadLanguages(ctx: Context): List<Language>? = try {
        val text = ctx.assets.open("i18n/languages.json").bufferedReader().use { it.readText() }
        (json.parseToJsonElement(text) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val code = (o["code"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            Language(code, (o["name"] as? JsonPrimitive)?.content ?: code, (o["rtl"] as? JsonPrimitive)?.content == "true")
        }.takeIf { it.isNotEmpty() }
    } catch (_: Exception) { null }

    private fun loadDict(code: String): Map<String, String> = try {
        val ctx = appContext ?: return emptyMap()
        val text = ctx.assets.open("i18n/$code.json").bufferedReader().use { it.readText() }
        val o = json.parseToJsonElement(text) as JsonObject
        val map = HashMap<String, String>(o.size * 2)
        for ((k, v) in o) { val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content; if (!s.isNullOrEmpty()) map[k] = s }
        map
    } catch (_: Exception) { emptyMap() }   // sem arquivo (ou inválido): fica em português

    /** Locale para formatar datas e números no idioma do app. */
    fun locale(): Locale = when (resolved) {
        SOURCE -> Locale("pt", "BR")
        "zh-Hans" -> Locale.forLanguageTag("zh-Hans")
        "zh-Hant" -> Locale.forLanguageTag("zh-Hant")
        else -> Locale.forLanguageTag(resolved)
    }

    /** Traduz [key] (o texto em português) e troca {0}, {1}… pelos argumentos. */
    fun tr(key: String, args: Array<out Any?>): String {
        resolved   // lê o estado: a composição que chama L() é redesenhada quando o idioma muda
        val t = dict[key] ?: key
        if (args.isEmpty() || t.indexOf('{') < 0) return t
        return fill(t, args)
    }

    internal fun fill(t: String, args: Array<out Any?>): String {
        val sb = StringBuilder(t.length + 16)
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (c == '{') {
                val j = t.indexOf('}', i + 1)
                if (j > i + 1) {
                    val n = t.substring(i + 1, j).toIntOrNull()
                    if (n != null && n in args.indices) { sb.append(args[n]?.toString() ?: ""); i = j + 1; continue }
                }
            }
            sb.append(c); i++
        }
        return sb.toString()
    }
}

/** Traduz o texto em português (a chave) e preenche {0}, {1}… */
fun L(key: String, vararg args: Any?): String = Lang.tr(key, args)

/** Só marca o texto para tradução (devolve igual). Use em dados estáticos; traduza ao mostrar com L(valor). */
fun N(s: String): String = s
