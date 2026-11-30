package com.adriano.lumemusic

import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.audio.QueueLogic.Origin
import com.adriano.lumemusic.audio.SessionStore
import com.adriano.lumemusic.audio.SavedSession
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.newTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QueueLogicTest {
    private fun t(title: String, artist: String = "Artista", id: String? = null, dur: Double = 200.0): Track =
        newTrack(id = id ?: "id_$title", title = title, artist = artist, duration = dur)

    private val abc = listOf(t("A"), t("B"), t("C"), t("D"), t("E"))

    // ---- P2: aleatório ----

    @Test fun shuffleKeepsPlayedPartAndShufflesTheRest() {
        val r = QueueLogic.shuffleAfter(abc, 1, Random(42))
        assertEquals(listOf("A", "B"), r.take(2).map { it.title })
        assertEquals(abc.map { it.id }.toSet(), r.map { it.id }.toSet())
        assertEquals(5, r.size)
    }

    @Test fun shuffledPlaysEveryTrackExactlyOnce() {
        val big = (1..60).map { t("T$it", "Art${it % 7}") }
        val r = QueueLogic.shuffleAfter(big, 0, Random(7))
        // percorrer em sequência (currentIndex + 1) nunca repete: todas as faixas aparecem uma única vez
        assertEquals(big.size, r.map { it.id }.distinct().size)
        assertEquals(big[0].id, r[0].id)
    }

    @Test fun shuffledFreshStartsWithChosenTrackAndHasNoDuplicates() {
        val list = abc + t("B", id = "other_B")   // "B" repetida com outro id
        val r = QueueLogic.shuffledFresh(list, abc[2], Random(1))
        assertEquals("C", r[0].title)
        assertEquals(r.size, r.map { it.id }.distinct().size)
        assertEquals(r.size, r.map { QueueLogic.key(it) }.distinct().size)
        assertEquals(5, r.size)
    }

    @Test fun unshuffleRestoresOriginalOrderAndKeepsCurrent() {
        val shuffled = listOf(abc[0], abc[3], abc[1], abc[4], abc[2])
        val radio = t("Rádio1", "Outro")
        val r = QueueLogic.unshuffle(abc, shuffled + radio, abc[1].id)
        assertEquals(listOf("A", "B", "C", "D", "E", "Rádio1"), r.queue.map { it.title })
        assertEquals(1, r.index)
    }

    @Test fun unshuffleRespectsRemovedTracksAndDoesNotDuplicate() {
        val current = listOf(abc[0], abc[2], abc[4])   // B e D foram removidas durante o aleatório
        val r = QueueLogic.unshuffle(abc, current + abc[2], abc[4].id)
        assertEquals(listOf("A", "C", "E"), r.queue.map { it.title })
        assertEquals(2, r.index)
    }

    @Test fun reshuffleForRepeatKeepsEveryTrackAndMovesCurrentToTheEnd() {
        val r = QueueLogic.reshuffleForRepeat(abc, abc[4].id, Random(3))
        assertEquals(0, r.index)
        assertEquals(abc.size, r.queue.size)
        assertEquals("E", r.queue.last().title)
        assertEquals(abc.map { it.id }.toSet(), r.queue.map { it.id }.toSet())
    }

    // ---- dedupe ----

    @Test fun dedupeByIdAndByNormalizedTitleArtist() {
        val a = t("Evidências", "Chitãozinho & Xororó", id = "1")
        val b = t("Evidencias (Ao Vivo)", "Chitãozinho & Xororó", id = "2")   // mesma música, outra versão/id
        val c = t("Outra", "Fulano", id = "3")
        val r = QueueLogic.dedupe(listOf(a, b, c, c))
        assertEquals(listOf("1", "3"), r.map { it.id })
    }

    @Test fun dedupeNeverDropsTheChosenTrack() {
        val first = t("Música", "Banda", id = "x1")
        val chosen = t("Música", "Banda", id = "x2")
        val r = QueueLogic.dedupe(listOf(first, chosen), chosen)
        assertEquals(listOf("x2"), r.map { it.id })
    }

    @Test fun freshOnlyFiltersWhatIsAlreadyInTheQueue() {
        val extra = listOf(t("A"), t("Nova", "Z"), t("Nova", "Z", id = "dup"))
        val r = QueueLogic.freshOnly(abc, extra)
        assertEquals(listOf("Nova"), r.map { it.title })
    }

    // ---- chave sem a VERSÃO ----

    @Test fun keyIgnoresVersionSuffixesAndBrackets() {
        val base = QueueLogic.key(t("Training Season", "Dua Lipa"))
        for (v in listOf(
            "Training Season (Live from the Royal Albert Hall)", "Training Season [Remastered 2020]", "Training Season - Live",
            "Training Season - Ao Vivo", "Training Season - En Vivo", "Training Season - Acoustic", "Training Season - Acústico",
            "Training Season - Remastered 2011", "Training Season - 2011 Remaster", "Training Season - Remix", "Training Season - Radio Edit",
            "Training Season - Versão Estendida", "Training Season - Version 2", "Training Season - From \"Barbie\"",
        )) assertEquals(v, base, QueueLogic.key(t(v, "Dua Lipa")))
        // outra música não colide; título que ficaria vazio usa o original
        assertNotEquals(base, QueueLogic.key(t("Houdini", "Dua Lipa")))
        assertEquals("live|artista", QueueLogic.key(t("(Live)", "Artista")))
        assertFalse(QueueLogic.baseTitle("(Live)").isEmpty())
        // a mesma música com versão não entra duas vezes na fila
        val q = QueueLogic.dedupe(listOf(t("Training Season", "Dua Lipa", id = "a"), t("Training Season (Live from the Royal Albert Hall)", "Dua Lipa", id = "b")))
        assertEquals(listOf("a"), q.map { it.id })
    }

    // ---- F1: lista coerente x única + rádio ----

    @Test fun queueSourceClassification() {
        val list = listOf(
            QueueLogic.QueueSource.ALBUM, QueueLogic.QueueSource.ARTIST_TRACKS, QueueLogic.QueueSource.USER_PLAYLIST, QueueLogic.QueueSource.IMPORTED_PLAYLIST,
            QueueLogic.QueueSource.GENRE_CHART, QueueLogic.QueueSource.SUGGESTIONS, QueueLogic.QueueSource.GENERATED_MIX, QueueLogic.QueueSource.EXISTING_QUEUE,
        )
        val single = listOf(
            QueueLogic.QueueSource.COUNTRY_CHART, QueueLogic.QueueSource.TRENDING, QueueLogic.QueueSource.RELEASES, QueueLogic.QueueSource.SEARCH,
            QueueLogic.QueueSource.CONTINUE, QueueLogic.QueueSource.HISTORY, QueueLogic.QueueSource.FAVORITES, QueueLogic.QueueSource.DOWNLOADS,
            QueueLogic.QueueSource.REPLAY, QueueLogic.QueueSource.MOOD, QueueLogic.QueueSource.DECADE, QueueLogic.QueueSource.HOME_MIXED,
            QueueLogic.QueueSource.COVERFLOW, QueueLogic.QueueSource.SESSION_HISTORY, QueueLogic.QueueSource.SINGLE,
        )
        assertTrue(list.all { it.continuesList })
        assertTrue(single.none { it.continuesList })
        assertEquals(QueueLogic.QueueSource.entries.size, list.size + single.size)   // nenhuma origem sem classificação
        assertFalse(QueueLogic.QueueSource.SINGLE.continuesList)                       // padrão dos componentes = única + rádio
    }

    // ---- P1: voltar ----

    @Test fun historyBackReturnsTracksInRealOrder() {
        val h = QueueLogic.PlayHistory()
        h.push(abc[0]); h.push(abc[3]); h.push(abc[1])        // tocou A, depois D (aleatório), depois B
        assertEquals("B", h.pop(abc[2])!!.title)              // atual = C → volta B
        assertEquals("D", h.pop(abc[1])!!.title)
        assertEquals("A", h.pop(abc[3])!!.title)
        assertNull(h.pop(abc[0]))
    }

    @Test fun historySkipsCurrentTrackAndConsecutiveDuplicates() {
        val h = QueueLogic.PlayHistory()
        h.push(abc[0]); h.push(abc[0]); h.push(abc[1])
        assertEquals(2, h.size)
        assertEquals("A", h.pop(abc[1])!!.title)   // B é a atual: ignora e vai para A
    }

    @Test fun historyIsCappedAt100() {
        val h = QueueLogic.PlayHistory()
        for (i in 1..150) h.push(t("T$i"))
        assertEquals(100, h.size)
        assertEquals("T150", h.peek()!!.title)
        assertEquals("T150", h.recent(3).first().title)
    }

    @Test fun jumpBackFindsTheNearestEarlierOccurrence() {
        val q = listOf(abc[0], abc[1], abc[2], abc[3])
        val r = QueueLogic.jumpBack(q, 3, abc[1])
        assertEquals(1, r.index)
        assertEquals(q, r.queue)
    }

    @Test fun jumpBackFallsBackToAnyPositionThenInsertsAtCurrent() {
        val q = listOf(abc[0], abc[1], abc[2])
        assertEquals(2, QueueLogic.jumpBack(q, 0, abc[2]).index)         // só existe depois da atual
        val ins = QueueLogic.jumpBack(q, 1, abc[4])                      // fora da fila: entra na posição atual
        assertEquals(listOf("A", "E", "B", "C"), ins.queue.map { it.title })
        assertEquals(1, ins.index)
        assertEquals("B", ins.queue[2].title)                             // a atual foi para a frente
        val empty = QueueLogic.jumpBack(emptyList(), 0, abc[0])
        assertEquals(0, empty.index); assertEquals(1, empty.queue.size)
    }

    // ---- P4: fim antecipado e crédito ----

    @Test fun earlyEndDetection() {
        assertTrue(QueueLogic.endedTooEarly(60.0, 200.0))
        assertFalse(QueueLogic.endedTooEarly(195.0, 200.0))      // dentro dos 8 s finais
        assertFalse(QueueLogic.endedTooEarly(199.9, 200.0))
        assertFalse(QueueLogic.endedTooEarly(5.0, 25.0))         // duração curta (≤ 30 s): não vale
        assertFalse(QueueLogic.endedTooEarly(5.0, 0.0))          // duração desconhecida
        assertFalse(QueueLogic.endedTooEarly(5.0, Double.NaN))
    }

    @Test fun listenCreditRules() {
        // escolha explícita grava na hora
        assertTrue(QueueLogic.shouldRecord(Origin.EXPLICIT, 0.0, 200.0, false))
        // avanço automático/rádio só com 30 s reais
        assertFalse(QueueLogic.shouldRecord(Origin.AUTO, 29.0, 200.0, false))
        assertTrue(QueueLogic.shouldRecord(Origin.AUTO, 30.0, 200.0, false))
        assertFalse(QueueLogic.shouldRecord(Origin.AUTO, 20.0, 30.0, false))   // metade não vale no automático
        // pular com o botão: 30 s OU metade da faixa
        assertFalse(QueueLogic.shouldRecord(Origin.MANUAL_SKIP, 10.0, 200.0, false))
        assertTrue(QueueLogic.shouldRecord(Origin.MANUAL_SKIP, 31.0, 200.0, false))
        assertTrue(QueueLogic.shouldRecord(Origin.MANUAL_SKIP, 20.0, 40.0, false))
        // nunca grava duas vezes
        assertFalse(QueueLogic.shouldRecord(Origin.EXPLICIT, 100.0, 200.0, true))
    }

    @Test fun sessionWindowKeepsCurrentTrackInsideAndCapsAt150() {
        val q = (0 until 400).map { t("T$it") }
        val w = QueueLogic.windowForSession(q, 300)
        assertEquals(150, w.queue.size)
        assertEquals("T300", w.queue[w.index].title)
        val head = QueueLogic.windowForSession(q, 2)
        assertEquals(150, head.queue.size); assertEquals(2, head.index)
        val tail = QueueLogic.windowForSession(q, 399)
        assertEquals("T399", tail.queue[tail.index].title)
        val small = QueueLogic.windowForSession(abc, 4)
        assertEquals(5, small.queue.size); assertEquals(4, small.index)
    }

    @Test fun savedSessionRoundTripsThroughJson() {
        val s = SavedSession(abc[1], abc, 1, 42.5, "Rádio · X", true, abc.reversed(), 123L)
        val back = SessionStore.parse(SessionStore.encode(s))
        assertNotNull(back)
        assertEquals(s, back)
        assertNull(SessionStore.parse("{lixo"))
    }
}
