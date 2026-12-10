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

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Editor de las piezas del reproductor: mostrar u ocultar cada una y subirla o bajarla.
 * Cada cambio se aplica al instante en [onChange]; [onDone] cierra el editor.
 */
@Composable
internal fun PlayerBlocksEditor(layout: PlayerBlockLayout, onChange: (PlayerBlockLayout) -> Unit, onDone: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, if (AppSettings.motion) tween(Motion.playerMorphMillis().coerceAtLeast(1), easing = FastOutSlowInEasing) else tween(1)) }

    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = enter.value }.background(Color.Black.copy(alpha = 0.86f))
            .pointerInput(Unit) { detectTapGestures { } }          // se come los toques: no llegan al reproductor de abajo
            .testTag("editor_piezas")
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(54.dp))
            Text("Editar reproductor", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("Muestra, oculta o cambia de lugar cada pieza", color = Color.White.copy(0.65f), fontSize = 13.sp)
            Spacer(Modifier.height(16.dp))

            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EditorSection("Bloques", layout, layout.order.filter { !it.isButton }, onChange, haptic)
                Spacer(Modifier.height(6.dp))
                EditorSection("Botones de abajo", layout, layout.order.filter { it.isButton }, onChange, haptic)
                Spacer(Modifier.height(8.dp))
            }

            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onChange(PlayerBlockLayout()) },
                    enabled = !layout.isDefault,
                    modifier = Modifier.testTag("editor_restablecer")
                ) { Text("Restablecer", color = Color.White.copy(if (layout.isDefault) 0.35f else 0.9f)) }
                TextButton(onClick = onDone, modifier = Modifier.testTag("editor_listo")) {
                    Text("Listo", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun EditorSection(
    title: String,
    layout: PlayerBlockLayout,
    blocks: List<PlayerBlock>,
    onChange: (PlayerBlockLayout) -> Unit,
    haptic: androidx.compose.ui.hapticfeedback.HapticFeedback,
) {
    Text(title, color = Color.White.copy(0.55f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
    blocks.forEach { block ->
        val shown = layout.isVisible(block)
        Row(
            Modifier.fillMaxWidth().background(Color.White.copy(0.08f), RoundedCornerShape(18.dp)).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                .testTag("pieza_${block.code}"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                block.label, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f).alpha(if (shown) 1f else 0.45f),
            )
            IconButton(
                onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onChange(layout.moved(block, -1)) },
                enabled = layout.canMove(block, -1), modifier = Modifier.size(40.dp).testTag("subir_${block.code}")
            ) { Icon(Icons.Rounded.KeyboardArrowUp, "Subir ${block.label}", tint = Color.White.copy(if (layout.canMove(block, -1)) 0.95f else 0.25f)) }
            IconButton(
                onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onChange(layout.moved(block, 1)) },
                enabled = layout.canMove(block, 1), modifier = Modifier.size(40.dp).testTag("bajar_${block.code}")
            ) { Icon(Icons.Rounded.KeyboardArrowDown, "Bajar ${block.label}", tint = Color.White.copy(if (layout.canMove(block, 1)) 0.95f else 0.25f)) }
            Switch(
                checked = shown,
                onCheckedChange = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onChange(layout.withVisible(block, it)) },
                enabled = block.canHide,
                modifier = Modifier.padding(start = 4.dp, end = 6.dp).testTag("ver_${block.code}"),
                colors = SwitchDefaults.colors(checkedTrackColor = Color.White.copy(0.9f), checkedThumbColor = Color.Black)
            )
        }
    }
}
