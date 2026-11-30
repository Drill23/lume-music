package com.adriano.lumemusic.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.i18n.Lang
import com.adriano.lumemusic.platform.Haptics
import com.adriano.lumemusic.ui.DetailHeader
import com.adriano.lumemusic.ui.glass
import com.adriano.lumemusic.ui.pressable
import com.adriano.lumemusic.ui.theme.Theme
import com.adriano.lumemusic.ui.theme.sf

/** Ajustes › Idioma: "Automático" + os 24 idiomas pelo nome nativo (nomes nativos nunca são traduzidos). Tocar troca na hora. */
@Composable
fun LanguageScreen(bottomInset: Dp) {
    val current = Lang.preference
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("Idioma"))
        LazyColumn(Modifier.fillMaxSize(), state = com.adriano.lumemusic.ui.rememberTopLazyListState(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = bottomInset)) {
            item {
                Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp)).padding(vertical = 4.dp)) {
                    LanguageRow(L("Automático (idioma do aparelho)"), current == Lang.AUTO) { Lang.set(Lang.AUTO) }
                    for (lang in Lang.languages) {
                        HorizontalDivider(Modifier.padding(start = 16.dp, end = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
                        LanguageRow(lang.name, current == lang.code) { Lang.set(lang.code) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguageRow(name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).pressable(0.995f) { Haptics.selection(); onClick() }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(name, style = Theme.font(16f, if (selected) FontWeight.SemiBold else FontWeight.Medium, if (selected) Theme.accent else Theme.text), modifier = Modifier.weight(1f))
        if (selected) Icon(sf("checkmark"), null, tint = Theme.accent, modifier = Modifier.size(20.dp))
    }
}

/**
 * Ajustes › País da música: "Automático (<país detectado>)" + todos os países com bandeira e nome no idioma do app, com busca.
 * Mudar recarrega o feed e as paradas e limpa o que era da região antiga.
 */
@Composable
fun RegionScreen(bottomInset: Dp) {
    val manual = com.adriano.lumemusic.engine.RegionService.manual
    val locale = Lang.locale()
    var query by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val countries = androidx.compose.runtime.remember(Lang.resolved) { com.adriano.lumemusic.engine.RegionService.allCountries(locale) }
    val q = com.adriano.lumemusic.engine.DiscText.normalize(query)
    val shown = if (q.isEmpty()) countries else countries.filter { com.adriano.lumemusic.engine.DiscText.normalize(it.second).contains(q) || it.first.contains(q) }
    val detected = com.adriano.lumemusic.engine.RegionService.detected
    val detectedName = if (detected == com.adriano.lumemusic.engine.RegionService.WORLD) L("Mundo") else com.adriano.lumemusic.engine.RegionService.countryName(detected, locale)
    Column(Modifier.fillMaxSize()) {
        DetailHeader(L("País da música"))
        LazyColumn(Modifier.fillMaxSize(), state = com.adriano.lumemusic.ui.rememberTopLazyListState(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = bottomInset), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(L("As paradas, os lançamentos e as sugestões do Início seguem o país escolhido."), style = Theme.font(13.5f, color = Theme.secondary))
            }
            item {
                Row(Modifier.fillMaxWidth().height(48.dp).glass(RoundedCornerShape(50)).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(sf("magnifyingglass"), null, tint = Theme.secondary, modifier = Modifier.size(17.dp))
                    androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text(L("Buscar país"), style = Theme.font(15.5f, color = Theme.tertiary))
                        androidx.compose.foundation.text.BasicTextField(query, { query = it }, singleLine = true, textStyle = Theme.font(15.5f, color = Theme.text),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(Theme.rose), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp)).padding(vertical = 4.dp)) {
                    if (q.isEmpty()) {
                        RegionRow("🌐", L("Automático ({0})", "${com.adriano.lumemusic.engine.RegionService.flag(detected)} $detectedName"), manual == null) { com.adriano.lumemusic.engine.RegionService.chooseManual(null) }
                        HorizontalDivider(Modifier.padding(start = 16.dp, end = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
                        RegionRow("🌎", L("Mundo (Global)"), manual == com.adriano.lumemusic.engine.RegionService.WORLD) { com.adriano.lumemusic.engine.RegionService.chooseManual(com.adriano.lumemusic.engine.RegionService.WORLD) }
                    }
                    for ((code, name) in shown) {
                        HorizontalDivider(Modifier.padding(start = 16.dp, end = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
                        RegionRow(com.adriano.lumemusic.engine.RegionService.flag(code), name, manual == code) { com.adriano.lumemusic.engine.RegionService.chooseManual(code) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RegionRow(flag: String, name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).pressable(0.995f) { Haptics.selection(); onClick() }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(flag, style = Theme.font(22f))
        Text(name, style = Theme.font(16f, if (selected) FontWeight.SemiBold else FontWeight.Medium, if (selected) Theme.accent else Theme.text), modifier = Modifier.weight(1f))
        if (selected) Icon(sf("checkmark"), null, tint = Theme.accent, modifier = Modifier.size(20.dp))
    }
}
