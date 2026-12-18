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
import org.junit.Assert.assertTrue
import org.junit.Test

class BuscarActualizacionesTest {
    private val h = 60L * 60 * 1000

    @Test fun elFalloReal_trasUnAlDiaReciente_laComprobacionAutomaticaNoMiraGitHub() {
        val ultima = 1_000_000_000L
        // Cinco horas despues de decir "estas al dia", la automatica no vuelve a preguntar: aunque salga una version, no se enterara.
        assertFalse(shouldCheckNow(ultima, ultima + 5 * h, force = false))
        // La manual si: ese es el arreglo.
        assertTrue(shouldCheckNow(ultima, ultima + 5 * h, force = true))
        assertTrue("pasadas 6 h la automatica vuelve a mirar", shouldCheckNow(ultima, ultima + 6 * h, force = false))
    }

    @Test fun textoMientrasBusca() { assertEquals("Buscando…", manualCheckText(true, null, "1.32.77")) }
    @Test fun textoSinPedirNada_ensenaLaVersionInstalada() {
        val t = manualCheckText(false, null, "1.32.77"); assertTrue(t, t.contains("1.32.77") && t.contains("comprobar"))
    }
    @Test fun textoConVersionNueva() { assertEquals("Hay una versión nueva: 1.32.80", manualCheckText(false, ManualCheckResult.Found("1.32.80"), "1.32.77")) }
    @Test fun textoAlDia() { assertEquals("Estás al día (versión 1.32.77)", manualCheckText(false, ManualCheckResult.UpToDate("1.32.77"), "x")) }
    @Test fun textoAlDia_siFaltaLaVersionUsaLaInstalada() { assertEquals("Estás al día (versión 9.9)", manualCheckText(false, ManualCheckResult.UpToDate(""), "9.9")) }
    @Test fun textoDeFallo_diceElMotivo() { assertEquals("No se pudo comprobar: sin conexión", manualCheckText(false, ManualCheckResult.Failed("sin conexión"), "1.32.77")) }
    @Test fun buscandoTienePrioridadSobreUnResultadoViejo() {
        assertEquals("Buscando…", manualCheckText(true, ManualCheckResult.UpToDate("1.0"), "1.32.77"))
    }

    @Test fun lasVersionesSeCompararBienParaElCasoReal() {
        // Lo que paso: app 1.32.75 frente al release v1.32.76 publicado, y la 1.32.77 frente a ese mismo release.
        assertTrue(compareVersions("v1.32.76", "1.32.75") > 0)
        assertEquals(0, compareVersions("v1.32.76", "1.32.76"))
        assertTrue("una app mas nueva que el release no debe ofrecer nada", compareVersions("v1.32.76", "1.32.77") < 0)
    }
}
