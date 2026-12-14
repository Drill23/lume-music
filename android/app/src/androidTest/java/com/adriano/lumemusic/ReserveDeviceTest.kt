package com.adriano.lumemusic

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.audio.PlaybackClock
import com.adriano.lumemusic.audio.PlayerHolder
import com.adriano.lumemusic.data.*
import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ReserveDeviceTest {
    @Test fun twoCachedSongs() {
        val instr = InstrumentationRegistry.getInstrumentation()
        val app = instr.targetContext
        val p = AudioPlayer
        val r = OfflineReserve
        val s = LibraryStore
        val t1 = newTrack(videoId = "reserve0001", title = "Luz da manhã", artist = "A")
        val t2 = newTrack(videoId = "reserve0002", title = "Brisa", artist = "B")
        val t3 = newTrack(videoId = "reserve0003", title = "Manual", artist = "C")
        fun step(message: String) { Log.i("ReserveTest", message) }
        suspend fun until(condition: () -> Boolean) {
            repeat(300) {
                if (condition()) return
                if (it % 25 == 0) {
                    val engine = PlayerHolder.player
                    step("Posição ${engine.currentPosition} / ${engine.duration}, tocando=${engine.isPlaying}, estado=${engine.playbackState}, origem=${engine.currentMediaItem?.localConfiguration?.uri?.scheme}, índice=${p.currentIndex}")
                }
                delay(100)
            }
            error("Timeout ${r.status} ${r.summary} ${p.currentTrack?.title} ${p.errorToast} ${PlaybackClock.currentTime}")
        }
        runBlocking(Dispatchers.Main) {
            assertFalse(r.enabled)
            val dir = File(app.cacheDir, "LumeOfflineReserve")
            val manual = s.localAudioFile(t3)
            manual.writeBytes(ByteArray(66000))
            s.markDownloaded(t3,66000)
            s.recordPlay(t3)
            s.recordPlay(t2)
            s.recordPlay(t1)
            r.toggle(true)
            until { r.tracks.size == 2 }
            assertEquals(listOf(t1.id,t2.id),r.tracks.map { it.id })
            assertNotEquals(r.file(t1),r.file(t2))
            assertTrue(r.file(t1)!!.isFile)
            assertTrue(r.file(t2)!!.isFile)
            assertEquals(setOf(t3.id),s.downloadedIds)
            step("Reserva pronta ${r.tracks.map { it.title to it.duration }}")
            s.offlineMode = true
            p.play(t1,r.tracks,"Reserva offline",reserve=true)
            until {p.currentTrack?.id == t1.id && PlaybackClock.currentTime > 0.05}
            step("Primeira música em modo offline ${p.currentBitrateLabel} ${PlaybackClock.currentTime}")
            until {p.currentTrack?.id == t2.id && PlaybackClock.currentTime > 0.05}
            assertEquals("file",PlayerHolder.player.currentMediaItem?.localConfiguration?.uri?.scheme)
            assertEquals(1,p.currentIndex)
            assertEquals(2,p.queue.size)
            step("Avanço automático em modo offline ${p.currentTrack?.title} ${p.currentBitrateLabel} ${PlaybackClock.currentTime}")
            p.togglePlayPause()
            r.file(t1)!!.delete()
            r.refresh()
            assertEquals(listOf(t2.id),r.tracks.map { it.id })
            r.toggle(false)
            until { !dir.exists() }
            assertTrue(s.isDownloaded(t3))
            assertTrue(manual.isFile)
            step("Liberação da reserva e preservação do download manual OK")
        }
    }
}
