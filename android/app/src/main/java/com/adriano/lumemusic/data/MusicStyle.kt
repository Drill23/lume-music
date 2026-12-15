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
        val artists = matches("artists", t.artist).toMutableSet()
        // "Racionais MC's" has token "mc" which should not collide with funk_br.
        if ("hiphop" in artists && "funk_br" in artists) {
            val artText = " " + key(t.artist) + " "
            val nonMcFunk = rules["artists"]?.get("funk_br").orEmpty().any { it != "mc" && artText.contains(" $it ") }
            if (!nonMcFunk) artists.remove("funk_br")
        }
        val tags = matches("markers", t.title + " " + t.album).toMutableSet()
        if ("kpop" in tags) tags.remove("pop")
        if ("sertanejo_modao" in tags) tags.remove("sertanejo_univ")
        // Brazilian Trap artists ("Funk & Trap BR") frequently carry "trap" in title/album.
        if ("funk_br" in artists && "hiphop" !in artists) tags.remove("hiphop")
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
            id == "sertanejo" -> when (sub) {
                SertanejoSubgenre.MODAO -> if (style == "sertanejo_modao") t.copy(radioGenre = "sertanejo_modao") else null
                SertanejoSubgenre.UNIVERSITARIO -> if (style == null || style == "sertanejo_univ") t.copy(radioGenre = "sertanejo_univ") else null
                SertanejoSubgenre.ALL -> if (style == null || style.startsWith("sertanejo_")) t.copy(radioGenre = style) else null
            }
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
    fun visibleInChart(t: Track, id: String, sub: SertanejoSubgenre): Boolean {
        if (hidden(t)) return false
        if (sub == SertanejoSubgenre.ALL) return true
        if (id == "sertanejo" && sub == SertanejoSubgenre.UNIVERSITARIO) {
            val g = genre(t)
            return g == null || g == "sertanejo_univ"
        }
        return allows(t, id, sub)
    }

    private val automotivoMarkers = setOf(
        "automotivo", "mandelao", "mandela", "mtg", "montagem", "bruxaria", "paredao",
        "ritmada", "mega funk", "mega montagem", "pancadao", "putaria", "vuk", "fluxo"
    )

    fun substyle(t: Track): String? {
        val meta = " " + key(t.title + " " + t.album) + " "
        val full = t.artist + " " + t.title + " " + t.album
        val hits = matches("substyles", full)
        if ("funk_automotivo" in hits && automotivoMarkers.any { meta.contains(" $it ") }) return "funk_automotivo"
        if (hits.size == 1) return hits.first()
        if ("funk_automotivo" in hits && "funk_pop" !in hits) return "funk_automotivo"
        if ("funk_pop" in hits && "funk_automotivo" !in hits) return "funk_pop"
        val art = " " + key(t.artist) + " "
        if (genre(t) == "funk_br" && art.contains(" dj ") && "funk_pop" !in hits) return "funk_automotivo"
        return null
    }

    fun follow(seed: Track, candidates: List<Track>): List<Track> {
        val style = genre(seed)
        val seedSub = substyle(seed)
        val mood = energy(seed)
        val artist = key(LibraryStore.mainArtist(seed.artist))
        return candidates.filter { t ->
            val otherSub = substyle(t)
            !hidden(t) &&
                (seedSub == null || otherSub == null || otherSub == seedSub) &&
                (if (style == null) artist.isNotEmpty() && key(LibraryStore.mainArtist(t.artist)) == artist && genre(t) == null
                else style != "conflict" && genre(t) == style) &&
                mood * energy(t) >= 0
        }.sortedBy { kotlin.math.abs(energy(it)-mood) }
    }

    /**
     * Filtro de coerência para rádio baseada em música/artista (YouTube RDAMVM + Deezer relacionados).
     * Bloqueia RIGOROSAMENTE vazamento entre gêneros (ex.: Sertanejo/Funk/Anime/Eletrônica em Pop)
     * e entre sub-ritmos (ex.: Funk Pop Anitta/Ludmilla/Pedro Sampaio em Funk Automotivo/Mandelão),
     * preservando artistas co-ouvidos ainda fora do dicionário estático.
     */
    fun followCoherent(seed: Track, candidates: List<Track>): List<Track> {
        val rawStyle = genre(seed)
        val style = rawStyle?.takeIf { it != "conflict" }
        val seedSub = substyle(seed)
        val mood = energy(seed)
        data class Entry(val track: Track, val rank: Int, val energyDiff: Int, val order: Int)
        val out = ArrayList<Entry>(candidates.size)
        candidates.forEachIndexed { idx, t ->
            if (hidden(t)) return@forEachIndexed
            val other = genre(t)
            if (other == "conflict") return@forEachIndexed
            if (style != null && other != null && other != style) return@forEachIndexed
            val otherSub = substyle(t)
            if (seedSub != null && otherSub != null && otherSub != seedSub) return@forEachIndexed
            val level = energy(t)
            if (mood * level < 0) return@forEachIndexed
            val rank = when {
                seedSub != null && otherSub == seedSub -> 0
                style != null && other == style -> 1
                else -> 2
            }
            out.add(Entry(t, rank, kotlin.math.abs(level - mood), idx))
        }
        return out.sortedWith(compareBy<Entry> { it.rank }.thenBy { it.energyDiff }.thenBy { it.order }).map { it.track }
    }
}
