/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Panel para traducir la letra de la canción que está sonando.
 *
 * Se elige de qué idioma y a cuál; la primera vez se descarga el paquete del idioma (con internet) y
 * después la traducción funciona sin conexión. El resultado se pinta debajo de cada verso.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LyricsTranslateSheet(trackId: Long, lines: List<LrcLine>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var from by remember { mutableStateOf(LyricsTranslate.from) }
    var to by remember { mutableStateOf(LyricsTranslate.to) }
    val ocupado = LyricsTranslate.phase == LyricsTranslate.Phase.DOWNLOADING || LyricsTranslate.phase == LyricsTranslate.Phase.TRANSLATING
    val idiomas = TranslateLang.labels()

    OBottomSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
            Text("Traducir la letra", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "La primera vez se descarga el idioma (unos 30 MB, hace falta internet). Después la traducción funciona sin conexión.",
                color = Tx2, fontSize = 13.sp
            )
            Spacer(Modifier.height(14.dp))
            Text("Desde", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            ChipRow(idiomas, TranslateLang.values().indexOf(from)) { from = TranslateLang.values()[it] }
            Spacer(Modifier.height(12.dp))
            Text("Hacia", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            ChipRow(idiomas, TranslateLang.values().indexOf(to)) { to = TranslateLang.values()[it] }
            if (from == to) {
                Spacer(Modifier.height(8.dp))
                Text("Elige dos idiomas distintos.", color = Tx2, fontSize = 12.sp)
            }
            Spacer(Modifier.height(14.dp))
            when (LyricsTranslate.phase) {
                LyricsTranslate.Phase.DOWNLOADING, LyricsTranslate.Phase.TRANSLATING -> Row(
                    Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp), color = Fg)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (LyricsTranslate.phase == LyricsTranslate.Phase.DOWNLOADING) "Descargando el idioma…" else "Traduciendo la letra…",
                        color = Tx2, fontSize = 13.sp
                    )
                }
                else -> {}
            }
            LyricsTranslate.message?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { scope.launch { LyricsTranslate.translate(trackId, lines, from, to) } },
                    enabled = !ocupado && LyricsTranslate.canTranslate(lines, from, to),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBtn, contentColor = OnAccentBtn)
                ) { Text(if (LyricsTranslate.phase == LyricsTranslate.Phase.DONE) "Traducir otra vez" else "Traducir") }
                if (LyricsTranslate.showingFor == trackId) {
                    TextButton({ LyricsTranslate.hide(); onDismiss() }) { Text("Quitar traducción") }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "También se puede buscar un idioma más abajo: se descarga una sola vez por idioma y queda guardado en el teléfono.",
                color = Tx2, fontSize = 11.sp
            )
        }
    }
}
