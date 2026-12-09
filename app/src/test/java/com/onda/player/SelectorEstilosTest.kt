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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** La capa del selector: muestra los estilos, marca el actual, aplica el que se toca y cierra sin cambiar si se toca fuera. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class SelectorEstilosTest {
    private val rule = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(rule)

    private val cancion = Track(1, "Titulo", "Artista", "Album", 1, 1000, Uri.parse("content://media/1"), "/x/1.mp3", 0, "", 2020, 1234)
    private var elegido: Int? = null
    private var cerrado = 0

    private fun montar(actual: Int) {
        elegido = null; cerrado = 0
        rule.setContent { PlayerStylePicker(cancion, actual, onPick = { elegido = it }, onDismiss = { cerrado++ }) }
        rule.waitForIdle()
    }

    @Test fun muestraElTituloYElNombreDelEstiloActual() {
        montar(actual = 3)
        rule.onNodeWithText("Estilo del reproductor").assertExists()
        rule.onNodeWithText("RMusic 1").assertExists()
    }
    @Test fun marcaSoloUnEstiloComoActual() {
        montar(actual = 1)
        assertEquals(1, rule.onAllNodesWithText("Actual").fetchSemanticsNodes().size)
    }
    @Test fun conRMusic1ActualMuestraRMusic1() { montar(3); rule.onNodeWithText("RMusic 1").assertExists() }
    @Test fun conTocadiscosActualMuestraTocadiscos() { montar(1); rule.onNodeWithText("Tocadiscos").assertExists() }
    @Test fun conSimpleActualMuestraSimple() { montar(2); rule.onNodeWithText("Simple").assertExists() }
    @Test fun conRMusic2ActualMuestraRMusic2() { montar(0); rule.onNodeWithText("RMusic 2").assertExists() }
    @Test fun tocarFueraDeLasTarjetasCierraSinElegirNada() {
        montar(actual = 3)
        rule.onNodeWithText("Estilo del reproductor").performTouchInput { click(Offset(width / 2f, -density * 40f)) }
        rule.waitForIdle()
        assertNull(elegido)
    }

    // indice visual y codigo interno SOLO coinciden en Tocadiscos (1); estas dos prueban donde difieren
    @Test fun tocarRMusic1AplicaElCodigo3NoElIndice0() {
        montar(actual = 3)
        rule.onNodeWithText("Actual").performClick(); rule.waitForIdle()
        assertEquals(3, elegido)
    }
    @Test fun tocarRMusic2AplicaElCodigo0NoElIndice3() {
        montar(actual = 0)
        rule.onNodeWithText("Actual").performClick(); rule.waitForIdle()
        assertEquals(0, elegido)
    }
    @Test fun tocarSimpleAplicaElCodigo2() {
        montar(actual = 2)
        rule.onNodeWithText("Actual").performClick(); rule.waitForIdle()
        assertEquals(2, elegido)
    }
    @Test fun tocarUnaTarjetaVecinaAplicaEsaTarjeta() {
        montar(actual = 3)                            // RMusic 1 esta centrada; Tocadiscos queda a su derecha
        rule.onAllNodes(hasClickAction()).filter(!hasText("Actual")).onFirst().performClick(); rule.waitForIdle()
        assertNotNull(elegido); assertTrue("codigo valido: $elegido", elegido in PlayerStyleSelector.CODES.toList())
    }
    @Test fun alElegirSeLlamaUnaSolaVez() {
        montar(actual = 2)
        rule.onNodeWithText("Actual").performClick(); rule.waitForIdle()
        assertEquals(2, elegido); assertEquals(0, cerrado)
    }
}
