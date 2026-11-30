package com.adriano.lumemusic.data

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import com.adriano.lumemusic.engine.RegionService

/**
 * Gêneros do PAÍS da pessoa (Explorar › "Do seu país · {país}", Busca, onboarding e "Para você").
 * Nomes de gêneros locais são nomes próprios e ficam no idioma local; as legendas passam por L() na tela.
 * Só searchQuery/playlistQuery (sem id da Apple): as músicas vêm da busca. País sem tabela: Pop / Hip-Hop / Mais tocadas · {país}.
 */
object LocalGenres {
    private val icons = listOf("star.fill", "headphones", "music.note", "guitars.fill", "flame.fill", "waveform", "sparkles", "sun.max.fill")
    private val tints = listOf(
        0xFFB547L to 0xD9534FL, 0xEC4899L to 0x7C3AEDL, 0x10B981L to 0x059669L, 0x6366F1L to 0x1E1B4BL,
        0xF97316L to 0x991B1BL, 0x06B6D4L to 0x1D4ED8L, 0xF43F5EL to 0x9F1239L, 0x14B8A6L to 0x0F766EL,
    )

    /** Tabela curada (nomes locais). */
    val table: Map<String, List<String>> = mapOf(
        "tr" to listOf("Türkçe Pop", "Arabesk", "Türkçe Rap", "Anadolu Rock", "Türk Halk Müziği"),
        "mx" to listOf("Regional Mexicano", "Corridos Tumbados", "Cumbia"),
        "ar" to listOf("Cumbia", "Cuarteto", "Trap Argentino", "Rock Nacional"),
        "co" to listOf("Vallenato", "Reggaeton Colombiano"),
        "es" to listOf("Flamenco", "Pop Español"),
        "pt" to listOf("Fado", "Kizomba", "Pimba"),
        "us" to listOf("Country", "Hip-Hop"),
        "gb" to listOf("UK Rap", "Britpop"),
        "fr" to listOf("Rap Français", "Variété"),
        "de" to listOf("Deutschrap", "Schlager"),
        "it" to listOf("Pop Italiano", "Rap Italiano"),
        "jp" to listOf("J-Pop", "Anime", "City Pop"),
        "kr" to listOf("K-Pop", "K-R&B", "Trot"),
        "in" to listOf("Bollywood", "Punjabi", "Tamil"),
        "id" to listOf("Dangdut", "Indo Pop"),
        "ph" to listOf("OPM"),
        "th" to listOf("T-Pop", "Luk Thung"),
        "vn" to listOf("V-Pop"),
        "ru" to listOf("Русский поп", "Русский рэп"),
        "ua" to listOf("Український поп"),
        "pl" to listOf("Disco Polo", "Polski Rap"),
        "gr" to listOf("Λαϊκά", "Έντεχνο"),
        "ro" to listOf("Manele", "Pop Românesc"),
        "ng" to listOf("Afrobeats", "Amapiano"),
        "gh" to listOf("Afrobeats", "Amapiano"),
        "za" to listOf("Amapiano"),
        "eg" to listOf("Arabic Pop", "Mahraganat"),
        "sa" to listOf("Arabic Pop", "Khaleeji"),
        "ae" to listOf("Arabic Pop", "Khaleeji"),
        "ma" to listOf("Arabic Pop", "Raï"),
        "se" to listOf("Svensk Pop"),
        "nl" to listOf("Nederpop"),
    )

    /** Nomes dos gêneros do país (sem o Brasil, que usa os gêneros brasileiros já existentes). */
    fun names(cc: String): List<String> = table[cc] ?: emptyList()

    /** Gêneros do país [cc]. Brasil → os gêneros brasileiros; sem tabela → Pop / Hip-Hop / Mais tocadas do país (busca). */
    fun forRegion(cc: String, countryName: String = RegionService.countryName(cc)): List<MusicGenre> {
        if (cc == "br") return MusicGenre.all.filter { it.group == MusicGenre.Group.BRASIL }
        val named = names(cc)
        if (named.isNotEmpty()) return named.mapIndexed { i, n ->
            val (a, b) = tints[i % tints.size]
            MusicGenre("loc_${cc}_$i", n, N("Sucessos do estilo"), MusicGenre.Group.LOCAL, null, cc, "$n hits", n, icons[i % icons.size], a, b)
        }
        val place = if (cc == RegionService.WORLD || countryName.isBlank()) "" else countryName
        val q = if (place.isEmpty()) "" else " $place"
        return listOf(
            Triple("pop", L("Pop · {0}", place), "pop hits$q"),
            Triple("hiphop", L("Hip-Hop · {0}", place), "hip hop rap hits$q"),
            Triple("top", L("Mais tocadas · {0}", place), "top hits$q"),
        ).mapIndexed { i, (id, title, query) ->
            val (a, b) = tints[i % tints.size]
            MusicGenre("loc_${cc}_$id", if (place.isEmpty()) title.substringBefore(" ·") else title, N("Sucessos do estilo"), MusicGenre.Group.LOCAL, null, cc, query, query, icons[i % icons.size], a, b)
        }
    }

    /** Três primeiros gêneros do país da pessoa (sementes do "Para você" quando não há escolha nem histórico). */
    fun seeds(cc: String = RegionService.current): List<MusicGenre> = forRegion(cc).take(3)

    /** Se [id] é de um gênero local ("loc_tr_0"), reconstrói a partir do país. */
    fun byId(id: String, cc: String = RegionService.current): MusicGenre? = forRegion(cc).firstOrNull { it.id == id }
}
