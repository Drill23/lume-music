package com.adriano.lumemusic

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.request.crossfade
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.DownloadManager
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.platform.Haptics
import okio.Path.Companion.toOkioPath

class LumeApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        com.adriano.lumemusic.platform.CrashReporter.install(this)
        com.adriano.lumemusic.i18n.Lang.init(this)
        com.adriano.lumemusic.engine.RegionService.init(this)
        DiscNet.cacheDir = cacheDir
        runCatching {
            assets.open("radios-rn.json").bufferedReader().use {
                com.adriano.lumemusic.ui.screens.RadioBrowserService.loadRegional(it.readText())
            }
        }.onFailure { android.util.Log.w("LumeRadio", "Catálogo regional indisponível", it) }
        val isTv = com.adriano.lumemusic.link.LumeLink.isTvDevice(this)
        com.adriano.lumemusic.engine.DiscoveryService.isTv = isTv
        com.adriano.lumemusic.ui.stage.StageTextures.init(this)
        Haptics.init(this)
        com.adriano.lumemusic.ui.AppModel.loadPrefs(this)
        LibraryStore.init(this)
        DownloadManager.init(this)
        if (!isTv) {
            com.adriano.lumemusic.data.OfflineReserve.init(this)
        }
        com.adriano.lumemusic.ui.HomeStore.init(this)
        Access.init(this)
        AudioPlayer.init(this)
        com.adriano.lumemusic.data.LibraryBackup.init(this)
        if(!isTv) LibraryStore.prepareMobileProfile(includeSaved=true)
        com.adriano.lumemusic.data.ListenBrainz.init(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val tv = com.adriano.lumemusic.link.LumeLink.isTvDevice(context)
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { DiscNet.imageClient(tv) })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, if (tv) 0.12 else 0.20).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("img").toOkioPath()).maxSizeBytes(if (tv) 150L * 1024 * 1024 else 400L * 1024 * 1024).build() }
            .allowRgb565(true)
            .crossfade(if (tv) 0 else 220)
            .build()
    }
}
