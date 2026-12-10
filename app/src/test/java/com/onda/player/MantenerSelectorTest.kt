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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Mantener presionado en el fondo abre el selector; un toque, un arrastre o un hijo que consume el toque NO. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class MantenerSelectorTest {
    private val rule = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(rule)

    private var disparos = 0
    private var botones = 0

    private fun montar(habilitado: Boolean = true) {
        disparos = 0; botones = 0
        rule.setContent {
            Box(Modifier.testTag("fondo").size(300.dp).holdToOpenPicker(enabled = habilitado) { disparos++ }) {
                Box(Modifier.testTag("boton").size(80.dp).clickable { botones++ })
            }
        }
        rule.waitForIdle()
    }

    @Test fun mantenerEnElFondoDisparaUnaSolaVez() {
        montar()
        rule.onNodeWithTag("fondo").performTouchInput { down(Offset(width - 20f, height - 20f)); advanceEventTime(700); up() }
        rule.waitForIdle()
        assertEquals(1, disparos)
    }
    @Test fun unToqueRapidoNoDispara() {
        montar()
        rule.onNodeWithTag("fondo").performTouchInput { down(Offset(width - 20f, height - 20f)); advanceEventTime(80); up() }
        rule.waitForIdle()
        assertEquals(0, disparos)
    }
    @Test fun siElDedoSeMueveMuchoNoDispara() {
        montar()
        rule.onNodeWithTag("fondo").performTouchInput {
            down(Offset(width - 20f, height - 20f)); advanceEventTime(100); moveBy(Offset(0f, -density * 60f)); advanceEventTime(700); up()
        }
        rule.waitForIdle()
        assertEquals(0, disparos)
    }
    @Test fun mantenerUnBotonFueraDeLaZonaNoAbreElSelector() {
        // como en el reproductor: el detector vive SOLO en la zona de la portada; el panel de botones es un hermano
        disparos = 0; botones = 0
        rule.setContent {
            androidx.compose.foundation.layout.Column(Modifier.size(300.dp)) {
                Box(Modifier.testTag("zonaPortada").size(150.dp).holdToOpenPicker(enabled = true) { disparos++ })
                Box(Modifier.testTag("panelBotones").size(150.dp).clickable { botones++ })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("panelBotones").performTouchInput { down(center); advanceEventTime(900); up() }
        rule.waitForIdle()
        assertEquals("mantener un boton fuera de la zona de la portada no abre nada", 0, disparos)
        rule.onNodeWithTag("zonaPortada").performTouchInput { down(center); advanceEventTime(700); up() }
        rule.waitForIdle()
        assertEquals("y mantener la portada si abre", 1, disparos)
    }
    @Test fun unToqueNormalEnUnBotonSigueFuncionando() {
        montar()
        rule.onNodeWithTag("boton").performClick(); rule.waitForIdle()
        assertEquals(1, botones); assertEquals(0, disparos)
    }
    @Test fun deshabilitadoNuncaDispara() {
        montar(habilitado = false)
        rule.onNodeWithTag("fondo").performTouchInput { down(Offset(width - 20f, height - 20f)); advanceEventTime(900); up() }
        rule.waitForIdle()
        assertEquals(0, disparos)
    }
    @Test fun sePuedeVolverAMantenerDespues() {
        montar()
        repeat(2) { rule.onNodeWithTag("fondo").performTouchInput { down(Offset(width - 20f, height - 20f)); advanceEventTime(700); up() }; rule.waitForIdle() }
        assertEquals(2, disparos)
    }

    // ── El caso REAL del reproductor: la portada lleva encima los detectores de arrastre (cerrar y cambiar de cancion),
    // que consumen el toque en cuanto se mueve un poco. Antes de esta correccion el mantener nunca se abria en un telefono.
    private var deslizados = 0
    private fun montarConPortadaReal() {
        disparos = 0; deslizados = 0
        rule.setContent {
            Box(Modifier.testTag("raiz").size(300.dp).holdToOpenPicker(enabled = true) { disparos++ }) {
                Box(
                    Modifier.testTag("portada").size(300.dp)
                        .pointerInput(Unit) { detectVerticalDragGestures { c, _ -> c.consume() } }
                        .pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { deslizados++ }) { c, _ -> c.consume() } }
                )
            }
        }
        rule.waitForIdle()
    }

    @Test fun mantenerSobreLaPortadaConLosDetectoresDeArrastreSiAbre() {
        montarConPortadaReal()
        rule.onNodeWithTag("portada").performTouchInput { down(center); advanceEventTime(700); up() }
        rule.waitForIdle()
        assertEquals("el mantener debe abrir aunque la portada tenga detectores de arrastre", 1, disparos)
    }
    @Test fun unDedoQueTiembleUnPocoSigueContandoComoMantener() {
        montarConPortadaReal()
        rule.onNodeWithTag("portada").performTouchInput {
            down(center)
            repeat(6) { i -> advanceEventTime(90); moveBy(Offset(if (i % 2 == 0) density * 5f else -density * 5f, density * 3f)) }   // temblor de ~5 dp
            advanceEventTime(200); up()
        }
        rule.waitForIdle()
        assertEquals(1, disparos)
    }
    @Test fun deslizarLaPortadaParaCambiarDeCancionNoAbreElSelector() {
        montarConPortadaReal()
        rule.onNodeWithTag("portada").performTouchInput { swipeLeft(startX = right * 0.9f, endX = left + 10f, durationMillis = 150) }
        rule.waitForIdle()
        assertEquals("un deslizamiento real NO es un mantener", 0, disparos)
    }
    @Test fun arrastrarHaciaAbajoParaCerrarNoAbreElSelector() {
        montarConPortadaReal()
        rule.onNodeWithTag("portada").performTouchInput { swipeDown(startY = top + 20f, endY = bottom - 20f, durationMillis = 150) }
        rule.waitForIdle()
        assertEquals(0, disparos)
    }
    @Test fun dosDedosNoCuentanComoMantener() {
        montarConPortadaReal()
        rule.onNodeWithTag("portada").performTouchInput {
            down(0, Offset(100f, 100f)); down(1, Offset(200f, 200f)); advanceEventTime(700); up(0); up(1)
        }
        rule.waitForIdle()
        assertEquals(0, disparos)
    }
    @Test fun unToqueCortoNoAbreElSelectorSobreLaPortada() {
        montarConPortadaReal()
        rule.onNodeWithTag("portada").performTouchInput { down(center); advanceEventTime(120); up() }
        rule.waitForIdle()
        assertEquals(0, disparos)
    }

    // Un hijo que CONSUME el toque desde el primer instante (lo hace cualquier detector que use awaitFirstDown y consume el down,
    // como los de la portada). El detector antiguo se rendia al ver el toque consumido y por eso nunca abria en el telefono.
    @Test fun unHijoQueConsumeElPrimerToqueNoImpideElMantener() {
        disparos = 0
        rule.setContent {
            Box(Modifier.testTag("raiz").size(300.dp).holdToOpenPicker(enabled = true) { disparos++ }) {
                Box(Modifier.testTag("hijo").size(300.dp).pointerInput(Unit) {
                    awaitEachGesture {
                        val d = awaitFirstDown(requireUnconsumed = false); d.consume()
                        while (true) { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; if (e.changes.none { it.pressed }) break }
                    }
                })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("hijo").performTouchInput { down(center); advanceEventTime(700); up() }
        rule.waitForIdle()
        assertEquals("aunque un hijo consuma el toque, mantener debe abrir", 1, disparos)
    }
    @Test fun unHijoQueConsumeTodoYUnDedoQueTiembleTambienAbre() {
        disparos = 0
        rule.setContent {
            Box(Modifier.testTag("raiz").size(300.dp).holdToOpenPicker(enabled = true) { disparos++ }) {
                Box(Modifier.testTag("hijo").size(300.dp).pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false).consume()
                        while (true) { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; if (e.changes.none { it.pressed }) break }
                    }
                })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("hijo").performTouchInput {
            down(center); repeat(5) { i -> advanceEventTime(100); moveBy(Offset(if (i % 2 == 0) density * 6f else -density * 6f, 0f)) }; advanceEventTime(300); up()
        }
        rule.waitForIdle()
        assertEquals(1, disparos)
    }
}
