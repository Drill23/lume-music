package com.adriano.lumemusic.update

import com.adriano.lumemusic.access.AccessHttp
import com.adriano.lumemusic.access.SecureStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException

data class UpdateInfo(
    val build: Int,
    val versionName: String,
    val url: String,
    val notes: String,
    val mandatory: Boolean,
    val publishedAt: Long = 0,
)

sealed interface UpdateFetchResult {
    data class Available(val info: UpdateInfo) : UpdateFetchResult
    data object UpToDate : UpdateFetchResult
    data object Error : UpdateFetchResult
}

/** Consulta apenas as atualizações liberadas no painel administrativo. */
class UpdateService(
    private val http: AccessHttp,
    private val store: SecureStore,
    private val apiBase: () -> String,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        const val INTERVAL_MS = 6 * 3600_000L
        const val POSTPONE_MS = 24 * 3600_000L
        private const val K_LAST = "update.lastCheck"
        private fun kPost(info: UpdateInfo) =
            if (info.build > 0) "update.postponedUntil.${info.build}" else "update.postponedUntil.v.${info.versionName}"

        fun compareVersions(a: String, b: String): Int {
            fun parts(v: String): List<Int> = v.trim()
                .removePrefix("v").removePrefix("V")
                .substringBefore('-').substringBefore('+')
                .split('.')
                .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
            val pa = parts(a)
            val pb = parts(b)
            val n = maxOf(pa.size, pb.size)
            for (i in 0 until n) {
                val da = pa.getOrElse(i) { 0 }
                val db = pb.getOrElse(i) { 0 }
                if (da != db) return da.compareTo(db)
            }
            return 0
        }

        fun isNewer(info: UpdateInfo, currentBuild: Int, currentName: String): Boolean {
            if (info.build > 0 && currentBuild > 0 && info.build > currentBuild) return true
            return compareVersions(info.versionName, currentName) > 0
        }

        private fun decode(body: String): JsonObject? =
            try { Json.parseToJsonElement(body) as? JsonObject } catch (_: Exception) { null }

        fun parse(body: String): UpdateInfo? = decode(body)?.let(::parse)

        private fun parse(o: JsonObject): UpdateInfo? {
            if ((o["ok"] as? JsonPrimitive)?.booleanOrNull != true ||
                (o["available"] as? JsonPrimitive)?.booleanOrNull != true) return null
            val build = (o["build"] as? JsonPrimitive)?.longOrNull?.toInt() ?: return null
            val url = (o["url"] as? JsonPrimitive)?.contentOrNull ?: return null
            if (!url.startsWith("https://")) return null
            return UpdateInfo(
                build = build,
                versionName = (o["versionName"] as? JsonPrimitive)?.contentOrNull ?: build.toString(),
                url = url,
                notes = (o["notes"] as? JsonPrimitive)?.contentOrNull ?: "",
                mandatory = (o["mandatory"] as? JsonPrimitive)?.booleanOrNull ?: false,
                publishedAt = (o["publishedAt"] as? JsonPrimitive)?.longOrNull ?: 0,
            )
        }

    }

    fun shouldCheck(): Boolean = now() - (store.get(K_LAST)?.toLongOrNull() ?: 0L) >= INTERVAL_MS

    suspend fun fetchStatus(currentBuild: Int, currentName: String): UpdateFetchResult {
        val base = apiBase()
        if (base.isEmpty()) return UpdateFetchResult.Error

        val url = "$base/api/app/update?platform=android&build=$currentBuild&app=${java.net.URLEncoder.encode(currentName, "UTF-8")}"
        val result = try { http.get(url, 8000) } catch (_: IOException) { null }
        val body = result?.body ?: return UpdateFetchResult.Error
        if (result.code != 200) return UpdateFetchResult.Error
        val response = decode(body) ?: return UpdateFetchResult.Error
        if ((response["ok"] as? JsonPrimitive)?.booleanOrNull != true ||
            (response["available"] as? JsonPrimitive)?.booleanOrNull == null) return UpdateFetchResult.Error

        store.put(K_LAST, now().toString())
        val info = parse(response)
        return if (info != null && isNewer(info, currentBuild, currentName)) {
            UpdateFetchResult.Available(info)
        } else {
            UpdateFetchResult.UpToDate
        }
    }

    /** Consulta atualização; null = sem atualização ou erro (nunca incomoda o usuário). */
    suspend fun fetch(currentBuild: Int, currentName: String): UpdateInfo? =
        (fetchStatus(currentBuild, currentName) as? UpdateFetchResult.Available)?.info

    /** Obrigatória sempre aparece; as outras ficam adiadas 24 h depois de "Depois" (para aquela versão). */
    fun isPostponed(info: UpdateInfo): Boolean = !info.mandatory && now() < (store.get(kPost(info))?.toLongOrNull() ?: 0L)
    fun postpone(info: UpdateInfo) = store.put(kPost(info), (now() + POSTPONE_MS).toString())
}
