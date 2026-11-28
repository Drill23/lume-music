package com.adriano.lumemusic.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = bottomInset)) {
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
