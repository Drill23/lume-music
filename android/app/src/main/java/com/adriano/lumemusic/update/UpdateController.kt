package com.adriano.lumemusic.update

import com.adriano.lumemusic.i18n.L
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.adriano.lumemusic.BuildConfig
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.access.Purchase
import com.adriano.lumemusic.engine.DiscNet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

enum class UpdatePhase { Idle, Downloading, NeedPermission, Error }
enum class UpdateCheckOutcome { Found, UpToDate, Offline }

/** Estado do pop-up "Nova versão disponível" + download do APK (OkHttp → cacheDir/updates) + instalador via FileProvider. */
object UpdateController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + com.adriano.lumemusic.engine.LumeCoroutineHandler)
    private var job: Job? = null
    private var service: UpdateService? = null

    var available by mutableStateOf<UpdateInfo?>(null); private set
    var phase by mutableStateOf(UpdatePhase.Idle); private set
    var progress by mutableFloatStateOf(0f); private set
    var downloadedBytes by mutableLongStateOf(0L); private set
    var totalBytes by mutableLongStateOf(-1L); private set
    var error by mutableStateOf<String?>(null); private set
    var checking by mutableStateOf(false); private set
    private var downloaded: File? = null
    private var tv = false
    private var fire = false
    private var manualOffer = false
    private var polling = false
    fun configure(context: Context) {
        tv = com.adriano.lumemusic.link.LumeLink.isTvDevice(context)
        // The FireStick asset now covers all Android TV ABIs.
        fire = tv
    }

    private fun svc(): UpdateService = service ?: UpdateService(
        com.adriano.lumemusic.access.OkHttpAccessHttp(), Purchase.prefs, { Access.service.effectiveApiBase() },
    ).also { service = it }

    private fun present(info: UpdateInfo) {
        if (available?.build != info.build || available?.versionName != info.versionName || available?.url != info.url) {
            available = info
            phase = UpdatePhase.Idle
            progress = 0f
            downloadedBytes = 0L
            totalBytes = -1L
            error = null
            downloaded = null
        }
    }

    private suspend fun localizeNotes(info: UpdateInfo): UpdateInfo {
        if (info.notes.isBlank() || com.adriano.lumemusic.i18n.Lang.resolved == com.adriano.lumemusic.i18n.Lang.SOURCE) return info
        val translated = com.adriano.lumemusic.engine.LyricsService.translatePlainText(info.notes)
        return if (translated != info.notes) info.copy(notes = translated) else info
    }

    /** A transient network failure must not dismiss an offer or interrupt an install. */
    suspend fun check(force: Boolean = false) {
        if (phase != UpdatePhase.Idle || checking || polling || manualOffer) return
        val s = svc()
        if (!force && !s.shouldCheck()) return
        polling = true
        try {
            val result = s.fetchStatus(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
            if (checking || manualOffer || phase != UpdatePhase.Idle) return
            when (result) {
                UpdateFetchResult.Error -> return
                UpdateFetchResult.UpToDate -> clearOffer()
                is UpdateFetchResult.Available -> {
                    val info = TvReleases.route(result.info,fire) ?: return
                    if (s.isPostponed(info)) return
                    val old = available
                    if (old?.build == info.build && old.url == info.url && old.mandatory == info.mandatory) return
                    val translated = localizeNotes(info)
                    if (!checking && !manualOffer && phase == UpdatePhase.Idle && !s.isPostponed(info)) present(translated)
                }
            }
        } finally { polling = false }
    }

    /** Botão "Verificar atualizações" em Ajustes: ignora intervalo e adiamento de 24 h. */
    fun checkManual(context: Context? = null, onResult: (UpdateCheckOutcome) -> Unit) {
        if (checking || phase == UpdatePhase.Downloading) return
        checking = true
        scope.launch {
            try {
                val panel = svc().fetchStatus(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
                val res = if (tv && context != null) TvReleases.manual(
                    com.adriano.lumemusic.access.OkHttpAccessHttp(), panel, fire, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME
                ) else panel
                when (res) {
                    is UpdateFetchResult.Available -> {
                        val info = localizeNotes(TvReleases.route(res.info,fire) ?: run { onResult(UpdateCheckOutcome.Offline); return@launch })
                        if (phase == UpdatePhase.Downloading) return@launch
                        manualOffer = tv && context != null
                        present(info)
                        if (tv && context != null) start(context)
                        onResult(UpdateCheckOutcome.Found)
                    }
                    UpdateFetchResult.UpToDate -> { clearOffer(); onResult(UpdateCheckOutcome.UpToDate) }
                    UpdateFetchResult.Error -> { onResult(UpdateCheckOutcome.Offline) }
                }
            } finally {
                checking = false
            }
        }
    }

    private fun clearOffer() {
        if (phase != UpdatePhase.Downloading && available != null) {
            cancel()
            available = null
        }
    }

    /** Depuração: oferece uma versão fake. */
    fun debugOffer() {
        available = UpdateInfo(BuildConfig.VERSION_CODE + 1, "9.9.9", "https://example.invalid/Lume-Music-Android.apk", L("• Melhorias de desempenho\n• Correções e novidades"), false)
        phase = UpdatePhase.Idle; progress = 0f; downloadedBytes = 0L; totalBytes = -1L; error = null
    }

    fun later() {
        val a = available ?: return
        if (a.mandatory) return
        svc().postpone(a)
        cancel(); available = null
    }

    private fun cancel() {
        manualOffer = false
        job?.cancel(); job = null
        phase = UpdatePhase.Idle; progress = 0f; downloadedBytes = 0L; totalBytes = -1L; error = null; downloaded = null
    }

    /** "Atualizar agora": baixa (se preciso) e abre o instalador. */
    fun start(ctx: Context) {
        val info = available ?: return
        val app = ctx.applicationContext
        downloaded?.takeIf { it.exists() }?.let { install(app, it); return }
        if (phase == UpdatePhase.Downloading) return
        phase = UpdatePhase.Downloading; progress = 0f; downloadedBytes = 0L; totalBytes = -1L; error = null
        job = scope.launch {
            try {
                val f = download(app, info)
                downloaded = f
                phase = UpdatePhase.Idle
                install(app, f)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) {
                phase = UpdatePhase.Error; error = e.message?.takeIf { it.isNotBlank() } ?: L("Não foi possível baixar a atualização. Tente de novo.")
            }
        }
    }

    /** Plano B se o download interno falhar: abre o link direto do APK no navegador. */
    fun openInBrowser(ctx: Context) {
        val url = available?.url ?: return
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }

    /** Ao voltar das configurações de "instalar apps desconhecidos": retoma a instalação. */
    fun resume(ctx: Context) {
        if (phase != UpdatePhase.NeedPermission) return
        val app = ctx.applicationContext
        if (canInstall(app)) downloaded?.takeIf { it.exists() }?.let { install(app, it) } ?: start(app)
    }

    private fun canInstall(ctx: Context) = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    private suspend fun download(ctx: Context, info: UpdateInfo): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").also { it.mkdirs(); it.listFiles()?.forEach { f -> f.delete() } }
        val safeVer = info.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_").ifBlank { info.build.toString() }
        val out = File(dir, "Lume-Music-$safeVer.apk")
        val client = DiscNet.client.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val call = client.newCall(Request.Builder().url(info.url).build())
        val cancelHandle = kotlin.coroutines.coroutineContext[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            call.execute().use { r ->
                if (!r.isSuccessful) throw java.io.IOException(L("O servidor da atualização respondeu {0}. Tente de novo mais tarde.", r.code))
                val body = r.body ?: throw java.io.IOException(L("Download vazio."))
                val total = body.contentLength()
                val limit = 256L * 1024 * 1024
                if (total > limit) throw java.io.IOException(L("Arquivo de atualização inválido."))
                withContext(Dispatchers.Main) { totalBytes = total; downloadedBytes = 0L; progress = 0f }
                var read = 0L
                var lastUi = 0L
                body.byteStream().use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buf); if (n < 0) break
                            if (read + n > limit) throw java.io.IOException(L("Arquivo de atualização inválido."))
                            o.write(buf, 0, n); read += n
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastUi >= 90L || (total > 0 && read >= total)) {
                                lastUi = nowMs
                                val p = if (total > 0) (read.toDouble() / total).toFloat().coerceIn(0f, 1f) else 0f
                                val snapRead = read
                                withContext(Dispatchers.Main) { progress = p; downloadedBytes = snapRead }
                            }
                        }
                    }
                }
            }
        } finally {
            cancelHandle?.dispose()
        }
        if (!samePackage(ctx, out, info)) { out.delete(); throw java.io.IOException(L("Não foi possível confirmar a versão ou a assinatura do Lume Music.")) }
        out
    }

    /** Reject downgrades, cross-edition APKs (phone vs TV), mislabeled assets and unrelated signers. */
    @Suppress("DEPRECATION")
    private fun samePackage(ctx: Context, apk: File, info: UpdateInfo): Boolean {
        return try {
            val pm = ctx.packageManager
            val sigFlags = if (Build.VERSION.SDK_INT >= 28) {
                android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES or android.content.pm.PackageManager.GET_META_DATA
            } else {
                android.content.pm.PackageManager.GET_SIGNATURES or android.content.pm.PackageManager.GET_META_DATA
            }
            val installed = pm.getPackageInfo(ctx.packageName, sigFlags)
            val archive = pm.getPackageArchiveInfo(apk.absolutePath, sigFlags) ?: return false
            fun certSet(pi: android.content.pm.PackageInfo): Set<String> {
                val arr = if (Build.VERSION.SDK_INT >= 28) {
                    val si = pi.signingInfo
                    if (si != null) (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory) else null
                } else pi.signatures
                return arr?.map { it.toCharsString() }?.toSet().orEmpty()
            }
            val instVer = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
            val archVer = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
            val expectedEdition = if (BuildConfig.TV_EDITION || fire) "tv" else "phone"
            val archEdition = archive.applicationInfo?.metaData?.getString("com.adriano.lumemusic.edition")
            val editionOk = archEdition == null || archEdition == expectedEdition
            val signers = certSet(installed)
            archive.packageName == ctx.packageName && editionOk && signers.isNotEmpty() &&
                certSet(archive) == signers && archVer > instVer &&
                (info.build == 0 || archVer == info.build.toLong()) && archive.versionName == info.versionName
        } catch (_: Exception) { false }
    }

    private fun install(ctx: Context, apk: File) {
        if (!canInstall(ctx)) {
            phase = UpdatePhase.NeedPermission
            try {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                if (tv && runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess) return
                phase = UpdatePhase.Error; error = L("Libere \"Instalar apps desconhecidos\" para a Lume nas configurações.") }
            return
        }
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            phase = UpdatePhase.Idle
        } catch (_: Exception) { phase = UpdatePhase.Error; error = L("Não foi possível abrir o instalador.") }
    }
}
