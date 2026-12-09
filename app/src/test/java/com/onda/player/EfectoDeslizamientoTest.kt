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

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regresiones del pliegue gradual de las filas de biblioteca. */
class EfectoDeslizamientoTest {
    @After fun restaurar() { AppSettings.systemMotion = true }

    @Test fun bloqueEnElCentro_noSeToca() {
        val r = foldMath(top = 500f, bottom = 580f, viewTop = 0f, viewBottom = 1200f, zone = 128f)
        assertFalse(r.active)
        assertEquals(1f, r.alpha, 0f)
        assertEquals(0f, r.rotationX, 0f)
        assertEquals(1f, r.scale, 0f)
        assertEquals(0f, r.translationY, 0f)
    }

    @Test fun filaSaliendoPorArriba_sePliegaConSuavidadYNoSeOscureceDeGolpe() {
        val r = foldMath(top = -70f, bottom = 10f, viewTop = 0f, viewBottom = 1200f, zone = 128f)
        assertTrue("recupera el pliegue claramente visible", r.rotationX in 26.9f..27.01f)
        assertTrue("la compresión vertical es visible pero moderada", r.scale in 0.951f..1f)
        assertTrue("la fila se desvanece gradualmente al salir", r.alpha in 0.45f..1f)
        assertFalse("el pliegue se origina en el borde inferior", r.topOrigin)
    }

    @Test fun filaEntrandoPorAbajo_subePocoYNoSeEncogeEnAncho() {
        val r = foldMath(top = 1190f, bottom = 1270f, viewTop = 0f, viewBottom = 1200f, zone = 128f)
        assertTrue("entra desde abajo con desplazamiento gradual", r.translationY in 19.9f..20.1f)
        assertTrue("el pliegue inferior conserva parte de la imagen", r.alpha in 0.47f..0.49f)
        assertTrue("origen superior para desplegar desde abajo", r.topOrigin)
        assertTrue("la entrada es el movimiento inverso del pliegue superior", r.rotationX in -25.1f..-24.9f)
        assertTrue("la compresión vertical se nota sin estrechar el ancho", r.scale in 0.955f..0.957f)
    }

    @Test fun transicionEsGradual_sinSaltosAlDeslizarUnPixel() {
        var previous = foldMath(-300f, -220f, 0f, 1200f, 128f)
        var maxJump = 0f
        var top = -299f
        while (top < 1400f) {
            val current = foldMath(top, top + 80f, 0f, 1200f, 128f)
            maxJump = maxOf(
                maxJump,
                kotlin.math.abs(current.alpha - previous.alpha),
                kotlin.math.abs(current.rotationX - previous.rotationX) / 27f,
                kotlin.math.abs(current.translationY - previous.translationY) / 20f,
                kotlin.math.abs(current.scale - previous.scale) / 0.048f
            )
            previous = current
            top += 1f
        }
        assertTrue("la transición no debe saltar de golpe: $maxJump", maxJump < 0.04f)
    }

    @Test fun bloqueGrande_tienePliegueAtenuadoYRedondeado() {
        val r = foldMath(top = -20f, bottom = 260f, viewTop = 0f, viewBottom = 1900f, zone = 180f, suave = true)
        assertTrue("se conserva una rotación suave visible", r.rotationX > 0f && r.rotationX <= 14f)
        assertTrue("la escala no deforma el ancho", r.scale in 0.978f..1f)
        assertTrue("la transparencia sigue siendo moderada", r.alpha >= 0.73f)
    }

    @Test fun pliegueRedondeado_recuperaElAspectoOriginalSinCuadrarse() {
        val center = foldMath(top = 400f, bottom = 480f, viewTop = 0f, viewBottom = 900f, zone = 192f)
        assertFalse(center.active)
        assertEquals(0f, center.rotationX, 0f)
        assertEquals(1f, center.scale, 0f)
        assertEquals(1f, center.alpha, 0f)
    }


    @Test fun filaEnElBorde_conservaPliegueVisibleYCurvaRedondeada() {
        val outside = foldMath(top = -70f, bottom = 10f, viewTop = 0f, viewBottom = 1200f, zone = 128f)
        assertTrue("el pliegue debe notarse al salir", outside.rotationX >= 26.9f)
        assertTrue("solo comprime verticalmente y de forma controlada", outside.scale >= 0.951f && outside.scale <= 1f)
        assertTrue("la curva deja ver la fila mientras sale", outside.alpha >= 0.45f)
        val center = foldMath(top = 500f, bottom = 580f, viewTop = 0f, viewBottom = 1200f, zone = 128f)
        assertEquals("en el centro vuelve a su forma natural", 0f, center.rotationX, 0f)
        assertEquals(1f, center.scale, 0f)
        assertEquals(1f, center.alpha, 0f)
    }

    @Test fun listaEnElFinal_elUltimoBloqueNoSeApaga() {
        val r = foldMath(1700f, 1900f, 0f, 1900f, 70f, suave = true, puedeSubir = true, puedeBajar = false)
        assertEquals(1f, r.alpha, 0f)
        val row = foldMath(1840f, 1960f, 0f, 1900f, 64f, suave = false, puedeSubir = true, puedeBajar = false)
        assertEquals(1f, row.alpha, 0f)
    }


    @Test fun contenidoDelReproductor_revelaComoUnSoloConjunto() {
        val values = (0..100).map { playerRevealProgress(it / 100f) }
        assertEquals(0f, values.first(), 0f)
        assertEquals(1f, values.last(), 0f)
        assertTrue(values.all { it in 0f..1f })
        assertTrue(values.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(0f, playerRevealProgress(0.10f), 0f)
        assertEquals(0.5f, playerRevealProgress(0.55f), 0.0001f)
    }

    @Test fun alDesactivarAnimaciones_losModificadoresNoAñadenEfectos() {
        AppSettings.systemMotion = false
        assertFalse(Motion.on)
        val m = androidx.compose.ui.Modifier
        assertTrue(m.scrollFoldPlain(FoldViewport()) === m)
        assertTrue(m.edgeFade() === m)
        AppSettings.systemMotion = true
        assertTrue(Motion.on)
        assertTrue(m.edgeFade() !== m)
    }
}
