package com.adriano.lumemusic.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.DownloadManager
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.MusicPlaylist
import com.adriano.lumemusic.data.RemotePlaylist
import com.adriano.lumemusic.data.Track
import com.adriano.lumemusic.engine.LumeJson
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.TrackArtwork
import com.adriano.lumemusic.ui.theme.hex
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

// =====================================================================================================
// Kit das telas Biblioteca e Busca (visual 6.4 do iPhone). Só estas duas telas usam este arquivo.
// =====================================================================================================

/** Seta ↗ (o conjunto de ícones só tem ↖; gira 90°). */
@Composable
internal fun ArrowUpRight(size: Dp, tint: Color) {
    Icon(sf("arrow.up.left"), null, tint = tint, modifier = Modifier.size(size).rotate(90f))
}

// ---------------------------------------------------------------------------------------------- Biblioteca

/** Atalho da grade 2×2 da Biblioteca: bolinha colorida com ícone, título e subtítulo. */
@Composable
internal fun LibraryShortcutTile(icon: String, title: String, subtitle: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.heightIn(min = 92.dp).pressable(0.97f) { Haptics.light(); onClick() }
            .clip(shape)
            .background(Brush.linearGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.08f))))
            .border(1.dp, color.copy(alpha = 0.25f), shape)
            .padding(start = 13.dp, end = 13.dp, top = 12.dp, bottom = 10.dp),
    ) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Icon(sf(icon), null, tint = Color.White, modifier = Modifier.size(15.dp))
        }
        Box(Modifier.weight(1f).heightIn(min = 4.dp))
        Text(title, style = Theme.font(16f, FontWeight.Bold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, style = Theme.font(12.5f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Faixa "Lume Replay": fundo elevado e borda em degradê prisma. */
@Composable
internal fun LibraryReplayBanner(subtitle: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier.fillMaxWidth().pressable(0.985f) { Haptics.light(); onClick() }
            .clip(shape).background(Theme.canvasRaised).border(1.5.dp, Theme.prismDiagonal, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(Theme.prismDiagonal), contentAlignment = Alignment.Center) {
            Icon(sf("sparkles"), null, tint = Theme.onPrism, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(L("Lume Replay"), style = Theme.font(16f, FontWeight.Bold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = Theme.font(13f, color = Theme.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(sf("chevron.right"), null, tint = Theme.tertiary, modifier = Modifier.size(15.dp))
    }
}

/** Linha de ação de "Suas playlists": quadradinho 52 (tracejado quando [dashed]) + nome + explicação. */
@Composable
internal fun LibraryActionRow(icon: String, title: String, subtitle: String, dashed: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val dashColor = Theme.tertiary
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).pressable(0.98f) { Haptics.light(); onClick() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(52.dp).then(
                if (dashed) Modifier.drawBehind {
                    val w = 1.5.dp.toPx()
                    drawRoundRect(
                        color = dashColor, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
                        cornerRadius = CornerRadius(12.dp.toPx()),
                        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
                    )
                } else Modifier.clip(shape).background(Theme.fill),
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(sf(icon), null, tint = if (dashed) Theme.accent else Theme.secondary, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Theme.font(16f, FontWeight.SemiBold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Capa da playlist: imagem própria, mosaico 2×2 das primeiras faixas, uma capa só, ou o degradê com ícone. */
@Composable
internal fun PlaylistCover(pl: MusicPlaylist, modifier: Modifier = Modifier, corner: Dp = 14.dp) {
    val shape = RoundedCornerShape(corner)
    val tracks = LibraryStore.tracks(pl).take(4)
    Box(modifier.clip(shape).border(0.5.dp, Theme.hairline, shape)) {
        when {
            cover("playlist:"+pl.id,pl.artworkURL).isNotEmpty() -> ArtworkImage(cover("playlist:"+pl.id,pl.artworkURL), Modifier.fillMaxSize(), 0.dp, icon = "music.note.list")
            tracks.size >= 4 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    TrackArtwork(tracks[0], Modifier.weight(1f).fillMaxSize(), 0.dp); TrackArtwork(tracks[1], Modifier.weight(1f).fillMaxSize(), 0.dp)
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    TrackArtwork(tracks[2], Modifier.weight(1f).fillMaxSize(), 0.dp); TrackArtwork(tracks[3], Modifier.weight(1f).fillMaxSize(), 0.dp)
                }
            }
            tracks.isNotEmpty() -> TrackArtwork(tracks[0], Modifier.fillMaxSize(), 0.dp)
            else -> Box(Modifier.fillMaxSize().background(Theme.prismDiagonal, alpha = 0.55f), contentAlignment = Alignment.Center) {
                Icon(sf("music.note.list"), null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(34.dp))
            }
        }
    }
}

/** Cartão de playlist da grade 2×2 (toque abre; segurar abre Tocar / Baixar / Excluir). */
@Composable
internal fun PlaylistCard(pl: MusicPlaylist, modifier: Modifier = Modifier) {
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Box(modifier) {
        val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Column(
            Modifier.fillMaxWidth().combinedClickable(press, null, onLongClick = { Haptics.medium(); menu = true }) { Haptics.light(); AppModel.push(LumeRoute.Playlist(pl.id)) },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.fillMaxWidth().shadow(8.dp, shape, ambientColor = Theme.shadow, spotColor = Theme.shadow)) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f)) { PlaylistCover(pl, Modifier.fillMaxSize(), 14.dp) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(L(pl.name), style = Theme.font(14.5f, FontWeight.Medium, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (pl.trackIds.size == 1) L("1 música") else L("{0} músicas", pl.trackIds.size),
                        style = Theme.font(12.5f, color = Theme.secondary), maxLines = 1, modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        if (pl.sourceBadge == "Lume") L("Lume") else L("Importada"),
                        style = Theme.font(10.5f, FontWeight.SemiBold, Theme.secondary), maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Theme.fillStrong).padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }
        DropdownMenu(menu, { menu = false }, containerColor = Theme.canvasRaised) {
            DropdownMenuItem(
                text = { Text(L("Tocar"), color = Theme.text) },
                leadingIcon = { Icon(sf("play.fill"), null, tint = Theme.text, modifier = Modifier.size(18.dp)) },
                onClick = { menu = false; val t = LibraryStore.tracks(pl); t.firstOrNull()?.let { AudioPlayer.play(it, t, pl.name) } },
            )
            DropdownMenuItem(
                text = { Text(L("Baixar playlist"), color = Theme.text) },
                leadingIcon = { Icon(sf("arrow.down.circle"), null, tint = Theme.text, modifier = Modifier.size(18.dp)) },
                onClick = { menu = false; DownloadManager.downloadPlaylist(pl) },
            )
            DropdownMenuItem(
                text = { Text(L("Excluir playlist"), color = Theme.danger) },
                leadingIcon = { Icon(sf("trash"), null, tint = Theme.danger, modifier = Modifier.size(18.dp)) },
                onClick = { menu = false; LibraryStore.deletePlaylist(pl.id) },
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------- Busca

/** Cartão colorido de categoria (gênero, clima, país, década): degradê, brilho no topo e ícone grande girado. */
@Composable
internal fun SearchCategoryCard(
    title: String, subtitle: String?, icon: String?, bigEmoji: String?, hexA: Long, hexB: Long,
    height: Dp, titleSize: Float = 16f, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier.height(height).pressable(0.97f) { Haptics.light(); onClick() }
            .shadow(8.dp, shape, ambientColor = Color.Black.copy(0.4f), spotColor = Color.Black.copy(0.4f))
            .clip(shape)
            .background(Brush.linearGradient(listOf(hex(hexA), hex(hexB)))).background(Brush.verticalGradient(listOf(Color.Black.copy(.12f),Color.Black.copy(.55f))))
            .background(Brush.verticalGradient(0f to Color.White.copy(0.18f), 0.5f to Color.Transparent))
            .border(0.8.dp, Color.White.copy(0.18f), shape),
    ) {
        if (icon != null) Icon(
            sf(icon), null, tint = Color.White.copy(0.25f),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp).offset(x = 18.dp, y = 4.dp).size(60.dp).rotate(14f),
        )
        if (bigEmoji != null) Text(
            bigEmoji, style = Theme.font(54f), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).offset(x = 12.dp, y = (-4).dp).rotate(12f),
            color = Color.White.copy(0.28f),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (bigEmoji != null) Text(bigEmoji, style = Theme.font(26f))
            Text(title, style = Theme.font(titleSize, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = Theme.font(11.5f, FontWeight.Medium, Color.White.copy(0.8f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Tira " (feat. …)", " (with …)", " (part. …)" e " [..]" do texto exibido (a busca usa o nome completo). */
internal fun shortSearchName(full: String): String {
    var t = full
    t = t.replace(Regex("""\s*[\(\[]\s*(?:feat|ft|with|part|participa[çc][ãa]o)\b[^\)\]]*[\)\]]?""", RegexOption.IGNORE_CASE), "")
    t = t.replace(Regex("""\s+[-–]\s*(?:feat|ft)\b.*$""", RegexOption.IGNORE_CASE), "")
    t = t.replace(Regex("""\s*\[[^\]]*\]?"""), "")
    t = t.trim()
    return t.ifEmpty { full }
}

/** Pílula "Em alta nas buscas": seta ↗ + nome curto. */
@Composable
internal fun HotSearchChip(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.height(38.dp).pressable(0.96f) { Haptics.light(); onClick() }
            .clip(shape).background(Theme.fillStrong.copy(alpha = Theme.fillStrong.alpha * 0.7f)).border(0.7.dp, Theme.hairline, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ArrowUpRight(12.dp, Theme.secondary)
        Text(text, style = Theme.font(14.5f, FontWeight.Medium, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------------------------------------- Buscas recentes

/** Item de "Buscas recentes": o que a pessoa buscou ou abriu pela busca (igual ao RecentSearchItem do iPhone). */
@Serializable
internal data class RecentSearchItem(
    val kind: String,           // query, lyrics, artist, track, album, playlist
    val title: String,
    val subtitle: String = "",
    val imageURL: String = "",
    val deezerId: Long? = null,
    val track: Track? = null,
    val album: AlbumShowcase? = null,
    val playlist: RemotePlaylist? = null,
) {
    val id: String
        get() = when (kind) {
            "artist" -> "artist:${title.lowercase()}"
            "track" -> "track:${track?.id ?: title.lowercase()}"
            "album" -> "album:${album?.id ?: title.lowercase()}"
            "playlist" -> "playlist:${playlist?.deezerId ?: title.lowercase()}"
            "lyrics" -> "lyrics:${title.lowercase()}"
            else -> "query:${title.lowercase()}"
        }

    companion object {
        fun query(term: String, lyrics: Boolean) = RecentSearchItem(if (lyrics) "lyrics" else "query", term)
        fun artist(a: com.adriano.lumemusic.data.ArtistInfo) = RecentSearchItem("artist", a.name, imageURL = a.pictureURL, deezerId = a.deezerId)
        fun track(t: Track) = RecentSearchItem("track", t.title, t.artist, t.artworkURL, track = t)
        fun album(a: AlbumShowcase) = RecentSearchItem("album", a.title, a.artist, a.artworkURL, album = a.copy(tracks = emptyList()))
        fun playlist(p: RemotePlaylist) = RecentSearchItem("playlist", p.title, p.subtitle, p.artworkURL, playlist = p)
    }
}

/** Guarda até 12 itens em `lume.search.recent.v1` (SharedPreferences). */
internal object RecentSearchStore {
    private const val KEY = "lume.search.recent.v1"
    private const val LIMIT = 12
    private var prefs: android.content.SharedPreferences? = null
    val items = mutableStateListOf<RecentSearchItem>()

    /** Chamar da tela (idempotente): carrega do disco; na primeira vez aproveita os termos antigos da busca. */
    fun ensure(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("lume_search_recent", Context.MODE_PRIVATE)
        prefs = p
        val raw = p.getString(KEY, null)
        val loaded = if (raw != null) runCatching { LumeJson.decodeFromString(ListSerializer(RecentSearchItem.serializer()), raw) }.getOrNull() else null
        items.clear()
        if (loaded != null) items.addAll(loaded)
        else {
            items.addAll(LibraryStore.searchHistory.distinct().take(LIMIT).map { RecentSearchItem.query(it, false) })
            persist()
        }
    }

    fun add(item: RecentSearchItem) {
        items.removeAll { it.id == item.id }
        items.add(0, item)
        while (items.size > LIMIT) items.removeAt(items.size - 1)
        persist()
    }

    fun remove(item: RecentSearchItem) { items.removeAll { it.id == item.id }; persist() }
    fun clear() { items.clear(); persist() }

    private fun persist() {
        runCatching { prefs?.edit()?.putString(KEY, LumeJson.encodeToString(ListSerializer(RecentSearchItem.serializer()), items.toList()))?.apply() }
    }
}
