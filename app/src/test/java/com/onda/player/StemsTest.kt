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
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Registro de pistas separadas: qué canción ya está separada y qué pista toca en cada modo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StemsTest {
    private lateinit var ctx: Context

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        Stems.clearForTest(ctx)
    }

    @After fun tearDown() { Stems.clearForTest(ctx) }

    @Test fun sinSepararNoHayPistasNiModos() {
        assertFalse(Stems.has(ctx, 42L))
        assertNull(Stems.uriFor(ctx, 42L, Stems.NO_VOCALS))
        assertNull(Stems.vocal(ctx, 42L))
        assertFalse("no se puede activar un modo sin pistas", Stems.setMode(ctx, 42L, Stems.NO_VOCALS))
        assertEquals(Stems.BOTH, Stems.mode)
    }

    @Test fun cadaModoUsaSuPista() {
        Stems.save(ctx, 42L, Uri.parse("file:///voz.wav"), Uri.parse("file:///inst.wav"))
        assertTrue(Stems.has(ctx, 42L))
        assertEquals("quitar la voz deja el instrumental", "file:///inst.wav", Stems.uriFor(ctx, 42L, Stems.NO_VOCALS).toString())
        assertEquals("quitar el instrumental deja la voz", "file:///voz.wav", Stems.uriFor(ctx, 42L, Stems.NO_INSTRUMENTAL).toString())
        assertNull("el original no cambia de archivo", Stems.uriFor(ctx, 42L, Stems.BOTH))
    }

    @Test fun elModoSeActivaYSeApaga() {
        Stems.save(ctx, 7L, Uri.parse("file:///v.wav"), Uri.parse("file:///i.wav"))
        assertTrue(Stems.setMode(ctx, 7L, Stems.NO_VOCALS))
        assertEquals(Stems.NO_VOCALS, Stems.mode)
        assertTrue(Stems.setMode(ctx, 7L, Stems.NO_INSTRUMENTAL))
        assertEquals(Stems.NO_INSTRUMENTAL, Stems.mode)
        Stems.resetMode()
        assertEquals(Stems.BOTH, Stems.mode)
    }

    @Test fun elRegistroSobreviveAlCerrarLaApp() {
        Stems.save(ctx, 9L, Uri.parse("file:///a.wav"), Uri.parse("file:///b.wav"))
        // Se olvida lo que hay en memoria y se vuelve a leer del teléfono.
        Stems.clearForTest(null)
        Stems.putForTest(0L, "", "")   // fuerza a recargar desde las preferencias
        Stems.clearForTest(null)
        assertTrue("las pistas siguen apuntadas", Stems.has(ctx, 9L))
        assertEquals("file:///b.wav", Stems.instrumental(ctx, 9L).toString())
    }

    @Test fun losAvisosSeLlamanComoElUsuarioLosVe() {
        assertEquals("Original", Stems.label(Stems.BOTH))
        assertEquals("Sin voz", Stems.label(Stems.NO_VOCALS))
        assertEquals("Sin instrumental", Stems.label(Stems.NO_INSTRUMENTAL))
    }
}
