package com.adriano.lumemusic

import com.adriano.lumemusic.audio.StartupWatch
import com.adriano.lumemusic.data.*
import com.adriano.lumemusic.update.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import org.junit.Test
import org.junit.Before
import org.junit.After
import org.junit.Assert.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class RadarPlaybackTest {
    @Before fun setup() { Dispatchers.setMain(StandardTestDispatcher()) }
    @After fun finish() { Dispatchers.resetMain() }
    @Test fun clockFrozenAtFourteenSecondsButNotPaused() {
        val watch = StartupWatch()
        assertFalse(watch.stalled(0, 14000, true))
        assertFalse(watch.stalled(7900, 14003, true))
        assertTrue(watch.stalled(8000, 14003, true))
        assertFalse(watch.stalled(15000, 14003, false))
        assertFalse(watch.stalled(45000, 14003, true))
        assertFalse(watch.stalled(56000, 15003, true))
    }
    @Test fun duplicateRowDoesNotEndRadar() {
        fun item(id: String) = DNADiscoveryItem(Track(id, title=id, artist="Sample"),"mix","","")
        val first = item("first")
        val last = item("last")
        val rows = listOf(listOf(first,first,last))
        assertEquals(listOf(first,last), LumeDNAEngine.mergeUnheard(rows, 5))
        LumeDNAEngine.markShownInRound(listOf(first.track))
        assertEquals(listOf(last), LumeDNAEngine.mergeUnheard(rows, 5))
    }
    @Test fun routesAndCleansReleaseBody() {
        val base = "https://github.com/Drill23/lume-music/releases/download/v8.0.5/"
        val info = UpdateInfo(69,"8.0.5",base+TvReleases.APK,"[iPhone](wrong.ipa)",false)
        val tv = TvReleases.route(info,true)!!
        assertEquals(base+TvReleases.FIRE,tv.url)
        assertFalse(tv.notes.contains("iPhone"))
        assertEquals(base+TvReleases.APK,TvReleases.route(tv,false)?.url)
        for (ext in listOf("x.ipa", "x.exe", "x.zip", "test.apk")) assertNull(TvReleases.route(info.copy(url=base+ext),true))
    }
}
