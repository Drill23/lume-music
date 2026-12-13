package com.adriano.lumemusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.hex
import com.adriano.lumemusic.ui.theme.sf

/**
 * Kit visual dos Ajustes 6.4 (espelha SettingsView.swift do iPhone): grupos curtos num cartão sólido (canvasRaised, sem vidro,
 * leve para rolar), linhas com ícone colorido de 29 pt, valor à direita, interruptor rosa e menu de seleção.
 */
object SettingsTint {
    val pink = hex(0xFF7EB3)
    val pink2 = hex(0xF472B6)
    val lavender = hex(0x9C7BFF)
    val indigo = hex(0x7C6CF2)
    val peach = hex(0xFF9F6E)
    val mint = hex(0x43CDB4)
    val sky = hex(0x5DA9FF)
    val blue = hex(0x3B82F6)
    val green = hex(0x34C77B)
    val gray = hex(0x8E8E93)
    val red = hex(0xFF453A)
}

/** Nomes de símbolos do iPhone que o `sf()` do tema ainda não conhece; o resto cai no `sf()`. */
fun settingsIcon(name: String): ImageVector = when (name) {
    "speaker.wave.2.circle" -> Icons.AutoMirrored.Rounded.VolumeUp
    "forward.end.alt" -> Icons.Rounded.SkipNext
    "opticaldisc" -> Icons.Rounded.Album
    "circle.lefthalf.filled" -> Icons.Rounded.Contrast
    "play.rectangle.on.rectangle" -> Icons.Rounded.Videocam
    "map", "globe.americas" -> Icons.Rounded.Map
    "lock.iphone" -> Icons.Rounded.PhoneAndroid
    "leaf" -> Icons.Rounded.Eco
    "clock.arrow.circlepath" -> Icons.Rounded.History
    "icloud.and.arrow.up" -> Icons.Rounded.CloudUpload
    "icloud.and.arrow.down" -> Icons.Rounded.CloudDownload
    "arrow.up.right.square" -> Icons.Rounded.OpenInNew
    "waveform.badge.mic" -> Icons.Rounded.GraphicEq
    "person.crop.circle.badge.checkmark" -> Icons.Rounded.CheckCircle
    "tray.and.arrow.up" -> Icons.Rounded.Upload
    "person.crop.circle" -> Icons.Rounded.Person
    "moon.zzz.fill" -> Icons.Rounded.Bedtime
    "globe" -> Icons.Rounded.Language
    "slider.vertical.3" -> Icons.Rounded.Tune
    "sparkles" -> Icons.Rounded.AutoAwesome
    "lock" -> Icons.Rounded.Lock
    else -> sf(name)
}

/** Quadradinho de 29 dp (cantos 8) com glifo branco: cor sólida, sem vidro. */
@Composable
fun SettingsIconBox(icon: String, color: Color) {
    Box(Modifier.size(33.dp).background(color.copy(.2f), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
        Icon(settingsIcon(icon), null, tint = Theme.text, modifier = Modifier.size(17.dp))
    }
}

/** Título grande no topo (34, negrito), igual ao LumeLargeTitle do iPhone. */
@Composable
fun SettingsLargeTitle(text: String) {
    Text(text, style = Theme.font(34f, FontWeight.Bold, Theme.text), maxLines = 2, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 2.dp, bottom = 4.dp))
}

/** Grupo estilo Ajustes do iPhone: cabeçalho "Som" (sem caixa-alta) fora do cartão, cartão sólido de cantos 24, rodapé pequeno. */
@Composable
fun SettingsGroup(header: String? = null, footer: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (header != null) Text(header, style = Theme.font(15f, FontWeight.SemiBold, Theme.secondary), modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().background(Theme.canvasRaised, RoundedCornerShape(29.dp)).padding(vertical = 2.dp)) { content() }
        if (footer != null) Text(footer, style = Theme.font(13.5f, color = Theme.secondary), modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
    }
}

/** Divisor que começa no texto (depois do ícone), como as listas do iPhone. */
@Composable
fun SettingsDivider(inset: Boolean = true) {
    HorizontalDivider(Modifier.padding(start = if (inset) 57.dp else 16.dp, end = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
}

@Composable
private fun RowShell(onClick: (() -> Unit)?, minHeight: androidx.compose.ui.unit.Dp = 56.dp, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val base = Modifier.fillMaxWidth().heightIn(min = minHeight)
    val m = if (onClick != null) base.pressable(0.99f) { onClick() } else base
    Row(m.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
private fun RowScope_Title(title: String, subtitle: String?, titleColor: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(title, style = Theme.font(17f, FontWeight.Normal, titleColor))
        if (subtitle != null) Text(subtitle, style = Theme.font(12.5f, color = Theme.secondary))
    }
}

/** Linha que leva a outra tela / abre algo: ícone, título, valor à direita e seta. */
@Composable
fun SettingsNavRow(icon: String, tint: Color, title: String, value: String? = null, chevron: Boolean = true, onClick: () -> Unit) {
    RowShell(onClick) {
        SettingsIconBox(icon, tint)
        RowScope_Title(title, null, Theme.text, Modifier.weight(1f))
        if (value != null) Text(value, style = Theme.font(17f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (chevron) Icon(sf("chevron.right"), null, tint = Theme.tertiary, modifier = Modifier.size(18.dp))
    }
}

/** Linha de ação (sem seta): usada para "Limpar cache", "Desconectar" etc. [titleColor] muda a cor do texto. */
@Composable
fun SettingsActionRow(icon: String, tint: Color, title: String, titleColor: Color = Theme.text, trailing: String? = null, onClick: () -> Unit) {
    RowShell(onClick, minHeight = 56.dp) {
        SettingsIconBox(icon, tint)
        RowScope_Title(title, null, titleColor, Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = Theme.font(14f, color = Theme.secondary))
    }
}

/** Linha informativa (sem clique). */
@Composable
fun SettingsInfoRow(icon: String, tint: Color, title: String, value: String? = null, subtitle: String? = null) {
    RowShell(null) {
        SettingsIconBox(icon, tint)
        RowScope_Title(title, subtitle, Theme.text, Modifier.weight(1f))
        if (value != null) Text(value, style = Theme.font(17f, color = Theme.secondary))
    }
}

@Composable
fun SettingsToggleRow(icon: String, tint: Color, title: String, subtitle: String? = null, value: Boolean, onChange: (Boolean) -> Unit) {
    RowShell({ onChange(!value) }) {
        SettingsIconBox(icon, tint)
        RowScope_Title(title, subtitle, Theme.text, Modifier.weight(1f))
        Switch(
            value, onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Theme.accent, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = Theme.fillStrong, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/** Linha com menu de escolha (Picker do iPhone): valor atual em rosa + setas para cima/baixo. */
@Composable
fun <T> SettingsMenuRow(icon: String, tint: Color, title: String, options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    RowShell({ open = true }) {
        SettingsIconBox(icon, tint)
        RowScope_Title(title, null, Theme.text, Modifier.weight(1f, fill = false))
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(options.firstOrNull { it.second == selected }?.first ?: "", style = Theme.font(17f, color = Theme.accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Rounded.UnfoldMore, null, tint = Theme.accent, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(open, { open = false }, containerColor = Theme.canvasRaised) {
                options.forEach { (label, v) ->
                    DropdownMenuItem(
                        text = { Text(label, style = Theme.font(16f, if (v == selected) FontWeight.SemiBold else FontWeight.Normal, if (v == selected) Theme.accent else Theme.text)) },
                        onClick = { open = false; onSelect(v) },
                    )
                }
            }
        }
    }
}

/** Linha-cartão do acesso (circulo prisma 46 dp, título em negrito, selo ATIVO, subtítulo, seta). */
@Composable
fun SettingsAccessSummary(title: String, subtitle: String, lifetime: Boolean, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(Theme.canvasRaised, RoundedCornerShape(26.dp)).pressable(0.99f) { onClick() }.padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Box(Modifier.size(46.dp).background(Theme.prismDiagonal, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
            Icon(sf(if (lifetime) "infinity" else "key.fill"), null, tint = Theme.onPrism, modifier = Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(title, style = Theme.font(17f, FontWeight.Bold, Theme.text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (active && lifetime) {
                    Text(
                        L("ATIVO"), style = Theme.font(11.5f, FontWeight.Bold, SettingsTint.green), maxLines = 1,
                        modifier = Modifier.background(SettingsTint.green.copy(alpha = 0.14f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Text(subtitle, style = Theme.font(13f, color = Theme.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(sf("chevron.right"), null, tint = Theme.tertiary, modifier = Modifier.size(18.dp))
    }
}
