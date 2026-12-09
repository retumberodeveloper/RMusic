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

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class WatchGeometryTest {
    private val cell = 100f; private val cols = 5

    @Test fun escala_esMaximaEnElCentro_yMinimaEnElBorde_yDecreceSinSaltos() {
        val r = 500f
        val centro = WatchGeometry.scale(0f, r); val borde = WatchGeometry.scale(r, r); val fuera = WatchGeometry.scale(r * 3, r)
        println("RESULTADO escala: centro=$centro borde=$borde fuera=$fuera")
        assertEquals(1.5f, centro, 1e-4f); assertEquals(0.55f, borde, 1e-4f); assertEquals(0.55f, fuera, 1e-4f)
        var prev = Float.MAX_VALUE
        for (d in 0..500 step 10) { val s = WatchGeometry.scale(d.toFloat(), r); assertTrue("decrece en d=$d", s <= prev + 1e-6f); prev = s }
    }

    @Test fun rejillaHexagonal_filasImparesDesplazadasMediaCelda_yDistanciasIguales() {
        val a = WatchGeometry.center(0, cols, cell); val b = WatchGeometry.center(1, cols, cell)   // misma fila, vecinos
        val c = WatchGeometry.center(5, cols, cell); val d = WatchGeometry.center(6, cols, cell)   // fila siguiente (desplazada)
        println("RESULTADO centros: i0=$a i1=$b i5=$c i6=$d")
        assertEquals(100f, b.x - a.x, 1e-3f)
        assertEquals(50f, c.x - a.x, 1e-3f)                       // fila impar desplazada media celda
        val vecinoMismaFila = hypot(b.x - a.x, b.y - a.y); val vecinoFilaSig = hypot(c.x - a.x, c.y - a.y)
        assertEquals("hexagonal: los 6 vecinos casi equidistantes", vecinoMismaFila, vecinoFilaSig, 0.15f * cell)
    }

    @Test fun nearest_devuelveLaBurbujaCorrecta_paraCadaCentro() {
        val total = 200
        for (i in 0 until total) {
            val c = WatchGeometry.center(i, cols, cell)
            assertEquals("el centro exacto de $i devuelve $i", i, WatchGeometry.nearest(c, cols, cell, total))
            assertEquals("un empujón de 20 px sigue devolviendo $i", i, WatchGeometry.nearest(Offset(c.x + 20f, c.y - 15f), cols, cell, total))
        }
        assertEquals(-1, WatchGeometry.nearest(Offset(0f, 0f), cols, cell, 0))
        println("RESULTADO nearest: 200 burbujas comprobadas")
    }

    @Test fun filasVisibles_soloComponeLoNecesario_conMilesDeCanciones() {
        val total = 20_000
        val r = WatchGeometry.rows(scrollY = 50_000f, viewH = 2000f, cell = cell, total = total, cols = cols)
        val burbujas = (r.last - r.first + 1) * cols
        println("RESULTADO 20.000 canciones: filas visibles ${r.first}..${r.last} = $burbujas burbujas compuestas de 20000")
        assertTrue("compone menos de 150 burbujas", burbujas < 150)
        assertTrue("el rango cubre la ventana", r.first * cell * 0.866f <= 50_000f && (r.last + 1) * cell * 0.866f >= 52_000f)
        assertTrue("al final de la lista no se pasa", WatchGeometry.rows(1e9f, 2000f, cell, total, cols).last <= (total - 1) / cols)
    }

    @Test fun listaVacia_yUnaSolaCancion_noFallan() {
        assertEquals(-1, WatchGeometry.nearest(Offset(10f, 10f), cols, cell, 0))
        assertEquals(0, WatchGeometry.nearest(Offset(10f, 10f), cols, cell, 1))
        val r = WatchGeometry.rows(0f, 800f, cell, 1, cols); assertEquals(0, r.first); assertEquals(0, r.last)
    }

    /** Lo que se veía mal en el teléfono: burbujas pegadas y encimadas. Con la fórmula REAL, ninguna pareja de vecinas puede tocarse. */
    @Test fun lasVecinas_nuncaSeSolapan_enNingunaDistanciaNiDireccion() {
        val celda = 112f; val base = 62f; val radio = 338f
        var peor = Float.MAX_VALUE; var n = 0
        for (d in 0..420 step 3) for (ang in 0 until 360 step 15) {
            val a = base * WatchGeometry.scale(d.toFloat(), radio)
            val vx = d + celda * Math.cos(Math.toRadians(ang.toDouble())).toFloat(); val vy = celda * Math.sin(Math.toRadians(ang.toDouble())).toFloat()
            val b = base * WatchGeometry.scale(hypot(vx, vy), radio)
            peor = minOf(peor, celda - a / 2 - b / 2); n++
        }
        println("RESULTADO solapamiento: peor hueco entre vecinas = $peor dp en $n casos (antes del arreglo: -13 dp)")
        assertTrue("las vecinas no se tocan (hueco mínimo $peor dp)", peor >= 8f)
        assertTrue("la central se distingue (>= 85 dp)", base * WatchGeometry.scale(0f, radio) >= 85f)
        assertTrue("las del borde siguen visibles (>= 30 dp)", base * WatchGeometry.scale(radio, radio) >= 30f)
    }

    @Test fun dragOffset_permiteDesplazamientosLargosSinReducirlosAUnaBurbuja() {
        val cell = 112f
        val inicial = 2_000f
        val trasDeslizarMucho = WatchGeometry.dragOffset(inicial, fingerDelta = -1_450f, lowerBound = -500f, upperBound = 12_000f)
        assertEquals(3_450f, trasDeslizarMucho, 0.001f)
        assertTrue("un solo gesto puede atravesar varias celdas", trasDeslizarMucho - inicial > cell * 5f)
    }

    @Test fun dragOffset_soloSeDetieneEnLosExtremosRealesDelContenido() {
        val min = -200f
        val max = 8_000f
        assertEquals(max, WatchGeometry.dragOffset(max - 10f, -900f, min, max), 0.001f)
        assertEquals(min, WatchGeometry.dragOffset(min + 10f, 900f, min, max), 0.001f)
        assertEquals(2_900f, WatchGeometry.dragOffset(2_000f, -900f, min, max), 0.001f)
    }

    @Test fun dragOffset_noCambiaPosicionCuandoNoHayDelta() {
        assertEquals(375f, WatchGeometry.dragOffset(375f, 0f, -500f, 5_000f), 0.001f)
    }

}
