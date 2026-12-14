package com.adriano.lumemusic.data

import com.adriano.lumemusic.audio.QueueLogic
import kotlinx.serialization.Serializable
import java.io.File

/** Prioriza as frequentes dentre as últimas 40, com seis vagas para descobertas. */
internal object ReservePolicy {
    const val LIMIT = 20
    const val BUDGET = 200L * 1024 * 1024
    const val FILE_LIMIT = 40L * 1024 * 1024

    fun picks(recent: List<Track>, counts: Map<String, Int>): List<Track> {
        val seen = hashSetOf<String>()
        val songs = QueueLogic.dedupe(recent.take(40).filter {
            !it.deviceAudio && it.sourceService !in setOf("Radio", "Podcast") && !MusicStyle.hidden(it)
        }).filter { it.videoId.isNullOrEmpty() || seen.add(it.videoId) }
        val top = songs.filter { counts.getOrDefault(it.id, 0) > 5 }.sortedByDescending { counts[it.id] }.take(14)
        return (top + (songs - top.toSet())).take(LIMIT)
    }

    fun same(a: Track, b: Track): Boolean {
        if (!a.videoId.isNullOrEmpty() && !b.videoId.isNullOrEmpty()) return a.videoId == b.videoId
        return a.id == b.id || Track.stableId(a.title, a.artist) == Track.stableId(b.title, b.artist)
    }

    fun complete(status: Int, range: String?, bytes: Long, expected: Long): Boolean {
        if (bytes !in 32769..FILE_LIMIT || (expected > 0 && expected != bytes)) return false
        return if (status == 200) range == null else status == 206 && range?.lowercase() == "bytes 0-${bytes-1}/$bytes"
    }

    /** Só depois do fim medido pelo decodificador, com folga para a entrega do STATE_ENDED. */
    fun exceededEnd(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0L && positionMs > durationMs && positionMs - durationMs > 750L

    fun insert(current: List<ReserveFile>, entry: ReserveFile, rank: Int, coverBytes: (ReserveFile) -> Long = { 0L }): List<ReserveFile> {
        val next = current.toMutableList()
        next.add(rank.coerceAtMost(next.size), entry)
        while (next.size > LIMIT || next.sumOf { it.bytes + coverBytes(it) } > BUDGET) next.removeAt(next.lastIndex)
        return next
    }
}

@Serializable
internal data class ReserveFile(val track: Track, val name: String, val bytes: Long) {
    fun path(folder: File) = File(folder, name)
    fun valid(folder: File): Boolean =
        name.matches(Regex("[0-9a-f-]{36}\\.(mp4|m4a)")) && bytes in 32769..ReservePolicy.FILE_LIMIT && path(folder).length() == bytes
}
