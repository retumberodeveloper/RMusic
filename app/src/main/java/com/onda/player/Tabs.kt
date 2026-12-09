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

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * Pestañas animadas (la animación del video):
 *  - la pestaña activa se agranda y se pone en blanco con un resorte; las demás quedan pequeñas y grises;
 *  - la barra blanca de abajo se DESLIZA y se ESTIRA hasta la pestaña nueva: el borde que va delante corre más rápido que el de atrás;
 *  - la fila se desplaza sola para dejar la pestaña activa en el centro;
 *  - al tocar cada pestaña se encoge un poco (sin ripple rectangular).
 */
@Composable
fun ElasticTabs(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    val n = tabs.size
    val lefts = remember(n) { FloatArray(n) }       // x del texto de cada pestaña dentro del contenido (px)
    val widths = remember(n) { FloatArray(n) }      // ancho del texto (px, sin la escala)
    var measured by remember(n) { mutableIntStateOf(0) }   // sube cada vez que cambia alguna medida
    var viewport by remember { mutableIntStateOf(0) }
    val left = remember { Animatable(0f) }          // borde izquierdo de la barra
    val right = remember { Animatable(0f) }         // borde derecho de la barra
    var placed by remember { mutableStateOf(false) }
    val padPx = with(LocalDensity.current) { 14.dp.toPx() }
    val grow = 1.22f
    val barColor = Fg
    val barH = with(LocalDensity.current) { 3.5.dp.toPx() }

    // La barra se desliza y se estira: sin animaciones del sistema, salta directa.
    LaunchedEffect(selected, measured) {
        if (selected !in 0 until n || widths[selected] <= 0f) return@LaunchedEffect
        val w = widths[selected] * grow
        val cx = lefts[selected] + widths[selected] / 2f
        val l = cx - w / 2f
        val r = cx + w / 2f
        if (!placed || !Motion.on) {
            left.snapTo(l); right.snapTo(r); placed = true
        } else {
            val forward = l > left.value
            val lead = spring<Float>(dampingRatio = 0.78f, stiffness = 560f)
            val trail = spring<Float>(dampingRatio = 0.92f, stiffness = 200f)
            launch2({ left.animateTo(l, if (forward) trail else lead) }, { right.animateTo(r, if (forward) lead else trail) })
        }
    }
    // La fila se desplaza para centrar la pestaña activa.
    LaunchedEffect(selected, measured, viewport) {
        if (selected !in 0 until n || widths[selected] <= 0f || viewport <= 0) return@LaunchedEffect
        val center = lefts[selected] + widths[selected] / 2f
        val target = (center - viewport / 2f).toInt().coerceIn(0, scroll.maxValue)
        if (Motion.on) scroll.animateScrollTo(target, Motion.tune(0.9f, 300f)) else scroll.scrollTo(target)
    }

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().onSizeChanged { viewport = it.width }
                .horizontalScroll(scroll)
                .drawBehind {
                    if (right.value > left.value) drawRoundRect(
                        barColor, Offset(left.value, size.height - barH), Size(right.value - left.value, barH), CornerRadius(barH, barH)
                    )
                }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { i, label ->
                val on = i == selected
                val color by animateColorAsState(if (on) Fg else Tx2, if (Motion.on) Motion.effects() else snap(), label = "pestañaColor")
                val sc by animateFloatAsState(if (on) grow else 1f, if (Motion.on) Motion.tune(0.62f, 520f) else snap(), label = "pestañaEscala")
                Box(
                    Modifier
                        .onGloballyPositioned { c ->
                            val nl = c.positionInParent().x + padPx
                            val nw = c.size.width - 2 * padPx
                            if (abs(lefts[i] - nl) > 0.5f || abs(widths[i] - nw) > 0.5f) { lefts[i] = nl; widths[i] = nw; measured++ }
                        }
                        .softClick(RoundedCornerShape(18.dp), highlight = Fg.copy(alpha = 0.10f), scale = 0.94f) { onSelect(i) }
                        .padding(horizontal = 14.dp, vertical = 13.dp)
                ) {
                    Text(
                        label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, color = color,
                        modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc }
                    )
                }
            }
        }
        HorizontalDivider(color = Fg.copy(0.08f))
    }
}

/** Lanza dos animaciones a la vez y espera a que acaben las dos (dentro de un LaunchedEffect). */
private suspend fun launch2(a: suspend () -> Unit, b: suspend () -> Unit) = kotlinx.coroutines.coroutineScope {
    launch { a() }
    launch { b() }
}
