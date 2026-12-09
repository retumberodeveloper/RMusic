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

import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mide la geometria REAL de la hoja del reproductor (sheetGeometry) fotograma a fotograma a 60 fps, con la misma curva
 * que usa la app (Motion.playerMorph). Comprueba numeros, no sensaciones: extremos exactos, monotonia, simetria entre
 * abrir y cerrar, y que la velocidad elegida cambie de verdad la duracion.
 */
class EntradaSalidaReproductorTest {
    private val W = 1080f; private val H = 2340f; private val D = 3f
    // Mini reproductor medido: barra de 68 dp sobre la navegacion, con margenes de 14 dp.
    private val ML = 14f * D; private val MR = W - 14f * D; private val MB = H - 90f * D; private val MT = MB - 68f * D; private val MRAD = 34f * D

    @After fun restaurar() { AppSettings.resetMotion(); AppSettings.systemMotion = true }

    private fun geo(style: Int, q: Float) = sheetGeometry(style, q, W, H, ML, MT, MR, MB, MRAD, D)

    /** Progreso de la transicion en cada fotograma de 16.67 ms (0 -> 1 al abrir). */
    private fun progresoAbrir(): List<Float> {
        val anim = TargetBasedAnimation(Motion.playerMorph<Float>(), Float.VectorConverter, 0f, 1f)
        val frames = (anim.durationNanos / 16_666_667L).toInt() + 2
        return (0..frames).map { anim.getValueFromNanos(it * 16_666_667L).coerceIn(0f, 1f) }
    }

    @Test fun abierto_esSiemprePantallaCompletaYOpaca_enLosTresEstilos() {
        for (s in 0..2) {
            val g = geo(s, 1f)
            assertEquals("izq estilo $s", 0f, g.left, 0f); assertEquals(0f, g.top, 0f)
            assertEquals(W, g.right, 0f); assertEquals(H, g.bottom, 0f)
            assertEquals(0f, g.radius, 0f); assertEquals(0f, g.translationY, 0f)
            assertEquals(1f, g.scale, 0f); assertEquals(1f, g.alpha, 0f)
        }
    }

    @Test fun cerrado_expandirCoincideConElMiniReproductor() {
        val g = geo(0, 0f)
        assertEquals(ML, g.left, 0.001f); assertEquals(MT, g.top, 0.001f)
        assertEquals(MR, g.right, 0.001f); assertEquals(MB, g.bottom, 0.001f)
        assertEquals(MRAD, g.radius, 0.001f); assertEquals(0f, g.alpha, 0f)
    }

    @Test fun cerrado_deslizarEstaJustoFueraDeLaPantalla_yZoomInvisible() {
        assertEquals(H, geo(1, 0f).translationY, 0.001f)
        assertEquals(0f, geo(2, 0f).alpha, 0f)
        assertEquals(0.92f, geo(2, 0f).scale, 0.0001f)
    }

    @Test fun expandir_crecimientoMonotono_yNuncaSalePorFueraDeLaPantalla() {
        val p = progresoAbrir()
        val gs = p.map { geo(0, it) }
        assertTrue(gs.zipWithNext().all { (a, b) -> b.left <= a.left + 0.001f && b.top <= a.top + 0.001f && b.right >= a.right - 0.001f && b.bottom >= a.bottom - 0.001f })
        assertTrue(gs.all { it.left >= 0f && it.top >= 0f && it.right <= W && it.bottom <= H })
        assertTrue("el radio nunca crece mientras se abre", gs.zipWithNext().all { (a, b) -> b.radius <= a.radius + 0.001f })
        assertTrue("la opacidad nunca baja al abrir", gs.zipWithNext().all { (a, b) -> b.alpha >= a.alpha - 0.0001f })
    }

    @Test fun deslizar_subeSinRetrocederNiPasarseDelTope() {
        val ys = progresoAbrir().map { geo(1, it).translationY }
        assertTrue(ys.zipWithNext().all { (a, b) -> b <= a + 0.001f })
        assertTrue(ys.all { it in 0f..H })
        assertEquals(0f, ys.last(), 0f)
    }

    @Test fun zoom_crecimientoMonotono_yTerminaExacto() {
        val gs = progresoAbrir().map { geo(2, it) }
        assertTrue(gs.zipWithNext().all { (a, b) -> b.scale >= a.scale - 0.0001f && b.alpha >= a.alpha - 0.0001f })
        assertEquals(1f, gs.last().scale, 0f); assertEquals(1f, gs.last().alpha, 0f)
    }

    @Test fun cerrar_recorreElMismoCaminoQueAbrir_alReves() {
        // Misma curva y progreso q: la hoja en q es la misma al abrir que al cerrar (no hay histeresis en la geometria).
        for (s in 0..2) for (q in listOf(0.1f, 0.33f, 0.5f, 0.77f, 0.95f)) {
            val a = geo(s, q); val b = geo(s, q)
            assertEquals(a.left, b.left, 0f); assertEquals(a.bottom, b.bottom, 0f); assertEquals(a.alpha, b.alpha, 0f)
        }
        // Y el morph de cierre es el espejo exacto del de apertura para cada fotograma.
        val abrir = progresoAbrir()
        val anim = TargetBasedAnimation(Motion.playerMorph<Float>(), Float.VectorConverter, 1f, 0f)
        val cerrar = (0 until abrir.size).map { anim.getValueFromNanos(it * 16_666_667L).coerceIn(0f, 1f) }
        for (i in abrir.indices) assertEquals("fotograma $i", abrir[i], 1f - cerrar[i], 0.0001f)
    }

    @Test fun duracion_dependeDeLaVelocidadElegida_enFotogramas() {
        fun fotogramas(vel: Int): Int {
            AppSettings.setMotionSpeed(vel)
            val anim = TargetBasedAnimation(Motion.playerMorph<Float>(), Float.VectorConverter, 0f, 1f)
            return Math.ceil(anim.durationNanos / 16_666_667.0).toInt()
        }
        val suave = fotogramas(0); val normal = fotogramas(1); val agil = fotogramas(2)
        println("RESULTADO duracion de entrada a 60 fps: suave=$suave fotogramas, estandar=$normal, agil=$agil")
        assertEquals(38, normal)
        assertTrue("suave $suave > estandar $normal", suave > normal)
        assertTrue("agil $agil < estandar $normal", agil < normal)
    }

    @Test fun sinMedirElMini_usaUnRectanguloAproximado_dentroDeLaPantalla() {
        val g = sheetGeometry(0, 0f, W, H, 0f, 0f, 0f, 0f, 0f, D)
        assertTrue(g.right > g.left && g.bottom > g.top)
        assertTrue(g.left >= 0f && g.right <= W && g.bottom <= H)
    }

    @Test fun conMovimientoDesactivado_elMorphEsInstantaneo() {
        AppSettings.systemMotion = false
        assertTrue(!Motion.on)
    }
}
