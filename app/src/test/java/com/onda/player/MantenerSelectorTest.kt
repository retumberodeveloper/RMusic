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
    @Test fun unHijoQueConsumeElToqueImpideQueDispare() {
        // el boton tiene su propio clickable: mantenerlo ahi NO debe abrir el selector
        montar()
        rule.onNodeWithTag("boton").performTouchInput { down(center); advanceEventTime(700); up() }
        rule.waitForIdle()
        assertEquals(0, disparos)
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
}
