package com.adriano.lumemusic.data

// Reviewed Deezer identities only. Never infer an alias from a similar spelling.
object ArtistAliases {
    private val groups = listOf(listOf(301436251L, 274150501L))
    fun members(id: Long) = groups.firstOrNull { id in it } ?: listOf(id)
    fun key(name: String) = name.trim().lowercase().let { if (it == "後藤真希") "maki goto" else it }
    fun unique(list: List<ArtistInfo>) = list.distinctBy { a -> a.deezerId?.let { members(it).first().toString() } ?: a.id }
}
