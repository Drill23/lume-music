package com.adriano.lumemusic

import android.util.Log
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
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
        val t1 = newTrack(videoId = "reserve0001", title = "Luz da manhã", artist = "A", artworkURL = "http://10.0.2.2:8965/prisma.jpg")
        val t2 = newTrack(videoId = "reserve0002", title = "Brisa", artist = "B", artworkURL = "http://10.0.2.2:8965/iris.jpg")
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
            until { r.tracks.size == 2 && r.cover(t1) != null && r.cover(t2) != null }
            assertEquals(listOf(t1.id,t2.id),r.tracks.map { it.id })
            assertNotEquals(r.file(t1),r.file(t2))
            assertTrue(r.file(t1)!!.isFile)
            assertTrue(r.file(t2)!!.isFile)
            assertEquals(setOf(t3.id),s.downloadedIds)
            step("Reserva pronta ${r.tracks.map { it.title to it.duration }}")
            val a = requireNotNull(r.cover(t1))
            val b = requireNotNull(r.cover(t2))
            assertNotEquals(a.web, b.web)
            assertNotEquals(a.thumbnail, b.thumbnail)
            assertTrue(a.web.startsWith("data:image/jpeg;base64,"))
            assertTrue(a.thumbnail.length < a.web.length)
            assertEquals(a.web, ReserveCover.load(a.file)?.web)
            assertEquals(a.local, ArtworkStore.url(t1))
            assertEquals(b.local, ArtworkStore.url(t2))
            val previous = r.file(t1)
            assertTrue(a.file.delete())
            r.refresh()
            until { r.cover(t1) != null && a.file.exists() }
            assertEquals(previous, r.file(t1))
            assertEquals(a.web, r.cover(t1)?.web)
            step("Capas restauradas sem baixar áudio novamente")
            s.offlineMode = true
            val loader = SingletonImageLoader.get(app)
            loader.memoryCache?.clear()
            withContext(Dispatchers.IO) { loader.diskCache?.clear() }
            assertTrue(loader.execute(ImageRequest.Builder(app).data(a.local).build()) is SuccessResult)
            step("Capa local disponível após limpeza do cache comum")
            p.play(t1,r.tracks,"Reserva offline",reserve=true)
            until {p.currentTrack?.id == t1.id && PlaybackClock.currentTime > 0.05}
            assertEquals(a.local, p.currentArtwork)
            step("Primeira música em modo offline ${p.currentBitrateLabel} ${PlaybackClock.currentTime}")
            until {p.currentTrack?.id == t2.id && PlaybackClock.currentTime > 0.05}
            assertEquals("file",PlayerHolder.player.currentMediaItem?.localConfiguration?.uri?.scheme)
            assertEquals(1,p.currentIndex)
            assertEquals(2,p.queue.size)
            assertEquals(b.local, p.currentArtwork)
            step("Avanço automático em modo offline ${p.currentTrack?.title} ${p.currentBitrateLabel} ${PlaybackClock.currentTime}")
            p.togglePlayPause()
            r.file(t1)!!.delete()
            r.refresh()
            assertEquals(listOf(t2.id),r.tracks.map { it.id })
            until { !a.file.exists() }
            r.toggle(false)
            until { !dir.exists() }
            assertTrue(s.isDownloaded(t3))
            assertTrue(manual.isFile)
            step("Liberação da reserva e preservação do download manual OK")
        }
    }
}
