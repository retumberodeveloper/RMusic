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

import android.net.Uri
import kotlinx.coroutines.CancellationException

/** Lo que el trabajo necesita de fuera. Se pasa por parametro para poder probar el flujo sin Android ni el modelo real. */
internal interface SeparationSteps {
    fun hasInternet(): Boolean
    fun modelInstalled(): Boolean
    /** Descarga el modelo si falta. [onProgress] va de 0 a 1. */
    suspend fun ensureModel(onProgress: (Float) -> Unit)
    /** Separa y devuelve (voz, instrumental). [onProgress] va de 0 a 1 con un mensaje. */
    suspend fun separate(onProgress: (Float, String) -> Unit): Pair<Uri, Uri>
}

/** Resultado del trabajo, para quien lo lanza (el servicio) y para las pruebas. */
internal enum class SeparationOutcome { Done, Failed, Cancelled, Busy }

internal const val MODEL_SHARE = 0.15f   // la descarga ocupa el primer 15 % de la barra; la separacion, el resto

/**
 * El trabajo completo de separar una cancion, de principio a fin, informando a [SeparationState].
 * No toca la pantalla: la pantalla solo mira el estado. Por eso sigue funcionando aunque la pantalla se cierre.
 */
internal suspend fun runSeparation(trackId: Long, title: String, artist: String, steps: SeparationSteps): SeparationOutcome {
    if (!SeparationState.begin(trackId, title, artist)) return SeparationOutcome.Busy
    try {
        if (!steps.modelInstalled() && !steps.hasInternet()) {
            SeparationState.fail("Sin conexión a internet. Conéctate a una red para descargar el modelo (solo hace falta una vez).")
            return SeparationOutcome.Failed
        }
        steps.ensureModel { value ->
            SeparationState.progress(value * MODEL_SHARE, "Descargando modelo… ${(value * 100).toInt()}%")
        }
        val (voice, instrumental) = steps.separate { value, message ->
            SeparationState.progress(MODEL_SHARE + value * (1f - MODEL_SHARE), message)
        }
        SeparationState.finish(voice, instrumental)
        return SeparationOutcome.Done
    } catch (t: CancellationException) {
        SeparationState.fail("Cancelado.")
        throw t
    } catch (t: Throwable) {
        SeparationState.fail(t.message ?: "No se pudo separar esta canción.")
        return SeparationOutcome.Failed
    }
}
