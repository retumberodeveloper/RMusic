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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** En que punto va la separacion de una cancion. */
sealed interface SeparationPhase {
    /** No hay ningun trabajo. */
    data object Idle : SeparationPhase
    /** En marcha: [progress] va de 0 a 1 y [message] es lo que se muestra debajo de la barra. */
    data class Running(val progress: Float, val message: String) : SeparationPhase
    /** Terminada: las dos pistas ya estan guardadas. */
    data class Done(val vocalUri: Uri, val instrumentalUri: Uri) : SeparationPhase
    /** Fallo o cancelacion con un mensaje que la persona entienda. */
    data class Failed(val message: String) : SeparationPhase
}

/** Un trabajo de separacion: de que cancion es y como va. */
data class SeparationJob(val trackId: Long, val title: String, val artist: String, val phase: SeparationPhase)

/**
 * Estado unico de la separacion, compartido entre la pantalla y el servicio en segundo plano.
 *
 * Vive fuera de cualquier pantalla a proposito: asi, al salir de la hoja o cambiar de cancion el trabajo sigue
 * y al volver se ve su progreso real en vez de empezar de nuevo. Solo se separa una cancion a la vez.
 */
object SeparationState {
    var job by mutableStateOf<SeparationJob?>(null)
        private set

    /** true mientras hay un trabajo en marcha. */
    val isRunning: Boolean get() = job?.phase is SeparationPhase.Running

    /** El trabajo de esta cancion, o null si lo que hay es de otra. */
    fun jobFor(trackId: Long): SeparationJob? = job?.takeIf { it.trackId == trackId }

    /** Arranca un trabajo nuevo. Devuelve false (sin cambiar nada) si ya hay uno en marcha. */
    fun begin(trackId: Long, title: String, artist: String): Boolean {
        if (isRunning) return false
        job = SeparationJob(trackId, title, artist, SeparationPhase.Running(0f, "Preparando…"))
        return true
    }

    /** Actualiza el progreso. Se ignora si no hay un trabajo en marcha (por ejemplo, llega tarde tras cancelar). */
    fun progress(value: Float, message: String) {
        val current = job ?: return
        if (current.phase !is SeparationPhase.Running) return
        job = current.copy(phase = SeparationPhase.Running(value.coerceIn(0f, 1f), message))
    }

    fun finish(vocalUri: Uri, instrumentalUri: Uri) {
        val current = job ?: return
        job = current.copy(phase = SeparationPhase.Done(vocalUri, instrumentalUri))
    }

    fun fail(message: String) {
        val current = job ?: return
        job = current.copy(phase = SeparationPhase.Failed(message))
    }

    /** Quita el trabajo de la pantalla: al descartar un resultado o un error ya visto. */
    fun clear() { job = null }

    /** Solo para pruebas: deja el estado como recien abierta la app. */
    internal fun resetForTest() { job = null }
}
