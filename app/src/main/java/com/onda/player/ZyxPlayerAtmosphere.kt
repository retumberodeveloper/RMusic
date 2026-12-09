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

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.rotate
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Adaptación nativa y ligera de temas ambientales descritos por ZYX.
 * No usa su runtime React Native/Expo, Liquid Glass, desenfoques adicionales ni recursos remotos.
 * El efecto se limita a trazos Canvas y solo avanza mientras la animación global está activada.
 */
@Composable
fun ZyxPlayerAtmosphere(theme: Int, modifier: Modifier = Modifier) {
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(theme, AppSettings.motion) {
        if (theme !in 1..7 || !AppSettings.motion) {
            phase = 0f
            return@LaunchedEffect
        }
        while (true) {
            phase = (phase + 0.006f) % 1f
            delay(90L)
        }
    }

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val p = if (AppSettings.motion) phase else 0.28f
        val unit = minOf(w, h)
        when (theme) {
            // Humo: nubes radiales lentas, con tonos fríos y baja opacidad.
            1 -> {
                val colors = listOf(Color(0xFF8C83B8), Color(0xFF7197A8), Color(0xFF8C9CA8), Color(0xFF8D7399))
                for (i in 0 until 5) {
                    val x = w * (0.16f + i * 0.18f) + sin((p + i * 0.17f) * 2f * PI).toFloat() * w * 0.045f
                    val y = h * (0.56f + (i % 2) * 0.16f) + cos((p + i * 0.21f) * 2f * PI).toFloat() * h * 0.035f
                    val radius = unit * (0.22f + (i % 3) * 0.035f)
                    drawCircle(
                        Brush.radialGradient(listOf(colors[i % colors.size].copy(alpha = 0.20f), colors[i % colors.size].copy(alpha = 0.05f), Color.Transparent), Offset(x, y), radius),
                        radius, Offset(x, y)
                    )
                }
            }
            // Nieve: copos discretos, sin imágenes ni partículas pesadas.
            2 -> for (i in 0 until 42) {
                val x = w * (((i * 0.618f) % 1f) + sin(p * 2f * PI + i).toFloat() * 0.012f).coerceIn(0f, 1f)
                val y = h * ((i * 0.173f + p * (0.10f + (i % 4) * 0.018f)) % 1f)
                val r = (1.2f + (i % 4) * 0.55f).dp.toPx()
                drawCircle(Color(0xFFDDEBFA).copy(alpha = 0.16f + (i % 3) * 0.05f), r, Offset(x, y))
            }
            // Sakura: pétalos pequeños con caída lenta.
            3 -> for (i in 0 until 24) {
                val x = w * ((i * 0.271f + sin(p * 2f * PI + i * 0.6f).toFloat() * 0.035f + 1f) % 1f)
                val y = h * ((i * 0.137f + p * (0.07f + (i % 3) * 0.018f)) % 1f)
                val ww = unit * (0.010f + (i % 3) * 0.0025f)
                val hh = ww * 0.55f
                rotate((i * 29f + p * 65f) % 360f, Offset(x, y)) {
                    drawOval(Color(0xFFF3B9C8).copy(alpha = 0.12f + (i % 4) * 0.035f), Offset(x - ww, y - hh), Size(ww * 2f, hh * 2f))
                }
            }
            // Aurora: tres velos curvos de bajo contraste.
            4 -> for (i in 0 until 3) {
                val path = Path().apply {
                    val y = h * (0.55f + i * 0.12f)
                    moveTo(-w * 0.05f, y)
                    cubicTo(w * 0.22f, y - h * (0.22f + p * 0.025f), w * 0.58f, y + h * 0.20f, w * 1.05f, y - h * 0.04f)
                    lineTo(w * 1.05f, y + h * 0.12f)
                    cubicTo(w * 0.58f, y + h * 0.32f, w * 0.22f, y - h * 0.07f, -w * 0.05f, y + h * 0.17f)
                    close()
                }
                drawPath(
                    path,
                    Brush.verticalGradient(listOf(Color(0xFF63C7A4).copy(alpha = 0.08f), Color(0xFF7E78D8).copy(alpha = 0.04f), Color.Transparent), startY = h * 0.35f, endY = h * 0.92f)
                )
            }
            // Lluvia: trazos cortos, finos y separados.
            5 -> for (i in 0 until 38) {
                val x = w * ((i * 0.317f) % 1f)
                val y = h * ((i * 0.193f + p * 0.20f) % 1f)
                drawLine(Color(0xFFB7D6E9).copy(alpha = 0.10f + (i % 3) * 0.025f), Offset(x, y), Offset(x - unit * 0.006f, y + unit * 0.025f), unit * 0.0018f)
            }
            // Neón: aros tenues cerca del borde inferior.
            6 -> {
                val center = Offset(w * 0.5f, h * 0.74f)
                for (i in 0 until 6) {
                    val radius = unit * (0.18f + i * 0.045f)
                    drawCircle(Color(0xFF7B9EFF).copy(alpha = 0.035f + (i % 2) * 0.018f), radius, center, style = Stroke(width = unit * 0.0022f))
                }
                drawCircle(Color(0xFFB58CFF).copy(alpha = 0.08f), unit * 0.15f, center, style = Stroke(width = unit * 0.004f))
            }
            // Estrellas: puntos y pequeños destellos estáticos con desplazamiento mínimo.
            7 -> for (i in 0 until 48) {
                val x = w * ((i * 0.618f) % 1f)
                val y = h * ((i * 0.381f) % 1f)
                val twinkle = 0.10f + 0.08f * (0.5f + 0.5f * sin(p * 2f * PI + i * 0.7f).toFloat())
                val r = unit * (0.0014f + (i % 3) * 0.0006f)
                drawCircle(Color.White.copy(alpha = twinkle), r, Offset(x, y))
                if (i % 8 == 0) {
                    drawLine(Color.White.copy(alpha = twinkle * 0.55f), Offset(x - r * 4, y), Offset(x + r * 4, y), r * 0.55f)
                    drawLine(Color.White.copy(alpha = twinkle * 0.55f), Offset(x, y - r * 4), Offset(x, y + r * 4), r * 0.55f)
                }
            }
        }
    }
}

