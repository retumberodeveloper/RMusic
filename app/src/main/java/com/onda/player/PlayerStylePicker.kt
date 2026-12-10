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

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Vibracion que sube de suave a fuerte (la usa el mantener presionado). Si el motor no controla amplitud, un solo toque corto. */
internal fun Context.playHoldRamp(totalMs: Long = 110L) {
    val v: Vibrator = (if (Build.VERSION.SDK_INT >= 31) (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)) ?: return
    if (!v.hasVibrator()) return
    runCatching {
        if (Build.VERSION.SDK_INT >= 26 && v.hasAmplitudeControl()) {
            val steps = 8
            val timings = LongArray(steps) { totalMs / steps }
            val amps = IntArray(steps) { PlayerStyleSelector.rampAmplitude(it, steps) }
            v.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
        } else @Suppress("DEPRECATION") v.vibrate(28L)
    }
}

/**
 * Detecta "mantener presionado". Decide SOLO por tiempo y por cuanto se movio el dedo, sin mirar si otro detector (arrastre
 * para cambiar de cancion o para cerrar) ya consumio el toque: esos detectores consumen el evento en cuanto lo ven, y esperar
 * a que nadie lo consuma hacia que en un telefono real nunca se abriera. Observa en la fase Initial para ver el toque antes
 * que los hijos, y NO consume nada, asi que los botones, la barra y el deslizar la portada siguen funcionando igual.
 * El margen de movimiento es mas tolerante que touchSlop: un dedo real tiembla.
 */
internal fun Modifier.holdToOpenPicker(enabled: Boolean, holdMs: Long = 450L, onHold: () -> Unit): Modifier =
    if (!enabled) this else this.pointerInput(Unit) {
        val slop = PlayerStyleSelector.holdSlopPx(viewConfiguration.touchSlop, density)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val limit = down.uptimeMillis + holdMs
            while (true) {
                val now = currentEvent.changes.firstOrNull { it.id == down.id }?.uptimeMillis ?: down.uptimeMillis
                val remaining = limit - now
                if (remaining <= 0L) { onHold(); break }
                val ev = withTimeoutOrNull(remaining) { awaitPointerEvent(PointerEventPass.Initial) }
                if (ev == null) { onHold(); break }                                 // paso el tiempo con el dedo casi quieto
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break         // el dedo desaparecio
                if (!c.pressed) break                                                 // lo solto antes de tiempo
                if (ev.changes.size > 1) break                                        // dos dedos: es un zoom o un gesto, no un mantener
                if ((c.position - down.position).getDistance() > slop) break          // se movio de verdad: es un arrastre
            }
        }
    }

/** Dibujo esquematico de cada estilo. Es ligero a proposito: no es el reproductor real, solo lo que lo distingue. */
@Composable
private fun StylePreview(index: Int, track: Track, selected: Boolean, modifier: Modifier = Modifier) {
    val code = PlayerStyleSelector.codeAt(index)
    Column(
        modifier.clip(RoundedCornerShape(26.dp)).background(Color(0xFF16171A)).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when (code) {
                1 -> Box(Modifier.fillMaxWidth(0.86f).aspectRatio1(), contentAlignment = Alignment.Center) {      // tocadiscos
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension / 2f; val c = Offset(size.width / 2f, size.height / 2f)
                        drawCircle(Brush.radialGradient(listOf(Color(0xFF45464A), Color(0xFF18191C), Color(0xFF050506)), c, r), r, c)
                        for (g in 1..6) drawCircle(Color.White.copy(0.08f), r * (0.55f + g * 0.07f), c, style = Stroke(1f))
                    }
                    Cover(track, Modifier.fillMaxWidth(0.47f).aspectRatio1().clip(CircleShape), CircleShape)
                }
                2 -> Cover(track, Modifier.fillMaxWidth(0.72f).aspectRatio1().clip(RoundedCornerShape(18.dp)), RoundedCornerShape(18.dp))   // simple
                3 -> Cover(track, Modifier.fillMaxWidth(0.88f).aspectRatio1().clip(RoundedCornerShape(10.dp)), RoundedCornerShape(10.dp))  // RMusic 1
                else -> Cover(track, Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)), RoundedCornerShape(16.dp))                    // RMusic 2: portada grande
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth(0.9f).height(4.dp).clip(CircleShape).background(Color.White.copy(0.22f))) {
            Box(Modifier.fillMaxWidth(0.4f).fillMaxHeight().background(Color.White))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(Color.White.copy(0.5f)))
            Box(Modifier.size(22.dp).clip(CircleShape).background(Color.White))
            Box(Modifier.size(14.dp).clip(CircleShape).background(Color.White.copy(0.5f)))
        }
    }
}

private fun Modifier.aspectRatio1(): Modifier = this.then(Modifier.aspectRatio(1f))

/**
 * Selector a pantalla completa: tarjetas de los estilos en un carrusel. Se desliza para ver los demas; al tocar una tarjeta o
 * pulsar Listo se aplica. Tocar fuera / retroceso cierra sin cambiar nada. [onPick] recibe el codigo interno del estilo.
 */
@Composable
internal fun PlayerStylePicker(track: Track, currentCode: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, onEditBlocks: (() -> Unit)? = null) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val start = remember { PlayerStyleSelector.indexOfCode(currentCode) }
    var centered by remember { mutableIntStateOf(start) }
    val offset = remember { Animatable(0f) }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, if (AppSettings.motion) tween(Motion.playerMorphMillis().coerceAtLeast(1), easing = FastOutSlowInEasing) else tween(1)) }

    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer { alpha = enter.value }.background(Color.Black.copy(alpha = 0.78f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
    ) {
        val cardW = this.maxWidth * 0.62f
        val cardH = this.maxHeight * 0.58f
        val gap = 18.dp
        val stride = with(density) { (cardW + gap).toPx() }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(this@BoxWithConstraints.maxHeight * 0.09f))
            Text("Estilo del reproductor", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("Desliza y toca el que quieras", color = Color.White.copy(0.65f), fontSize = 13.sp)
            Spacer(Modifier.height(18.dp))
            Box(
                Modifier.fillMaxWidth().height(cardH + 12.dp).pointerInput(stride) {
                    val tracker = VelocityTracker()
                    detectHorizontalDragGestures(
                        onDragStart = { tracker.resetTracking() },
                        onHorizontalDrag = { c, d ->
                            c.consume(); tracker.addPosition(c.uptimeMillis, c.position)
                            val next = PlayerStyleSelector.clampOffset(start, offset.value + d, stride)
                            scope.launch { offset.snapTo(next) }
                            val idx = PlayerStyleSelector.centeredIndex(start, next, stride)
                            if (idx != centered) { centered = idx; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        },
                        onDragEnd = {
                            val v = tracker.calculateVelocity().x
                            val dest = PlayerStyleSelector.settleIndex(start, offset.value, v, stride)
                            centered = dest
                            scope.launch { offset.animateTo(PlayerStyleSelector.offsetFor(start, dest, stride), if (AppSettings.motion) Motion.spatial() else tween(1)) }
                        },
                        onDragCancel = {
                            scope.launch { offset.animateTo(PlayerStyleSelector.offsetFor(start, centered, stride), if (AppSettings.motion) Motion.spatial() else tween(1)) }
                        },
                    )
                },
                contentAlignment = Alignment.Center
            ) {
                for (i in 0 until PlayerStyleSelector.COUNT) {
                    val dx = (i - start) * stride + offset.value
                    val dist = kotlin.math.abs(dx) / stride
                    val sc = (1f - 0.12f * dist).coerceIn(0.8f, 1f)
                    Box(
                        Modifier.width(cardW).height(cardH)
                            .graphicsLayer {
                                translationX = dx; scaleX = sc * (0.9f + 0.1f * enter.value); scaleY = sc * (0.9f + 0.1f * enter.value)
                                alpha = (1f - 0.45f * dist).coerceIn(0.35f, 1f)
                            }
                            .softClick(RoundedCornerShape(26.dp)) { centered = i; onPick(PlayerStyleSelector.codeAt(i)) }
                    ) {
                        StylePreview(i, track, i == centered, Modifier.fillMaxSize())
                        if (PlayerStyleSelector.codeAt(i) == currentCode) {
                            Box(Modifier.align(Alignment.TopEnd).padding(12.dp).clip(CircleShape).background(Color.White).padding(horizontal = 9.dp, vertical = 3.dp)) {
                                Text("Actual", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(PlayerStyleSelector.nameAt(centered), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(7.dp)) {
                for (i in 0 until PlayerStyleSelector.COUNT) Box(Modifier.size(if (i == centered) 8.dp else 6.dp).clip(CircleShape).background(Color.White.copy(if (i == centered) 1f else 0.35f)))
            }
            if (onEditBlocks != null) {
                Spacer(Modifier.height(18.dp))
                Box(
                    Modifier.clip(CircleShape).background(Color.White.copy(0.14f))
                        .softClick(CircleShape) { onEditBlocks() }
                        .padding(horizontal = 20.dp, vertical = 11.dp)
                        .testTag("editar_botones"),
                    contentAlignment = Alignment.Center
                ) { Text("Editar botones", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}
