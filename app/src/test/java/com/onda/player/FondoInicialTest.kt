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

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * El mecanismo del fondo del reproductor, con el MISMO patrón que Player.kt (animateColorAsState + 'primera composición' en snap):
 * el color debe valer su valor FINAL en el primer fotograma, y animarse solo cuando cambia después (otra canción).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FondoInicialTest {
    private val compose = createComposeRule()
    private val reg = object : ExternalResource() {
        override fun before() {
            val app = org.robolectric.RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(reg).around(compose)
    @After fun restaurar() { AppSettings.systemMotion = true }

    private val rosa = Color(0xFFB03060); private val gris = Color(0xFF2A2A30); private val azul = Color(0xFF3060B0)

    /** Patrón de Player.kt tras el arreglo (conArreglo=true) o el anterior (false). Devuelve el color del 1.er fotograma y luego tras cambiar de canción. */
    private fun colores(conArreglo: Boolean): Triple<Color, Color, Color> {
        AppSettings.systemMotion = true
        compose.mainClock.autoAdvance = false
        var target by mutableStateOf(rosa)
        var visto = Color.Unspecified
        compose.setContent {
            var primera by remember { mutableStateOf(true) }
            SideEffect { primera = false }
            val tgt = target
            val anim = if (AppSettings.motion && (!conArreglo || !primera)) androidx.compose.animation.core.spring<Color>(stiffness = 900f) else snap()
            val c by animateColorAsState(tgt, anim, label = "fondo")
            visto = c
        }
        compose.mainClock.advanceTimeByFrame()
        val primero = visto
        compose.mainClock.advanceTimeBy(1000); compose.waitForIdle()
        target = azul; compose.waitForIdle(); compose.mainClock.advanceTimeByFrame()
        val trasCambio = visto
        compose.mainClock.advanceTimeBy(1000); compose.waitForIdle()
        return Triple(primero, trasCambio, visto)
    }

    @Test fun elFondoNaceConSuColorFinal_yNoSeAnimaDesdeGris() {
        // Un reproductor se abre con 'target' ya conocido (el color de la portada). Antes arrancaba en gris y se animaba hacia él.
        AppSettings.systemMotion = true
        compose.mainClock.autoAdvance = false
        var visto = Color.Unspecified
        compose.setContent {
            var primera by remember { mutableStateOf(true) }
            SideEffect { primera = false }
            val c by animateColorAsState(rosa, if (AppSettings.motion && !primera) androidx.compose.animation.core.spring(stiffness = 900f) else snap(), label = "fondo")
            visto = c
        }
        compose.mainClock.advanceTimeByFrame()
        println("RESULTADO primer fotograma con el arreglo: color=$visto (esperado $rosa)")
        assertEquals("nace con el color final de la portada", rosa, visto)
    }

    @Test fun alCambiarDeCancion_siSeAnima_sinSaltoBrusco() {
        val (primero, trasCambio, final) = colores(true)
        println("RESULTADO cambio de canción: inicio=$primero -> 1.er fotograma tras cambiar=$trasCambio -> final=$final")
        assertEquals(rosa, primero); assertEquals(azul, final)
        assertNotEquals("al cambiar de canción el color sí se anima (no salta de golpe)", azul, trasCambio)
    }
}
