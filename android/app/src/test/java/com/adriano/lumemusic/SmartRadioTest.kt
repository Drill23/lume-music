package com.adriano.lumemusic

import com.adriano.lumemusic.audio.QueueLogic
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.data.newTrack
import com.adriano.lumemusic.engine.RadioArtist
import com.adriano.lumemusic.engine.RadioCandidate
import com.adriano.lumemusic.engine.RadioLogic
import com.adriano.lumemusic.engine.RadioSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartRadioTest {
    private fun t(title: String, artist: String): Track = newTrack(title = title, artist = artist, duration = 200.0)
    private fun c(title: String, artist: String, id: Long? = null, src: RadioSource = RadioSource.DEEZER_RADIO) = RadioCandidate(t(title, artist), id, src)
    private val seed = t("Seed Song", "Seed Band")

    private val allowed = listOf(
        RadioArtist(1, "Seed Band", 3), RadioArtist(2, "Banda Dois", 2), RadioArtist(3, "Banda Tres", 1),
    )

    @Test fun unwantedVersionsAreDroppedUnlessTheSeedIsToo() {
        assertTrue(RadioLogic.isUnwanted("Hit (Karaoke Version)", "Hit"))
        assertTrue(RadioLogic.isUnwanted("Hit - Slowed + Reverb", "Hit"))
        assertTrue(RadioLogic.isUnwanted("Hit 8D Audio", "Hit"))
        assertTrue(RadioLogic.isUnwanted("Hit Instrumental", "Hit"))
        assertFalse(RadioLogic.isUnwanted("Hit Instrumental", "Outro Instrumental"))
        assertFalse(RadioLogic.isUnwanted("Música normal", "Hit"))
    }

    @Test fun selectKeepsOnlyAllowedArtistsAndOrdersByScore() {
        val cands = (1..8).map { c("S$it", "Banda Tres", 3) } +   // 8 do artista de nota 1 (máx. 2 por artista)
            listOf(c("X1", "Banda Dois", 2), c("X2", "Banda Dois", 2), c("Y1", "Estranho", 99, RadioSource.MIX), c("Y2", "Estranho", 99))
        val r = RadioLogic.select(cands, allowed, seed, emptySet())
        // "Estranho" está fora do conjunto: nunca entra do mix; do radio só entra se sobrarem poucas (aqui sobram 10 ≥ 6)
        assertFalse(r.any { it.artist == "Estranho" })
        // maior pontuação primeiro: Banda Dois antes de Banda Tres
        assertEquals("Banda Dois", r.first().artist)
        // no máximo 2 por artista
        assertTrue(r.groupBy { it.artist }.values.all { it.size <= 2 })
    }

    @Test fun fewInSetAllowsDeezerRadioOutsideButNeverTheMix() {
        val cands = listOf(
            c("A1", "Banda Dois", 2), c("O1", "Fora Um", 50), c("O2", "Fora Dois", 51),
            c("M1", "Fora Tres", null, RadioSource.MIX), c("M2", "Banda Dois", null, RadioSource.MIX),
        )
        val r = RadioLogic.select(cands, allowed, seed, emptySet())
        assertTrue(r.any { it.artist == "Fora Um" })
        assertTrue(r.any { it.artist == "Fora Dois" })
        assertFalse(r.any { it.artist == "Fora Tres" })       // mix fora do conjunto: nunca
    }

    @Test fun excludesPlayedQueuedSeedAndDuplicates() {
        val played = t("Já Tocou", "Banda Dois")
        val cands = listOf(
            RadioCandidate(played, 2, RadioSource.DEEZER_RADIO),
            c("Seed Song", "Seed Band", 1),
            c("Nova", "Banda Dois", 2), c("Nova", "Banda Dois", 2),
            c("Outra", "Banda Tres", 3),
        )
        val r = RadioLogic.select(cands, allowed, seed, setOf(QueueLogic.key(played)))
        assertEquals(setOf("Nova", "Outra"), r.map { it.title }.toSet())
        assertEquals(2, r.size)
    }

    @Test fun interleaveNeverRepeatsSameArtistInARowAndLimitsSeedArtist() {
        val cands = listOf(
            c("a1", "Banda Dois", 2), c("a2", "Banda Dois", 2), c("a3", "Banda Dois", 2),
            c("s1", "Seed Band", 1), c("s2", "Seed Band", 1), c("s3", "Seed Band", 1),
            c("b1", "Banda Tres", 3), c("b2", "Banda Tres", 3),
        )
        val r = RadioLogic.interleave(cands, seed, listOf("seed band"), 15)
        for (i in 1 until r.size) assertFalse(r[i].track.artist == r[i - 1].track.artist)
        assertTrue(r.groupBy { it.track.artist }.values.all { it.size <= 2 })
        // artista-semente: no máximo 1 a cada 4 posições (considerando o fim da fila)
        val seq = listOf("Seed Band") + r.map { it.track.artist }
        for (i in 0 until seq.size - 3) assertTrue(seq.subList(i, i + 4).count { it == "Seed Band" } <= 1)
    }

    @Test fun tailArtistAvoidsRepeatingAcrossBatches() {
        val cands = listOf(c("a1", "Banda Dois", 2), c("b1", "Banda Tres", 3))
        val r = RadioLogic.interleave(cands, seed, listOf("banda dois"), 15)
        assertEquals("Banda Tres", r.first().track.artist)
    }

    @Test fun reserveUsesOnlyTheFirstEightMixTracks() {
        val mix = (1..12).map { t("M$it", "Artista $it") }
        val r = RadioLogic.reserve(mix, seed, emptySet())
        assertEquals(8, r.size)
        assertTrue(r.none { it.title == "M9" })
        val filtered = RadioLogic.reserve(listOf(t("Karaoke M1", "A"), t("M2", "B")), seed, emptySet())
        assertEquals(listOf("M2"), filtered.map { it.title })
    }

    @Test fun buildAllowedScoresSeedsAndRelatedArtists() {
        val seeds = listOf(RadioArtist(1, "Seed Band", 3), RadioArtist(5, "Outro Seed", 3))
        val rel1 = listOf(RadioArtist(9, "Comum", 0), RadioArtist(10, "So Um", 0))
        val rel2 = listOf(RadioArtist(9, "Comum", 0), RadioArtist(1, "Seed Band", 0))
        val a = RadioLogic.buildAllowed(seeds, listOf(rel1, rel2))
        fun score(id: Long) = a.first { it.id == id }.score
        assertEquals(4, score(1))     // semente também relacionada por outra semente
        assertEquals(3, score(5))
        assertEquals(2, score(9))     // relacionada por duas sementes = mais coerente
        assertEquals(1, score(10))
        assertEquals(1L, a.first().id)
    }

    // ---- Rodada 2 (F2): peso certo e âncora ----

    private fun art(id: Long, name: String, score: Int = 0) = RadioArtist(id, name, score)

    @Test fun primarySeedsWeighCurrent5AndAnchor4() {
        val s = RadioLogic.primarySeeds(art(1, "Dua Lipa"), art(2, "Jão"))
        assertEquals(listOf(5, 4), s.map { it.score })
        assertEquals(listOf("Dua Lipa", "Jão"), s.map { it.name })
        // âncora do mesmo artista da atual: uma semente só, com o peso da atual
        val same = RadioLogic.primarySeeds(art(1, "Dua Lipa"), art(1, "Dua Lipa"))
        assertEquals(1, same.size); assertEquals(5, same[0].score)
        assertEquals(1, RadioLogic.primarySeeds(art(1, "Dua Lipa"), null).size)
    }

    @Test fun historyArtistWithoutRelationIsNotASeed() {
        val primary = RadioLogic.primarySeeds(art(1, "Dua Lipa"), art(2, "Jão"))
        val relatedDua = listOf(art(10, "Katy Perry"), art(11, "Lady Gaga"))
        val relatedJao = listOf(art(20, "Carol Biazin"))
        val history = listOf(art(30, "Gusttavo Lima"), art(10, "Katy Perry"), art(31, "Péricles"), art(20, "Carol Biazin"))
        val coherent = RadioLogic.coherentHistory(history, primary, listOf(relatedDua, relatedJao))
        assertEquals(listOf("Katy Perry", "Carol Biazin"), coherent.map { it.name })   // sertanejo/pagode do histórico: fora
        assertTrue(coherent.all { it.score == 2 })
    }

    @Test fun historyOfTheSameArtistAsCurrentOrAnchorIsNotDuplicated() {
        val primary = RadioLogic.primarySeeds(art(1, "Dua Lipa"), art(2, "Jão"))
        val coherent = RadioLogic.coherentHistory(listOf(art(1, "Dua Lipa"), art(2, "Jão")), primary, listOf(emptyList(), emptyList()))
        assertTrue(coherent.isEmpty())
    }

    @Test fun allowedSetNeverContainsUnrelatedHistoryArtists() {
        val primary = RadioLogic.primarySeeds(art(1, "Dua Lipa"), art(2, "Jão"))
        val relDua = listOf(art(10, "Katy Perry"), art(11, "Lady Gaga"))
        val relJao = listOf(art(10, "Katy Perry"), art(20, "Carol Biazin"))
        val coherent = RadioLogic.coherentHistory(listOf(art(30, "Gusttavo Lima")), primary, listOf(relDua, relJao))
        val allowed = RadioLogic.buildAllowed(primary + coherent, listOf(relDua, relJao))
        assertTrue(allowed.none { it.name == "Gusttavo Lima" })
        val score = { n: String -> allowed.first { it.name == n }.score }
        assertEquals(5, score("Dua Lipa")); assertEquals(4, score("Jão"))
        assertEquals(2, score("Katy Perry"))       // ligada às duas âncoras
        assertTrue(score("Dua Lipa") > score("Jão") && score("Jão") > score("Katy Perry"))
    }

    @Test fun batchDoesNotDriftToHistoryGenre() {
        // pop tocando; o histórico tem sertanejo; o radio do catálogo traz pop (em A) e 1 sertanejo (fora de A)
        val primary = RadioLogic.primarySeeds(art(1, "Dua Lipa"), art(2, "Jão"))
        val rel = listOf(art(10, "Katy Perry"), art(11, "Lady Gaga"), art(12, "Sam Smith"), art(13, "Carol Biazin"), art(14, "Anitta"), art(15, "Ava Max"))
        val allowed = RadioLogic.buildAllowed(primary, listOf(rel, rel))
        val pop = rel.mapIndexed { i, a -> c("Hit $i", a.name, a.id) }
        val sertanejo = listOf(c("Modão", "Gusttavo Lima", 30, RadioSource.DEEZER_RADIO), c("Modão 2", "Jorge & Mateus", 31, RadioSource.MIX))
        val seed = t("Levitating", "Dua Lipa")
        val anchor = t("Eu Não Sei", "Jão")
        val r = RadioLogic.select(sertanejo + pop, allowed, seed, emptySet(), anchor = anchor)
        assertTrue(r.none { it.artist == "Gusttavo Lima" || it.artist == "Jorge & Mateus" })
        assertEquals(6, r.size)
    }

    @Test fun anchorArtistIsLimitedLikeTheSeedArtist() {
        val seed = t("Levitating", "Dua Lipa")
        val anchor = t("Eu Não Sei", "Jão")
        val cands = listOf(c("j1", "Jão", 2), c("j2", "Jão", 2), c("j3", "Jão", 2), c("k1", "Katy Perry", 10), c("k2", "Katy Perry", 10), c("l1", "Lady Gaga", 11))
        val r = RadioLogic.interleave(cands, seed, listOf("dua lipa"), 15, anchor)
        // âncora no máximo 1 a cada 4 posições
        val seq = listOf("Dua Lipa") + r.map { it.track.artist }
        for (i in 0 until seq.size - 3) assertTrue(seq.subList(i, i + 4).count { it == "Jão" } <= 1)
        assertEquals("Katy Perry", r.first().track.artist)
    }

    @Test fun historyRelatedNeverExpandsOutsideCoreArtists() {
        val primary = RadioLogic.primarySeeds(art(1, "Henrique & Juliano"), null)
        val relCore = listOf(art(10, "Jorge & Mateus"), art(11, "Gusttavo Lima"))
        val coherent = RadioLogic.coherentHistory(listOf(art(10, "Jorge & Mateus")), primary, listOf(relCore))
        val relHist = listOf(art(11, "Gusttavo Lima"), art(99, "Artista Funk Aleatorio"))
        val allowed = RadioLogic.buildAllowed(primary + coherent, listOf(relCore, relHist), primaryRelatedCount = 1)
        assertTrue(allowed.none { it.id == 99L })
        assertEquals(2, allowed.first { it.id == 11L }.score)
    }

    @Test fun orderIsStableForEqualScores() {
        val cands = listOf(c("p1", "Banda Dois", 2), c("q1", "Banda Tres", 3), c("p2", "Banda Dois", 2))
        val ordered = RadioLogic.select(cands, listOf(RadioArtist(2, "Banda Dois", 2), RadioArtist(3, "Banda Tres", 2)), seed, emptySet())
        assertEquals(listOf("p1", "q1", "p2"), ordered.map { it.title })
    }
}
