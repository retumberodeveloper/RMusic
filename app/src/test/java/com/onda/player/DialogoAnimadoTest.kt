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

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Dialogo propio con clics reales: la accion del boton se ejecuta UNA sola vez, tambien con doble toque, y el dialogo se desmonta al terminar la salida. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class DialogoAnimadoTest {
    private val compose = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(compose)
    @After fun restaurar() { AppSettings.systemMotion = true }

    private var abierto by mutableStateOf(true)
    private var confirmaciones by mutableIntStateOf(0)
    private fun montar() {
        compose.setContent {
            if (abierto) OAlertDialog(
                onDismissRequest = { abierto = false },
                title = { Text("Borrar canción") }, text = { Text("¿Seguro?") },
                confirmButton = { DialogAction(onClick = { confirmaciones++; abierto = false }) { Text("Borrar") } },
                dismissButton = { DialogAction(onClick = { abierto = false }) { Text("Cancelar") } }
            )
        }
    }

    @Test fun conAnimacion_seMuestraYElBotonEjecutaUnaSolaVez_aunqueSePulseDosVeces() {
        AppSettings.systemMotion = true
        montar(); compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(900); compose.waitForIdle()
        compose.onNodeWithText("Borrar canción").assertIsDisplayed()
        compose.onNodeWithText("Borrar").performClick()
        compose.onNodeWithText("Borrar").performClick()       // segundo toque durante la salida animada
        compose.mainClock.advanceTimeBy(1500); compose.waitForIdle()
        assertEquals("la accion se ejecuta una sola vez", 1, confirmaciones)
        assertFalse("el dialogo se desmonta", abierto)
    }

    @Test fun sinAnimacion_elBotonActuaAlInstante() {
        AppSettings.systemMotion = false
        montar(); compose.waitForIdle()
        compose.onNodeWithText("Borrar").performClick(); compose.waitForIdle()
        assertEquals(1, confirmaciones); assertFalse(abierto)
    }

    @Test fun cancelar_cierraSinConfirmar() {
        AppSettings.systemMotion = true
        montar(); compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(900); compose.waitForIdle()
        compose.onNodeWithText("Cancelar").performClick()
        compose.mainClock.advanceTimeBy(1500); compose.waitForIdle()
        assertEquals(0, confirmaciones); assertFalse(abierto)
    }

    @Test fun duranteLaSalida_elDialogoSigueMontadoHastaQueTermina() {
        AppSettings.systemMotion = true
        montar(); compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(900); compose.waitForIdle()
        compose.onNodeWithText("Cancelar").performClick()
        compose.mainClock.advanceTimeBy(20)
        assertTrue("sigue abierto a los 20 ms de pulsar", abierto)
        compose.mainClock.advanceTimeBy(1500); compose.waitForIdle()
        assertFalse(abierto)
    }
}
