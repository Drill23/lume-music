package com.adriano.lumemusic

import com.adriano.lumemusic.audio.StartupWatch
import com.adriano.lumemusic.access.*
import com.adriano.lumemusic.update.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Release59Test {
    private val base="https://github.com/Drill23/lume-music/releases/download/v8.1.0/"
    private val info=UpdateInfo(60,"8.1.0",base+TvReleases.APK,"",true)
    private class Fake(val responses: Map<String,String>): AccessHttp {
        override suspend fun get(url:String,timeoutMs:Long)=HttpResult(if(url in responses)200 else 503,responses[url])
        override suspend fun post(url:String,json:String,bearer:String?,timeoutMs:Long):HttpResult=error("unexpected write")
    }
    @Test fun upgradeKeepsPersonalDataAndClearsOnlyOnce() {
        val dir=java.nio.file.Files.createTempDirectory("lume-cache-test").toFile()
        try {
            val keep=listOf("account.json","downloads.mp3","favorites","settings","playlist","cover.jpg")
            val stale=listOf("lume_stream_config_v3.json","lume_stream_winner_v3.txt")
            (keep+stale).forEach { dir.resolve(it).writeText("abc") }
            val cache=com.adriano.lumemusic.engine.PlaybackCache
            cache.refresh(dir,58)
            keep.forEach { assertEquals("abc",dir.resolve(it).readText()) }
            stale.forEach { assertFalse(dir.resolve(it).exists()) }
            dir.resolve(stale.first()).writeText("new")
            cache.refresh(dir,58)
            assertEquals("new",dir.resolve(stale.first()).readText())
            cache.refresh(dir,59)
            assertFalse(dir.resolve(stale.first()).exists())
            keep.forEach { assertEquals("abc",dir.resolve(it).readText()) }
        } finally { dir.deleteRecursively() }
    }
    @Test fun mapBothTVs() {
        assertEquals(base+TvReleases.FIRE,TvReleases.route(info,true)?.url)
        assertEquals(info,TvReleases.route(info,false))
        assertEquals(base+TvReleases.FIRE,TvReleases.route(info.copy(url="https://github.com/Drill23/lume-music/releases/latest/download/"+TvReleases.APK),true)?.url)
        assertNull(TvReleases.route(info.copy(url="https://other.example/"+TvReleases.APK),true))
        assertNull(TvReleases.route(info.copy(versionName="8.2.0"),false))
    }
    @Test fun manualPublicSources() = runBlocking {
        val site="""{"firestick":{"versionName":"8.1.0","build":60,"url":"$base${TvReleases.FIRE}"}}"""
        val gh="""{"draft":false,"prerelease":false,"tag_name":"v8.1.0","assets":[{"name":"${TvReleases.FIRE}","browser_download_url":"$base${TvReleases.FIRE}"}]}"""
        suspend fun lookup(data:Map<String,String>,current:String="8.0.0") =
            TvReleases.manual(Fake(data),UpdateFetchResult.Error,true,59,current)
        val public=lookup(mapOf(TvReleases.SITE to site)) as UpdateFetchResult.Available
        assertEquals(60,public.info.build)
        assertFalse(public.info.mandatory)
        assertEquals(base+TvReleases.FIRE,(lookup(mapOf(TvReleases.GITHUB to gh)) as UpdateFetchResult.Available).info.url)
        assertEquals(UpdateFetchResult.Error,lookup(mapOf(TvReleases.GITHUB to gh.replace("false","true"))))
        assertEquals(UpdateFetchResult.UpToDate,lookup(mapOf(TvReleases.GITHUB to gh),"8.1.0"))
        assertEquals(UpdateFetchResult.UpToDate,lookup(mapOf(TvReleases.SITE to site),"8.2.0"))
        assertEquals(UpdateFetchResult.Error,lookup(emptyMap()))
        val mandatory=TvReleases.manual(Fake(emptyMap()),UpdateFetchResult.Available(info),true,59,"8.0.0")
        assertTrue((mandatory as UpdateFetchResult.Available).info.mandatory)
    }
    @Test fun watchFrozenClock() {
        val w=StartupWatch()
        assertFalse(w.stalled(0,0,true))
        assertFalse(w.stalled(11999,0,true))
        assertTrue(w.stalled(12000,0,true))
        assertFalse(w.stalled(12001,0,true))
        assertFalse(w.stalled(24001,100,true))
        assertFalse(w.stalled(40000,100,false))
        assertFalse(w.stalled(60000,100,true))
        assertFalse(w.stalled(80000,1100,true))
    }
}
