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

    @Test fun arrastreReal_elLienzoSigueAlDedo_suaveOFuerte() {
        var central = -1
        compose.setContent { WatchLibraryContent(lista, currentId = lista[52].id, onPlay = { }, onCenter = { central = it }) }
        compose.waitForIdle(); compose.mainClock.advanceTimeBy(800); compose.waitForIdle()
        val inicial = central
        val n0 = burbujas()
        println("RESULTADO inicio: central=$inicial, burbujas compuestas=$n0 de ${lista.size}")
        assertEquals(52, inicial); assertTrue("no compone las 300", n0 < 80)
        val cols = 5
        fun fila(i: Int) = i / cols
        // El lienzo se arrastra libre (no salta de burbuja en burbuja): el centro avanza como el dedo.
        // La rejilla solo tiene 5 columnas, así que después de cada arrastre se vuelve al lado contrario para tener sitio.
        val celdaPx = compose.density.run { 112.dp.toPx() }
        val anchoPx = compose.onNodeWithTag("lienzo_reloj").fetchSemanticsNode().size.width.toFloat()
        val esperadoX = anchoPx * 0.8f / celdaPx
        val maxX = cols + 0.5f   // ancho real del contenido, en celdas
        for ((nombre, dur) in listOf("suave" to 700, "normal" to 250, "muy fuerte" to 60)) {
            val antes = central
            compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeLeft(startX = width * 0.9f, endX = width * 0.1f, durationMillis = dur.toLong()) }
            compose.mainClock.advanceTimeBy(2500); compose.waitForIdle()
            val a = WatchGeometry.center(antes, cols, celdaPx); val b = WatchGeometry.center(central, cols, celdaPx)
            val celdas = Math.hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()) / celdaPx
            println("RESULTADO swipe $nombre hacia la izquierda: central $antes -> $central (distancia ${"%.2f".format(celdas)} celdas; el dedo recorrió ${"%.2f".format(esperadoX)})")
            assertTrue("un swipe $nombre avanza ($antes -> $central)", central > antes)
            assertTrue("un swipe $nombre sigue al dedo: al menos ${"%.2f".format(esperadoX - 0.75)} celdas, fue $celdas", celdas >= esperadoX - 0.75)
            assertTrue("un swipe $nombre no se va más allá del contenido (máx ${"%.2f".format(maxX)} celdas, fue $celdas)", celdas <= maxX)
            // vuelta al lado contrario: el lienzo retrocede y queda sitio para el siguiente arrastre
            val medio = central
            compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeRight(startX = width * 0.1f, endX = width * 0.9f, durationMillis = dur.toLong()) }
            compose.mainClock.advanceTimeBy(2500); compose.waitForIdle()
            println("RESULTADO swipe $nombre hacia la derecha: central $medio -> $central")
            assertTrue("un swipe $nombre hacia el otro lado retrocede ($medio -> $central)", central < medio)
        }
        // vertical: sube y baja como el dedo, sin saltos
        val altoPx = compose.onNodeWithTag("lienzo_reloj").fetchSemanticsNode().size.height.toFloat()
        val esperadoFilas = altoPx * 0.8f / (celdaPx * 0.866f)
        for ((nombre, dur) in listOf("suave" to 700, "muy fuerte" to 60)) {
            val antes = central
            compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeUp(startY = height * 0.9f, endY = height * 0.1f, durationMillis = dur.toLong()) }
            compose.mainClock.advanceTimeBy(2500); compose.waitForIdle()
            val arriba = fila(central) - fila(antes)
            println("RESULTADO swipe $nombre hacia arriba: central $antes -> $central (filas ${fila(antes)} -> ${fila(central)}, el dedo recorrió ${"%.1f".format(esperadoFilas)} filas)")
            assertTrue("un swipe $nombre vertical mueve al menos una fila", Math.abs(arriba) >= 1)
            assertTrue("un swipe $nombre vertical no se dispara (el dedo recorrió ${"%.1f".format(esperadoFilas)} filas, fueron $arriba)", Math.abs(arriba) <= esperadoFilas + 3.0)
            val medio = central
            compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeDown(startY = height * 0.1f, endY = height * 0.9f, durationMillis = dur.toLong()) }
            compose.mainClock.advanceTimeBy(2500); compose.waitForIdle()
            val abajo = fila(central) - fila(medio)
            println("RESULTADO swipe $nombre hacia abajo: central $medio -> $central (filas ${fila(medio)} -> ${fila(central)})")
            assertTrue("un swipe $nombre vertical de vuelta mueve al lado contrario", arriba.toLong() * abajo < 0)
        }
    }

    @Test fun variosSwipes_avanzanHastaElBordeYVuelven_sinQuedarsePegados() {
        var central = -1
        compose.setContent { WatchLibraryContent(lista, currentId = lista[0].id, onPlay = { }, onCenter = { central = it }) }
        compose.waitForIdle(); compose.mainClock.advanceTimeBy(800); compose.waitForIdle()
        val cols = 5
        fun izquierda() { compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeLeft(startX = width * 0.9f, endX = width * 0.1f, durationMillis = 120) }; compose.mainClock.advanceTimeBy(2500); compose.waitForIdle() }
        fun derecha() { compose.onNodeWithTag("lienzo_reloj").performTouchInput { swipeRight(startX = width * 0.1f, endX = width * 0.9f, durationMillis = 120) }; compose.mainClock.advanceTimeBy(2500); compose.waitForIdle() }
        val recorrido = ArrayList<Int>(); recorrido.add(central)
        repeat(6) { izquierda(); recorrido.add(central) }
        println("RESULTADO 6 swipes a la izquierda desde la 0: $recorrido")
        assertTrue("nunca retrocede al arrastrar en el mismo sentido: $recorrido", recorrido.zipWithNext { a, b -> b >= a }.all { it })
        assertTrue("avanza de verdad antes de tocar el borde (${recorrido.distinct().size} posiciones)", recorrido.distinct().size >= 3)
        val borde = recorrido.last()
        assertTrue("si deja de avanzar es porque llegó al último borde de la rejilla (columna ${borde % cols} de $cols): $recorrido", borde % cols == cols - 1)
        // el lienzo no se queda pegado: al arrastrar al otro lado vuelve, y al volver a arrastrar avanza otra vez
        derecha(); val atras = central
        println("RESULTADO un swipe a la derecha desde el borde: $borde -> $atras")
        assertTrue("desde el borde, un swipe al otro lado retrocede ($borde -> $atras)", atras < borde)
        izquierda(); println("RESULTADO y otro swipe a la izquierda: $atras -> $central")
        assertTrue("después de volver, vuelve a avanzar ($atras -> $central)", central > atras)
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
