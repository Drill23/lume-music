package com.adriano.lumemusic

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.ui.RootScreen
import com.adriano.lumemusic.ui.UpgradeModel
import com.adriano.lumemusic.ui.theme.LumeTheme
import com.adriano.lumemusic.update.UpdateController
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        com.adriano.lumemusic.audio.AudioRouteManager.start(applicationContext)
        // A permissão de notificações NÃO é pedida aqui: só depois do onboarding, quando a primeira música começar (RootScreen).

        UpdateController.configure(this)
        setContent {
            LaunchedEffect(Unit) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    com.adriano.lumemusic.link.LumeLink.monitor(applicationContext)
                }
            }
            LaunchedEffect("library") {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    com.adriano.lumemusic.link.CloudLibrary.monitor(applicationContext)
                }
            }
            LaunchedEffect("accessLibrary") {
                com.adriano.lumemusic.access.Access.service.state.collect {
                    if (com.adriano.lumemusic.data.LibraryStore.prepareMobileProfile()) {
                        com.adriano.lumemusic.data.LibraryBackup.onAppOpen()
                    }
                    com.adriano.lumemusic.link.CloudLibrary.changed()
                }
            }
            LaunchedEffect("trackActions") {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        runCatching { com.adriano.lumemusic.link.LumeLink.syncActions(applicationContext) }
                        delay(10000)
                    }
                }
            }
            LaunchedEffect(com.adriano.lumemusic.data.LibraryStore.stage) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        runCatching { com.adriano.lumemusic.link.LumeLink.syncStage(applicationContext) }
                        delay(45000)
                    }
                }
            }
            LumeTheme {
                // Atualização independente do backup e da verificação de licença (respeita intervalo sem polling agressivo de 60s).
                LaunchedEffect(Unit) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        UpdateController.resume(this@MainActivity)
                        while (true) {
                            try { UpdateController.check(force = false) }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) {}
                            delay(30 * 60_000L)
                        }
                    }
                }
                LaunchedEffect(Unit) {
                    while (true) {
                        try { Access.service.check() } catch (_: Exception) {}
                        // Backup da biblioteca: restaura (mesclando) 1x/dia enquanto este aparelho ainda não foi restaurado.
                        try { com.adriano.lumemusic.data.LibraryBackup.onAppOpen() } catch (_: Exception) {}
                        delay(com.adriano.lumemusic.access.AccessConfig.CHECK_INTERVAL_MS)
                    }
                }
                // On TV the visible Home shelf owns feed loading after pairing.
                LaunchedEffect(Unit) {
                    if (com.adriano.lumemusic.link.LumeLink.isTvDevice(this@MainActivity) || debugTv()) return@LaunchedEffect
                    com.adriano.lumemusic.engine.guarded {
                        com.adriano.lumemusic.ui.AppModel.loadFeed()
                        com.adriano.lumemusic.ui.AppModel.refreshArtistReleases()
                    }
                }
                LaunchedEffect(com.adriano.lumemusic.data.DownloadManager.lastMessage) {
                    com.adriano.lumemusic.data.DownloadManager.lastMessage?.let { msg ->
                        com.adriano.lumemusic.data.DownloadManager.lastMessage = null
                        com.adriano.lumemusic.ui.AppModel.showToast(msg)
                    }
                }
                LaunchedEffect(com.adriano.lumemusic.audio.AudioPlayer.errorToast) {
                    com.adriano.lumemusic.audio.AudioPlayer.errorToast?.let { msg ->
                        com.adriano.lumemusic.audio.AudioPlayer.errorToast = null
                        com.adriano.lumemusic.ui.AppModel.showToast(msg)
                    }
                }
                // Idioma: layout RTL (árabe) e `key` no idioma resolvido, para a interface inteira se redesenhar na troca.
                // O estado que importa (fila/música tocando, navegação, aviso legal) mora em singletons e não se perde.
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalLayoutDirection provides
                        if (com.adriano.lumemusic.i18n.Lang.isRtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
                ) {
                    androidx.compose.runtime.key(com.adriano.lumemusic.i18n.Lang.resolved) {
                        val isTv = androidx.compose.runtime.remember { com.adriano.lumemusic.link.LumeLink.isTvDevice(this@MainActivity) || debugTv() }
                        androidx.compose.foundation.layout.Box {
                        if (isTv) {
                            com.adriano.lumemusic.ui.screens.TvRootScreen()
                        } else {
                            RootScreen()
                        }
                        if (!isTv && savedInstanceState == null) com.adriano.lumemusic.ui.screens.StudioIntro()
                        com.adriano.lumemusic.ui.screens.PlaylistDialogs.Host(isTv)
                        }
                    }
                }
            }
        }
        handleDebug(intent)
        handleDeepLink(intent)
    }

    override fun onResume() {
        super.onResume()
        com.adriano.lumemusic.access.Purchase.foreground(this)
    }

    override fun onPause() {
        com.adriano.lumemusic.access.Purchase.background(this)
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        com.adriano.lumemusic.data.OfflineReserve.refresh()
    }

    /** App foi para o fundo: envia o backup da biblioteca se houver mudança pendente (contrato 5.2 A). */
    override fun onStop() {
        super.onStop()
        try { com.adriano.lumemusic.audio.AudioPlayer.saveSession() } catch (_: Throwable) {}
        try { com.adriano.lumemusic.data.LibraryBackup.onBackground() } catch (_: Exception) {}
        runCatching { com.adriano.lumemusic.link.CloudLibrary.onBackground(applicationContext) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDebug(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(i: Intent?) {
        val uri = i?.data ?: return
        if (uri.scheme == "lumemusic" && uri.host == "checkout-ready") {
            // Wake only the matching browser attempt. No order is created from this URL.
            com.adriano.lumemusic.access.Purchase.checkoutReturned(uri.fragment)
            i.data = null
            return
        }
        if(com.adriano.lumemusic.ui.screens.PlaylistDialogs.open(uri.toString())) {
            i.data=null
            return
        }
        val shared = com.adriano.lumemusic.audio.QueueShareCodec.decode(uri)
        if (shared != null && shared.second.isNotEmpty()) {
            val (name, tracks) = shared
            for (tr in tracks) com.adriano.lumemusic.data.LibraryStore.register(tr)
            com.adriano.lumemusic.audio.AudioPlayer.play(tracks.first(), tracks, name)
            com.adriano.lumemusic.ui.AppModel.showPlayer = true
            com.adriano.lumemusic.ui.AppModel.showToast(com.adriano.lumemusic.i18n.L("Fila “{0}” carregada ({1} músicas)", name, tracks.size))
            return
        }
        if (uri.scheme.equals("lumemusic", ignoreCase = true) && com.adriano.lumemusic.audio.AudioPlayer.currentTrack != null) {
            com.adriano.lumemusic.ui.AppModel.showPlayer = true
        }
    }

    /**
     * Intents de depuração para o orquestrador (só em build debug OU com lm_debug_token == "lume-orq-2026"):
     * lm_debug_welcome (Int dias), lm_debug_upgrade (Boolean) [+ lm_debug_manual], lm_debug_paid (String código),
     * lm_debug_update (Boolean), lm_debug_transfer (Boolean), lm_debug_pin (Boolean), lm_debug_trial (Int dias), lm_debug_trial_used (Boolean), lm_debug_route (String: "artist:Anitta", "search:texto", "library", "settings", "queue"). Dados sempre falsos e locais.
     */
    /** Só na build de depuração: abre a interface da TV num emulador de celular (para conferir as telas da TV sem um Fire Stick). */
    private fun debugTv(): Boolean = BuildConfig.DEBUG && getSharedPreferences("lume_debug", MODE_PRIVATE).getBoolean("tv", false)

    private fun handleDebug(i: Intent?) {
        if (i == null) return
        if (BuildConfig.DEBUG && i.hasExtra("lm_debug_tv")) getSharedPreferences("lume_debug", MODE_PRIVATE).edit().putBoolean("tv", i.getBooleanExtra("lm_debug_tv", false)).commit()
        if (!(BuildConfig.DEBUG || i.getStringExtra("lm_debug_token") == "lume-orq-2026")) return
        if (i.hasExtra("lm_debug_welcome")) UpgradeModel.debugWelcome(i.getIntExtra("lm_debug_welcome", 30))
        if (i.getBooleanExtra("lm_debug_upgrade", false)) UpgradeModel.debugUpgrade(i.getBooleanExtra("lm_debug_manual", false))
        i.getStringExtra("lm_debug_paid")?.let { UpgradeModel.debugPaid(it.uppercase().take(6)) }
        if (BuildConfig.DEBUG && i.getBooleanExtra("lm_debug_update", false)) UpdateController.debugOffer()
        if (i.getBooleanExtra("lm_debug_transfer", false)) UpgradeModel.debugTransfer()
        if (i.getBooleanExtra("lm_debug_pin", false)) UpgradeModel.debugPin()
        if (i.hasExtra("lm_debug_trial")) UpgradeModel.debugTrial(i.getIntExtra("lm_debug_trial", 7))
        if (i.getBooleanExtra("lm_debug_trial_used", false)) UpgradeModel.debugTrialUsed()
        i.getStringExtra("lm_debug_route")?.let { com.adriano.lumemusic.ui.AppModel.debugRoute(it) }
    }
}
