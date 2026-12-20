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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Si la app está a la vista o en segundo plano.
 *
 * Con la app en segundo plano solo debe sonar la música: nada de rellenar miniaturas, medir archivos ni calcular
 * espectros. Todo lo que es "trabajo de pantalla" consulta este valor antes de arrancar.
 */
object AppForeground {
    @Volatile
    var isForeground: Boolean = true
        private set

    /** Para que la interfaz se entere del cambio (por ejemplo, para reanudar lo que estaba esperando). */
    var revision by mutableStateOf(0)
        private set

    fun set(foreground: Boolean) {
        if (isForeground == foreground) return
        isForeground = foreground
        revision++
        // Sin pantalla no hace falta el espectro: el procesador deja de calcular la FFT.
        Viz.paused = !foreground
    }
}
