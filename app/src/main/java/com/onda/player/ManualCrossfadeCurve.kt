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

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Curva de potencia constante para los cambios manuales entre los dos decks. */
internal data class CrossfadeGains(val outgoing: Float, val incoming: Float)

internal object ManualCrossfadeCurve {
    fun at(progress: Float): CrossfadeGains {
        val p = progress.coerceIn(0f, 1f) * (PI.toFloat() / 2f)
        return CrossfadeGains(
            outgoing = cos(p).coerceIn(0f, 1f),
            incoming = sin(p).coerceIn(0f, 1f),
        )
    }
}
