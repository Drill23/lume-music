package com.adriano.lumemusic

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.adriano.lumemusic.audio.LumeAudioProcessor
import com.adriano.lumemusic.data.*
import com.adriano.lumemusic.ui.screens.TvPalette
import com.adriano.lumemusic.ui.screens.resolveTvDark
import com.adriano.lumemusic.update.TvReleases
import com.adriano.lumemusic.update.UpdateInfo
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class Audit806IndependentTest {
    @Before fun setup() {
        MusicStyle.load(File("../../windows/style/genres.json").readText())
    }

    @Test fun remixAndBrazilianTrapDoNotTriggerFalseConflicts() {
        assertEquals("sertanejo_univ", MusicStyle.genre(newTrack(title = "Tiro Certo (Remix)", artist = "Zé Felipe")))
        assertEquals("funk_br", MusicStyle.genre(newTrack(title = "Baile de Favela (Remix)", artist = "MC Hariel")))
        assertEquals("funk_br", MusicStyle.genre(newTrack(title = "Trap do Ano", artist = "Matuê", album = "Trap Brasil")))
        assertEquals("funk_br", MusicStyle.genre(newTrack(title = "Novo Balanço", artist = "Veigh")))
        assertEquals("funk_br", MusicStyle.genre(newTrack(title = "Preferida", artist = "KayBlack")))
        assertEquals("funk_br", MusicStyle.genre(newTrack(title = "X1", artist = "MC Cabelinho")))
        assertEquals("hiphop", MusicStyle.genre(newTrack(title = "Negro Drama", artist = "Racionais MC's")))
        // Strict cross-genre protection stays intact.
        assertEquals("conflict", MusicStyle.genre(newTrack(title = "Parceria", artist = "Jorge & Mateus feat. Thiaguinho")))
        assertEquals("conflict", MusicStyle.genre(newTrack(title = "Funk", artist = "Zé Felipe")))
        assertEquals("sertanejo_univ", MusicStyle.genre(newTrack(title = "Pode Chorar", artist = "Jorge & Mateus")))
        assertEquals("sertanejo_univ", MusicStyle.genre(newTrack(title = "Mala dos Porta-Mala", artist = "Ícaro & Gilmar")))
    }

    @Test fun sertanejoUniversitarioChartAcceptsModernArtistsButRejectsModaoAndFunk() {
        val modern = newTrack(title = "Lançamento Novo", artist = "Dupla Nova 2026")
        val modao = newTrack(title = "Evidências", artist = "Chitãozinho & Xororó")
        val funk = newTrack(title = "Automotivo", artist = "MC Ryan SP")
        assertTrue(MusicStyle.visibleInChart(modern, "sertanejo", SertanejoSubgenre.UNIVERSITARIO))
        assertFalse(MusicStyle.visibleInChart(modern, "sertanejo", SertanejoSubgenre.MODAO))
        assertFalse(MusicStyle.visibleInChart(modao, "sertanejo", SertanejoSubgenre.UNIVERSITARIO))
        assertFalse(MusicStyle.visibleInChart(funk, "sertanejo", SertanejoSubgenre.UNIVERSITARIO))
        assertEquals("sertanejo_univ", MusicStyle.chartTrack(modern, "sertanejo", SertanejoSubgenre.UNIVERSITARIO)?.radioGenre)
        assertNull(MusicStyle.chartTrack(modao, "sertanejo", SertanejoSubgenre.UNIVERSITARIO))
    }

    @Test fun radarCuratedSertanejoUniversitarioHasDiverseArtistsWithoutTypos() {
        val page0 = MusicStyle.radarArtists("sertanejo_univ", 0)
        val page1 = MusicStyle.radarArtists("sertanejo_univ", 5)
        val page2 = MusicStyle.radarArtists("sertanejo_univ", 10)
        assertEquals(5, page0.size)
        assertNotEquals(page0, page1)
        assertNotEquals(page1, page2)
        assertTrue((page0 + page1 + page2).none { it.contains("belut", ignoreCase = true) || it.contains("oficial", ignoreCase = true) })
    }

    @Test fun audioProcessorPassThroughAndAttenuationFastPathsAreAccurate() {
        val proc = LumeAudioProcessor()
        proc.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        proc.flush()
        proc.setEQGains(listOf(0f, 0f, 0f, 0f, 0f))
        proc.setNormalizationGainDb(0.0)
        proc.setSilenceWatch(false)
        proc.setAnalysisActive(false)
        proc.setKaraoke(false)

        val frames = 512
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        val expected = ShortArray(frames * 2)
        for (f in 0 until frames) {
            val s = (sin(2 * PI * 440.0 * f / 48000.0) * 16000.0).roundToInt().toShort()
            expected[f * 2] = s; expected[f * 2 + 1] = s
            input.putShort(s); input.putShort(s)
        }
        input.flip()
        proc.queueInput(input)
        val out = proc.output
        assertEquals(frames * 4, out.remaining())
        for (i in expected.indices) assertEquals(expected[i], out.getShort())

        // Attenuated fast path (-6 dB ≈ 0.5012x) settles cleanly after the 300 ms click-free GainRamp
        proc.flush()
        proc.setNormalizationGainDb(-6.0)
        val settleFrames = 16800 // 350 ms at 48 kHz so the 300 ms GainRamp settles
        val settleIn = ByteBuffer.allocateDirect(settleFrames * 4).order(ByteOrder.nativeOrder())
        for (f in 0 until settleFrames) {
            val s = (sin(2 * PI * 440.0 * f / 48000.0) * 16000.0).roundToInt().toShort()
            settleIn.putShort(s); settleIn.putShort(s)
        }
        settleIn.flip()
        proc.queueInput(settleIn)
        proc.output // consume ramp frames
        input.rewind()
        proc.queueInput(input)
        val outAtten = proc.output
        assertEquals(frames * 4, outAtten.remaining())
        var maxSample = 0
        while (outAtten.hasRemaining()) maxSample = maxOf(maxSample, abs(outAtten.getShort().toInt()))
        assertTrue("Expected attenuated peak around ~8000, got $maxSample", maxSample in 7600..8400)

        // Boost + EQ active path engages limiter cleanly under -1 dBFS (~29204)
        proc.flush()
        proc.setEQGains(listOf(6f, 0f, 0f, 0f, 0f))
        proc.setNormalizationGainDb(6.0)
        val loud = ByteBuffer.allocateDirect(4800 * 4).order(ByteOrder.nativeOrder())
        for (f in 0 until 4800) {
            val s = (sin(2 * PI * 60.0 * f / 48000.0) * 28000.0).roundToInt().toShort()
            loud.putShort(s); loud.putShort(s)
        }
        loud.flip()
        proc.queueInput(loud)
        val outLim = proc.output
        var peakLim = 0
        while (outLim.hasRemaining()) peakLim = maxOf(peakLim, abs(outLim.getShort().toInt()))
        assertTrue("Expected peak limited near -1 dBFS, got $peakLim", peakLim <= 29350)
    }

    @Test fun libraryPruneKeepsAllUserReferencedTracksAndDropsTransientOverflow() {
        val all = LinkedHashMap<String, Track>()
        for (i in 0 until 750) {
            val id = "tr_$i"
            all[id] = Track(id = id, title = "Song $i", artist = "Artist $i")
        }
        val pruned = LibraryStore.prunedTracks(all, extraKeep = listOf("tr_749", "tr_10"))
        assertTrue("tr_749" in pruned)
        assertTrue("tr_10" in pruned)
        assertTrue("Pruned map should be strictly smaller than 750, was ${pruned.size}", pruned.size < 750)
    }

    @Test fun tvReleasesStripsAllCrossPlatformNotes() {
        val base = "https://github.com/Drill23/lume-music/releases/download/v8.0.6/"
        for (badNote in listOf("AltStore iOS", "LiveContainer build", "Windows Portátil 64bit", "Legacy .zip")) {
            val info = UpdateInfo(71, "8.0.6", base + TvReleases.FIRE, badNote, false)
            val cleaned = requireNotNull(TvReleases.route(info, true))
            assertTrue("Expected sanitized TV note for '$badNote', got '${cleaned.notes}'", cleaned.notes.contains("Android TV"))
        }
    }

    @Test fun tvThemeResolutionAndLightDarkContrastAreAccessible() {
        assertFalse(resolveTvDark("light", systemDark = true))
        assertFalse(resolveTvDark("light", systemDark = false))
        assertTrue(resolveTvDark("dark", systemDark = false))
        assertTrue(resolveTvDark("dark", systemDark = true))
        assertTrue(resolveTvDark("auto", systemDark = true))
        assertFalse(resolveTvDark("auto", systemDark = false))

        fun lum(c: androidx.compose.ui.graphics.Color): Double {
            fun ch(v: Float): Double = if (v <= 0.04045f) v / 12.92 else Math.pow(((v + 0.055) / 1.055), 2.4)
            return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
        }
        fun contrast(fg: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color): Double {
            val l1 = maxOf(lum(fg), lum(bg)) + 0.05
            val l2 = minOf(lum(fg), lum(bg)) + 0.05
            return l1 / l2
        }
        assertTrue("Light ink vs bg >= 7:1", contrast(TvPalette.Light.ink, TvPalette.Light.bg) >= 7.0)
        assertTrue("Light muted vs bg >= 4.5:1", contrast(TvPalette.Light.inkMuted, TvPalette.Light.bg) >= 4.5)
        assertTrue("Light subtle vs bg >= 4.5:1", contrast(TvPalette.Light.inkSubtle, TvPalette.Light.bg) >= 4.5)
        assertTrue("Dark ink vs bg >= 12:1", contrast(TvPalette.Dark.ink, TvPalette.Dark.bg) >= 12.0)
        assertTrue("Dark ink vs surface >= 10:1", contrast(TvPalette.Dark.ink, TvPalette.Dark.surface) >= 10.0)
    }

    @Test fun soundProfilesAndSilenceMeterPerformRealDspProcessing() {
        fun rmsForTone(hz: Double, gains: List<Float>, amp: Double = 6000.0): Double {
            val proc = LumeAudioProcessor()
            proc.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
            proc.flush()
            proc.setEQGains(gains)
            proc.setNormalizationGainDb(0.0)
            proc.setSilenceWatch(false)
            proc.setAnalysisActive(false)
            proc.setKaraoke(false)
            val frames = 9600 // 200 ms so biquad reaches steady state
            val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
            for (f in 0 until frames) {
                val s = (sin(2 * PI * hz * f / 48000.0) * amp).roundToInt().toShort()
                input.putShort(s); input.putShort(s)
            }
            input.flip()
            proc.queueInput(input)
            val out = proc.output
            // Skip first 100 ms transient, measure last 100 ms RMS
            out.position(4800 * 4)
            var sumSq = 0.0; var count = 0
            while (out.hasRemaining()) { val v = out.getShort().toDouble(); sumSq += v * v; count++ }
            return kotlin.math.sqrt(sumSq / count)
        }
        val flat60 = rmsForTone(60.0, SoundProfile.NATURAL.defaultGains)
        val bass60 = rmsForTone(60.0, SoundProfile.BASS.defaultGains)
        val night60 = rmsForTone(60.0, SoundProfile.NIGHT.defaultGains)
        val flat30 = rmsForTone(30.0, SoundProfile.NATURAL.defaultGains)
        val bass30 = rmsForTone(30.0, SoundProfile.BASS.defaultGains)
        val flat910 = rmsForTone(910.0, SoundProfile.NATURAL.defaultGains)
        val vocal910 = rmsForTone(910.0, SoundProfile.VOCAL.defaultGains)
        val flat14k = rmsForTone(14000.0, SoundProfile.NATURAL.defaultGains)
        val cinema14k = rmsForTone(14000.0, SoundProfile.CINEMA.defaultGains)
        assertTrue("BASS profile must boost 60 Hz shelf corner (ratio > 1.40), got ${bass60 / flat60}", bass60 / flat60 > 1.40)
        assertTrue("BASS profile must boost 30 Hz sub-bass by > +5 dB (ratio > 1.80), got ${bass30 / flat30}", bass30 / flat30 > 1.80)
        assertTrue("NIGHT profile must cut 60 Hz (ratio < 0.85), got ${night60 / flat60}", night60 / flat60 < 0.85)
        assertTrue("VOCAL profile must boost 910 Hz (ratio > 1.35), got ${vocal910 / flat910}", vocal910 / flat910 > 1.35)
        assertTrue("CINEMA profile must boost 14 kHz high-shelf corner (ratio > 1.25), got ${cinema14k / flat14k}", cinema14k / flat14k > 1.25)

        // SilenceMeter: -45 dBFS triggers Smart Crossfade (quietRunSec) without falsely tripping -50 dBFS SkipSilence
        val meter = com.adriano.lumemusic.audio.SilenceMeter()
        meter.configure(48000)
        val fadeOutMs = Math.pow(10.0, -45.0 / 10.0).toFloat()
        repeat(48000) { meter.addFrame(fadeOutMs) } // 1.0 s of -45 dBFS outro
        assertTrue("Expected quietRunSec >= 0.9s at -45 dBFS, got ${meter.quietRunSec}", meter.quietRunSec >= 0.9)
        assertEquals("Expected silentRunSec == 0 at -45 dBFS", 0.0, meter.silentRunSec, 0.01)

        // True silence (-60 dBFS) triggers BOTH silentRunSec (SkipSilence) and quietRunSec
        val silenceMs = Math.pow(10.0, -60.0 / 10.0).toFloat()
        repeat(96000) { meter.addFrame(silenceMs) } // 2.0 s of -60 dBFS silence
        assertTrue("Expected silentRunSec >= 1.9s at -60 dBFS, got ${meter.silentRunSec}", meter.silentRunSec >= 1.9)
        val dec = com.adriano.lumemusic.audio.SilencePolicy.decide(190.0, 200.0, meter.silentRunSec, meter.processedSec, 0.0)
        assertEquals(com.adriano.lumemusic.audio.SilenceDecision.NextTrack, dec)
    }
}
