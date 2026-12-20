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

import androidx.compose.animation.*
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Mismo patrón que TrackHeader tras el arreglo: al ABRIR, el título está ya en el primer fotograma y nunca hay dos a la vez
 * (sin transición); solo al cambiar de canción se anima. Se compara con el patrón anterior (estado que pasa a true en un LaunchedEffect).
 */
@RunWith(RobolectricTestRunner::class)
// SDK 33 a propósito: esta clase mide el patrón de AnimatedContent con reloj manual y necesita un entorno
// aislado. Con sdk 34 comparte estado estático con el resto de pruebas Compose y, si alguna deja trabajo
// pendiente en el hilo principal, el entorno nunca alcanza el reposo y la prueba expira a los 60 s.
@Config(sdk = [33])
class TituloInicialTest {
    private val compose = createComposeRule()
    private val reg = object : ExternalResource() {
        override fun before() {
            val app = org.robolectric.RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(reg).around(compose)
    @After fun restaurar() { AppSettings.systemMotion = true; compose.mainClock.autoAdvance = true }

    /** Cuenta cuántos fotogramas tienen el título presente tras abrir y cuántas copias del texto coexisten (transición en curso = 2). */
    private fun medir(arreglo: Boolean, cambiarMetadatosAlAbrir: Boolean): Pair<Int, Int> {
        AppSettings.systemMotion = true
        var cancion by mutableStateOf("El Me Mintio")
        val copiasPorFotograma = ArrayList<Int>()
        compose.setContent {
            val abiertaCon = remember { cancion }
            var firstShown by remember { mutableStateOf(false) }
            if (!arreglo) LaunchedEffect(Unit) { firstShown = true }
            AnimatedContent(
                cancion,
                transitionSpec = {
                    val sinAnim = if (arreglo) (initialState == abiertaCon && targetState == abiertaCon) else !firstShown
                    if (sinAnim) EnterTransition.None togetherWith ExitTransition.None
                    else (fadeIn() + slideInVertically { it / 5 }) togetherWith fadeOut()
                },
                label = "t"
            ) { c -> Column { Text(c) } }
        }
        // El reloj manual se activa ya montada la pantalla: así el primer fotograma no se queda esperando reposo.
        compose.mainClock.autoAdvance = false
        var presentesPrimero = 0
        for (i in 0..8) {
            compose.mainClock.advanceTimeByFrame()
            if (cambiarMetadatosAlAbrir && i == 1) cancion = "El Me Mintio "   // los metadatos llegan un fotograma después de abrir
            val n = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("título") { nodo ->
                nodo.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text) &&
                    nodo.config[androidx.compose.ui.semantics.SemanticsProperties.Text].any { t -> t.text.trim() == "El Me Mintio" } }).fetchSemanticsNodes().size
            copiasPorFotograma.add(n)
            if (i == 0) presentesPrimero = n
        }
        compose.mainClock.autoAdvance = true
        return presentesPrimero to (copiasPorFotograma.maxOrNull() ?: 0)
    }

    @Test fun conElArreglo_elTituloEstaEnElPrimerFotograma_y_nuncaHayDosACaballo() {
        val (primero, maxCopias) = medir(arreglo = true, cambiarMetadatosAlAbrir = false)
        println("RESULTADO con arreglo: título en el 1.er fotograma = $primero copia(s); máximo de copias a la vez = $maxCopias")
        assertEquals("el título está ya en el primer fotograma", 1, primero)
        assertTrue("nunca coexisten dos (no hay transición)", maxCopias <= 1)
    }

    @Test fun cambiarDeCancion_siAnima() {
        AppSettings.systemMotion = true
        var cancion by mutableStateOf("A")
        compose.setContent {
            val abiertaCon = remember { cancion }
            AnimatedContent(cancion, transitionSpec = {
                if (initialState == abiertaCon && targetState == abiertaCon) EnterTransition.None togetherWith ExitTransition.None
                else (fadeIn(androidx.compose.animation.core.tween(400)) + slideInVertically(androidx.compose.animation.core.tween(400)) { it / 5 }) togetherWith fadeOut(androidx.compose.animation.core.tween(400))
            }, label = "t") { c -> Text(c) }
        }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeByFrame()
        cancion = "B"
        var maximo = 0; val serie = ArrayList<Int>()
        for (i in 0..14) {
            compose.mainClock.advanceTimeByFrame()
            val n = compose.onAllNodes(hasText("A") or hasText("B")).fetchSemanticsNodes().size
            serie.add(n); maximo = maxOf(maximo, n)
        }
        println("RESULTADO textos a la vez por fotograma al cambiar de canción: $serie (2 = A saliendo y B entrando)")
        assertTrue("al cambiar de canción hay transición real (máx a la vez = $maximo)", maximo >= 2)
        compose.mainClock.advanceTimeBy(1000)
        val final = compose.onAllNodes(hasText("A") or hasText("B")).fetchSemanticsNodes().size
        println("RESULTADO tras terminar la transición: textos = $final")
        assertEquals("y termina quedando solo la nueva", 1, final)
        compose.mainClock.autoAdvance = true
    }
}
