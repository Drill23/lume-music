package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.Chrome
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.data.AlbumShowcase
import com.adriano.lumemusic.data.PersonalizedMix
import com.adriano.lumemusic.engine.ChartList
import com.adriano.lumemusic.engine.ChartPlace
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.AlbumTile
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.ArtworkImage
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.PrismChip
import com.adriano.lumemusic.ui.Skeleton
import com.adriano.lumemusic.ui.TrackRow
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.hex
import com.adriano.lumemusic.ui.theme.sf

/** Peças reutilizadas pela Home, Explorar e Paradas (porta de ChartsKit.swift / HomeView.swift). */

// ---------------- Seletor de país / Global (chips com bandeira) ----------------

@Composable
fun PlaceChipsBar(selected: String, places: List<ChartPlace> = ChartPlace.chips(), onSelect: (ChartPlace) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(selected) {
        val i = places.indexOfFirst { it.id == selected }
        if (i >= 0) runCatching { state.animateScrollToItem(maxOf(0, i - 1)) }
    }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = FeedLayout.gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(places, key = { it.id }) { p -> PrismChip("${p.flag} ${p.short}", p.id == selected) { onSelect(p) } }
    }
}

// ---------------- Lista Top N (carregando / vazio / pronta) ----------------

@Composable
fun ChartTrackList(list: ChartList?, loading: Boolean, limit: Int = 10, retry: () -> Unit) {
    if (list != null && list.songs.isNotEmpty()) {
        Column { list.songs.take(limit).distinctBy { it.id }.forEachIndexed { i, t -> RankedTrackRow(t, rank = i + 1, queue = list.songs) } }
    } else if (loading) {
        Column(Modifier.padding(horizontal = FeedLayout.gutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(minOf(limit, 10)) { Skeleton(Modifier.fillMaxWidth().height(50.dp)) }
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(sf("wifi.exclamationmark"), null, tint = Theme.tertiary, modifier = Modifier.size(26.dp))
            Text(L("Parada indisponível agora"), style = Theme.font(15f, FontWeight.SemiBold, Theme.text))
            Text(L("Tentar de novo"), style = Theme.font(14f, FontWeight.SemiBold, Theme.text),
                modifier = Modifier.height(Chrome.minTouch).pressable(0.95f) { Haptics.light(); retry() }
                    .clip(RoundedCornerShape(50)).background(Theme.fillStrong).padding(horizontal = 18.dp, vertical = 12.dp))
        }
    }
}

// ---------------- Cartão de mix ----------------

@Composable
fun PersonalizedMixCard(mix: PersonalizedMix) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier.size(width = 178.dp, height = 192.dp).pressable(0.97f) { Haptics.light(); AppModel.push(LumeRoute.Mix(mix)) }
            .clip(shape).background(Brush.linearGradient(listOf(hex(mix.hexA), hex(mix.hexB)))).border(0.8.dp, Color.White.copy(0.22f), shape),
    ) {
        mix.tracks.firstOrNull { it.artworkURL.isNotEmpty() }?.artworkURL?.let { art ->
            ArtworkImage(art, Modifier.fillMaxSize().alpha(0.32f), cornerRadius = 0.dp)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.55f)))))
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(L(mix.tag), style = Theme.font(10.5f, FontWeight.Bold, Color.White, letterSpacing = androidx.compose.ui.unit.TextUnit(0.8f, androidx.compose.ui.unit.TextUnitType.Sp)),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(0.2f)).padding(horizontal = 9.dp, vertical = 3.dp))
                Spacer(Modifier.weight(1f))
                Icon(sf(mix.icon), null, tint = Color.White.copy(0.9f), modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.weight(1f))
            Text(L(mix.title), style = Theme.rounded(20f, FontWeight.ExtraBold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(mix.displaySubtitle(), style = Theme.font(12f, FontWeight.Medium, Color.White.copy(0.84f)), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------------- Vitrine principal (carrossel de álbuns) ----------------

@Composable
fun ReleaseHeroCarousel(albums: List<AlbumShowcase>, kicker: ((Int, AlbumShowcase) -> String)? = null) {
    val shown = albums.distinctBy { it.id }.take(8)
    if (shown.isEmpty()) return
    val pager = rememberPagerState { shown.size }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalPager(pager, contentPadding = PaddingValues(horizontal = FeedLayout.gutter), pageSpacing = 12.dp, modifier = Modifier.fillMaxWidth()) { idx ->
            val strip = buildList {
                var i = idx
                while (size < 4) { add(shown[i % shown.size]); i++; if (i - idx > shown.size) break }
            }
            ReleaseHeroCard(shown[idx], strip, kicker?.invoke(idx, shown[idx]), rank = if (kicker == null) null else idx + 1)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
            for (i in shown.indices) {
                val on = i == pager.currentPage
                Box(Modifier.size(width = if (on) 18.dp else 6.dp, height = 6.dp).clip(CircleShape)
                    .then(if (on) Modifier.background(Theme.prismHorizontal) else Modifier.background(Theme.tertiary)))
            }
        }
    }
}

/**
 * 6.4.1 · Capa grande no centro com os dois próximos discos abertos em leque atrás; número da parada em degradê ao lado do título.
 */
@Composable
private fun ReleaseHeroCard(album: AlbumShowcase, strip: List<AlbumShowcase>, kickerOverride: String?, rank: Int? = null) {
    val shape = RoundedCornerShape(30.dp)
    val kicker = kickerOverride ?: buildList {
        add((album.kind?.let { L(it) } ?: L("Lançamento")).uppercase())
        Theme.shortDate(album.releaseDate).takeIf { it.isNotEmpty() }?.let { add(it.uppercase()) }
    }.joinToString(" · ")
    val mainSide = 188.dp
    val backSide = 148.dp
    val next = strip.drop(1).take(2)
    Box(
        Modifier.fillMaxWidth().height(340.dp)
            .shadow(20.dp, shape, ambientColor = Color.Black.copy(0.55f), spotColor = Color.Black.copy(0.55f))
            .clip(shape).border(0.8.dp, Color.White.copy(0.18f), shape)
            .pressable(0.98f) { Haptics.medium(); AppModel.push(LumeRoute.Album(album)) },
    ) {
        // fundo: a própria capa reduzida (48 px) desfocada e recortada, escurecendo embaixo para o texto
        ArtworkImage(album.artworkURL, Modifier.fillMaxSize().clip(shape).scale(1.6f).blur(18.dp), cornerRadius = 0.dp, sizePx = 48)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(0.10f), 0.55f to Color.Black.copy(0.18f), 1f to Color.Black.copy(0.62f))))
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color.White.copy(0.12f), Color.Transparent))))
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp)) {
                Text(kicker, style = Theme.font(11.5f, FontWeight.SemiBold, Color.White, letterSpacing = androidx.compose.ui.unit.TextUnit(0.6f, androidx.compose.ui.unit.TextUnitType.Sp)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.height(26.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(0.18f))
                        .border(0.6.dp, Color.White.copy(0.28f), RoundedCornerShape(50)).padding(horizontal = 12.dp).wrapContentHeight(Alignment.CenterVertically))
            }
            // capas: a principal grande no centro, os próximos em leque atrás dela
            Box(Modifier.fillMaxWidth().height(mainSide + 8.dp).padding(top = 6.dp), contentAlignment = Alignment.Center) {
                next.getOrNull(1)?.let { BackCover(it, backSide, 9f, 82f) }
                next.getOrNull(0)?.let { BackCover(it, backSide, -9f, -82f) }
                val s18 = RoundedCornerShape(18.dp)
                Box(Modifier.size(mainSide).shadow(18.dp, s18, ambientColor = Color.Black.copy(0.45f), spotColor = Color.Black.copy(0.45f))) {
                    ArtworkImage(album.artworkURL, Modifier.fillMaxSize(), 18.dp, sizePx = 560, icon = "square.stack.fill")
                    Box(Modifier.fillMaxSize().clip(s18).background(Brush.linearGradient(0f to Color.White.copy(0.22f), 0.42f to Color.Transparent)))
                    Box(Modifier.fillMaxSize().border(0.8.dp, Color.White.copy(0.35f), s18))
                }
            }
            Spacer(Modifier.weight(1f).heightIn(min = 8.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (rank != null) {
                    Text("$rank", style = Theme.rounded(46f, FontWeight.Black).copy(brush = Theme.prismHorizontal), maxLines = 1, softWrap = false)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(album.title, style = Theme.font(21f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(album.artist, style = Theme.font(14.5f, FontWeight.Medium, Color.White.copy(0.75f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(42.dp).clip(CircleShape).background(Color.White.copy(0.18f)).border(0.6.dp, Color.White.copy(0.3f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(androidx.compose.material.icons.Icons.Rounded.NorthEast, null, tint = Color.White, modifier = Modifier.size(19.dp))
                }
            }
        }
    }
}

@Composable
private fun BackCover(a: AlbumShowcase, side: androidx.compose.ui.unit.Dp, angle: Float, x: Float) {
    val s = RoundedCornerShape(14.dp)
    Box(
        Modifier.size(side)
            .graphicsLayer {
                translationX = x.dp.toPx(); translationY = 10.dp.toPx()
                rotationZ = angle; transformOrigin = TransformOrigin(0.5f, 1f)
            }
            .shadow(12.dp, s, ambientColor = Color.Black.copy(0.4f), spotColor = Color.Black.copy(0.4f)),
    ) {
        ArtworkImage(a.artworkURL, Modifier.fillMaxSize(), 14.dp, sizePx = 360, icon = "square.stack.fill")
        Box(Modifier.fillMaxSize().clip(s).background(Color.Black.copy(0.28f)))
        Box(Modifier.fillMaxSize().border(0.7.dp, Color.White.copy(0.22f), s))
    }
}

/** Álbum no carrossel horizontal: artista · data de lançamento quando houver. */
@Composable
fun DatedAlbumTile(a: AlbumShowcase, width: androidx.compose.ui.unit.Dp = 150.dp, showDate: Boolean = a.releaseDate != null) {
    val date = if (showDate) Theme.shortDate(a.releaseDate) else ""
    val sub = listOf(a.artist, date).filter { it.isNotEmpty() }.joinToString(" · ")
    AlbumTile(a, width, subtitle = sub) { AppModel.push(LumeRoute.Album(a)) }
}
