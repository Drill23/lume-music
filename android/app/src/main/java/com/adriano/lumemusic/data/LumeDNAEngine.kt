package com.adriano.lumemusic.data

import android.content.Context
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.engine.CatalogExplorerService
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.engine.RegionService
import com.adriano.lumemusic.engine.SearchService
import com.adriano.lumemusic.i18n.L
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Subgênero dedicado para Sertanejo (Modão & Raiz vs Sertanejo Universitário). */
enum class SertanejoSubgenre(val raw: String) {
    ALL("all"),
    MODAO("modao"),
    UNIVERSITARIO("universitario");

    fun label(): String = when (this) {
        ALL -> L("Todos")
        MODAO -> L("Modão & Raiz")
        UNIVERSITARIO -> L("Universitário")
    }

    fun shortBadge(): String = when (this) {
        ALL -> L("Sertanejo")
        MODAO -> L("Modão & Raiz")
        UNIVERSITARIO -> L("Universitário")
    }
}

data class DNADiscoveryItem(
    val track: Track,
    val genreId: String,
    val badge: String,
    val reason: String,
)

data class DNAFilterChip(
    val id: String,
    val title: String,
    val icon: String,
    val genreId: String?,
    val sertanejoSub: SertanejoSubgenre = SertanejoSubgenre.ALL,
)

/**
 * Lume DNA (6.5) — Algoritmo local e privado de descoberta inédita.
 *
 * Mantém a impressão digital acústica normalizada (`titulo|artistaPrincipal`) de toda faixa já reproduzida na conta,
 * separa Sertanejo em **Modão & Raiz** vs **Universitário**, e alimenta a aba **"Feito para [Nome]"** no Explorar.
 */
object LumeDNAEngine {
    private const val PREFS_NAME = "lume_dna_v1"
    private const val KEY_FINGERPRINTS = "played_fps"
    private const val MAX_STORED = 4000

    private var appCtx: Context? = null
    private val persisted = LinkedHashSet<String>()
    private val sessionSkipped = HashSet<String>()
    private val cache = LinkedHashMap<String, Pair<List<DNADiscoveryItem>, Long>>()

    private val reMarks = Regex("\\p{M}+")
    private val reParens = Regex("""\s*[\(\[][^\)\]]*(ao vivo|live|official|video|clipe|audio|lyric|letra|remaster|acustico|acoustic|feat\.?|part\.?|versao|version|edit|radio)[^\)\]]*[\)\]]""")
    private val reDash = Regex("""\s*-\s*(ao vivo|live|single|remaster.*|acustico.*)$""")
    private val reNonAlnum = Regex("""[^a-z0-9\s]""")
    private val reSpaces = Regex("""\s+""")

    fun init(context: Context) {
        appCtx = context.applicationContext
        val prefs = appCtx!!.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getStringSet(KEY_FINGERPRINTS, null)
        if (saved != null) synchronized(persisted) { persisted.addAll(saved) }
        hydrateFromLibrary()
    }

    fun normalizeText(raw: String): String {
        var s = Normalizer.normalize(raw, Normalizer.Form.NFD).replace(reMarks, "").lowercase(Locale.ROOT)
        s = reParens.replace(s, "")
        s = reDash.replace(s, "")
        s = reNonAlnum.replace(s, " ")
        return reSpaces.replace(s.trim(), " ")
    }

    fun fingerprint(title: String, artist: String): String {
        val main = LibraryStore.mainArtist(artist)
        return "${normalizeText(title)}|${normalizeText(main)}"
    }

    fun fingerprint(track: Track): String = fingerprint(track.title, track.artist)

    fun hydrateFromLibrary() {
        var added = false
        synchronized(persisted) {
            for ((id, count) in LibraryStore.playCounts) {
                if (count > 0) {
                    LibraryStore.tracksById[id]?.let { if (persisted.add(fingerprint(it))) added = true }
                }
            }
            for (id in LibraryStore.recentIds) {
                LibraryStore.tracksById[id]?.let { if (persisted.add(fingerprint(it))) added = true }
            }
        }
        if (added) persist()
    }

    fun markPlayed(track: Track) {
        val fp = fingerprint(track)
        val changed = synchronized(persisted) { persisted.add(fp) }
        if (changed) persist()
    }

    fun exportFingerprints(): List<String> = synchronized(persisted) { persisted.take(MAX_STORED) }

    fun importFingerprints(list: List<String>) {
        if (list.isEmpty()) return
        synchronized(persisted) { persisted.addAll(list) }
        persist()
    }

    private fun persist() {
        val ctx = appCtx ?: return
        val copy = synchronized(persisted) { persisted.take(MAX_STORED).toSet() }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_FINGERPRINTS, copy).apply()
    }

    fun hasPlayed(track: Track): Boolean {
        if ((LibraryStore.playCounts[track.id] ?: 0) > 0) return true
        if (track.id in LibraryStore.recentIds) return true
        if (AudioPlayer.currentTrack?.id == track.id) return true
        val fp = fingerprint(track)
        synchronized(persisted) { if (fp in persisted) return true }
        synchronized(sessionSkipped) { if (fp in sessionSkipped) return true }
        return false
    }

    fun markShownInRound(tracks: List<Track>) {
        synchronized(sessionSkipped) {
            for (t in tracks) sessionSkipped.add(fingerprint(t))
            if (sessionSkipped.size > 240) sessionSkipped.clear()
        }
    }

    // ---------- Classificador Sertanejo: Modão & Raiz vs Universitário ----------

    private val modaoArtists = listOf(
        "chitaozinho", "xororo", "zeze di camargo", "bruno & marrone", "bruno e marrone",
        "milionario", "jose rico", "trio parada dura", "tiao carreiro", "pardinho",
        "leandro & leonardo", "leandro e leonardo", "leonardo", "daniel", "sergio reis",
        "almir sater", "eduardo costa", "gian & giovani", "gian e giovani",
        "mato grosso", "mathias", "joao paulo & daniel", "amado batista",
        "roberta miranda", "rionegro", "rio negro & solimoes", "cezar & paulinho",
        "joao mineiro", "marciano", "gino & geno", "guilherme & santiago",
        "rick & renner", "chrystian & ralf", "christian & ralf", "teodoro & sampaio",
        "pena branca", "xavantinho", "lourenco & lourival", "ze rico",
        "cesar menotti", "victor & leo", "victor e leo", "paula fernandes",
        "joao carreiro", "jads & jadson", "di paullo & paulino", "tonico & tinoco"
    )

    private val modaoKeywords = listOf(
        "modao", "moda de viola", "raiz", "classico", "viola caipira", "boteco",
        "evidencias", "boate azul", "fio de cabelo", "dormi na praca", "telefone mudo",
        "majestade o sabia", "estrada da vida", "sinonimos", "chalana", "menino da porteira"
    )

    private val universitarioArtists = listOf(
        "jorge & mateus", "jorge e mateus", "henrique & juliano", "henrique e juliano",
        "gusttavo lima", "marilia mendonca", "ze neto & cristiano", "ze neto e cristiano",
        "maiara & maraisa", "maiara e maraisa", "matheus & kauan", "matheus e kauan",
        "ana castela", "luan santana", "hugo & guilherme", "murilo huff", "simone mendes",
        "simone & simaria", "israel & rodolffo", "gustavo mioto", "guilherme & benuto",
        "lauana prado", "clayton & romario", "ze felipe", "mari fernandez", "nattan",
        "luan pereira", "diego & victor hugo", "felipe araujo", "fernando & sorocaba",
        "marcos & belutti", "joao bosco & vinicius", "munhoz & mariano", "yasmin santos",
        "matheus fernandes", "rai saia rodada", "henrique & diego", "luiza & maurilio",
        "fred & fabricio", "rayane & rafaela", "joao gomes", "manu bahtidao", "traia veia"
    )

    fun classifySertanejo(track: Track): SertanejoSubgenre {
        val art = normalizeText(track.artist)
        val title = normalizeText(track.title)
        val album = normalizeText(track.album)
        val combined = "$art $title $album"

        val isModaoArt = modaoArtists.any { art.contains(it) }
        val isModaoKw = modaoKeywords.any { combined.contains(it) }
        val isUnivArt = universitarioArtists.any { art.contains(it) }

        if (isModaoArt && !isUnivArt) return SertanejoSubgenre.MODAO
        if (isUnivArt && !isModaoKw) return SertanejoSubgenre.UNIVERSITARIO
        if (isModaoKw) return SertanejoSubgenre.MODAO
        return SertanejoSubgenre.UNIVERSITARIO
    }

    private fun deepQueries(genreId: String, sub: SertanejoSubgenre, offset: Int): List<String> {
        val pool = when (genreId) {
            "sertanejo" -> when (sub) {
                SertanejoSubgenre.MODAO -> listOf(
                    "modao sertanejo raiz classicos",
                    "moda de viola sertanejo antigo melhores",
                    "chitaozinho xororo zeze di camargo bruno marrone",
                    "milionario jose rico trio parada dura tiao carreiro",
                    "sertanejo raiz anos 90 2000 boteco",
                )
                SertanejoSubgenre.UNIVERSITARIO -> listOf(
                    "sertanejo universitario descobertas novas",
                    "sertanejo universitario lado b sucessos",
                    "jorge mateus henrique juliano hugo guilherme",
                    "ana castela lauana prado murilo huff gustavo mioto",
                    "matheus kauan ze neto cristiano clayton romario",
                )
                SertanejoSubgenre.ALL -> listOf(
                    "sertanejo descobertas novas brasil",
                    "modao sertanejo raiz classicos",
                    "sertanejo universitario lado b melhores",
                )
            }
            "funk_br" -> listOf(
                "mc hariel mc ryan sp mc ig funk",
                "mc poze do rodo mc cabelinho mc paiva funk",
                "mc livinho mc kevin mc pedrinho funk",
                "mc davi mc don juan mc daniel funk brasil",
            )
            "pagode" -> listOf(
                "grupo menos e mais ferrugem sorriso maroto pagode",
                "pericles thiaguinho turma do pagode samba",
                "exaltasamba revelacao pixote pagode raiz",
                "dilsinho belo jeito moleque pagode",
            )
            "mpb" -> listOf(
                "djavan caetano veloso chico buarque mpb",
                "elis regina marisa monte milton nascimento mpb",
                "seu jorge tim maia gilberto gil mpb",
                "tom jobim vinicius de moraes bossa nova",
            )
            "forro" -> listOf(
                "joao gomes nattan mari fernandez piseiro forro",
                "wesley safadao xand aviao tarcisio do acordeon forro",
                "calcinha preta limao com mel forro das antigas",
                "falamansa luiz gonzaga dominguinhos forro pe de serra",
            )
            "gospel" -> listOf(
                "gabriela rocha aline barros fernandinho louvor gospel",
                "morada isaias saad casa worship gospel brasil",
                "thalles roberto anderson freire midian lima louvor",
                "fhop music ministerio zoe adoracao gospel",
            )
            "reggae" -> listOf(
                "natiruts maneva planta e raiz reggae brasil",
                "armandinho ponto de equilibrio chimarruts reggae",
                "bob marley peter tosh steel pulse reggae roots",
                "cidade negra edson gomes tribo de jah maskavo reggae",
                "soja sticky fingers damian marley stephen marley reggae",
                "ub40 inner circle sublime alpha blondy reggae",
            )
            "rock" -> listOf(
                "queen pink floyd led zeppelin classic rock",
                "nirvana foo fighters red hot chili peppers rock",
                "legiao urbana charlie brown jr capital inicial rock nacional",
                "engenheiros do hawaii paralamas titas cpm 22 rock brasil",
            )
            "pop" -> listOf(
                "dua lipa billie eilish olivia rodrigo pop",
                "taylor swift sabrina carpenter ariana grande pop",
                "ed sheeran harry styles shawn mendes pop",
                "lady gaga katy perry bruno mars pop",
            )
            "hiphop" -> listOf(
                "kendrick lamar drake j cole hip hop rap",
                "eminem 50 cent tupac snoop dogg rap",
                "travis scott metro boomin future trap rap",
                "racionais mcs emicida djonga bk rap nacional",
            )
            "rnb" -> listOf(
                "sza frank ocean daniel caesar r&b soul",
                "the weeknd usher alicia keys r&b",
                "summer walker giveon brent faiyaz r&b",
                "bryson tiller khalid h.e.r. neo soul r&b",
                "jhene aiko victoria monet miguel r&b",
            )
            "eletronica", "electronic" -> listOf(
                "alok vintage culture mochakk house electronic",
                "calvin harris david guetta martin garrix edm",
                "tiesto avicii kygo melodic house electronic",
                "daft punk deadmau5 skrillex electronic dance",
            )
            "country" -> listOf(
                "morgan wallen luke combs chris stapleton country",
                "zach bryan tyler childers jelly roll country",
                "shania twain alan jackson george strait country",
                "johnny cash dolly parton willie nelson country",
            )
            "latina", "latin" -> listOf(
                "bad bunny karol g feid reggaeton",
                "j balvin maluma rauw alejandro reggaeton",
                "daddy yankee ozuna nicky jam reggaeton",
                "romeo santos marc anthony bachata salsa",
            )
            "kpop" -> listOf(
                "bts blackpink stray kids kpop",
                "newjeans seventeen aespa twice kpop",
                "ive le sserafim txt enhypen kpop",
            )
            "metal" -> listOf(
                "metallica iron maiden megadeth heavy metal",
                "slipknot system of a down korn metal",
                "black sabbath judas priest slayer heavy metal",
                "sepultura angra avenged sevenfold metal",
            )
            "indie" -> listOf(
                "arctic monkeys tame impala the neighbourhood indie",
                "lana del rey cigarettes after sex mac demarco indie",
                "clairo mitski phoebe bridgers indie pop",
                "the strokes vampire weekend cage the elephant indie rock",
            )
            "jazz" -> listOf(
                "miles davis john coltrane chet baker jazz",
                "ella fitzgerald louis armstrong billie holiday jazz",
                "frank sinatra nina simone norah jones jazz",
            )
            "classica" -> listOf(
                "beethoven mozart chopin classical piano",
                "vivaldi bach tchaikovsky classical orchestra",
                "ludovico einaudi max richter olafur arnalds piano",
            )
            "soundtrack" -> listOf(
                "hans zimmer john williams movie soundtrack",
                "joe hisaishi ramin djawadi epic score",
                "hiroyuki sawano yoko shimomura anime game ost",
            )
            else -> {
                val g = MusicGenre.all.firstOrNull { it.id == genreId }
                listOf(g?.searchQuery ?: "$genreId music", "${g?.title ?: genreId} melhores musicas")
            }
        }
        val start = abs(offset) % pool.size
        return (0 until minOf(3, pool.size)).map { pool[(start + it) % pool.size] }
    }

    private val genreArtistHints: List<Pair<String, List<String>>> = listOf(
        "reggae" to listOf("bob marley", "natiruts", "maneva", "planta e raiz", "armandinho", "ponto de equilibrio", "cidade negra", "chimarruts", "edson gomes", "tribo de jah", "maskavo", "soja", "sublime", "ub40", "damian marley", "stephen marley", "peter tosh", "steel pulse", "sticky fingers", "reggae", "dub", "roots"),
        "funk_br" to listOf("mc ", "anitta", "ludmilla", "kevin", "hariel", "ryan sp", "livinho", "pedrinho", "poze", "orochi", "matue", "teto", "wiu", "funk", "baile", "mandela"),
        "pagode" to listOf("menos e mais", "ferrugem", "pericles", "sorriso maroto", "turma do pagode", "exaltasamba", "belo", "thiaguinho", "dilsinho", "zeca pagodinho", "alcione", "revelacao", "pixote", "pagode", "samba"),
        "forro" to listOf("joao gomes", "nattan", "mari fernandez", "wesley safadao", "xand aviao", "falamansa", "calcinha preta", "luiz gonzaga", "dominguinhos", "baroes da pisadinha", "forro", "piseiro", "vaquejada"),
        "gospel" to listOf("gabriela rocha", "aline barros", "fernandinho", "morada", "isaias saad", "casa worship", "thalles roberto", "anderson freire", "damares", "hillsong", "gospel", "louvor", "adoracao", "worship"),
        "mpb" to listOf("djavan", "caetano veloso", "chico buarque", "gilberto gil", "elis regina", "marisa monte", "seu jorge", "tim maia", "milton nascimento", "gal costa", "alceu valenca", "tom jobim", "anavitoria", "mpb", "bossa nova"),
        "rock" to listOf("queen", "pink floyd", "led zeppelin", "nirvana", "foo fighters", "red hot chili", "linkin park", "coldplay", "imagine dragons", "legiao urbana", "charlie brown", "capital inicial", "engenheiros do hawaii", "paralamas", "titas", "cpm 22", "pitty", "rock", "punk"),
        "metal" to listOf("metallica", "iron maiden", "slipknot", "system of a down", "megadeth", "black sabbath", "avenged sevenfold", "rammstein", "sepultura", "angra", "korn", "deftones", "metal"),
        "hiphop" to listOf("eminem", "drake", "kendrick lamar", "travis scott", "kanye west", "tupac", "2pac", "50 cent", "snoop dogg", "racionais", "emicida", "djonga", "criolo", "sabotage", "filipe ret", "l7nnon", "hip hop", "rap", "trap"),
        "eletronica" to listOf("alok", "vintage culture", "calvin harris", "david guetta", "martin garrix", "tiesto", "avicii", "skrillex", "daft punk", "kygo", "marshmello", "fred again", "mochakk", "eletronica", "electronic", "house", "techno", "edm", "dance", "phonk"),
        "rnb" to listOf("the weeknd", "sza", "frank ocean", "bruno mars", "alicia keys", "usher", "chris brown", "beyonce", "daniel caesar", "h.e.r.", "summer walker", "giveon", "brent faiyaz", "bryson tiller", "khalid", "jhene aiko", "victoria monet", "miguel", "erykah badu", "mary j blige", "ne-yo", "trey songz", "kehlani", "partynextdoor", "r&b", "rnb", "neo soul"),
        "disco_funk" to listOf("kool & the gang", "kool and the gang", "earth wind", "chic", "bee gees", "kc and the sunshine", "donna summer", "gloria gaynor", "rick james", "commodores", "disco"),
        "pop" to listOf("taylor swift", "dua lipa", "billie eilish", "ariana grande", "justin bieber", "ed sheeran", "harry styles", "olivia rodrigo", "sabrina carpenter", "lady gaga", "katy perry", "pop"),
        "latina" to listOf("bad bunny", "karol g", "j balvin", "maluma", "feid", "daddy yankee", "ozuna", "rauw alejandro", "shakira", "peso pluma", "reggaeton", "salsa", "bachata", "latin"),
        "kpop" to listOf("bts", "blackpink", "stray kids", "twice", "newjeans", "seventeen", "aespa", "exo", "jung kook", "k-pop", "kpop"),
        "indie" to listOf("arctic monkeys", "tame impala", "lana del rey", "the neighbourhood", "cigarettes after sex", "mac demarco", "clairo", "mitski", "phoebe bridgers", "indie"),
        "jazz" to listOf("miles davis", "john coltrane", "frank sinatra", "ella fitzgerald", "louis armstrong", "chet baker", "nina simone", "norah jones", "jazz", "blues"),
        "classica" to listOf("beethoven", "mozart", "chopin", "bach", "vivaldi", "tchaikovsky", "debussy", "ludovico einaudi", "classica", "classical", "orchestra"),
        "country" to listOf("morgan wallen", "luke combs", "chris stapleton", "zach bryan", "shania twain", "johnny cash", "dolly parton", "country"),
        "soundtrack" to listOf("hans zimmer", "john williams", "joe hisaishi", "ramin djawadi", "soundtrack", "ost", "anime"),
    )

    private fun visibleGenres(): List<MusicGenre> {
        val isBR = RegionService.current == "br"
        return if (isBR) MusicGenre.all else MusicGenre.all.filter { it.group != MusicGenre.Group.BRASIL }
    }

    fun topUserArtists(limit: Int = 6): List<String> {
        val weights = HashMap<String, Pair<String, Double>>()
        fun add(raw: String, w: Double) {
            val clean = LibraryStore.mainArtist(raw).trim()
            val key = normalizeText(clean)
            if (key.length < 2) return
            val cur = weights[key]
            weights[key] = (cur?.first ?: clean) to ((cur?.second ?: 0.0) + w)
        }
        for ((id, cnt) in LibraryStore.playCounts) {
            if (cnt > 0) LibraryStore.tracksById[id]?.let { add(it.artist, minOf(cnt, 25) * 1.5) }
        }
        LibraryStore.favoriteIds.take(60).forEach { id -> LibraryStore.tracksById[id]?.let { add(it.artist, 4.0) } }
        LibraryStore.recentIds.take(50).forEach { id -> LibraryStore.tracksById[id]?.let { add(it.artist, 2.0) } }
        LibraryStore.followedArtists.take(30).forEach { add(it, 5.0) }
        return weights.values.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    fun preferredGenres(): List<MusicGenre> {
        val visible = visibleGenres()
        val byId = visible.associateBy { it.id }
        val scores = HashMap<String, Double>()

        val weighted = mutableListOf<Pair<Track, Double>>()
        for ((id, cnt) in LibraryStore.playCounts) {
            if (cnt > 0) LibraryStore.tracksById[id]?.let { weighted += it to (minOf(cnt, 10) * 1.2) }
        }
        LibraryStore.favoriteIds.take(60).forEach { id -> LibraryStore.tracksById[id]?.let { weighted += it to 2.5 } }
        LibraryStore.recentIds.take(50).forEach { id -> LibraryStore.tracksById[id]?.let { weighted += it to 1.5 } }

        for ((tr, w) in weighted) {
            val combined = normalizeText("${tr.sourceService} ${tr.artist} ${tr.album} ${tr.title}")
            val art = normalizeText(tr.artist)
            if (combined.contains("sertanejo") || modaoArtists.any { art.contains(it) } || universitarioArtists.any { art.contains(it) }) {
                scores["sertanejo"] = (scores["sertanejo"] ?: 0.0) + 2.2 * w
                continue
            }
            for ((gid, kws) in genreArtistHints) {
                if (kws.any { combined.contains(it) }) {
                    scores[gid] = (scores[gid] ?: 0.0) + 2.0 * w
                    break
                }
            }
        }
        for (fa in LibraryStore.followedArtists) {
            val norm = normalizeText(fa)
            if (modaoArtists.any { norm.contains(it) } || universitarioArtists.any { norm.contains(it) }) {
                scores["sertanejo"] = (scores["sertanejo"] ?: 0.0) + 4.0
            } else {
                for ((gid, kws) in genreArtistHints) {
                    if (kws.any { norm.contains(it) }) {
                        scores[gid] = (scores[gid] ?: 0.0) + 4.0
                        break
                    }
                }
            }
        }

        val ranked = scores.entries.sortedByDescending { it.value }.mapNotNull { byId[it.key] }.toMutableList()
        val defaults = if (RegionService.current == "br") {
            listOf("sertanejo", "reggae", "funk_br", "pop", "rock", "pagode", "mpb", "forro", "gospel", "eletronica", "rnb", "hiphop", "country", "latina", "indie", "metal", "kpop", "jazz", "classica", "soundtrack")
        } else {
            listOf("pop", "rock", "reggae", "hiphop", "rnb", "eletronica", "country", "indie", "latina", "metal", "kpop", "jazz", "classica", "soundtrack")
        }
        for (d in defaults) {
            val g = byId[d]
            if (g != null && ranked.none { it.id == g.id }) ranked.add(g)
        }
        for (g in visible) {
            if (ranked.none { it.id == g.id }) ranked.add(g)
        }
        return ranked
    }

    fun discoveryFilterChips(): List<DNAFilterChip> {
        val chips = mutableListOf(DNAFilterChip("all", L("Mix Para você"), "sparkles", null, SertanejoSubgenre.ALL))
        val ordered = preferredGenres()
        var sertanejoAdded = false
        for (g in ordered) {
            if (g.id == "sertanejo") {
                if (!sertanejoAdded) {
                    sertanejoAdded = true
                    chips += DNAFilterChip("sertanejo_modao", L("Modão & Raiz"), "guitars.fill", "sertanejo", SertanejoSubgenre.MODAO)
                    chips += DNAFilterChip("sertanejo_univ", L("Sertanejo Univ."), "music.mic", "sertanejo", SertanejoSubgenre.UNIVERSITARIO)
                }
            } else {
                chips += DNAFilterChip(g.id, L(g.title), g.icon, g.id)
            }
        }
        if (RegionService.current == "br" && !sertanejoAdded) {
            chips.add(1, DNAFilterChip("sertanejo_univ", L("Sertanejo Univ."), "music.mic", "sertanejo", SertanejoSubgenre.UNIVERSITARIO))
            chips.add(1, DNAFilterChip("sertanejo_modao", L("Modão & Raiz"), "guitars.fill", "sertanejo", SertanejoSubgenre.MODAO))
        }
        return chips
    }

    /** Descoberta inédita para QUALQUER estilo livre (ex: "Reggae Roots", "Brega Funk", "Blues", "Lo-Fi", "Phonk"). */
    suspend fun discoverCustomStyle(rawStyle: String, seedOffset: Int = 0, limit: Int = 24): List<DNADiscoveryItem> {
        val style = rawStyle.trim()
        if (style.isEmpty()) return emptyList()
        val key = "custom|${normalizeText(style)}|$seedOffset"
        val now = System.currentTimeMillis()
        synchronized(cache) {
            cache[key]?.let { (items, at) ->
                if (now - at < 180_000L) return items.filter { !hasPlayed(it.track) }
            }
        }
        val variants = listOf(
            "$style melhores musicas descobertas",
            "$style novidades 2025 2026",
            "$style classicos lado b",
            "$style hidden gems",
        )
        val start = abs(seedOffset) % variants.size
        val queries = (0 until 3).map { variants[(start + it) % variants.size] }
        val pool = coroutineScope {
            val jobs = queries.map { q -> async { runCatching { MusicEngine.searchSongs(q, 22) }.getOrDefault(emptyList()) } } +
                async {
                    runCatching {
                        val pls = SearchService.playlists(style, 3)
                        val out = mutableListOf<Track>()
                        for (pl in pls.take(2)) {
                            val trs = CatalogExplorerService.playlistTracks(pl.deezerId)
                            out += trs.drop(minOf(6, trs.size / 4)).take(25)
                        }
                        out
                    }.getOrDefault(emptyList())
                }
            jobs.awaitAll().flatten()
        }
        val synthetic = MusicGenre(
            id = "custom_${normalizeText(style)}",
            title = style,
            subtitle = style,
            group = MusicGenre.Group.INTERNACIONAL,
            appleGenreId = null,
            appleCountry = RegionService.current,
            searchQuery = style,
            playlistQuery = style,
            icon = "sparkles",
            hexA = 0xA855F7,
            hexB = 0x06B6D4,
        )
        val result = rankAndFilter(pool, synthetic, SertanejoSubgenre.ALL, seedOffset, limit)
        if (result.isNotEmpty()) synchronized(cache) { cache[key] = result to now }
        return result
    }

    suspend fun discoverUnheard(
        genre: MusicGenre,
        subgenre: SertanejoSubgenre = SertanejoSubgenre.ALL,
        seedOffset: Int = 0,
        limit: Int = 24,
    ): List<DNADiscoveryItem> {
        val key = "genre|${genre.id}|${subgenre.raw}|$seedOffset"
        val now = System.currentTimeMillis()
        synchronized(cache) {
            cache[key]?.let { (items, at) ->
                if (now - at < 180_000L) return items.filter { !hasPlayed(it.track) }
            }
        }

        val queries = deepQueries(genre.id, subgenre, seedOffset)
        val plQuery = when {
            genre.id == "sertanejo" && subgenre == SertanejoSubgenre.MODAO -> "modao sertanejo raiz"
            genre.id == "sertanejo" && subgenre == SertanejoSubgenre.UNIVERSITARIO -> "sertanejo universitario"
            else -> genre.playlistQuery
        }

        val pool = coroutineScope {
            val jobs = queries.map { q -> async { runCatching { MusicEngine.searchSongs(q, 22) }.getOrDefault(emptyList()) } } +
                async {
                    runCatching {
                        val pls = SearchService.playlists(plQuery, 4)
                        val out = mutableListOf<Track>()
                        for (pl in pls.take(2)) {
                            val trs = CatalogExplorerService.playlistTracks(pl.deezerId)
                            out += trs.drop(minOf(10, trs.size / 3)).take(25)
                        }
                        out
                    }.getOrDefault(emptyList())
                }
            jobs.awaitAll().flatten()
        }

        val result = rankAndFilter(pool, genre, subgenre, seedOffset, limit)
        if (result.isNotEmpty()) synchronized(cache) { cache[key] = result to now }
        return result
    }

    suspend fun discoverForYou(filter: DNAFilterChip, seedOffset: Int = 0, limit: Int = 28): List<DNADiscoveryItem> {
        val gid = filter.genreId
        if (gid != null) {
            val genre = MusicGenre.all.firstOrNull { it.id == gid } ?: return emptyList()
            return discoverUnheard(genre, filter.sertanejoSub, seedOffset, limit)
        }
        val genres = preferredGenres().take(4)
        val seedArtists = topUserArtists(4).drop(seedOffset % 2).take(2)
        val buckets = coroutineScope {
            val genreJobs = genres.mapIndexed { idx, g ->
                val sub = if (g.id == "sertanejo") {
                    if (seedOffset % 2 == 0) SertanejoSubgenre.UNIVERSITARIO else SertanejoSubgenre.MODAO
                } else SertanejoSubgenre.ALL
                async { discoverUnheard(g, sub, seedOffset + idx, 10) }
            }
            val artistJobs = seedArtists.map { art ->
                async {
                    val qs = listOf("musicas parecidas com $art", "$art melhores musicas lado b")
                    val pool = qs.flatMap { q -> runCatching { MusicEngine.searchSongs(q, 14) }.getOrDefault(emptyList()) }
                    val seen = HashSet<String>()
                    val out = mutableListOf<DNADiscoveryItem>()
                    for (tr in pool) {
                        if (tr.duration > 720.0 || tr.title.isBlank() || tr.artist.isBlank()) continue
                        if (hasPlayed(tr)) continue
                        if (seen.add(fingerprint(tr))) {
                            out += DNADiscoveryItem(tr, "affinity", art, L("Inédita · Porque você ouve {0}", art))
                            if (out.size >= 8) break
                        }
                    }
                    out
                }
            }
            (genreJobs + artistJobs).awaitAll().filter { it.isNotEmpty() }
        }
        val merged = mutableListOf<DNADiscoveryItem>()
        val seenFp = HashSet<String>()
        var idx = 0
        while (merged.size < limit) {
            var any = false
            for (b in buckets) {
                if (idx < b.size) {
                    val item = b[idx]
                    if (!hasPlayed(item.track) && seenFp.add(fingerprint(item.track))) {
                        merged += item
                        any = true
                        if (merged.size >= limit) break
                    }
                }
            }
            if (!any) break
            idx++
        }
        return merged
    }

    // ---------- Lume GenreLock (Trava rigorosa de estilo — impede vazamento entre gêneros!) ----------

    fun detectKnownGenre(track: Track): String? {
        val art = normalizeText(track.artist)
        val title = normalizeText(track.title)
        val album = normalizeText(track.album)
        val combined = "$art $title $album"

        if (modaoArtists.any { art.contains(it) } || universitarioArtists.any { art.contains(it) }) return "sertanejo"
        if (combined.contains("sertanejo") || combined.contains("modao") || combined.contains("moda de viola") || combined.contains("agronejo")) return "sertanejo"

        for ((gid, kws) in genreArtistHints) {
            if (kws.any { kw -> if (kw.endsWith(" ")) art.startsWith(kw) || art.contains(" $kw") else art.contains(kw) }) {
                return gid
            }
        }
        val titleMarkers = listOf(
            "country" to listOf("country", "nashville", "honky tonk", "cowboy"),
            "funk_br" to listOf("baile funk", "funk mandela", "automotivo", "proibidao"),
            "eletronica" to listOf("remix", "edm", "deep house", "tech house", "techno", "trance", "dubstep", "phonk", "brazilian bass"),
            "reggae" to listOf("reggae", "dub roots"),
            "pagode" to listOf("pagode", "roda de samba"),
            "forro" to listOf("forro", "piseiro", "pisadinha", "vaquejada"),
            "gospel" to listOf("louvor", "adoracao", "worship", "gospel", "aleluia"),
            "kpop" to listOf("k-pop", "kpop"),
            "latina" to listOf("reggaeton", "bachata", "cumbia"),
            "classica" to listOf("symphony", "sinfonia", "concerto", "sonata", "nocturne"),
            "metal" to listOf("heavy metal", "thrash metal", "death metal"),
        )
        for ((gid, markers) in titleMarkers) {
            if (markers.any { combined.contains(it) }) return gid
        }
        return null
    }

    /** Retorna Pair(allowed, exactMatch). Bloqueia vazamento de outro gênero quando um estilo está travado. */
    fun checkGenreLock(track: Track, targetGenreId: String, subgenre: SertanejoSubgenre): Pair<Boolean, Boolean> {
        if (targetGenreId.startsWith("custom_")) return true to false
        val normTarget = when (targetGenreId) {
            "electronic" -> "eletronica"
            "latin" -> "latina"
            else -> targetGenreId
        }
        val detected = detectKnownGenre(track)

        if (normTarget == "sertanejo") {
            if (detected != null && detected != "sertanejo") return false to false
            val art = normalizeText(track.artist)
            val isModaoArt = modaoArtists.any { art.contains(it) }
            val isUnivArt = universitarioArtists.any { art.contains(it) }
            val cls = classifySertanejo(track)
            if (subgenre == SertanejoSubgenre.MODAO) {
                if (isUnivArt) return false to false
                return (cls == SertanejoSubgenre.MODAO) to isModaoArt
            }
            if (subgenre == SertanejoSubgenre.UNIVERSITARIO) {
                if (isModaoArt) return false to false
                return (cls == SertanejoSubgenre.UNIVERSITARIO) to isUnivArt
            }
            return true to (isModaoArt || isUnivArt || detected == "sertanejo")
        }

        if (detected != null && detected != normTarget) return false to false
        if (detected == normTarget) return true to true
        return true to false
    }

    private fun rankAndFilter(
        candidates: List<Track>,
        genre: MusicGenre,
        subgenre: SertanejoSubgenre,
        seedOffset: Int,
        limit: Int,
    ): List<DNADiscoveryItem> {
        val favArtists = (LibraryStore.favoriteIds.mapNotNull { LibraryStore.tracksById[it] }.map { normalizeText(LibraryStore.mainArtist(it.artist)) } +
            LibraryStore.followedArtists.map { normalizeText(it) }).toSet()

        val seenFp = HashSet<String>()
        val artistCounts = HashMap<String, Int>()
        val scored = mutableListOf<Pair<DNADiscoveryItem, Double>>()

        candidates.forEachIndexed { i, tr ->
            if (tr.title.isBlank() || tr.artist.isBlank()) return@forEachIndexed
            if (tr.duration > 720.0) return@forEachIndexed
            val lowTitle = normalizeText(tr.title)
            if (lowTitle.contains("1 hora") || lowTitle.contains("playlist") || lowTitle.contains("megamix") || lowTitle.contains("top 50")) return@forEachIndexed
            if (hasPlayed(tr)) return@forEachIndexed

            val fp = fingerprint(tr)
            if (!seenFp.add(fp)) return@forEachIndexed

            val (allowed, exactMatch) = checkGenreLock(tr, genre.id, subgenre)
            if (!allowed) return@forEachIndexed

            var badge = L(genre.title)
            if (genre.id == "sertanejo") {
                badge = classifySertanejo(tr).shortBadge()
            }

            val mainArt = normalizeText(LibraryStore.mainArtist(tr.artist))
            val curArtCount = artistCounts[mainArt] ?: 0
            if (curArtCount >= 2) return@forEachIndexed
            artistCounts[mainArt] = curArtCount + 1

            var score = if (exactMatch) 5.0 else 1.0
            var reason = L("Inédita · Trava {0}", badge)
            if (mainArt in favArtists) {
                score += 3.5
                reason = L("Inédita de {0} · {1}", LibraryStore.mainArtist(tr.artist), badge)
            }
            val jitter = abs(fp.hashCode() + seedOffset * 31 + i) % 100
            score += jitter / 100.0
            scored += DNADiscoveryItem(tr, genre.id, badge, reason) to score
        }

        return scored.sortedByDescending { it.second }.take(limit).map { it.first }
    }
}
