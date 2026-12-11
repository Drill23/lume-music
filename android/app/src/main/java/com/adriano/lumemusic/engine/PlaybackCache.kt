package com.adriano.lumemusic.engine

import java.io.File

internal object PlaybackCache {
    fun refresh(cache: File, build: Int) {
        val stamp = File(cache, "lume_stream_build.txt")
        if (stamp.isFile && stamp.readText().trim() == build.toString()) return
        for (name in listOf("lume_stream_config_v3.json", "lume_stream_winner_v3.txt")) {
            val entry = File(cache, name)
            if (entry.isFile && !entry.delete()) return
        }
        stamp.writeText(build.toString())
    }
}
