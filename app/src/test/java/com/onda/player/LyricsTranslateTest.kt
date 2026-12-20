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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Idiomas, caché y mensajes del traductor de letras (sin tocar el servicio real). */
class LyricsTranslateTest {
    private val lineas = listOf(
        LrcLine(0, "I did it my way", 3000),
        LrcLine(3000, "", 4000),
        LrcLine(4000, "Regrets, I've had a few (a few)", 8000),
    )

    @Test fun haySeisIdiomasConNombrePropio() {
        val l = TranslateLang.values()
        assertEquals(6, l.size)
        assertEquals(l.size, l.map { it.label }.toSet().size)
        assertEquals(l.size, l.map { it.code }.toSet().size)
        assertEquals(TranslateLang.ES, TranslateLang.of("es"))
        assertEquals("un código desconocido cae en español", TranslateLang.ES, TranslateLang.of("xx"))
    }

    @Test fun elCacheSeGuardaPorCancionEIdiomas() {
        LyricsTranslate.clearCache()
        assertNull(LyricsTranslate.cached(7L, "en", "es"))
        val key = LyricsTranslate.cacheKey(7L, "en", "es")
        assertEquals("7|en|es", key)
        assertEquals("otra clave para otro destino", "7|en|pt", LyricsTranslate.cacheKey(7L, "en", "pt"))
        assertEquals("y para otra canción", "8|en|es", LyricsTranslate.cacheKey(8L, "en", "es"))
    }

    @Test fun soloSeOfreceTraducirSiHayLetraYLosIdiomasSonDistintos() {
        assertTrue(LyricsTranslate.canTranslate(lineas, TranslateLang.EN, TranslateLang.ES))
        assertFalse("mismo idioma no tiene sentido", LyricsTranslate.canTranslate(lineas, TranslateLang.ES, TranslateLang.ES))
        assertFalse("sin letra no hay nada que traducir", LyricsTranslate.canTranslate(listOf(LrcLine(0, "   ")), TranslateLang.EN, TranslateLang.ES))
        assertFalse(LyricsTranslate.canTranslate(emptyList(), TranslateLang.EN, TranslateLang.ES))
    }

    @Test fun losMensajesDeErrorExplicanQueHacer() {
        val sinRed = LyricsTranslate.friendlyError(RuntimeException("NETWORK error while downloading model"))
        assertTrue("habla de internet y de que luego va sin conexión", sinRed.contains("internet") && sinRed.contains("sin conexión"))

        val sinServicios = LyricsTranslate.friendlyError(RuntimeException("Google Play services missing"))
        assertTrue("avisa de los servicios de Google", sinServicios.contains("servicios"))

        val otro = LyricsTranslate.friendlyError(RuntimeException("boom"))
        assertTrue("siempre dice algo útil", otro.contains("boom") && otro.startsWith("No se pudo traducir"))
    }
}
