package com.adriano.lumemusic

import com.adriano.lumemusic.data.*
import com.adriano.lumemusic.engine.MusicEngine
import java.io.File
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ReserveTest {
    private val songs = (0..44).map { newTrack(id = "t$it", title = "Melodia $it", artist = "Lume $it") }

    @Test fun recentAndMostPlayed() {
        val counts = songs.drop(10).associate { it.id to 6 } + mapOf("t18" to 15, "t44" to 50, "t9" to 5)
        val picks = ReservePolicy.picks(songs, counts)
        assertEquals(20, picks.size)
        assertEquals("t18", picks.first().id)
        assertEquals(songs.take(6), picks.takeLast(6))
        assertFalse(songs[44] in picks)
        assertEquals(songs.take(1), ReservePolicy.picks(songs.take(1), emptyMap()))
    }

    @Test fun skipOtherSourcesAndDuplicateAudio() {
        val song = songs[2].copy(videoId = "video000001")
        val alias = song.copy(id = "chart", videoId = null)
        val other = songs[3].copy(videoId = "video000002")
        val skip = listOf(songs[4].copy(id = "device_test"), songs[5].copy(sourceService = "Radio"), songs[6].copy(sourceService = "Podcast"))
        assertTrue(ReservePolicy.same(song, alias))
        assertFalse(ReservePolicy.same(song, other))
        assertEquals(listOf(song, other), ReservePolicy.picks(skip + listOf(song, alias, other, songs[7].copy(videoId = song.videoId)), emptyMap()))
    }

    @Test fun reserveIntegrityAndEviction() {
        assertTrue(ReservePolicy.complete(206, "bytes 0-65535/65536", 65536, 65536))
        assertFalse(ReservePolicy.complete(206, "bytes 0-65535/70000", 65536, 65536))
        assertFalse(ReservePolicy.complete(200, null, 65535, 65536))
        assertFalse(ReservePolicy.complete(200, null, ReservePolicy.FILE_LIMIT + 1, -1))
        val dir = File(System.getProperty("java.io.tmpdir"))
        val f = ReserveFile(songs[0], UUID.randomUUID().toString() + ".m4a", 65536L)
        val restored = Json.decodeFromString<ReserveFile>(Json.encodeToString(f))
        try {
            f.path(dir).writeBytes(ByteArray(65536))
            assertTrue(restored.valid(dir))
            f.path(dir).writeBytes(ByteArray(45123))
            assertFalse(restored.valid(dir))
        } finally { f.path(dir).delete() }
        assertFalse(restored.valid(dir))
    }

    @Test fun lateEndOnlyAfterMeasuredDurationAndGrace() {
        assertFalse(ReservePolicy.exceededEnd(31_400, -1))
        assertFalse(ReservePolicy.exceededEnd(31_400, 0))
        assertFalse(ReservePolicy.exceededEnd(5_000, 5_023))
        assertFalse(ReservePolicy.exceededEnd(5_773, 5_023))
        assertTrue(ReservePolicy.exceededEnd(5_774, 5_023))
        assertTrue(ReservePolicy.exceededEnd(31_400, 5_023))
    }

    @Test fun capBothBytesAndSongs() {
        for (size in listOf(65536L, ReservePolicy.FILE_LIMIT)) {
            var files = emptyList<ReserveFile>()
            for (s in songs) files = ReservePolicy.insert(files, ReserveFile(s, "t", size), 0)
            assertEquals(songs.last(), files.first().track)
            assertEquals(if (size == 65536L) 20 else 5, files.size)
            assertTrue(files.sumOf { it.bytes } <= ReservePolicy.BUDGET)
        }
    }

    @Test fun coverStorageAndNamesDoNotCollide() {
        val folder = File("reserve")
        val entries = songs.take(5).map { ReserveFile(it, UUID.randomUUID().toString()+".mp4", ReservePolicy.FILE_LIMIT) }
        val first = entries.first()
        assertNotEquals(first.coverPath(folder), first.path(folder))
        assertEquals(5, entries.map { it.coverPath(folder).name }.distinct().size)
        val capped = ReservePolicy.insert(entries.drop(1), first, 0) { ReserveCover.LIMIT }
        assertEquals(4, capped.size)
        assertEquals(first, capped.first())
    }

    @Test fun homeAndReserveFindDistinctRecordings() {
        val seed = newTrack(videoId = "start000011", title = "Resenha 011 (feat. DLIMA7)", artist = "DG e Batidão Stronda, MC Livinho")
        val titles = listOf("Carro de Malandro", "Patricinha", "Preta do Cabelo Cacheado", "Resenha 062", "Mãe Solteira (part. MC G15)")
        val hits = titles.mapIndexed { i, title -> newTrack(videoId = "match00000$i", title = title.substringBefore(" ("), artist = "DG e Batidão Stronda") }
        titles.forEachIndexed { i, title ->
            val query = newTrack(title = title, artist = "DG e Batidão Stronda")
            assertNull(MusicEngine.matchingVideoId(query, listOf(seed)))
            assertEquals(hits[i].videoId, MusicEngine.matchingVideoId(query, listOf(seed) + hits))
        }
    }
}
