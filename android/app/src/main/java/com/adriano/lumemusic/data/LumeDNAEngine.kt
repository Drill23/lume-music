package com.adriano.lumemusic.data

import android.content.Context
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.engine.CatalogExplorerService
import com.adriano.lumemusic.engine.MusicEngine
import com.adriano.lumemusic.engine.RegionService
import com.adriano.lumemusic.engine.SearchService
import com.adriano.lumemusic.i18n.L
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.adriano.lumemusic.engine.ChartsService
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.engine.DiscoveryService
import com.adriano.lumemusic.engine.dbl
import com.adriano.lumemusic.engine.get
import com.adriano.lumemusic.engine.objs
import com.adriano.lumemusic.engine.str
import kotlinx.coroutines.withTimeoutOrNull
import com.adriano.lumemusic.engine.safely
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
    private val sessionSkipped = LinkedHashSet<String>()
    private val cache = LinkedHashMap<String, Pair<List<DNADiscoveryItem>, Long>>()

    private val reMarks = Regex("(?<=[a-zA-Z])[\\u0300-\\u036f]+")
    private val reParens = Regex("""\s*[\(\[][^\)\]]*(ao vivo|live|official|video|clipe|audio|lyric|letra|remaster|acustico|acoustic|feat\.?|part\.?|versao|version|edit|radio)[^\)\]]*[\)\]]""")
    private val reDash = Regex("""\s*-\s*(ao vivo|live|single|remaster.*|acustico.*)$""")
    private val reNonAlnum = Regex("""[^\p{L}\p{N}\p{M}\s]""")
    private val reSpaces = Regex("""\s+""")

    fun init(context: Context) {
        appCtx = context.applicationContext
        val prefs = appCtx!!.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        synchronized(persisted) {
            prefs.getStringSet(KEY_FINGERPRINTS, null)?.let { persisted.addAll(it) }
            hydrateFromLibrary()
        }
    }

    internal fun switchLibrary(context: Context, fingerprints: List<String>) {
        synchronized(persisted) {
            appCtx = context.applicationContext
            persisted.clear()
            persisted.addAll(fingerprints.take(MAX_STORED))
            hydrateFromLibrary()
            persist()
        }
        synchronized(sessionSkipped) { sessionSkipped.clear() }
        synchronized(cache) { cache.clear() }
    }

    fun normalizeText(raw: String): String {
        var s = Normalizer.normalize(Normalizer.normalize(raw, Normalizer.Form.NFD).replace(reMarks, ""), Normalizer.Form.NFC).lowercase(Locale.ROOT)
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
        synchronized(persisted) {
            val copy = persisted.take(MAX_STORED).toSet()
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putStringSet(KEY_FINGERPRINTS, copy).apply()
        }
    }

    fun hasPlayed(track: Track): Boolean = hasPlayed(track, fingerprint(track))

    private fun hasPlayed(track: Track, fp: String, includeSession: Boolean = true): Boolean {
        if ((LibraryStore.playCounts[track.id] ?: 0) > 0) return true
        if (track.id in LibraryStore.recentIds) return true
        if (AudioPlayer.currentTrack?.id == track.id) return true
        synchronized(persisted) { if (fp in persisted) return true }
        if (includeSession) synchronized(sessionSkipped) { if (fp in sessionSkipped) return true }
        return false
    }

    private suspend fun searchCatalog(query: String, timeoutSec: Long = 5): List<Track> {
        val dz = DiscNet.json("https://api.deezer.com/search?q=" + DiscNet.enc(query) + "&limit=24", timeoutSec)
        val dzTracks = if (dz != null && !DiscNet.isDeezerRateLimited(dz)) {
            dz["data"].objs().mapNotNull { DiscoveryService.deezerTrack(it, query) }
        } else emptyList()
        if (dzTracks.isNotEmpty()) return dzTracks
        val country = RegionService.appleCountry()
        val itunes = DiscNet.json("https://itunes.apple.com/search?term=" + DiscNet.enc(query) + "&entity=song&country=$country&limit=25", timeoutSec)
        return itunes["results"].objs().mapNotNull { r ->
            val title = r["trackName"].str() ?: return@mapNotNull null
            val artist = r["artistName"].str() ?: return@mapNotNull null
            val art = (r["artworkUrl100"].str() ?: "").replace("100x100bb", "600x600bb")
            newTrack(
                title = title,
                artist = artist,
                album = r["collectionName"].str() ?: "",
                duration = (r["trackTimeMillis"].dbl() ?: 0.0) / 1000.0,
                artworkURL = art,
                sourceService = "iTunes",
            )
        }
    }

    fun markShownInRound(tracks: List<Track>) {
        synchronized(sessionSkipped) {
            for (t in tracks) sessionSkipped.add(fingerprint(t))
            while (sessionSkipped.size > 240) sessionSkipped.remove(sessionSkipped.first())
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
        "lauana prado", "clayton & romario", "ze felipe",
        "luan pereira", "diego & victor hugo", "felipe araujo", "fernando & sorocaba",
        "marcos & belutti", "joao bosco & vinicius", "munhoz & mariano", "yasmin santos",
        "henrique & diego", "luiza & maurilio",
        "fred & fabricio", "rayane & rafaela", "traia veia"
    )

    fun classifySertanejo(track: Track): SertanejoSubgenre = when (MusicStyle.genre(track)) {
        "sertanejo_modao" -> SertanejoSubgenre.MODAO
        "sertanejo_univ" -> SertanejoSubgenre.UNIVERSITARIO
        else -> SertanejoSubgenre.ALL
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
                if (now - at < 180_000L) {
                    val fresh = items.filter { !hasPlayed(it.track) && !MusicStyle.hidden(it.track) }
                    if (fresh.size >= minOf(4, limit)) return fresh.take(limit)
                }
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
            val jobs = queries.map { q -> async { safely(emptyList()) { withTimeoutOrNull(5_000) { MusicEngine.searchSongs(q, 22) }.orEmpty() } } } +
                async {
                    safely(emptyList()) { withTimeoutOrNull(4_000) {
                        val pls = SearchService.playlists(style, 3)
                        val out = mutableListOf<Track>()
                        for (pl in pls.take(2)) {
                            val trs = CatalogExplorerService.playlistTracks(pl.deezerId)
                            out += trs.drop(minOf(6, trs.size / 4)).take(25)
                        }
                        out
                    }.orEmpty() }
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
        mixing: Boolean = false,
    ): List<DNADiscoveryItem> {
        val key = "genre|$mixing|$limit|${genre.id}|${subgenre.raw}|$seedOffset"
        val now = System.currentTimeMillis()
        synchronized(cache) {
            cache[key]?.let { (items, at) ->
                if (now - at < 180_000L) {
                    val fresh = items.filter { !hasPlayed(it.track) && !MusicStyle.hidden(it.track) }
                    if (fresh.size >= minOf(12, limit)) return fresh.take(limit)
                }
            }
        }

        val style = when (genre.id) {
            "sertanejo" -> if (subgenre == SertanejoSubgenre.MODAO || (subgenre == SertanejoSubgenre.ALL && seedOffset % 2 == 1)) "sertanejo_modao" else "sertanejo_univ"
            "electronic" -> "eletronica"
            "latin" -> "latina"
            else -> genre.id
        }
        // Keep home previews separate from the larger single-genre pool.
        val count = if (mixing) 2 else 4
        val artists = MusicStyle.radarArtists(style, seedOffset * count).take(count)
        val queries = (artists + deepQueries(genre.id, subgenre, seedOffset).take(maxOf(0, count - artists.size))).distinct()
        val budgetMs = if (mixing) 4_200L else 5_200L
        val pool = coroutineScope {
            // Balance YouTube Music (ready videoIds for instant playback) and catalog searches
            // (Deezer with iTunes fallback) plus the validated genre chart.
            val jobs = queries.mapIndexed { index, q -> async {
                safely(emptyList()) {
                    withTimeoutOrNull(budgetMs) {
                        if (index < (if (mixing) 1 else 2)) MusicEngine.searchSongs(q, 18)
                        else searchCatalog(q, 5)
                    }.orEmpty()
                }
            } }.toMutableList()
            if (!mixing) jobs += async {
                safely(emptyList()) {
                    withTimeoutOrNull(budgetMs) { ChartsService.genreSongs(genre) }.orEmpty()
                        .mapNotNull { MusicStyle.chartTrack(it, genre.id, subgenre) }
                }
            }
            jobs.awaitAll().flatten()
        }.toMutableList()

        // Prefer an existing playback ID over a duplicate with only catalog metadata.
        var ranked = rankAndFilter(pool.sortedBy { it.videoId == null }, genre, subgenre, seedOffset, limit)

        // Automatic fallback pass: if slow network, Deezer throttling or a large user history
        // left too few unheard tracks, fetch deeper artist slices before ever returning empty.
        val targetMin = minOf(if (mixing) 6 else 12, limit)
        if (ranked.size < targetMin) {
            val extraArtists = MusicStyle.radarArtists(style, (seedOffset + 1) * count + 2).filterNot { it in queries }.take(2)
            val extraDeep = deepQueries(genre.id, subgenre, seedOffset + 1).filterNot { it in queries }.take(1)
            val extraQueries = (extraArtists + extraDeep).distinct()
            if (extraQueries.isNotEmpty()) {
                val extra = coroutineScope {
                    extraQueries.mapIndexed { idx, q -> async {
                        safely(emptyList()) {
                            withTimeoutOrNull(5_500L) {
                                if (idx == 0) MusicEngine.searchSongs(q, 20) else searchCatalog(q, 5)
                            }.orEmpty()
                        }
                    } }.awaitAll().flatten()
                }
                if (extra.isNotEmpty()) {
                    pool += extra
                    ranked = rankAndFilter(pool.sortedBy { it.videoId == null }, genre, subgenre, seedOffset, limit)
                }
            }
        }
        // If spinning many rounds in one session exhausted sessionSkipped while truly unheard tracks exist,
        // recycle only session-skipped items (never truly played tracks).
        if (ranked.size < minOf(4, limit) && pool.isNotEmpty()) {
            val relaxed = rankAndFilter(pool.sortedBy { it.videoId == null }, genre, subgenre, seedOffset, limit, includeSession = false)
            if (relaxed.size > ranked.size) ranked = relaxed
        }

        // Search and chart tracks must enter the same station queue. The mix has no station lock.
        val result = if (mixing) ranked else ranked.map { item ->
            item.copy(track = item.track.copy(radioGenre = MusicStyle.station(item.track)))
        }
        if (result.isNotEmpty()) synchronized(cache) { cache[key] = result to now }
        return result
    }

    suspend fun discoverForYou(filter: DNAFilterChip, seedOffset: Int = 0, limit: Int = 28): List<DNADiscoveryItem> =
        withContext(Dispatchers.Default) { discover(filter, seedOffset, limit) }

    private suspend fun discover(filter: DNAFilterChip, seedOffset: Int, limit: Int): List<DNADiscoveryItem> {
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
                async { discoverUnheard(g, sub, seedOffset + idx, 10, mixing = true) }
            }
            val artistJobs = seedArtists.map { art ->
                async {
                    val qs = listOf("musicas parecidas com $art", "$art melhores musicas lado b")
                    val pool = safely(emptyList()) { withTimeoutOrNull(5_000) { MusicEngine.searchSongs(qs[seedOffset % qs.size], 14) }.orEmpty() }
                    val seen = HashSet<String>()
                    val out = mutableListOf<DNADiscoveryItem>()
                    for (tr in pool) {
                        if (tr.duration > 720.0 || tr.title.isBlank() || tr.artist.isBlank()) continue
                        if (hasPlayed(tr) || MusicStyle.hidden(tr)) continue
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
        val merged = mergeUnheard(buckets, limit).toMutableList()
        // Only the unrestricted mix can fall back to the regional chart.
        if (merged.size < minOf(6, limit)) {
            val country = ChartCountry.all.firstOrNull { it.code == RegionService.current }
            val tracks = country?.let {
                CatalogExplorerService.cachedCountryChart(it)?.topSongs
                    ?: withTimeoutOrNull(3500) { CatalogExplorerService.countryChartFast(it)?.topSongs }
            }.orEmpty()
            val seen = merged.mapTo(HashSet()) { fingerprint(it.track) }
            for (t in tracks) {
                if (merged.size >= limit) break
                if (t.title.isBlank() || t.artist.isBlank() || t.duration > 720 || MusicStyle.hidden(t) || hasPlayed(t)) continue
                if (seen.add(fingerprint(t))) merged += DNADiscoveryItem(t, "mix", filter.title, L("Inédita · Mix {0}", filter.title))
            }
        }
        return merged
    }

    internal fun mergeUnheard(buckets: List<List<DNADiscoveryItem>>, limit: Int): List<DNADiscoveryItem> {
        val merged = mutableListOf<DNADiscoveryItem>()
        val seenFp = HashSet<String>()
        var idx = 0
        val rows = buckets.maxOfOrNull { it.size } ?: 0
        while (merged.size < limit && idx < rows) {
            for (b in buckets) {
                if (idx < b.size) {
                    val item = b[idx]
                    if (!hasPlayed(item.track) && seenFp.add(fingerprint(item.track))) {
                        merged += item
                        if (merged.size >= limit) break
                    }
                }
            }
            idx++
        }
        return merged
    }

    // ---------- Lume GenreLock (Trava rigorosa de estilo — impede vazamento entre gêneros!) ----------

    fun detectKnownGenre(track: Track): String? = MusicStyle.genre(track)?.let {
        if (it.startsWith("sertanejo_")) "sertanejo" else it
    }

    fun checkGenreLock(track: Track, targetGenreId: String, subgenre: SertanejoSubgenre): Pair<Boolean, Boolean> {
        val allowed = MusicStyle.allows(track, targetGenreId, subgenre)
        return allowed to allowed
    }

    private fun rankAndFilter(
        candidates: List<Track>,
        genre: MusicGenre,
        subgenre: SertanejoSubgenre,
        seedOffset: Int,
        limit: Int,
        includeSession: Boolean = true,
    ): List<DNADiscoveryItem> {
        val favArtists = (LibraryStore.favoriteIds.mapNotNull { LibraryStore.tracksById[it] }.map { normalizeText(LibraryStore.mainArtist(it.artist)) } +
            LibraryStore.followedArtists.map { normalizeText(it) }).toSet()

        val seenFp = HashSet<String>()
        val artistCounts = HashMap<String, Int>()
        data class Pick(val item: DNADiscoveryItem, val score: Double, val layer: Int, val energy: Int)
        val scored = mutableListOf<Pick>()

        candidates.forEachIndexed { i, tr ->
            if (tr.title.isBlank() || tr.artist.isBlank()) return@forEachIndexed
            if (tr.duration > 720.0) return@forEachIndexed
            val lowTitle = normalizeText(tr.title)
            if (lowTitle.contains("1 hora") || lowTitle.contains("playlist") || lowTitle.contains("megamix") || lowTitle.contains("top 50")) return@forEachIndexed
            val fp = fingerprint(tr)
            if (fp in seenFp || hasPlayed(tr, fp, includeSession)) return@forEachIndexed

            val (allowed, exactMatch) = checkGenreLock(tr, genre.id, subgenre)
            val chartFunk = genre.id == "funk_br" && tr.radioGenre == genre.id &&
                MusicStyle.genre(tr) == null && !MusicStyle.hidden(tr)
            if (!allowed && !chartFunk) return@forEachIndexed
            seenFp.add(fp)

            var badge = L(genre.title)
            if (genre.id == "sertanejo") {
                badge = classifySertanejo(tr).shortBadge()
            }

            val mainArt = normalizeText(LibraryStore.mainArtist(tr.artist))
            val curArtCount = artistCounts[mainArt] ?: 0
            // Prioritize two per artist, then fill from deeper tracks.
            artistCounts[mainArt] = curArtCount + 1

            var score = (if (exactMatch) 5.0 else 1.0) + (if (tr.videoId != null) 1.5 else 0.0)
            var reason = L("Inédita · Trava {0}", badge)
            if (mainArt in favArtists) {
                score += 3.5
                reason = L("Inédita de {0} · {1}", LibraryStore.mainArtist(tr.artist), badge)
            }
            val jitter = abs(fp.hashCode() + seedOffset * 31 + i) % 100
            score += jitter / 100.0
            scored += Pick(DNADiscoveryItem(tr, genre.id, badge, reason), score, curArtCount / 2, MusicStyle.energy(tr))
        }

        val mood = scored.maxByOrNull { it.score }?.energy ?: 0
        return scored.sortedWith(compareBy<Pick> { it.layer }.thenBy { abs(it.energy - mood) }
            .thenByDescending { it.score }).take(limit).map { it.item }
    }
}
