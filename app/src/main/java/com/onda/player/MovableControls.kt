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
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.launch

/**
 * Hace que un bloque se pueda mover en vertical manteniendo presionado y arrastrando.
 *
 * - [shift] es el valor vivo (-1 arriba ... 0 como siempre ... 1 abajo); lo mueve el gesto y lo lee quien dibuja la portada.
 * - [editing] se pone en true mientras el dedo esta sosteniendo el bloque (para darle un pequeno realce).
 * - [onCommit] se llama al soltar o cancelar, con el valor final, para guardarlo.
 *
 * Un toque normal o un arrastre sin mantener NO lo mueven: los botones y la barra de progreso de dentro siguen funcionando igual.
 */
@Composable
internal fun Modifier.movableControls(
    shift: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    editing: MutableState<Boolean>,
    onCommit: (Float) -> Unit,
): Modifier {
    val density = LocalDensity.current.density
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    return this
        .graphicsLayer {
            translationY = PlayerLayoutTweaks.offsetDp(shift.value) * this.density
            val lift = if (editing.value) 1.025f else 1f
            scaleX = lift; scaleY = lift
        }
        .pointerInput(Unit) {
            detectDragGesturesAfterLongPress(
                onDragStart = { editing.value = true; haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                onDrag = { change, drag ->
                    change.consume()
                    scope.launch { shift.snapTo(PlayerLayoutTweaks.shiftAfterDrag(shift.value, drag.y, density)) }
                },
                onDragEnd = { editing.value = false; onCommit(shift.value) },
                onDragCancel = { editing.value = false; onCommit(shift.value) },
            )
        }
}
