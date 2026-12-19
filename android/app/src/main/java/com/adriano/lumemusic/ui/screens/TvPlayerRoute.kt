package com.adriano.lumemusic.ui.screens

internal enum class TvPlayerRoute { ALBUM, NATIVE, STUDIO }

internal fun tvPlayerRoute(mode: Int?): TvPlayerRoute = when (mode) {
    0, 1, 3 -> TvPlayerRoute.NATIVE
    in 15..20 -> TvPlayerRoute.STUDIO
    else -> TvPlayerRoute.ALBUM
}
