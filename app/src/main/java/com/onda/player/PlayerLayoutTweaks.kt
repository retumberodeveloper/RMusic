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
 * Posicion del bloque de controles del reproductor (barra de progreso, controles, volumen y botones).
 * Es matematica pura (sin Compose) para poder probar los limites sin un telefono.
 *
 * [shift] va de -1 (todo el bloque sube al maximo) a +1 (baja al maximo). Con 0 el reproductor queda EXACTAMENTE
 * como era antes de existir esta opcion, para que activarla nunca cambie nada por si sola.
 */
internal object PlayerLayoutTweaks {
    const val MIN_SHIFT = -1f
    const val MAX_SHIFT = 1f

    /** Lo que se puede subir el bloque: nunca mas de esto, o taparia el titulo y la cabecera. */
    const val MAX_UP_DP = 96f
    /** Lo que se puede bajar el bloque: poco, porque debajo ya estan los botones y la barra del sistema. */
    const val MAX_DOWN_DP = 40f

    /** La caratula nunca baja de esta fraccion del alto (no desaparece) ni sube de la otra (no tapa los controles). */
    const val MIN_COVER_FRACTION = 0.30f
    const val MAX_COVER_FRACTION = 0.66f

    fun clamp(shift: Float): Float = if (shift.isNaN()) 0f else shift.coerceIn(MIN_SHIFT, MAX_SHIFT)

    /** Cuantos dp se desplaza el bloque en vertical (negativo = hacia arriba). */
    fun offsetDp(shift: Float): Float {
        val s = clamp(shift)
        return if (s < 0f) s * MAX_UP_DP else s * MAX_DOWN_DP
    }

    /**
     * Fraccion del alto que ocupa la caratula. [base] es la de siempre (0.46 o 0.56 segun el estilo). Si el bloque sube,
     * la caratula pierde exactamente el alto que el bloque gano, y si baja, lo gana. Con shift = 0 devuelve [base] tal cual.
     *
     * [screenHeightDp] es el alto de la zona del reproductor: se usa para convertir los dp del desplazamiento en fraccion.
     */
    fun coverFraction(base: Float, shift: Float, screenHeightDp: Float): Float {
        if (screenHeightDp <= 0f) return base
        val moved = offsetDp(shift) / screenHeightDp   // offset negativo = bloque arriba = caratula mas chica
        // los limites nunca deben empeorar un valor base que ya esta fuera de rango
        val lo = minOf(MIN_COVER_FRACTION, base); val hi = maxOf(MAX_COVER_FRACTION, base)
        return (base + moved).coerceIn(lo, hi)
    }

    /** Convierte un arrastre vertical (px) en un nuevo shift. Arrastrar hacia arriba sube el bloque. */
    fun shiftAfterDrag(current: Float, dragPx: Float, density: Float): Float {
        if (density <= 0f) return clamp(current)
        val dragDp = dragPx / density
        val start = offsetDp(current)
        val target = (start + dragDp).coerceIn(-MAX_UP_DP, MAX_DOWN_DP)
        return clamp(if (target < 0f) target / MAX_UP_DP else target / MAX_DOWN_DP)
    }

    /** ¿Ya esta en la posicion de siempre? (se usa para ocultar el boton Restablecer). */
    fun isDefault(shift: Float): Boolean = kotlin.math.abs(clamp(shift)) < 0.005f
}
