package com.adriano.lumemusic.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import java.text.Normalizer
import kotlinx.serialization.json.Json

/** Same artist, genre and energy vocabulary as iPhone and Windows. */
object MusicStyle {
    private var rules = emptyMap<String, Map<String, List<String>>>()
    private val spaces = Regex("[^\\p{L}\\p{N}\\p{M}]+")
    private val marks = Regex("(?<=[a-zA-Z])[\\u0300-\\u036f]+")
    fun key(value: String) = Normalizer.normalize(ArtistAliases.key(value).replace("&"," e "), Normalizer.Form.NFD)
        .replace(marks, "").replace(spaces, " ").trim()
    private var settings: SharedPreferences? = null
    private val blocked = mutableStateOf(emptySet<String>())
    fun init(context: Context) {
        load(context.assets.open("genres.json").bufferedReader().use { it.readText() })
        settings = context.getSharedPreferences("musicStyle", Context.MODE_PRIVATE)
        blocked.value = settings?.getStringSet("blocked", null)?.map(ArtistAliases::key)?.toSet().orEmpty()
    }
    private val classifications = object : LinkedHashMap<String, String>(128, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 1024
    }
    internal fun load(json: String) {
        rules = Json.decodeFromString(json)
        synchronized(classifications) { classifications.clear() }
    }
    fun blocked(name: String) = key(name) in blocked.value
    fun toggle(name: String) {
        val artist = key(name)
        if (artist.isEmpty()) return
        blocked.value = if (blocked(name)) blocked.value - artist else blocked.value + artist
        settings?.edit()?.putStringSet("blocked", blocked.value)?.apply()
    }
    fun hidden(track: Track): Boolean {
        if (blocked.value.isEmpty() || track.sourceService in listOf("Radio","Podcast")) return false
        val art = " "+key(track.artist)+" "
        return blocked.value.any { art.contains(" $it ") }
    }

    private fun matches(group: String, raw: String): Set<String> {
        val text = " "+key(raw)+" "
        return rules[group].orEmpty().filterValues { words -> words.any { text.contains(" $it ") } }.keys
    }
    fun genre(t: Track): String? {
        val id = t.artist + "\u0000" + t.title + "\u0000" + t.album
        synchronized(classifications) { classifications[id]?.let { return it.ifEmpty { null } } }
        val artists = matches("artists",t.artist)
        val tags = matches("markers",t.title+" "+t.album).toMutableSet()
        if ("kpop" in tags) tags.remove("pop")
        if ("sertanejo_modao" in tags) tags.remove("sertanejo_univ")
        val genres = artists + tags
        val result = if (genres.size > 1) "conflict" else genres.firstOrNull()
        synchronized(classifications) { classifications[id] = result.orEmpty() }
        return result
    }
    // Only a validated genre chart can classify a song with an unknown artist.
    fun chartTrack(t: Track, id: String, sub: SertanejoSubgenre): Track? {
        if (!visibleInChart(t, id, sub)) return null
        val style = genre(t)
        return when {
            id == "sertanejo" -> if (style == null || style.startsWith("sertanejo_")) t.copy(radioGenre = style) else null
            id !in rules["artists"].orEmpty() -> t
            style == null || style == id -> t.copy(radioGenre = id)
            else -> null
        }
    }
    fun station(t: Track): String? = (t.radioGenre ?: genre(t))?.takeIf { it in rules["artists"].orEmpty() }
    fun radarArtists(style: String, offset: Int): List<String> {
        val names = rules["radar"]?.get(style).orEmpty()
        if (names.isEmpty()) return artists(style, offset)
        return List(minOf(5, names.size)) { names[(offset + it) % names.size] }
    }
    fun artists(style: String, offset: Int): List<String> {
        val names = rules["artists"]?.get(style).orEmpty().filter { it.length > 2 }
        return List(minOf(5, names.size)) { names[(offset + it) % names.size] }
    }

    fun energy(t: Track): Int {
        val tags = matches("energy",t.title+" "+t.album)
        return when { "soft" in tags -> -1; "up" in tags -> 1; else -> 0 }
    }
    fun allows(t: Track, id: String, sub: SertanejoSubgenre = SertanejoSubgenre.ALL): Boolean {
        if (hidden(t)) return false
        val g = genre(t)
        if (g == "conflict") return false
        val target = when(id) {
            "electronic" -> "eletronica"
            "latin" -> "latina"
            "sertanejo" -> when (sub) {
                SertanejoSubgenre.ALL -> return g?.startsWith("sertanejo_") == true
                SertanejoSubgenre.MODAO -> "sertanejo_modao"
                else -> "sertanejo_univ"
            }
            else -> id
        }
        if (target.startsWith("custom_") || target.startsWith("loc_")) {
            val label = target.removePrefix("custom_")
            val hint = matches("markers",label).singleOrNull()
            return if (hint != null) g == hint else g == null || target.startsWith("custom_") && key(t.artist+" "+t.title+" "+t.album).contains(key(label))
        }
        return g == target
    }
    // Only for validated genre feeds. Unclassified search and autoplay still require allows().
    fun visibleInChart(t: Track, id: String, sub: SertanejoSubgenre) =
        if (sub == SertanejoSubgenre.ALL) !hidden(t) else allows(t, id, sub)

    fun follow(seed: Track, candidates: List<Track>): List<Track> {
        val style = genre(seed)
        val mood = energy(seed)
        val artist = key(LibraryStore.mainArtist(seed.artist))
        return candidates.filter { t ->
            !hidden(t) && (if (style == null) artist.isNotEmpty() && key(LibraryStore.mainArtist(t.artist)) == artist && genre(t) == null
                else style != "conflict" && genre(t) == style) && mood * energy(t) >= 0
        }.sortedBy { kotlin.math.abs(energy(it)-mood) }
    }
}
