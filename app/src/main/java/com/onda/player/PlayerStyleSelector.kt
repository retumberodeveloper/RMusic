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

/**
 * Logica pura (sin Compose) del selector de estilos del reproductor, para poder probarla sin telefono.
 *
 * Los estilos se guardan en AppSettings.playerArtworkLayout con sus codigos internos de siempre (3, 1, 2, 0).
 * El selector los muestra en este ORDEN VISUAL, que es el mismo que ya usa Ajustes: RMusic 1, Tocadiscos, Simple, RMusic 2.
 */
internal object PlayerStyleSelector {
    /** Codigo interno de cada estilo, en orden visual. */
    val CODES = intArrayOf(3, 1, 2, 0)
    val NAMES = arrayOf("RMusic 1", "Tocadiscos", "Simple", "RMusic 2")

    val COUNT: Int get() = CODES.size

    /** Posicion visual (0..3) de un codigo interno. Un codigo desconocido cae en el primero, nunca revienta. */
    fun indexOfCode(code: Int): Int = CODES.indexOf(code).let { if (it < 0) 0 else it }

    fun codeAt(index: Int): Int = CODES[index.coerceIn(0, COUNT - 1)]

    fun nameAt(index: Int): String = NAMES[index.coerceIn(0, COUNT - 1)]

    /**
     * Que tarjeta esta centrada cuando el carrusel esta en [offsetPx] (positivo = se arrastro hacia la derecha,
     * o sea se ve la tarjeta anterior). [stridePx] es el ancho de una tarjeta mas su separacion.
     * Siempre devuelve un indice valido.
     */
    fun centeredIndex(startIndex: Int, offsetPx: Float, stridePx: Float): Int {
        if (stridePx <= 0f || offsetPx.isNaN()) return startIndex.coerceIn(0, COUNT - 1)
        val moved = -offsetPx / stridePx
        return (startIndex + Math.round(moved)).coerceIn(0, COUNT - 1)
    }

    /**
     * El desplazamiento que se permite: se puede arrastrar un poco mas alla de los extremos (con resistencia) pero no
     * hasta perder de vista todas las tarjetas.
     */
    fun clampOffset(startIndex: Int, offsetPx: Float, stridePx: Float): Float {
        if (stridePx <= 0f || offsetPx.isNaN()) return 0f
        val maxRight = startIndex * stridePx            // hacia la derecha se ven las anteriores
        val maxLeft = -(COUNT - 1 - startIndex) * stridePx
        val slack = stridePx * 0.25f
        return when {
            offsetPx > maxRight -> maxRight + rubber(offsetPx - maxRight, slack)
            offsetPx < maxLeft -> maxLeft - rubber(maxLeft - offsetPx, slack)
            else -> offsetPx
        }
    }

    /** Resistencia elastica: crece al principio y se frena, nunca pasa de [limit]. */
    internal fun rubber(over: Float, limit: Float): Float {
        if (over <= 0f || limit <= 0f) return 0f
        return limit * (1f - 1f / (over / limit + 1f))
    }

    /**
     * Al soltar: hacia que tarjeta se asienta el carrusel. Un empujon rapido ([velocityPxPerSec]) salta a la vecina aunque
     * el arrastre haya sido corto; si no, gana la mas cercana.
     */
    fun settleIndex(startIndex: Int, offsetPx: Float, velocityPxPerSec: Float, stridePx: Float, flingPxPerSec: Float = 900f): Int {
        val near = centeredIndex(startIndex, offsetPx, stridePx)
        if (stridePx <= 0f || velocityPxPerSec.isNaN() || kotlin.math.abs(velocityPxPerSec) < flingPxPerSec) return near
        // dedo hacia la derecha (velocidad positiva) = se quiere ver la tarjeta anterior (indice menor)
        val dir = if (velocityPxPerSec > 0f) -1 else 1
        // si el arrastre ya llego mas lejos en esa direccion, se respeta; si no, se da UN paso desde la tarjeta mas cercana
        val stepped = near + dir
        val target = if ((near - startIndex) * dir > 0) near else stepped
        return target.coerceIn(0, COUNT - 1)
    }

    /** Offset (px) que deja centrada la tarjeta [index] partiendo de [startIndex]. */
    fun offsetFor(startIndex: Int, index: Int, stridePx: Float): Float = -(index - startIndex) * stridePx

    /** Margen de movimiento que tolera un mantener presionado: el del sistema, pero nunca menos de 16 dp (un dedo real tiembla). */
    fun holdSlopPx(touchSlopPx: Float, density: Float): Float = maxOf(touchSlopPx * 1.5f, 16f * density)

    /** ¿Cuenta como "mantener"? Pasaron al menos [holdMs] y el dedo se movio menos que [slopPx]. */
    fun isHold(elapsedMs: Long, movedPx: Float, holdMs: Long = 450L, slopPx: Float): Boolean = elapsedMs >= holdMs && movedPx <= slopPx

    /** Vibracion creciente: amplitud (1..255) del paso [i] de [steps], suave al principio y fuerte al final. */
    fun rampAmplitude(i: Int, steps: Int): Int {
        if (steps <= 0) return 1
        val t = (i.coerceIn(0, steps - 1) + 1f) / steps
        return (12 + 243 * t * t).toInt().coerceIn(1, 255)
    }
}
