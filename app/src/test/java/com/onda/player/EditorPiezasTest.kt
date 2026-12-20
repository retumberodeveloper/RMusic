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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

/** El editor de piezas: cada interruptor y flecha cambia el orden/visibilidad, y Restablecer lo deja como estaba. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class EditorPiezasTest {
    private val rule = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(rule)

    private var actual = PlayerBlockLayout()
    private var cerrado = 0

    private fun montar(inicial: PlayerBlockLayout = PlayerBlockLayout()) {
        actual = inicial; cerrado = 0
        rule.setContent {
            var estado by mutableStateOf(inicial)
            // El estado se guarda fuera para poder leerlo desde la prueba; aqui solo se repinta con lo ultimo.
            PlayerBlocksEditor(layout = estado, onChange = { estado = it; actual = it }, onDone = { cerrado++ })
        }
        rule.waitForIdle()
    }

    @Test fun muestraTodasLasPiezasConSuNombre() {
        montar()
        PlayerBlock.values().forEach { rule.onNodeWithTag("pieza_${it.code}").assertExists() }
        rule.onNodeWithText("Editar reproductor").assertExists()
        rule.onNodeWithText("Barra de progreso").assertExists()
        rule.onNodeWithText("Cola de reproduccion").assertExists()
    }
    @Test fun elInterruptorOcultaUnaPieza() {
        montar()
        rule.onNodeWithTag("ver_volume").performClick(); rule.waitForIdle()
        assertFalse(actual.isVisible(PlayerBlock.Volume))
    }
    @Test fun elInterruptorVuelveAMostrarla() {
        montar(PlayerBlockLayout().withVisible(PlayerBlock.Queue, false))
        rule.onNodeWithTag("ver_queue").performClick(); rule.waitForIdle()
        assertTrue(actual.isVisible(PlayerBlock.Queue))
    }
    @Test fun losControlesDeReproduccionNoTienenInterruptorActivo() {
        montar()
        rule.onNodeWithTag("ver_controls").assertIsNotEnabled()
        rule.onNodeWithTag("ver_volume").assertIsEnabled()
    }
    @Test fun laFlechaDeBajarCambiaElOrden() {
        montar()
        rule.onNodeWithTag("bajar_seek").performClick(); rule.waitForIdle()
        assertEquals(listOf(PlayerBlock.Specs, PlayerBlock.Seek, PlayerBlock.Controls, PlayerBlock.Volume), actual.visibleBlocks)
    }
    @Test fun laFlechaDeSubirCambiaElOrdenDeLosBotones() {
        montar()
        rule.onNodeWithTag("subir_queue").performClick(); rule.waitForIdle()
        assertEquals(listOf(PlayerBlock.Lyrics, PlayerBlock.Queue, PlayerBlock.Equalizer, PlayerBlock.Transmitir), actual.visibleButtons)
    }
    @Test fun lasFlechasDelBordeEstanDesactivadas() {
        montar()
        rule.onNodeWithTag("subir_seek").assertIsNotEnabled()
        rule.onNodeWithTag("bajar_volume").assertIsNotEnabled()
        rule.onNodeWithTag("subir_lyrics").assertIsNotEnabled()
        rule.onNodeWithTag("bajar_queue").assertIsEnabled()              // ya no es el ultimo: debajo esta el quitavoz
        rule.onNodeWithTag("bajar_transmitir").assertIsNotEnabled()           // transmitir si es el ultimo
        rule.onNodeWithTag("subir_transmitir").assertIsEnabled()
        rule.onNodeWithTag("bajar_seek").assertIsEnabled()
    }
    @Test fun restablecerDejaTodoComoAlPrincipio() {
        montar(PlayerBlockLayout().moved(PlayerBlock.Queue, -1).withVisible(PlayerBlock.Specs, false))
        rule.onNodeWithTag("editor_restablecer").assertIsEnabled().performClick(); rule.waitForIdle()
        assertTrue(actual.isDefault)
    }
    @Test fun restablecerEstaDesactivadoSiNoHayCambios() {
        montar()
        rule.onNodeWithTag("editor_restablecer").assertIsNotEnabled()
    }
    @Test fun listoCierraElEditor() {
        montar()
        rule.onNodeWithTag("editor_listo").performClick(); rule.waitForIdle()
        assertEquals(1, cerrado)
    }
}
