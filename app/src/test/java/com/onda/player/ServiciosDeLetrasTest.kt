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
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Hasta 20 servicios de letras, todos con nombre, descripción y orden guardable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServiciosDeLetrasTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun hayVeinteServiciosYSinRepetidos() {
        val ids = LyricsProvider.values().map { it.id }
        assertEquals("se ofrecen hasta 20 servicios", 20, ids.size)
        assertEquals("ningún identificador repetido", ids.size, ids.distinct().size)
    }

    @Test fun todosSePuedenExplicarEnAjustes() {
        LyricsProvider.values().forEach { p ->
            assertTrue("${p.id} sin nombre", p.label.isNotBlank())
            assertTrue("${p.id} sin descripción", p.description.isNotBlank())
            assertTrue("${p.id} sin sitio", p.homepage.isNotBlank())
        }
    }

    @Test fun elOrdenGuardadoIncluyeLosNuevos() {
        val orden = AppSettings.lyricsProviders()
        assertEquals("con todo activado se prueban los 20", 20, orden.size)
        assertEquals("el orden empieza por la primera fuente", LyricsProvider.BINI, orden.first())
    }

    @Test fun sePuedeApagarYVolverAEncenderUnServicio() {
        val objetivo = LyricsProvider.GENIUS
        AppSettings.setLyricsEnabled(objetivo.id, false)
        assertFalse("apagado no aparece", AppSettings.lyricsProviders().contains(objetivo))
        AppSettings.setLyricsEnabled(objetivo.id, true)
        assertTrue("encendido vuelve a la lista", AppSettings.lyricsProviders().contains(objetivo))
    }

    @Test fun elOrdenElegidoSeRespeta() {
        AppSettings.setLyricsOrder(listOf("lrclib", "lyrics_ovh", "bini"))
        val orden = AppSettings.lyricsProviders()
        assertEquals(LyricsProvider.LRCLIB, orden[0])
        assertEquals(LyricsProvider.LYRICS_OVH, orden[1])
        assertEquals(LyricsProvider.BINI, orden[2])
        assertEquals("el resto sigue detrás", 20, orden.size)
        AppSettings.setLyricsOrder(LyricsProvider.values().map { it.id })
    }
}
