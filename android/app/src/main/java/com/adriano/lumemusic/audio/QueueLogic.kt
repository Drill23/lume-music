package com.adriano.lumemusic.audio

import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.DiscText
import kotlin.random.Random

/**
 * Lógica PURA da fila (sem Android, sem estado global) para ser testada à parte:
 * histórico do botão "voltar", aleatório sem repetição, deduplicação, fim antecipado e crédito de "ouvida de verdade".
 */
object QueueLogic {
    fun moveNext(queue:List<Track>, index:Int, track:Track):Pair<List<Track>,Int> {
        if (index !in queue.indices || track.id==queue[index].id) return queue to index
        val before=queue.take(index).filterNot { it.id==track.id }
        return (before + queue[index] + track + queue.drop(index+1).filterNot { it.id==track.id }) to before.size
    }

    const val HISTORY_MAX = 100
    const val EARLY_END_MARGIN_SEC = 8.0
    const val MIN_DURATION_FOR_EARLY_CHECK_SEC = 30.0
    const val MAX_EARLY_END_RETRIES = 2
    const val LISTEN_CREDIT_SEC = 30.0
    const val SESSION_QUEUE_MAX = 150
    const val PREVIOUS_RESTART_SEC = 3.5

    // ---------------- chaves ----------------

    /** Artista principal normalizado ("A feat. B" → "a"). */
    fun primaryArtistKey(artist: String): String = DiscText.splitArtists(artist).firstOrNull() ?: DiscText.normalize(artist)

    /** Chave "título normalizado | artista principal normalizado": a mesma música com ids diferentes tem a mesma chave. */
    fun key(t: Track): String {
        if (t.deviceAudio || t.id.startsWith("sp_")) return "id:${t.id}"
        val title = baseTitle(t.title)
        return if (title.isEmpty()) "id:${t.id}" else title + "|" + primaryArtistKey(t.artist)
    }

    private val reVersionSuffix = Regex(
        """\s[-–—|:]\s*(live|ao vivo|en vivo|en directo|acoustic|ac[uú]stico|remaster(ed)?|remix|radio edit|vers[aã]o|version|from|single|mono|stereo|deluxe|extended|original mix|\d{4}\b).*$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Título SEM a versão: tira trechos entre () e [] e sufixos " - Live / Ao Vivo / En Vivo / Acoustic / Remaster / Remix /
     * Radio Edit / Versão… / Version… / From …" antes de normalizar. "Training Season" e "Training Season (Live from …)" têm a mesma chave.
     * Se sobrar vazio, usa o título original normalizado.
     */
    fun baseTitle(title: String): String {
        val noBrackets = title.replace(Regex("""\([^)]*\)|\[[^\]]*\]"""), " ")
        val stripped = DiscText.normalize(noBrackets.replace(reVersionSuffix, ""))
        // só tinha versão no título (ex.: "(Live)"): usa o original, só sem pontuação
        return stripped.ifEmpty { DiscText.normalize(title).ifEmpty { DiscText.fold(title).lowercase().replace(Regex("""[^\p{L}\p{Nd}]+"""), " ").trim() } }
    }

    // ---------------- como tocar: lista ou única + rádio ----------------

    /**
     * De onde veio o toque. [continuesList] = a lista é coerente (álbum, artista, playlist, gênero, sugestões, mix gerado, fila existente):
     * "próxima" segue a lista e, quando ela acaba, a rádio continua da última faixa. Nas demais (listas MISTURADAS: paradas, busca,
     * recentes, curtidas, em alta…) tocar uma música = ela sozinha + rádio parecida com ela (a lista não vira fila).
     * Os botões explícitos "Tocar" / "Aleatório" sempre tocam a lista inteira, de qualquer tela.
     */
    enum class QueueSource(val continuesList: Boolean) {
        ALBUM(true), ARTIST_TRACKS(true), USER_PLAYLIST(true), IMPORTED_PLAYLIST(true), GENRE_CHART(true),
        SUGGESTIONS(true), GENERATED_MIX(true), EXISTING_QUEUE(true),
        COUNTRY_CHART(false), TRENDING(false), RELEASES(false), SEARCH(false), CONTINUE(false), HISTORY(false), FAVORITES(false),
        DOWNLOADS(false), REPLAY(false), MOOD(false), DECADE(false), HOME_MIXED(false), COVERFLOW(false), SESSION_HISTORY(false),
        SINGLE(false),
    }

    // ---------------- deduplicação ----------------

    /** Sem repetidas por id E por chave. [keep] (a faixa escolhida) nunca é removida: ela vence uma "irmã" que apareça antes. */
    fun dedupe(list: List<Track>, keep: Track? = null): List<Track> {
        val ids = HashSet<String>()
        val keys = HashSet<String>()
        if (keep != null) { ids.add(keep.id); keys.add(key(keep)) }
        var keepTaken = false
        val out = ArrayList<Track>(list.size)
        for (t in list) {
            if (keep != null && t.id == keep.id) {
                if (!keepTaken) { keepTaken = true; out.add(t) }
                continue
            }
            if (!ids.add(t.id)) continue
            if (!keys.add(key(t))) continue
            out.add(t)
        }
        return out
    }

    /** Faixas de [extra] que ainda não estão em [queue] (por id nem por chave), sem repetir entre si. */
    fun freshOnly(queue: List<Track>, extra: List<Track>): List<Track> {
        val ids = HashSet<String>(queue.size * 2)
        val keys = HashSet<String>(queue.size * 2)
        for (t in queue) { ids.add(t.id); keys.add(key(t)) }
        val out = ArrayList<Track>()
        for (t in extra) { if (t.id in ids || key(t) in keys) continue; ids.add(t.id); keys.add(key(t)); out.add(t) }
        return out
    }

    // ---------------- aleatório ----------------

    class Reordered(val queue: List<Track>, val index: Int)

    /** Ao LIGAR: [já tocadas até a atual, inclusive] + embaralhado(o resto). */
    fun shuffleAfter(queue: List<Track>, currentIndex: Int, rnd: Random = Random.Default): List<Track> {
        if (queue.isEmpty()) return queue
        val idx = currentIndex.coerceIn(0, queue.lastIndex)
        return queue.subList(0, idx + 1) + queue.subList(idx + 1, queue.size).shuffled(rnd)
    }

    /** play(track, in: list) com aleatório ligado: [track] + embaralhado(lista sem a faixa). */
    fun shuffledFresh(list: List<Track>, first: Track, rnd: Random = Random.Default): List<Track> =
        listOf(first) + dedupe(list.filter { it.id != first.id }, first).filter { it.id != first.id }.shuffled(rnd)

    /**
     * Ao DESLIGAR: volta à ordem original. Respeita o que saiu da fila nesse meio tempo e anexa no fim o que entrou
     * depois (rádio, "tocar a seguir"), sem duplicar. O índice é o da faixa atual.
     */
    fun unshuffle(original: List<Track>, current: List<Track>, currentId: String?): Reordered {
        val currentIds = current.mapTo(HashSet()) { it.id }
        val kept = original.filter { it.id in currentIds }
        val keptIds = kept.mapTo(HashSet()) { it.id }
        val extra = current.filter { it.id !in keptIds }.distinctBy { it.id }
        val merged = kept.distinctBy { it.id } + extra
        val idx = if (currentId == null) 0 else merged.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        return Reordered(merged, idx)
    }

    /** Repetir tudo + aleatório, chegou ao fim: re-embaralha tudo menos a atual (que vai para o fim do novo ciclo); toca o índice 0. */
    fun reshuffleForRepeat(queue: List<Track>, currentId: String?, rnd: Random = Random.Default): Reordered {
        val cur = queue.firstOrNull { it.id == currentId }
        val others = queue.filter { it.id != currentId }.shuffled(rnd)
        return Reordered(if (cur != null) others + cur else others, 0)
    }

    // ---------------- histórico (voltar) ----------------

    /** Pilha das faixas que REALMENTE começaram a tocar (a mais recente por último). */
    class PlayHistory(private val max: Int = HISTORY_MAX) {
        private val stack = ArrayList<Track>()
        val size: Int get() = stack.size
        fun isEmpty() = stack.isEmpty()

        fun push(t: Track) {
            if (stack.lastOrNull()?.id == t.id) return
            stack.add(t)
            while (stack.size > max) stack.removeAt(0)
        }

        /** Desempilha a faixa anterior ignorando as que são a própria atual (mesmo id ou mesma chave). */
        fun pop(current: Track?): Track? {
            while (stack.isNotEmpty()) {
                val t = stack.removeAt(stack.lastIndex)
                if (current != null && (t.id == current.id || key(t) == key(current))) continue
                return t
            }
            return null
        }

        fun peek(): Track? = stack.lastOrNull()
        fun clear() = stack.clear()
        /** As [n] mais recentes, da mais nova para a mais antiga. */
        fun recent(n: Int): List<Track> = stack.takeLast(n).reversed()
        fun snapshot(): List<Track> = stack.toList()
    }

    /**
     * Volta para [prev]: se ela está na fila, procura ANTES do índice atual (a mais próxima); senão em qualquer posição;
     * se não está, entra na fila na posição atual (a atual vai para a frente).
     */
    fun jumpBack(queue: List<Track>, currentIndex: Int, prev: Track): Reordered {
        val cur = currentIndex.coerceIn(0, maxOf(0, queue.size))
        val before = (0 until minOf(cur, queue.size)).lastOrNull { queue[it].id == prev.id }
        if (before != null) return Reordered(queue, before)
        val anywhere = queue.indices.firstOrNull { it != currentIndex && queue[it].id == prev.id }
        if (anywhere != null) return Reordered(queue, anywhere)
        val q = queue.toMutableList()
        q.add(cur.coerceIn(0, q.size), prev)
        return Reordered(q, cur.coerceIn(0, q.size - 1))
    }

    // ---------------- fim antecipado / erro ----------------

    /** "Fim da faixa" antes da hora (stream que expirou/caiu): posição < duração − 8 s, com duração conhecida > 30 s. */
    fun endedTooEarly(positionSec: Double, durationSec: Double): Boolean =
        durationSec.isFinite() && durationSec > MIN_DURATION_FOR_EARLY_CHECK_SEC && positionSec >= 0 && positionSec < durationSec - EARLY_END_MARGIN_SEC

    // ---------------- "Continuar ouvindo" ----------------

    enum class Origin { EXPLICIT, MANUAL_SKIP, AUTO }

    /**
     * Quando uma faixa vira "ouvida" (recentes/contagem): escolha explícita com toque = já; pular com o botão = 30 s reais OU metade da
     * faixa (o que vier primeiro); avanço automático/rádio = só com 30 s reais.
     */
    fun shouldRecord(origin: Origin, listenedSec: Double, durationSec: Double, alreadyRecorded: Boolean): Boolean {
        if (alreadyRecorded) return false
        return when (origin) {
            Origin.EXPLICIT -> true
            Origin.AUTO -> listenedSec >= LISTEN_CREDIT_SEC
            Origin.MANUAL_SKIP -> listenedSec >= LISTEN_CREDIT_SEC || (durationSec > 0 && listenedSec >= durationSec / 2)
        }
    }

    /** No máximo [SESSION_QUEUE_MAX] faixas ao redor da atual (guarda a atual e as próximas, um pouco das anteriores). */
    fun windowForSession(queue: List<Track>, index: Int): Reordered {
        if (queue.size <= SESSION_QUEUE_MAX) return Reordered(queue, index.coerceIn(0, maxOf(0, queue.lastIndex)))
        val start = (index - 20).coerceAtLeast(0).coerceAtMost(queue.size - SESSION_QUEUE_MAX)
        val slice = queue.subList(start, start + SESSION_QUEUE_MAX)
        return Reordered(slice, (index - start).coerceIn(0, slice.lastIndex))
    }
}
