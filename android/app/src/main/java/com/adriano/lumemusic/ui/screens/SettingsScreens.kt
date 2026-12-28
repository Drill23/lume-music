package com.adriano.lumemusic.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.core.content.ContextCompat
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
import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.DetailHeader
import com.adriano.lumemusic.ui.GlassButton
import com.adriano.lumemusic.ui.HRow
import com.adriano.lumemusic.ui.PrismButton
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
private fun <T> ChipsRow(items: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    HRow(spacing = 8.dp, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) { items(items) { (label, v) -> PrismChip(L(label), v == selected) { onSelect(v) } } }
}

@Composable
fun SettingsScreen(bottomInset: Dp) {
    val s = LibraryStore
    val ctx = LocalContext.current
    var confirmCache by remember { mutableStateOf(false) }
    var confirmDisconnect by remember {mutableStateOf(false)}
    var disconnecting by remember {mutableStateOf(false)}
    var confirmHistory by remember {mutableStateOf(false)}
    var lastCrash by remember { mutableStateOf(com.adriano.lumemusic.platform.CrashReporter.lastCrash(ctx)) }
    var showCrash by remember { mutableStateOf(false) }
    var showNameDialog by remember { mutableStateOf(false) }
    var showQrLinkDialog by remember { mutableStateOf(false) }
    var qrManualInput by remember { mutableStateOf("") }
    var qrStatusMsg by remember { mutableStateOf<String?>(null) }
    var qrSending by remember { mutableStateOf(false) }
    val linkScope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("Ajustes"))
        val accessActive = com.adriano.lumemusic.access.Access.service.state.collectAsState().value is com.adriano.lumemusic.access.AccessState.Active
        // Ajustes é uma página finita: Column com rolagem compõe tudo uma vez só. A LazyColumn recompunha cada cartão
        // gigante (vários chips + vidro) toda vez que ele voltava à tela, e a rolagem travava (23% de quadros perdidos).
        // Ajustes é uma página finita: Column com rolagem compõe tudo uma vez só (LazyColumn recompunha cada cartão e travava).
        // Cartões sólidos (sem vidro) e LocalFlatGlass para o que vem de fora (cartão de acesso, botões das seções).
        androidx.compose.runtime.CompositionLocalProvider(com.adriano.lumemusic.ui.theme.LocalFlatGlass provides true) {
        Column(Modifier.fillMaxSize().verticalScroll(com.adriano.lumemusic.ui.rememberTopScrollState()).padding(bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(26.dp)) {
            SettingsLargeTitle(L("Ajustes"))

            // ACESSO: linha-cartão compacta; ao tocar abre o cartão completo (código, PIN, transferir, restaurar) logo abaixo.
            val accessState by com.adriano.lumemusic.access.Access.service.state.collectAsState()
            (accessState as? com.adriano.lumemusic.access.AccessState.Active)?.info?.let { info ->
                var accessOpen by remember { mutableStateOf(false) }
                val days = info.daysLeft(System.currentTimeMillis())
                val title = when {
                    info.lifetime -> L("Lume Vitalício")
                    days != null -> L("Grátis · ") + if (days <= 0) L("vence hoje") else if (days == 1) L("falta 1 dia") else L("faltam {0} dias", days)
                    else -> L("Ativo")
                }
                val subtitle = if (info.lifetime) L("Código {0} · PIN, transferir, restaurar", info.maskedCode) else L("Código, PIN, transferir e restaurar")
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingsAccessSummary(title, subtitle, info.lifetime, true) { accessOpen = !accessOpen }
                    if (accessOpen) AccessStatusCard()
                }
            }

            // CONTA E DISPOSITIVOS (só no Android: nome e Lume Link)
            SettingsGroup(L("Conta e dispositivos")) {
                SettingsNavRow("person.crop.circle", SettingsTint.lavender, L("Seu nome"), s.userName.ifBlank { L("Definir") }) { showNameDialog = true }
                SettingsDivider()
                SettingsNavRow("qrcode", SettingsTint.indigo, L("Conectar TV ou Windows (QR Code)"), "Lume Link") {
                    qrStatusMsg = null
                    qrManualInput = ""
                    showQrLinkDialog = true
                }
                if ((accessState as? com.adriano.lumemusic.access.AccessState.Active)?.info?.lifetime==true &&
                    !com.adriano.lumemusic.link.LumeLink.isTvDevice(ctx)) {
                    SettingsDivider()
                    SettingsActionRow("xmark.circle.fill",SettingsTint.red,
                        if(disconnecting) L("Aguarde…") else L("Desconectar dispositivos vinculados"),titleColor=Theme.danger) {
                        if(!disconnecting)confirmDisconnect=true
                    }
                }
                val status=com.adriano.lumemusic.link.CloudLibrary.status
                if(status.isNotBlank()) Text(status,style=Theme.font(13f,color=Theme.secondary),modifier=Modifier.padding(horizontal=16.dp,vertical=10.dp))
            }
            if (showNameDialog) {
                var draft by remember { mutableStateOf(s.userName) }
                AlertDialog(
                    onDismissRequest = { showNameDialog = false },
                    containerColor = Theme.canvasRaised,
                    shape = RoundedCornerShape(24.dp),
                    title = { Text(L("Seu nome"), style = Theme.font(20f, FontWeight.Bold, Theme.text)) },
                    text = {
                        androidx.compose.material3.OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = { Text(L("Ex.: Adriano"), color = Theme.tertiary) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = lumeDialogFieldColors(),
                        )
                    },
                    confirmButton = {
                        PrismButton(L("Salvar"), height = 40.dp, modifier = Modifier) { s.updateUserName(draft); showNameDialog = false }
                    },
                    dismissButton = {
                        TextButton(onClick = { showNameDialog = false }) { Text(L("Cancelar"), color = Theme.secondary) }
                    },
                )
            }
            if (showQrLinkDialog) {
                var useCamera by remember { mutableStateOf(true) }
                var detectedTarget by remember { mutableStateOf<com.adriano.lumemusic.link.LumeLinkTarget?>(null) }
                var pairedSuccess by remember { mutableStateOf(false) }
                var hasCameraPerm by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
                    )
                }
                var permRequested by remember { mutableStateOf(false) }
                var cameraErr by remember { mutableStateOf<String?>(null) }
                val cameraPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    hasCameraPerm = granted
                    permRequested = true
                    if (granted) cameraErr = null
                }
                LaunchedEffect(useCamera) {
                    hasCameraPerm = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    if (useCamera && !hasCameraPerm && !permRequested) {
                        cameraPermLauncher.launch(Manifest.permission.CAMERA)
                    }
                }
                AlertDialog(
                    onDismissRequest = { showQrLinkDialog = false },
                    containerColor = Theme.canvasRaised,
                    shape = RoundedCornerShape(24.dp),
                    title = { Text(L("Conectar TV ou Windows"), style = Theme.font(20f, FontWeight.Bold, Theme.text)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(if (useCamera) L("Aponte a câmera para o QR Code no Lume Music Windows ou TV Android / Fire Stick.") else L("Cole o link completo de “Copiar link” do seu próprio computador. Não compartilhe o link."), style = Theme.font(13f, color = Theme.secondary))
                            if (pairedSuccess) {
                                Column(
                                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(sf("checkmark.circle.fill"), null, tint = Theme.mint, modifier = Modifier.size(44.dp))
                                    Text(qrStatusMsg ?: L("Conectado com sucesso!"), style = Theme.font(14.5f, FontWeight.SemiBold, Theme.text))
                                }
                            } else if (useCamera) {
                                Box(
                                    Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(16.dp)).glass(RoundedCornerShape(16.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (detectedTarget != null) {
                                        val tgt = detectedTarget!!
                                        Column(
                                            Modifier.fillMaxSize().padding(18.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                                        ) {
                                            Icon(sf(if (tgt.platform == "windows") "desktopcomputer" else "tv"), null, tint = Theme.accent, modifier = Modifier.size(36.dp))
                                            Text(tgt.deviceName, style = Theme.font(16f, FontWeight.Bold, Theme.text))
                                            if (qrSending) {
                                                androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp, color = Theme.accent)
                                            } else {
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    PrismButton(L("Tentar novamente"), height = 38.dp, modifier = Modifier) {
                                                        qrSending = true
                                                        qrStatusMsg = L("Enviando conta para {0}…", tgt.deviceName)
                                                        linkScope.launch {
                                                            val res = com.adriano.lumemusic.link.LumeLink.sendToTarget(tgt)
                                                            qrSending = false
                                                            qrStatusMsg = res.fold({ it }, { it.message ?: L("Erro ao conectar") })
                                                            if (res.isSuccess) {
                                                                pairedSuccess = true
                                                                AppModel.showToast(qrStatusMsg!!)
                                                            }
                                                        }
                                                    }
                                                    GlassButton(L("Outro QR"), height = 38.dp, modifier = Modifier) {
                                                        detectedTarget = null
                                                        qrStatusMsg = null
                                                    }
                                                }
                                            }
                                        }
                                    } else if (hasCameraPerm && cameraErr == null) {
                                        QrCameraScannerView(
                                            modifier = Modifier.fillMaxSize(),
                                            onError = { cameraErr = it },
                                        ) { code ->
                                            val target = com.adriano.lumemusic.link.LumeLinkTarget.parse(code)
                                            if (target?.canPair == true && detectedTarget == null && !qrSending) {
                                                detectedTarget = target
                                                qrSending = true
                                                qrStatusMsg = L("Enviando conta para {0}…", target.deviceName)
                                                linkScope.launch {
                                                    val res = com.adriano.lumemusic.link.LumeLink.sendToTarget(target)
                                                    qrSending = false
                                                    qrStatusMsg = res.fold({ it }, { it.message ?: L("Erro ao conectar") })
                                                    if (res.isSuccess) {
                                                        pairedSuccess = true
                                                        AppModel.showToast(qrStatusMsg!!)
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        Column(
                                            Modifier.fillMaxSize().padding(18.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                                        ) {
                                            Icon(sf("camera.fill"), null, tint = Theme.accent, modifier = Modifier.size(34.dp))
                                            Text(
                                                cameraErr ?: L("Precisamos da permissão da câmera para ler o QR Code."),
                                                style = Theme.font(13.5f, FontWeight.Medium, Theme.secondary),
                                            )
                                            PrismButton(
                                                if (!hasCameraPerm && permRequested) L("Abrir ajustes do celular") else L("Permitir câmera"),
                                                height = 38.dp,
                                                modifier = Modifier,
                                            ) {
                                                cameraErr = null
                                                if (!hasCameraPerm && permRequested) {
                                                    runCatching {
                                                        ctx.startActivity(
                                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
                                                        )
                                                    }
                                                } else {
                                                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                androidx.compose.material3.OutlinedTextField(
                                    value = qrManualInput,
                                    onValueChange = { qrManualInput = it },
                                    placeholder = { Text("lumelink://pair?...", color = Theme.tertiary) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = lumeDialogFieldColors(),
                                )
                            }
                            if (!pairedSuccess) {
                                qrStatusMsg?.let { Text(it, style = Theme.font(13f, FontWeight.SemiBold, Theme.accent)) }
                            }
                        }
                    },
                    confirmButton = {
                        if (pairedSuccess) {
                            PrismButton(L("Concluir"), height = 40.dp, modifier = Modifier) { showQrLinkDialog = false }
                        } else if (!useCamera) {
                            PrismButton(L("Conectar"), height = 40.dp, modifier = Modifier) {
                                if (qrSending) return@PrismButton
                                val target = com.adriano.lumemusic.link.LumeLinkTarget.parse(qrManualInput)
                                if (target == null || !target.canPair) {
                                    qrStatusMsg = L("Link ou código inválido.")
                                } else {
                                    qrSending = true
                                    qrStatusMsg = L("Conectando…")
                                    linkScope.launch {
                                        val res = com.adriano.lumemusic.link.LumeLink.sendToTarget(target)
                                        qrSending = false
                                        qrStatusMsg = res.fold({ it }, { it.message ?: L("Erro ao conectar") })
                                        if (res.isSuccess) {
                                            pairedSuccess = true
                                            AppModel.showToast(qrStatusMsg!!)
                                        }
                                    }
                                }
                            }
                        } else if (detectedTarget == null) {
                            GlassButton(L("Colar link"), height = 40.dp, modifier = Modifier) { useCamera = false }
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showQrLinkDialog = false }) { Text(L("Fechar"), color = Theme.secondary) }
                    },
                )
            }

            // SOM
            SettingsGroup(L("Som"), audioExtrasFooter()) {
                SettingsNavRow("slider.vertical.3", SettingsTint.pink, L("Equalizador e perfil"), L(s.soundProfile.raw)) { AppModel.push(LumeRoute.Equalizer) }
                SettingsDivider()
                SettingsMenuRow(
                    "waveform.path", SettingsTint.lavender, L("Transição entre faixas"),
                    listOf(L("Desligado") to 0.0, L("Inteligente") to -1.0, L("3 segundos") to 3.0, L("6 segundos") to 6.0, L("9 segundos") to 9.0),
                    s.crossfadeSeconds,
                ) { s.crossfadeSeconds = it; AudioPlayer.refreshAudioPrefs() }
                SettingsDivider()
                AudioExtrasRows()
            }

            // REPRODUÇÃO
            SettingsGroup(L("Reprodução"), L("Mostra a tradução no seu idioma abaixo de cada linha")) {
                SettingsToggleRow("dot.radiowaves.left.and.right", SettingsTint.mint, L("Rádio automática"), null, AudioPlayer.autoplayRadio) { AudioPlayer.autoplayRadio = it }
                SettingsDivider()
                SettingsToggleRow("translate", SettingsTint.sky, L("Traduzir letras"), null, s.autoTranslateLyrics) { s.autoTranslateLyrics = it }
                SettingsDivider()
                SettingsToggleRow("sparkles.tv", SettingsTint.pink2, L("Capas animadas"), null, s.animatedArtEnabled) { s.animatedArtEnabled = it }

                SettingsDivider()
                SettingsNavRow("moon.zzz.fill", SettingsTint.lavender, L("Timer de dormir"), AudioPlayer.sleepTimerOption.takeIf { it != SleepTimerOption.OFF }?.label?.let { L(it) }) { AppModel.tabletSheet = "sleep" }
                SettingsDivider()
                SettingsNavRow("car.fill", SettingsTint.gray, L("Abrir Modo Carro")) { AppModel.openCarMode() }
            }

            // APARÊNCIA E IDIOMA
            SettingsGroup(L("Aparência e idioma")) {
                var styleOpen by remember { mutableStateOf(false) }
                SettingsNavRow("opticaldisc", SettingsTint.indigo, L("Estilo do player"), L(s.stages[s.stage?.mode ?: 1] ?: "Vinil")) { styleOpen = !styleOpen }
                if (styleOpen) {
                    ChipsRow(s.stages.map { it.value to it.key }, s.stage?.mode ?: 1) { s.selectStage(it) }
                    androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
                }
                SettingsDivider()
                SettingsMenuRow("circle.lefthalf.filled", SettingsTint.gray, L("Aparência"), listOf(L("Automático") to "auto", L("Claro") to "light", L("Escuro") to "dark"), AppModel.appearance) { AppModel.setAppearance(ctx, it) }
                SettingsDivider()
                SettingsToggleRow("sparkles", SettingsTint.peach, L("Abertura animada"), null, s.introEnabled) { s.introEnabled = it }
                SettingsDivider()
                SettingsNavRow("play.fill", SettingsTint.pink, L("Rever apresentação")) { AppModel.replayOnboarding = true }
                SettingsDivider()
                SettingsNavRow("globe", SettingsTint.blue, L("Idioma"), if (com.adriano.lumemusic.i18n.Lang.preference == com.adriano.lumemusic.i18n.Lang.AUTO) L("Automático") else com.adriano.lumemusic.i18n.Lang.languages.firstOrNull { it.code == com.adriano.lumemusic.i18n.Lang.preference }?.name) { AppModel.push(LumeRoute.Language) }
                SettingsDivider()
                val rs = com.adriano.lumemusic.engine.RegionService
                SettingsNavRow("map", SettingsTint.green, L("País da música"), if (rs.manual == null) L("Automático") else "${rs.flag(rs.current)} ${if (rs.current == rs.WORLD) L("Mundo") else rs.countryName(rs.current)}") { AppModel.push(LumeRoute.Region) }
            }

            // ESTÚDIO VINIL & K7
            SettingsGroup(L("Estúdio Vinil & K7")) {
                SettingsMenuRow("paintpalette", SettingsTint.peach, L("Acabamento do toca-discos"), TurntableFinish.entries.map { L(it.raw) to it }, s.turntableFinish) { s.turntableFinish = it }
                SettingsDivider()
                SettingsMenuRow("record.circle", SettingsTint.pink, L("Edição do disco"), VinylEdition.entries.map { L(it.raw) to it }, s.vinylEdition) { s.vinylEdition = it; com.adriano.lumemusic.audio.AudioPlayer.refreshLockScreenArtwork() }
                SettingsDivider()
                SettingsToggleRow("cube", SettingsTint.lavender, L("Perspectiva 3D no Vinil"), null, s.turntable3D) { s.turntable3D = it }
                SettingsDivider()
                SettingsMenuRow("recordingtape", SettingsTint.sky, L("Estilo da fita K7"), CassetteStyle.entries.map { L(it.raw) to it }, s.cassetteStyle) { s.cassetteStyle = it; com.adriano.lumemusic.audio.AudioPlayer.refreshLockScreenArtwork() }
            }

            // TELA DE BLOQUEIO
            SettingsGroup(L("Tela de bloqueio"), L("Com o celular bloqueado aparece o disco de vinil ou a fita K7 com a capa da música. No Automático, segue o estilo do Tocando agora.")) {
                SettingsMenuRow("lock.iphone", SettingsTint.gray, L("Arte na tela de bloqueio"), LockArtStyle.entries.map { L(it.title) to it }, s.lockArtStyle) {
                    s.lockArtStyle = it
                    com.adriano.lumemusic.audio.AudioPlayer.refreshLockScreenArtwork()
                }
            }

            // BIBLIOTECA
            SettingsGroup(L("Biblioteca")) {
                SettingsNavRow("sparkles", SettingsTint.pink, L("Lume Replay · Seu Resumo")) { AppModel.push(LumeRoute.Replay) }
                SettingsDivider()
                SettingsNavRow("square.and.arrow.down", SettingsTint.sky, L("Importar músicas")) { AppModel.push(LumeRoute.ImportHub) }
                SettingsDivider()
                SettingsNavRow("person.2", SettingsTint.lavender, L("Artistas seguidos"), "${s.followedArtists.size}", chevron = s.followedArtists.isNotEmpty()) {
                    if (s.followedArtists.isEmpty()) {
                        AppModel.showToast(L("Você ainda não segue nenhum artista"))
                    } else {
                        AppModel.push(LumeRoute.Artists(L("Artistas seguidos"), s.followedArtists.map { com.adriano.lumemusic.data.ArtistInfo("lib_$it", it) }))
                    }
                }
            }
            if (accessActive) SettingsBackupSection()
            SettingsScrobbleSection()

            // ARMAZENAMENTO & OFFLINE
            SettingsGroup(L("Armazenamento & Offline")) {
                SettingsToggleRow("airplane.circle", SettingsTint.sky, L("Modo Offline"), L("Toca apenas músicas disponíveis no aparelho"), s.offlineMode) { s.offlineMode = it }
                SettingsDivider()
                SettingsToggleRow("waveform", SettingsTint.mint, L("Reserva offline"),
                    L("Guarda até 20 músicas no Wi-Fi (200 MB). Desativar limpa só a reserva."),
                    com.adriano.lumemusic.data.OfflineReserve.enabled) { com.adriano.lumemusic.data.OfflineReserve.toggle(it) }
                SettingsDivider()
                SettingsToggleRow("heart.circle", SettingsTint.pink, L("Baixar curtidas automaticamente"), null, s.autoDownloadFavorites) { s.autoDownloadFavorites = it }
                SettingsDivider()
                SettingsNavRow("arrow.down.circle", SettingsTint.mint, L("Central de Downloads"), s.offlineStorageFormatted) { AppModel.push(LumeRoute.Downloads) }
                SettingsDivider()
                SettingsActionRow("clock",SettingsTint.red,L("Limpar histórico de reprodução"),titleColor=Theme.danger) {confirmHistory=true}
                SettingsDivider()
                SettingsActionRow("trash", SettingsTint.red, L("Limpar cache de imagens e letras"), titleColor = Theme.danger) { confirmCache = true }
            }

            // SOBRE
            SettingsGroup(L("Sobre")) {
                SettingsActionRow(
                    "arrow.down.circle", SettingsTint.blue,
                    if (UpdateController.checking) L("Verificando atualizações…") else L("Verificar atualizações"),
                    trailing = "v${BuildConfig.VERSION_NAME}",
                ) {
                    UpdateController.checkManual { outcome ->
                        when (outcome) {
                            UpdateCheckOutcome.Found -> {}
                            UpdateCheckOutcome.UpToDate -> AppModel.showToast(L("Você já está na versão mais recente ({0})", BuildConfig.VERSION_NAME))
                            UpdateCheckOutcome.Offline -> AppModel.showToast(L("Sem conexão para verificar atualizações"))
                        }
                    }
                }
                SettingsDivider()
                SettingsInfoRow("info.circle", SettingsTint.gray, L("Versão"), value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                SettingsDivider()
                SettingsNavRow("doc.text", SettingsTint.gray, L("Termos de Uso e aviso legal")) { AppModel.push(LumeRoute.Terms) }
                if (lastCrash != null) {
                    SettingsDivider()
                    SettingsNavRow("exclamationmark.triangle", SettingsTint.peach, L("Relatório do último erro")) { showCrash = true }
                }
                SettingsDivider(false)
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(Theme.credit, style = Theme.font(14f, FontWeight.Medium, Theme.text))
                    Text(L("Fontes: catálogos e bases de dados públicos de música e letras"), style = Theme.font(12.5f, color = Theme.secondary))
                }
            }
        }
        }
    }
    if(confirmHistory || confirmDisconnect) {
        val revoke=confirmDisconnect
        fun dismiss() {confirmDisconnect=false;confirmHistory=false}
        AlertDialog(
            onDismissRequest={dismiss()},containerColor=Theme.canvasRaised,
            title={ Text(if(revoke)L("Desconectar dispositivos vinculados") else L("Limpar histórico de reprodução"),color=Theme.text) },
            text={ Text(if(revoke)L("As TVs e os computadores deixarão de sincronizar. Para reconectar, leia o QR novamente.")
                else L("Apagar músicas recentes e estatísticas desta conta em todos os dispositivos?"),color=Theme.secondary) },
            dismissButton={TextButton({dismiss()}){Text(L("Cancelar"),color=Theme.secondary)}},
            confirmButton={TextButton({
                dismiss()
                if(!revoke) s.clearListeningHistory()
                else {
                    disconnecting=true
                    linkScope.launch {
                        try {
                            com.adriano.lumemusic.link.CloudLibrary.disconnect(ctx.applicationContext)
                            AppModel.showToast(L("Dispositivos desconectados."))
                        } catch(e:kotlinx.coroutines.CancellationException){throw e}
                        catch(e:Exception) {AppModel.showToast((e as? com.adriano.lumemusic.link.LibraryIssue)?.text
                            ?: L("Não foi possível concluir. Tente novamente."))}
                        finally {disconnecting=false}
                    }
                }
            }) {Text(if(revoke)L("Desconectar") else L("Limpar"),color=Theme.danger)}}
        )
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

@Composable
private fun lumeDialogFieldColors() = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
    focusedTextColor = Theme.text,
    unfocusedTextColor = Theme.text,
    focusedBorderColor = Theme.accent,
    unfocusedBorderColor = Theme.hairline,
    cursorColor = Theme.accent,
    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
)
