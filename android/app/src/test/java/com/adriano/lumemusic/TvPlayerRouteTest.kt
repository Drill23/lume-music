package com.adriano.lumemusic

import com.adriano.lumemusic.data.PlayerStage
import com.adriano.lumemusic.data.PlayerSurfaceTab
import com.adriano.lumemusic.ui.screens.TvPlayerRoute
import com.adriano.lumemusic.ui.screens.tvPlayerRoute
import org.junit.Assert.assertEquals
import org.junit.Test

class TvPlayerRouteTest {
    @Test fun startDirectlyInSelectedNativeStage() {
        val native = mapOf(0 to PlayerSurfaceTab.ARTWORK, 1 to PlayerSurfaceTab.VINYL, 3 to PlayerSurfaceTab.CASSETTE)
        for ((id, tab) in native) {
            assertEquals(TvPlayerRoute.NATIVE, tvPlayerRoute(id))
            assertEquals(tab, PlayerStage(id, 1L).classic())
        }
    }

    @Test fun keepAlbumAndStudioModes() {
        assertEquals(TvPlayerRoute.ALBUM, tvPlayerRoute(null))
        assertEquals(TvPlayerRoute.ALBUM, tvPlayerRoute(13))
        for (id in 15..20) assertEquals(TvPlayerRoute.STUDIO, tvPlayerRoute(id))
    }
}
