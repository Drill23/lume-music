package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.N
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.BuildConfig
import com.adriano.lumemusic.audio.AudioPlayer
import com.adriano.lumemusic.data.CassetteStyle
import com.adriano.lumemusic.data.LockArtStyle
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.data.PlayerSurfaceTab
import com.adriano.lumemusic.data.SleepTimerOption
import com.adriano.lumemusic.data.SoundProfile
import com.adriano.lumemusic.data.TurntableFinish
import com.adriano.lumemusic.data.VinylEdition
import com.adriano.lumemusic.data.VisualizerStyle
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.DetailHeader
import com.adriano.lumemusic.ui.GlassButton
import com.adriano.lumemusic.ui.HRow
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.PrismChip
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf
import com.adriano.lumemusic.update.UpdateCheckOutcome
import com.adriano.lumemusic.update.UpdateController
import java.io.File

@Composable
private fun Card(title: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title.uppercase(), style = Theme.font(12f, FontWeight.SemiBold, Theme.secondary), modifier = Modifier.padding(start = 6.dp))
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp)).padding(vertical = 4.dp)) { content() }
    }
}

@Composable
private fun CardDivider(inset: Boolean = true) {
    HorizontalDivider(Modifier.padding(start = if (inset) 52.dp else 16.dp, end = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
}

@Composable
private fun ToggleRow(icon: String, title: String, subtitle: String? = null, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn56().pressable(0.995f) { onChange(!value) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(sf(icon), null, tint = Theme.accent, modifier = Modifier.size(21.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = Theme.font(15.5f, FontWeight.Medium, Theme.text))
            if (subtitle != null) Text(subtitle, style = Theme.font(12.5f, color = Theme.secondary))
        }
        Switch(
            value, onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Theme.accent,
                checkedThumbColor = androidx.compose.ui.graphics.Color.White,
                uncheckedTrackColor = Theme.fillStrong,
                uncheckedThumbColor = Theme.canvasRaised,
                uncheckedBorderColor = Theme.hairline,
            ),
        )
    }
}

private fun Modifier.heightIn56() = this.then(Modifier.heightIn(min = 56.dp))

@Composable
private fun LinkRow(icon: String, title: String, detail: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).pressable(0.995f) { onClick() }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(sf(icon), null, tint = Theme.accent, modifier = Modifier.size(21.dp))
        Text(title, style = Theme.font(15.5f, FontWeight.Medium, Theme.text), modifier = Modifier.weight(1f))
        if (detail != null) Text(detail, style = Theme.font(14f, color = Theme.secondary))
        Icon(sf("chevron.right"), null, tint = Theme.tertiary, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun <T> ChipsRow(items: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    HRow(spacing = 8.dp, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) { items(items) { (label, v) -> PrismChip(L(label), v == selected) { onSelect(v) } } }
}

@Composable
private fun Section(title: String, subtitle: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = Theme.font(16f, color = Theme.text))
        if (subtitle != null) Text(subtitle, style = Theme.font(12.5f, color = Theme.secondary))
    }
    content()
}

@Composable
fun SettingsScreen(bottomInset: Dp) {
    val s = LibraryStore
    val ctx = LocalContext.current
    var confirmCache by remember { mutableStateOf(false) }
    var lastCrash by remember { mutableStateOf(com.adriano.lumemusic.platform.CrashReporter.lastCrash(ctx)) }
    var showCrash by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("Ajustes"))
        val accessActive = com.adriano.lumemusic.access.Access.service.state.collectAsState().value is com.adriano.lumemusic.access.AccessState.Active
        // Ajustes é uma página finita: Column com rolagem compõe tudo uma vez só. A LazyColumn recompunha cada cartão
        // gigante (vários chips + vidro) toda vez que ele voltava à tela, e a rolagem travava (23% de quadros perdidos).
        androidx.compose.runtime.CompositionLocalProvider(com.adriano.lumemusic.ui.theme.LocalFlatGlass provides true) {
        Column(Modifier.fillMaxSize().verticalScroll(com.adriano.lumemusic.ui.rememberTopScrollState()).padding(bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            AccessStatusCard()
            run {
                Card {
                    LinkRow("globe", L("Idioma"), if (com.adriano.lumemusic.i18n.Lang.preference == com.adriano.lumemusic.i18n.Lang.AUTO) L("Automático") else com.adriano.lumemusic.i18n.Lang.languages.firstOrNull { it.code == com.adriano.lumemusic.i18n.Lang.preference }?.name) { AppModel.push(LumeRoute.Language) }
                    val rs = com.adriano.lumemusic.engine.RegionService
                    LinkRow("globe.americas.fill", L("País da música"), if (rs.manual == null) L("Automático ({0})", "${rs.flag(rs.current)} ${if (rs.current == rs.WORLD) L("Mundo") else rs.countryName(rs.current)}") else "${rs.flag(rs.current)} ${if (rs.current == rs.WORLD) L("Mundo") else rs.countryName(rs.current)}") { AppModel.push(LumeRoute.Region) }
                }
            }
            run {
                Card(L("Tocando agora")) {
                    Section(L("Estilo do Tocando agora"), L("Escolha como a capa aparece na tela de reprodução.")) {
                        ChipsRow(listOf(PlayerSurfaceTab.ARTWORK, PlayerSurfaceTab.VINYL, PlayerSurfaceTab.CASSETTE, PlayerSurfaceTab.WAVES).map { it.raw to it }, AppModel.playerStyle) { AppModel.playerStyle = it }
                    }
                    CardDivider(false)
                    Section(L("Estilo das ondas")) {
                        ChipsRow(VisualizerStyle.entries.map { it.title to it }, s.visualizerStyle) { s.visualizerStyle = it }
                    }
                    CardDivider(false)
                    Section(L("Aparência")) {
                        ChipsRow(listOf(N("Automático") to "auto", N("Claro") to "light", N("Escuro") to "dark"), AppModel.appearance) { AppModel.setAppearance(ctx, it) }
                    }
                    CardDivider(false)
                    ToggleRow("sparkles", L("Abertura animada"), null, s.introEnabled) { s.introEnabled = it }
                }
            }
            run {
                Card(L("Áudio")) {
                    LinkRow("car.fill", L("Abrir Modo Carro")) { AppModel.openCarMode() }
                    CardDivider()
                    ToggleRow("infinity", L("Rádio automática"), L("Continua tocando músicas parecidas quando a fila acaba"), AudioPlayer.autoplayRadio) { AudioPlayer.autoplayRadio = it }
                    CardDivider()
                    LinkRow("slider.vertical.3", L("Equalizador (5 bandas)"), L(s.soundProfile.raw)) { AppModel.push(LumeRoute.Equalizer) }
                    AudioExtrasRows()
                    CardDivider()
                    Section(L("Crossfade entre faixas")) {
                        ChipsRow(listOf(N("Desligado") to 0.0, N("Inteligente") to -1.0, N("3 segundos") to 3.0, N("6 segundos") to 6.0, N("9 segundos") to 9.0), s.crossfadeSeconds) { s.crossfadeSeconds = it; AudioPlayer.refreshAudioPrefs() }
                    }
                    CardDivider(false)
                    LinkRow("moon.zzz.fill", L("Timer de dormir"), AudioPlayer.sleepTimerOption.takeIf { it != SleepTimerOption.OFF }?.label?.let { L(it) }) { AppModel.tabletSheet = "sleep" }
                }
            }
            run {
                Card(L("Letras e capas")) {
                    ToggleRow("photo.on.rectangle.angled", L("Capas animadas"), L("Usa capas em movimento quando existirem"), s.animatedArtEnabled) { s.animatedArtEnabled = it }
                    CardDivider()
                    ToggleRow("translate", L("Traduzir letras automaticamente"), L("Mostra a tradução no seu idioma abaixo de cada linha"), s.autoTranslateLyrics) { s.autoTranslateLyrics = it }
                }
            }
            run {
                Card(L("Estúdio Vinil & K7")) {
                    Section(L("Acabamento do toca-discos")) { ChipsRow(TurntableFinish.entries.map { it.raw to it }, s.turntableFinish) { s.turntableFinish = it } }
                    CardDivider(false)
                    Section(L("Edição do disco")) { ChipsRow(VinylEdition.entries.map { it.raw to it }, s.vinylEdition) { s.vinylEdition = it; com.adriano.lumemusic.audio.AudioPlayer.refreshLockScreenArtwork() } }
                    CardDivider(false)
                    ToggleRow("cube", L("Perspectiva 3D no Vinil"), null, s.turntable3D) { s.turntable3D = it }
                    CardDivider()
                    Section(L("Estilo da fita K7")) { ChipsRow(CassetteStyle.entries.map { it.raw to it }, s.cassetteStyle) { s.cassetteStyle = it; com.adriano.lumemusic.audio.AudioPlayer.refreshLockScreenArtwork() } }
                }
            }
            run {
                Card(L("Tela de bloqueio")) {
                    Section(L("Arte da tela de bloqueio"), L("Com o celular bloqueado aparece o disco de vinil ou a fita K7 com a capa da música. No Automático, segue o estilo do Tocando agora.")) {
                        ChipsRow(LockArtStyle.entries.map { it.title to it }, s.lockArtStyle) {
                            s.lockArtStyle = it
                            com.adriano.lumemusic.audio.AudioPlayer.refreshLockScreenArtwork()
                        }
                    }
                }
            }
            run {
                Card(L("Biblioteca")) {
                    LinkRow("sparkles", L("Lume Replay · Seu Resumo")) { AppModel.push(LumeRoute.Replay) }
                    CardDivider()
                    LinkRow("square.and.arrow.down", L("Importar músicas")) { AppModel.push(LumeRoute.ImportHub) }
                    CardDivider()
                    LinkRow("person.2", L("Artistas seguidos"), "${s.followedArtists.size}") {
                        if (s.followedArtists.isEmpty()) {
                            AppModel.showToast(L("Você ainda não segue nenhum artista"))
                        } else {
                            AppModel.push(LumeRoute.Artists(L("Artistas seguidos"), s.followedArtists.map { com.adriano.lumemusic.data.ArtistInfo("lib_$it", it) }))
                        }
                    }
                }
            }
            if (accessActive) SettingsBackupSection()
            SettingsScrobbleSection()
            run {
                Card(L("Armazenamento & Offline")) {
                    ToggleRow("airplane", L("Modo offline"), L("Toca apenas músicas baixadas"), s.offlineMode) { s.offlineMode = it }
                    CardDivider()
                    ToggleRow("arrow.down.circle", L("Baixar curtidas automaticamente"), null, s.autoDownloadFavorites) { s.autoDownloadFavorites = it }
                    CardDivider()
                    LinkRow("arrow.down.circle.fill", L("Central de Downloads"), s.offlineStorageFormatted) { AppModel.push(LumeRoute.Downloads) }
                    CardDivider()
                    LinkRow("trash", L("Limpar cache de imagens e letras")) { confirmCache = true }
                }
            }
            run {
                Card(L("Sobre")) {
                    LinkRow(
                        "system.update",
                        if (UpdateController.checking) L("Verificando atualizações…") else L("Verificar atualizações"),
                        "v${BuildConfig.VERSION_NAME}",
                    ) {
                        UpdateController.checkManual { outcome ->
                            when (outcome) {
                                UpdateCheckOutcome.Found -> {}
                                UpdateCheckOutcome.UpToDate -> AppModel.showToast(L("Você já está na versão mais recente ({0})", BuildConfig.VERSION_NAME))
                                UpdateCheckOutcome.Offline -> AppModel.showToast(L("Sem conexão para verificar atualizações"))
                            }
                        }
                    }
                    CardDivider()
                    LinkRow("doc.text", L("Termos de Uso e aviso legal")) { AppModel.push(LumeRoute.Terms) }
                    if (lastCrash != null) {
                        CardDivider()
                        LinkRow("exclamationmark.triangle", L("Relatório do último erro")) { showCrash = true }
                    }
                    CardDivider(false)
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(L("Lume Music {0} ({1})", BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), style = Theme.font(16f, FontWeight.SemiBold, Theme.text))
                        Text(Theme.credit, style = Theme.font(13.5f, color = Theme.secondary))
                        Text(L("Fontes: catálogos e bases de dados públicos de música e letras"), style = Theme.font(12.5f, color = Theme.tertiary))
                    }
                }
            }
        }
        }
    }
    val crashText = lastCrash
    if (showCrash && crashText != null) AlertDialog(
        onDismissRequest = { showCrash = false }, containerColor = Theme.canvasRaised, title = { Text(L("Relatório do último erro"), color = Theme.text) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Text(crashText, style = Theme.font(11.5f, color = Theme.secondary))
            }
        },
        confirmButton = { TextButton({
            com.adriano.lumemusic.ui.screens.copyToClipboard(ctx, crashText)
            AppModel.showToast(L("Relatório copiado"))
        }) { Text(L("Copiar"), color = Theme.accent) } },
        dismissButton = { Row {
            TextButton({
                com.adriano.lumemusic.platform.CrashReporter.clear(ctx)
                lastCrash = null; showCrash = false
            }) { Text(L("Apagar"), color = Theme.danger) }
            TextButton({ showCrash = false }) { Text(L("Fechar"), color = Theme.secondary) }
        } },
    )
    val ioScope = androidx.compose.runtime.rememberCoroutineScope()
    if (confirmCache) AlertDialog(
        onDismissRequest = { confirmCache = false }, containerColor = Theme.canvasRaised, title = { Text(L("Limpar cache?"), color = Theme.text) },
        text = { Text(L("Capas e letras serão baixadas de novo quando precisar. Suas músicas e playlists não são afetadas."), color = Theme.secondary) },
        confirmButton = { TextButton({
            confirmCache = false
            val loader = coil3.SingletonImageLoader.get(ctx)
            loader.memoryCache?.clear()
            ioScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { loader.diskCache?.clear() }
                runCatching { File(DiscNet.cacheDir, "LumeMusicLyrics").deleteRecursively() }
                runCatching { File(DiscNet.cacheDir, "img").deleteRecursively() }
            }
            AppModel.showToast(L("Cache limpo"))
        }) { Text(L("Limpar"), color = Theme.danger) } },
        dismissButton = { TextButton({ confirmCache = false }) { Text(L("Cancelar"), color = Theme.secondary) } },
    )
}

private fun bandLabel(i: Int): String = when (i) {
    0 -> "60 Hz"
    1 -> "230 Hz"
    2 -> "910 Hz"
    3 -> String.format(com.adriano.lumemusic.i18n.Lang.locale(), "%.1f kHz", 3.6)
    else -> "14 kHz"
}

@Composable
fun EqualizerScreen(bottomInset: Dp) {
    val s = LibraryStore
    val gains = s.effectiveEQGains
    val locale = com.adriano.lumemusic.i18n.Lang.locale()
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("Equalizador"))
        LazyColumn(Modifier.fillMaxSize(), state = com.adriano.lumemusic.ui.rememberTopLazyListState(), contentPadding = PaddingValues(bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(L("Perfil de som"), style = Theme.font(21f, FontWeight.Bold, Theme.text), modifier = Modifier.padding(horizontal = 20.dp))
                    HRow(spacing = 8.dp) { items(SoundProfile.entries) { p -> PrismChip(L(p.raw), s.soundProfile == p) { AudioPlayer.applySoundProfile(p) } } }
                    Text(L(s.soundProfile.subtitle), style = Theme.font(13.5f, color = Theme.secondary), modifier = Modifier.padding(horizontal = 20.dp))
                }
            }
            item {
                Card(L("Bandas")) {
                    for (i in 0 until 5) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(bandLabel(i), style = Theme.font(13.5f, FontWeight.Medium, Theme.secondary), modifier = Modifier.width(64.dp))
                            Slider(
                                value = gains[i], onValueChange = { v -> AudioPlayer.applyCustomEQ(gains.toMutableList().also { it[i] = Math.round(v * 2) / 2f }) },
                                valueRange = -12f..12f, modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(thumbColor = Theme.rose, activeTrackColor = Theme.rose, inactiveTrackColor = Theme.fillStrong),
                            )
                            Text(String.format(locale, "%+.1f dB", gains[i]), style = Theme.font(13f, FontWeight.SemiBold, Theme.text), modifier = Modifier.width(62.dp))
                        }
                    }
                }
            }
            item { Box(Modifier.padding(horizontal = 20.dp)) { GlassButton(L("Restaurar Natural"), "arrow.counterclockwise") { AudioPlayer.applySoundProfile(SoundProfile.NATURAL) } } }
            item { Text(L("O equalizador atua direto no áudio (5 filtros biquad), sem permissão de microfone."), style = Theme.font(12.5f, color = Theme.tertiary), modifier = Modifier.padding(horizontal = 20.dp)) }
        }
    }
}
