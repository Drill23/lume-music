package com.adriano.lumemusic.update

import com.adriano.lumemusic.access.AccessHttp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*
import java.io.IOException

/** Automatic checks use the Android panel channel. Public discovery requires a TV remote click. */
object TvReleases {
    const val SITE = "https://lume-music-enq.pages.dev/version.json"
    const val GITHUB = "https://api.github.com/repos/Drill23/lume-music/releases/latest"
    const val APK = "Lume-Music-Android.apk"
    const val FIRE = "Lume-Music-FireStick.apk"
    private const val ROOT = "https://github.com/Drill23/lume-music/releases/"
    private val stable = Regex("[0-9]+[.][0-9]+[.][0-9]+")
    private fun link(version: String, file: String) = ROOT+"download/v"+version+"/"+file
    private fun JsonObject.str(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

    fun route(info: UpdateInfo, fire: Boolean): UpdateInfo? {
        if (!stable.matches(info.versionName)) return null
        val file = info.url.substringAfterLast('/')
        if (file != APK && file != FIRE) return null
        if (info.url != link(info.versionName,file) && info.url != ROOT+"latest/download/"+file) return null
        val mixed = listOf("](", "iPhone", "iOS", "SideStore", "AltStore", "LiveContainer", ".ipa", ".exe", ".zip", "Windows", "Portátil", "Legacy", "Instalador").any { info.notes.contains(it, ignoreCase = true) }
        val notes = if (mixed) "Lume Music " + info.versionName + (if (fire) " · Android TV / Fire TV" else " · Android") else info.notes
        return info.copy(url = link(info.versionName,if (fire) FIRE else APK), notes = notes)
    }

    private fun site(o: JsonObject, fire: Boolean): UpdateInfo? {
        val d = o[if (fire) "firestick" else "android"] as? JsonObject ?: return null
        if (d.str("url").substringAfterLast('/') != (if (fire) FIRE else APK)) return null
        val build = d.str("build").toIntOrNull()?.takeIf { it > 0 } ?: return null
        return route(UpdateInfo(build,d.str("versionName"),d.str("url"),d.str("notes"),false),fire)
    }

    private fun github(o: JsonObject, fire: Boolean): UpdateInfo? {
        if (o.str("draft") != "false" || o.str("prerelease") != "false") return null
        val version = o.str("tag_name").removePrefix("v")
        val assets = (o["assets"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: return null
        val file = if (fire) FIRE else APK
        val url = assets.firstOrNull { it.str("name")==file }?.str("browser_download_url") ?: return null
        if (url != link(version,file)) return null
        return route(UpdateInfo(0,version,url,"",false),fire)
    }

    internal suspend fun manual(http: AccessHttp, panel: UpdateFetchResult, fire: Boolean, current: Int, version: String): UpdateFetchResult = coroutineScope {
        suspend fun read(url: String): JsonObject? {
            val r = try { http.get(url,6500) } catch (_: IOException) { return null }
            val body = r.body ?: return null
            if (r.code != 200 || body.length > 524288) return null
            return runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        }
        val siteJob = async { read(SITE)?.let { site(it,fire) } }
        val ghJob = async { read(GITHUB)?.let { github(it,fire) } }
        val source = (panel as? UpdateFetchResult.Available)?.info?.let { route(it,fire) }
        val a = siteJob.await()
        val b = ghJob.await()
        // A GitHub tag alone does not prove the binary was rebuilt. Prefer the matching manifest.
        val best = listOfNotNull(a,source,b?.takeIf { a == null && source == null }).filter {
            UpdateService.compareVersions(it.versionName,version) >= 0 &&
                (it.build == 0 || it.build > current) && UpdateService.isNewer(it,current,version)
        }.maxWithOrNull { x,y ->
            UpdateService.compareVersions(x.versionName,y.versionName).takeIf { it != 0 } ?: x.build.compareTo(y.build)
        }
        if (best != null) UpdateFetchResult.Available(best.copy(mandatory=source?.mandatory==true))
        else if (a != null || b != null || panel == UpdateFetchResult.UpToDate) UpdateFetchResult.UpToDate
        else UpdateFetchResult.Error
    }
}
