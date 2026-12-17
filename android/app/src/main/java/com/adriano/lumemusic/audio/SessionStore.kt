package com.adriano.lumemusic.audio

import android.content.Context
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.LumeJson
import kotlinx.serialization.Serializable
import java.util.concurrent.atomic.AtomicLong

/** Última sessão de reprodução (restaurada PAUSADA ao abrir o app). */
@Serializable
data class SavedSession(
    val track: Track,
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val positionSec: Double = 0.0,
    val context: String = "",
    val shuffle: Boolean = false,
    val originalQueue: List<Track> = emptyList(),
    val savedAt: Long = 0L,
    /** Âncora da rádio (a música escolhida para começar), para a rádio continuar no mesmo estilo depois de reabrir. */
    val anchor: Track? = null,
)

/** `lastSession` em SharedPreferences (arquivo próprio, para não reescrever o arquivo de preferências a cada 15 s). */
object SessionStore {
    private const val FILE = "lume_session"
    private const val KEY = "lastSession"
    private val seq = AtomicLong(0)
    private var lastWritten = 0L

    /** Número crescente para ordenar gravações vindas de threads diferentes (a mais velha nunca sobrescreve a mais nova). */
    fun nextSeq(): Long = seq.incrementAndGet()

    @Synchronized
    fun save(ctx: Context, s: SavedSession, order: Long = nextSeq()) {
        if (order < lastWritten) return
        lastWritten = order
        try {
            val json = LumeJson.encodeToString(SavedSession.serializer(), s)
            ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, json).apply()
        } catch (_: Throwable) {}
    }

    @Synchronized
    fun forget(ctx: Context) {
        lastWritten = nextSeq()
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    fun load(ctx: Context): SavedSession? = try {
        val json = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        if (json.isNullOrEmpty()) null else LumeJson.decodeFromString(SavedSession.serializer(), json)
    } catch (_: Throwable) { null }

    fun parse(json: String): SavedSession? = try { LumeJson.decodeFromString(SavedSession.serializer(), json) } catch (_: Throwable) { null }
    fun encode(s: SavedSession): String = LumeJson.encodeToString(SavedSession.serializer(), s)
}
