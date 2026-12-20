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
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ecos entre paréntesis de la letra y cálculo de la línea activa. */
class LyricsEchoTest {

    @Test fun elEcoSaleDelVersoYSeGuardaAparte() {
        val (principal, ecos) = splitEcho("Por ahí se dice que ni mi sueño logré (lo logré)")
        assertEquals("Por ahí se dice que ni mi sueño logré", principal)
        assertEquals(listOf("lo logré"), ecos)
    }

    @Test fun variosEcosEnElMismoVerso_enOrden() {
        val (principal, ecos) = splitEcho("Y yo no te niego que sufrí (sufrí) también lloré (lloré)")
        assertEquals("Y yo no te niego que sufrí también lloré", principal)
        assertEquals(listOf("sufrí", "lloré"), ecos)
    }

    @Test fun tambienAceptaCorchetesYNoDejaEspaciosDeMas() {
        val (principal, ecos) = splitEcho("Dije: de lo malo algún día   me reiré [me reiré]")
        assertEquals("Dije: de lo malo algún día me reiré", principal)
        assertEquals(listOf("me reiré"), ecos)
    }

    @Test fun sinParentesisNoCambiaNada() {
        val texto = "No soy un ángel, a mí desde pequeño me gustaba la candela"
        val (principal, ecos) = splitEcho(texto)
        assertEquals(texto, principal)
        assertTrue(ecos.isEmpty())
    }

    @Test fun parentesisVacioOParentesisSinCerrar_noRompeElVerso() {
        val (p1, e1) = splitEcho("Canta (  ) conmigo")
        assertEquals("Canta conmigo", p1)
        assertTrue("un paréntesis vacío no es un eco", e1.isEmpty())

        val (p2, e2) = splitEcho("Canta conmigo (y sigue")
        assertEquals("se queda el texto tal cual cuando falta el cierre", "Canta conmigo (y sigue", p2)
        assertTrue(e2.isEmpty())
    }

    @Test fun unVersoSoloConEco_noQuedaVacio() {
        val (principal, ecos) = splitEcho("(lo logré)")
        assertEquals("", principal)
        assertEquals(listOf("lo logré"), ecos)
    }

    // ── línea activa ──

    private fun lineas(vararg tiempos: Long) = tiempos.mapIndexed { i, t -> LrcLine(t, "Línea $i", if (t >= 0) t + 3000 else -1) }

    @Test fun laLineaActivaSigueALaPosicion() {
        val l = lineas(0, 3000, 6000, 9000)
        assertEquals(-1, currentLineIndex(l, -500))
        assertEquals(0, currentLineIndex(l, 0))
        assertEquals(0, currentLineIndex(l, 2999))
        assertEquals(1, currentLineIndex(l, 3000))
        assertEquals(3, currentLineIndex(l, 60_000))
    }

    @Test fun sinTiemposNoHayLineaActiva() {
        assertEquals(-1, currentLineIndex(emptyList(), 5000))
        assertEquals(-1, currentLineIndex(listOf(LrcLine(-1, "Sin tiempo"), LrcLine(-1, "Otra")), 5000))
    }

    @Test fun unaLineaSinTiempoEnMedioNoSeMarcaComoActiva() {
        val l = listOf(LrcLine(0, "Uno", 3000), LrcLine(-1, "Sin tiempo"), LrcLine(6000, "Dos", 9000))
        assertEquals(0, currentLineIndex(l, 1000))
        assertEquals(0, currentLineIndex(l, 4000))
        assertEquals(2, currentLineIndex(l, 6500))
    }
}
