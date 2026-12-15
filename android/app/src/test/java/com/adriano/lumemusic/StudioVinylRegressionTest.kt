package com.adriano.lumemusic

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards against the v8.0.6/8.0.7 TV Vinyl freeze regression where Android TV / Fire Stick
 * devices with ANIMATOR_DURATION_SCALE = 0x (ValueAnimator.areAnimatorsEnabled() == false)
 * or dropped WebView rAF callbacks froze the Vinil / Cassete / Álbum disc animation.
 */
class StudioVinylRegressionTest {

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(5) {
            if (File(dir, "windows/web/studio.html").exists()) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("Could not locate repo root containing windows/web/studio.html from ${System.getProperty("user.dir")}")
    }

    @Test
    fun `studio html keeps mechanical vinyl and cassette stages animating under reduced motion`() {
        val html = File(repoRoot(), "windows/web/studio.html").readText()
        assertTrue(
            "mechanicalStage must include Vinil (1) and Cassete (3)",
            html.contains("const mechanicalStage=m=>m===1||m===3;"),
        )
        assertTrue(
            "stageCanAnimate must allow mechanical stages even when reduce=true",
            html.contains("const stageCanAnimate=()=>!reduce||mechanicalStage(pref.mode);"),
        )
        assertTrue(
            "tick() must gate on !stageCanAnimate() instead of bare reduce",
            html.contains("if(document.hidden||canvas.hidden||!stageCanAnimate()){stopLoop();return}"),
        )
        assertTrue(
            "schedule() must recover stalled TV WebView rAF via fallback watchdog",
            html.contains("rafStalled=true;") && html.contains("window.lumeWake="),
        )
        assertTrue(
            "Album peeking disc CSS must stay animated under reduced motion and pause when stopped",
            html.contains("body.panorama.album #pressing i{animation:labelSpin 1.8s linear infinite!important}") &&
                html.contains("body.panorama.album.stopped #pressing i{animation-play-state:paused!important}"),
        )
    }

    @Test
    fun `android StudioPlayer resumes WebView timers and wakes studio animation on ON_RESUME`() {
        val studioKt = File(
            repoRoot(),
            "android/app/src/main/java/com/adriano/lumemusic/ui/screens/Studio.kt",
        ).readText()
        assertTrue(
            "StudioPlayer must call web.onResume() and web.resumeTimers()",
            studioKt.contains("web.onResume()") && studioKt.contains("web.resumeTimers()"),
        )
        assertTrue(
            "StudioPlayer must observe ON_RESUME and call window.lumeWake()",
            studioKt.contains("Lifecycle.Event.ON_RESUME") && studioKt.contains("window.lumeWake&&lumeWake()"),
        )
    }
}
