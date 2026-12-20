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
 * Idioma de la app.
 *
 * La interfaz está escrita en español dentro del código, así que cada texto se escribe con [t]:
 * `t("Biblioteca", "Library")`. Al cambiar el idioma, todas las pantallas se vuelven a componer y
 * leen el valor nuevo, de modo que la app entera cambia de idioma sin reiniciarse.
 */
object Idioma {
    /** Idiomas ofrecidos: código ISO y nombre tal como se muestra en Ajustes. */
    val disponibles: List<Pair<String, String>> = listOf(
        "es" to "Español",
        "en" to "English",
    )

    var actual by mutableStateOf("es"); private set

    fun cargar() { actual = AppSettings.idioma.ifBlank { "es" } }

    fun set(codigo: String) {
        val limpio = if (disponibles.any { it.first == codigo }) codigo else "es"
        actual = limpio
        AppSettings.setIdiomaApp(limpio)
    }

    val ingles: Boolean get() = actual == "en"

    fun nombre(codigo: String = actual): String = disponibles.firstOrNull { it.first == codigo }?.second ?: "Español"
}

/** Texto en el idioma elegido: `t("Ajustes", "Settings")`. */
fun t(es: String, en: String): String = if (Idioma.ingles) en else es
