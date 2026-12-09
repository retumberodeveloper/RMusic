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

import kotlin.math.roundToInt
/** Cálculos puros compartidos por el editor MatchMix y su motor de mezcla. */
internal object MatchMixMath {
    /** Convierte el control visual a pasos exactos de medio segundo (0.5–20 s). */
    fun snapDurationMs(seconds: Float): Int {
        val safeSeconds = seconds.takeIf { it.isFinite() } ?: 6f
        return (safeSeconds * 2f).roundToInt().coerceIn(1, 40) * 500
    }

    /** Duración estimada en 4/4 para N compases según el tempo medio disponible. */
    fun durationForBars(bpmA: Int?, bpmB: Int?, bars: Int): Long? {
        if (bars !in 1..16) return null
        val tempos = listOfNotNull(bpmA, bpmB).filter { it in 60..180 }
        if (tempos.isEmpty()) return null
        return (bars * 4.0 * 60_000.0 / tempos.average()).toLong().coerceIn(1_500L, 24_000L)
    }

    /** La mezcla armada solo se dispara cuando A es la pista activa y alcanza el punto indicado. */
    fun shouldTriggerArmedMix(
        isPlaying: Boolean,
        currentMediaId: String?,
        outgoingMediaId: String,
        positionMs: Long,
        triggerAtMs: Long,
    ): Boolean = isPlaying && currentMediaId == outgoingMediaId && positionMs >= triggerAtMs

    /** Convierte la posición horizontal de un marcador del waveform en tiempo real de la pista. */
    fun positionForWaveformDrag(fraction: Float, trackDurationMs: Long): Long {
        val safeDuration = trackDurationMs.coerceAtLeast(500L)
        val safeFraction = fraction.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val latestStart = (safeDuration - 500L).coerceAtLeast(0L)
        return (safeFraction * latestStart.toFloat()).toLong().coerceIn(0L, latestStart)
    }

    /** Nunca permite que la transición exceda el audio disponible después de ambos puntos. */
    fun safeDuration(requestedMs: Long, outgoingRemainingMs: Long, incomingRemainingMs: Long): Long? {
        if (requestedMs < 500L) return null
        val available = minOf(outgoingRemainingMs, incomingRemainingMs)
        if (available < 500L) return null
        return minOf(requestedMs, available, 60_000L)
    }
}
