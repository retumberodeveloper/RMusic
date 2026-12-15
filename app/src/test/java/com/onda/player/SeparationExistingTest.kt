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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeparationExistingTest {
    private val dur = 215_000L
    private fun stem(name: String, size: Long = 40_000_000L, duration: Long = dur, id: Int = 1) =
        StoredStem(name, id.toLong(), size, duration)

    @Test fun losNombresDeGuardadoYBusquedaSonLosMismos() {
        assertEquals("Mi cancion_Voz.wav", vocalStemName("Mi cancion"))
        assertEquals("Mi cancion_Instrumental.wav", instrumentalStemName("Mi cancion"))
        // Caracteres que Android no admite en un nombre se quitan igual al guardar y al buscar.
        assertEquals("ACDC Highway_Voz.wav", vocalStemName("AC/DC: Highway?"))
        assertEquals("Cancion_Voz.wav", vocalStemName("???"))
        assertEquals(60, stemBaseName("x".repeat(200)).length)
    }

    @Test fun conLasDosPistasCorrectas_laCancionYaEstaSeparada() {
        val r = pickExistingStems(listOf(stem("Tema_Voz.wav", id = 1), stem("Tema_Instrumental.wav", id = 2)), "Tema", dur)
        assertNotNull(r)
        assertEquals(ExistingStemIds(1L, 2L), r)
    }

    @Test fun siFaltaUnaPista_noSeDaPorSeparada() {
        assertNull(pickExistingStems(listOf(stem("Tema_Voz.wav")), "Tema", dur))
        assertNull(pickExistingStems(listOf(stem("Tema_Instrumental.wav")), "Tema", dur))
        assertNull(pickExistingStems(emptyList(), "Tema", dur))
    }

    @Test fun unArchivoVacioOCortado_noCuenta() {
        assertNull(pickExistingStems(listOf(stem("Tema_Voz.wav", size = 0), stem("Tema_Instrumental.wav")), "Tema", dur))
        assertNull(pickExistingStems(listOf(stem("Tema_Voz.wav"), stem("Tema_Instrumental.wav", size = MIN_STEM_BYTES - 1)), "Tema", dur))
        assertNotNull(pickExistingStems(listOf(stem("Tema_Voz.wav", size = MIN_STEM_BYTES), stem("Tema_Instrumental.wav", size = MIN_STEM_BYTES)), "Tema", dur))
    }

    @Test fun dosCancionesConElMismoTitulo_noSeConfunden_porLaDuracion() {
        val otra = 180_000L
        assertNull(pickExistingStems(listOf(stem("Tema_Voz.wav", duration = otra), stem("Tema_Instrumental.wav", duration = otra)), "Tema", dur))
        // Si hay las dos versiones, elige la que coincide.
        val r = pickExistingStems(listOf(
            stem("Tema_Voz.wav", duration = otra, id = 1), stem("Tema_Instrumental.wav", duration = otra, id = 2),
            stem("Tema_Voz.wav", id = 3), stem("Tema_Instrumental.wav", id = 4)), "Tema", dur)
        assertEquals(ExistingStemIds(3L, 4L), r)
    }

    @Test fun laToleranciaDeDuracionEsDeSegundoYMedio() {
        assertTrue(isStemOf(stem("a_Voz.wav", duration = dur + STEM_DURATION_TOLERANCE_MS), "a_Voz.wav", dur))
        assertFalse(isStemOf(stem("a_Voz.wav", duration = dur + STEM_DURATION_TOLERANCE_MS + 1), "a_Voz.wav", dur))
        assertFalse(isStemOf(stem("a_Voz.wav", duration = dur - STEM_DURATION_TOLERANCE_MS - 1), "a_Voz.wav", dur))
    }

    @Test fun elNombreNoDistingueMayusculas_ComoHaceElSistemaDeArchivos() {
        assertTrue(isStemOf(stem("TEMA_VOZ.WAV"), "Tema_Voz.wav", dur))
    }

    @Test fun sinDuracionDeLaCancion_basta_conQueElArchivoTengaContenido() {
        assertTrue(isStemOf(stem("a_Voz.wav", duration = 0), "a_Voz.wav", 0L))
        assertTrue(isStemOf(stem("a_Voz.wav", duration = 123), "a_Voz.wav", 0L))
        assertFalse(isStemOf(stem("a_Voz.wav", size = 10), "a_Voz.wav", 0L))
    }

    @Test fun conDuracionDeLaCancion_unArchivoSinDuracionNoSeAcepta() {
        assertFalse(isStemOf(stem("a_Voz.wav", duration = 0), "a_Voz.wav", dur))
    }

    @Test fun otroNombre_noCuenta() {
        assertFalse(isStemOf(stem("Otra_Voz.wav"), "Tema_Voz.wav", dur))
        assertNull(pickExistingStems(listOf(stem("Tema_Voz.wav"), stem("Tema_Instrumental.wav")), "Otro tema", dur))
    }
}
