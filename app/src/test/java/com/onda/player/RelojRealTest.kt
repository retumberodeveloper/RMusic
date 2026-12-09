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

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Modo Reloj con Compose REAL (gestos reales de arrastre sobre el lienzo), no solo fórmulas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class RelojRealTest {
    private val compose = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = org.robolectric.RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(compose)

    private fun pista(i: Int) = Track(id = 1000L + i, title = "Canción $i", artist = "Artista $i", album = "A", albumId = 0L, durationMs = 200000L,
        uri = Uri.parse("content://media/external/audio/media/${1000 + i}"), path = "/sdcard/Music/c$i.mp3", added = 0L, genre = "", year = 0, size = 1L)
    private val lista = List(300) { pista(it) }

    private fun burbujas(): Int = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("burbuja") { n ->
        n.config.contains(androidx.compose.ui.semantics.SemanticsProperties.TestTag) &&
            n.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag].startsWith("burbuja_") }).fetchSemanticsNodes().size

    @Test fun arrastreReal_unSwipeMueveSoloUnaBurbuja_suaveOFuerte() {
        var central = -1
        compose.setContent { WatchLibraryContent(lista, currentId = lista[52].id, onPlay = { }, onCenter = { central = it }) }
        compose.waitForIdle(); compose.mainClock.advanceTimeBy(800); compose.waitForIdle()
        val inicial = central
        val n0 = burbujas()
        println("RESULTADO inicio: central=$inicial, burbujas compuestas=$n0 de ${lista.size}")
        assertEquals(52, inicial); assertTrue("no compone las 300", n0 < 80)
        val cols = 5
        fun fila(i: Int) = i / cols
        val pasos = ArrayList<Int>()
        for ((nombre, dur) in listOf("suave" to 700, "normal" to 250, "muy fuerte" to 60)) {
            val antes = central
            compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeLeft(startX = width * 0.9f, endX = width * 0.1f, durationMillis = dur.toLong()) }
            compose.mainClock.advanceTimeBy(2500); compose.waitForIdle()
            val a = WatchGeometry.center(antes, cols, compose.density.run { 112.dp.toPx() }); val b = WatchGeometry.center(central, cols, compose.density.run { 112.dp.toPx() })
            val celdas = Math.hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()) / compose.density.run { 112.dp.toPx() }
            pasos.add(if (celdas <= 1.05) 1 else 2)
            println("RESULTADO swipe $nombre hacia la izquierda: central $antes -> $central (distancia ${"%.2f".format(celdas)} celdas)")
            assertTrue("un swipe $nombre mueve a una vecina inmediata (<= 1 celda, fue $celdas)", celdas <= 1.05 && central != antes)
        }
        // vertical: de una fila a la contigua (la vecina inmediata, nunca a varias filas)
        for ((nombre, dur) in listOf("suave" to 700, "muy fuerte" to 60)) {
            val antes = central
            compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeUp(startY = height * 0.9f, endY = height * 0.1f, durationMillis = dur.toLong()) }
            compose.mainClock.advanceTimeBy(2500); compose.waitForIdle()
            println("RESULTADO swipe $nombre hacia arriba: central $antes -> $central (filas: ${fila(antes)} -> ${fila(central)})")
            assertEquals("un swipe $nombre vertical sube SOLO una fila", 1, Math.abs(fila(central) - fila(antes)))
        }
    }

    @Test fun variosSwipes_avanzanDeUnoEnUno_yNuncaSeQuedanPegadosEnUnTope() {
        var central = -1
        compose.setContent { WatchLibraryContent(lista, currentId = lista[0].id, onPlay = { }, onCenter = { central = it }) }
        compose.waitForIdle(); compose.mainClock.advanceTimeBy(800); compose.waitForIdle()
        val recorrido = ArrayList<Int>(); recorrido.add(central)
        repeat(12) {
            compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeLeft(startX = width * 0.9f, endX = width * 0.1f, durationMillis = 120) }
            compose.mainClock.advanceTimeBy(2500); compose.waitForIdle(); recorrido.add(central)
        }
        println("RESULTADO 12 swipes a la derecha desde la 0: $recorrido")
        val celda = compose.density.run { 112.dp.toPx() }
        val dist = recorrido.zipWithNext { a, b -> val pa = WatchGeometry.center(a, 5, celda); val pb = WatchGeometry.center(b, 5, celda); Math.hypot((pb.x - pa.x).toDouble(), (pb.y - pa.y).toDouble()) / celda }
        println("RESULTADO distancia de cada swipe (en celdas): ${dist.map { "%.2f".format(it) }}")
        assertTrue("cada swipe mueve como mucho a una vecina inmediata", dist.all { it <= 1.05 })
        assertTrue("avanza SIEMPRE, sin quedarse pegado en un tope: ${recorrido.toSet().size} posiciones distintas de 13", recorrido.toSet().size >= 12)
    }

    @Test fun tocarLaBurbuja_reproduceEsaCancion_yElNombreMostradoEsElDeLaCentral() {
        var central = -1; var tocada = -1
        compose.setContent { WatchLibraryContent(lista, currentId = lista[0].id, onPlay = { tocada = it }, onCenter = { central = it }) }
        compose.waitForIdle()
        compose.onNodeWithTag("burbuja_$central").performClick()
        println("RESULTADO tocar: central=$central tocada=$tocada")
        assertEquals("tocar la burbuja reproduce esa canción", central, tocada)
        compose.onNodeWithTag("nombre_central").assertIsDisplayed()
        compose.onNodeWithTag("nombre_central", useUnmergedTree = true).assertExists()
        compose.onNode(androidx.compose.ui.test.hasText("Canción $central", substring = false)).assertIsDisplayed()
    }

    @Test fun listaConUnaSolaCancion_yCentradaEnLaQueSuena() {
        var central = -1
        compose.setContent { WatchLibraryContent(listOf(lista[0]), currentId = lista[0].id, onPlay = { }, onCenter = { central = it }) }
        compose.waitForIdle(); assertEquals(0, central)
        compose.onNode(androidx.compose.ui.test.hasText("Canción 0")).assertIsDisplayed()
    }

    @Test fun conLaCancionActualEnLaMitad_arrancaCentradaAhi() {
        var central = -1
        compose.setContent { WatchLibraryContent(lista, currentId = lista[150].id, onPlay = { }, onCenter = { central = it }) }
        compose.waitForIdle(); compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
        println("RESULTADO arranque con canción 150 sonando: central=$central")
        assertTrue("queda centrada cerca de la 150 (±3)", kotlin.math.abs(central - 150) <= 3)
    }

    @Test fun enElPrimerBorde_unSwipeHaciaFuera_noSaleDeLaLista() {
        var central = -1
        compose.setContent { WatchLibraryContent(lista, currentId = lista[0].id, onPlay = { }, onCenter = { central = it }) }
        compose.waitForIdle(); compose.mainClock.advanceTimeBy(800); compose.waitForIdle()
        repeat(4) {
            compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeRight(startX = width * 0.1f, endX = width * 0.9f, durationMillis = 100) }
            compose.mainClock.advanceTimeBy(2500); compose.waitForIdle()
        }
        println("RESULTADO 4 swipes hacia fuera en el primer borde: central=$central")
        assertEquals("se queda en la primera, sin salirse ni romperse", 0, central)
    }
}
